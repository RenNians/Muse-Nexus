package dev.ringagent.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log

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
 * 适配 Android 12~16（API 31+）与旧版系统的通话音频路由器（蓝牙 SCO / LE Audio 修复版）。
 *
 * 关键根因修复：
 * - 在 Android 12+（API 31+）上，严禁在调用 `setCommunicationDevice()` 后再写入已废弃的
 *   `isSpeakerphoneOn`（否则 ColorOS/Android AudioService 会在 ~300ms 内取消蓝牙路由并掉回听筒）；
 * - 提供 [reapplyCurrentRoute]，在官方 RealtimeVoiceCall 音频轨初始化完成后校验并锁回目标设备，
 *   确保蓝牙耳机持续有声不中断。
 */
class CallAudioRouter(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    var currentRoute: CallAudioRoute = CallAudioRoute.SPEAKER
        private set

    /** 进入通话音频模式：若已连接蓝牙耳机则优先锁定蓝牙通信通道，否则默认扬声器免提。 */
    fun startCallAudio(): CallAudioRoute {
        val am = audioManager ?: return CallAudioRoute.SPEAKER
        runCatching {
            requestVoiceFocus(am)
            am.mode = AudioManager.MODE_IN_COMMUNICATION
        }
        val preferred = if (isBluetoothAvailable()) CallAudioRoute.BLUETOOTH else CallAudioRoute.SPEAKER
        val applied = setRoute(preferred)
        logAudioDiagnostics("startCallAudio(preferred=$preferred, applied=$applied)")
        return applied
    }

    /** 输出当前通信音频路由、设备列表与通话音量诊断信息，便于真机排查无声问题。 */
    fun logAudioDiagnostics(stage: String) {
        val am = audioManager ?: return
        runCatching {
            val mode = am.mode
            val voiceVol = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            val voiceMax = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            val musicVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val commDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val active = am.communicationDevice
                val avail = am.availableCommunicationDevices.joinToString { "${it.type}:${it.productName}" }
                "active=${active?.type}:${active?.productName} avail=[$avail]"
            } else {
                "scoOn=${am.isBluetoothScoOn} spkOn=${am.isSpeakerphoneOn}"
            }
            Log.i(TAG, "[$stage] mode=$mode route=$currentRoute voiceVol=$voiceVol/$voiceMax musicVol=$musicVol $commDesc")
        }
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

    /**
     * 在音轨启动完成或蓝牙 HFP/SCO 握手后再次校验当前通信设备，
     * 若系统在 0.3s 处发生声道漂移，立刻重新锁回用户选定的音频出口。
     */
    fun reapplyCurrentRoute(): CallAudioRoute {
        val am = audioManager ?: return currentRoute
        val modeOk = am.mode == AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val active = am.communicationDevice
            val matches = modeOk && when (currentRoute) {
                CallAudioRoute.BLUETOOTH -> active != null && isBluetoothDevice(active)
                CallAudioRoute.SPEAKER -> active?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                CallAudioRoute.EARPIECE -> active?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }
            if (matches) {
                return currentRoute
            }
            Log.i(TAG, "Audio route/mode drifted (mode=${am.mode}, active=${active?.type}, expected=$currentRoute), reapplying...")
        } else if (!modeOk) {
            Log.i(TAG, "Audio mode drifted (mode=${am.mode}), reapplying...")
        }
        return setRoute(currentRoute)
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
                CallAudioRoute.BLUETOOTH -> {
                    // 优先选择经典蓝牙 SCO（通话兼容最稳），其次选择 BLE Audio 耳机
                    devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                        ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                }
            }
            if (target != null) {
                // API 31+ 仅使用 setCommunicationDevice，严禁混调废弃 isSpeakerphoneOn 触发路由重置
                val applied = runCatching { am.setCommunicationDevice(target) }.getOrDefault(false)
                Log.i(TAG, "setCommunicationDevice route=$route type=${target.type} applied=$applied")
                if (applied) {
                    currentRoute = route
                    return currentRoute
                }
            } else if (route == CallAudioRoute.EARPIECE) {
                runCatching { am.clearCommunicationDevice() }
                currentRoute = CallAudioRoute.EARPIECE
                return currentRoute
            }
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
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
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

    companion object {
        private const val TAG = "CallAudioRouter"
    }
}
