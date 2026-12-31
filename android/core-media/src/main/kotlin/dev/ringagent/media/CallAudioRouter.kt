package dev.ringagent.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * 通话音频输出路由枚举（听筒 / 扬声器免提 / 蓝牙耳机）。
 */
enum class CallAudioRoute(val wireValue: String) {
    EARPIECE("earpiece"),
    SPEAKER("speaker"),
    BLUETOOTH("bluetooth");

    companion object {
        fun fromWireValue(value: String?): CallAudioRoute =
            entries.firstOrNull { it.wireValue == value } ?: SPEAKER
    }
}

/**
 * 适配 Android 12~16（API 31+）与旧版系统的通话音频路由器。
 *
 * 接通通话后将系统音频切入 MODE_IN_COMMUNICATION，支持在听筒、扬声器免提与蓝牙耳机
 * （含经典蓝牙 SCO 与 LE Audio 蓝牙耳机）之间无缝切换，挂断后彻底恢复系统常态。
 */
class CallAudioRouter(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    var currentRoute: CallAudioRoute = CallAudioRoute.SPEAKER
        private set

    /** 进入通话音频模式：若已连接蓝牙耳机则优先走蓝牙，否则默认走扬声器免提。 */
    fun startCallAudio(): CallAudioRoute {
        val am = audioManager ?: return CallAudioRoute.SPEAKER
        runCatching {
            requestVoiceFocus(am)
            am.mode = AudioManager.MODE_IN_COMMUNICATION
        }
        val preferred = if (isBluetoothAvailable()) CallAudioRoute.BLUETOOTH else CallAudioRoute.SPEAKER
        return setRoute(preferred)
    }

    /** 检查当前是否存在可用的蓝牙通话耳机（SCO 或 BLE Audio）。 */
    fun isBluetoothAvailable(): Boolean {
        val am = audioManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.any { isBluetoothDevice(it) }
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetoothDevice(it) }
        }
    }

    /** 切换通话输出设备，返回切换后实际生效的音频路由。 */
    fun setRoute(route: CallAudioRoute): CallAudioRoute {
        val am = audioManager ?: return currentRoute
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = am.availableCommunicationDevices
            val target = when (route) {
                CallAudioRoute.EARPIECE -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                CallAudioRoute.SPEAKER -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                CallAudioRoute.BLUETOOTH -> devices.firstOrNull { isBluetoothDevice(it) }
            }
            if (route == CallAudioRoute.EARPIECE) {
                // Android 12~16（含 ColorOS）切回听筒前先清除强锁的免提路由，避免免提关不掉
                runCatching { am.clearCommunicationDevice() }
                if (target != null) {
                    runCatching { am.setCommunicationDevice(target) }
                }
                @Suppress("DEPRECATION")
                runCatching { am.isSpeakerphoneOn = false }
                currentRoute = CallAudioRoute.EARPIECE
                return currentRoute
            }
            if (target != null) {
                val applied = runCatching { am.setCommunicationDevice(target) }.getOrDefault(false)
                if (applied) {
                    @Suppress("DEPRECATION")
                    runCatching { am.isSpeakerphoneOn = (route == CallAudioRoute.SPEAKER) }
                    currentRoute = route
                    return currentRoute
                }
            }
            // 目标设备不可用（例如未连蓝牙耳机）时保持原路由不崩溃
            return currentRoute
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                when (route) {
                    CallAudioRoute.EARPIECE -> {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                        am.isSpeakerphoneOn = false
                        currentRoute = CallAudioRoute.EARPIECE
                    }
                    CallAudioRoute.SPEAKER -> {
                        am.stopBluetoothSco()
                        am.isBluetoothScoOn = false
                        am.isSpeakerphoneOn = true
                        currentRoute = CallAudioRoute.SPEAKER
                    }
                    CallAudioRoute.BLUETOOTH -> {
                        if (isBluetoothAvailable()) {
                            am.isSpeakerphoneOn = false
                            am.startBluetoothSco()
                            am.isBluetoothScoOn = true
                            currentRoute = CallAudioRoute.BLUETOOTH
                        }
                    }
                }
            }
            return currentRoute
        }
    }

    /** 挂断通话后恢复普通媒体音频模式并释放音频焦点。 */
    fun stopCallAudio() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = AudioManager.MODE_NORMAL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                focusRequest = null
            }
        }
        currentRoute = CallAudioRoute.SPEAKER
    }

    private fun isBluetoothDevice(device: AudioDeviceInfo): Boolean {
        if (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        ) {
            return true
        }
        return false
    }

    private fun requestVoiceFocus(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        }
    }
}
