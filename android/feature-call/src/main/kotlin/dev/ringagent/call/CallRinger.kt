package dev.ringagent.call

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 统一来电响铃与震动控制器（由前台服务持有）。
 *
 * 根因说明：将响铃逻辑放在前台服务而非 Activity 中，确保无论手机处于锁屏、亮屏
 * 还是仅展示横幅通知状态，只要收到 call.invite 就立刻稳定响铃震动。
 */
class CallRinger(private val context: Context) {

    private val lock = Any()
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    /** 开始循环响铃与震动；alarm_wakeup 叫醒模式使用闹钟音频通道，穿透力更强。 */
    fun start(mode: String = "normal") {
        synchronized(lock) {
            stopLocked()

            runCatching {
                val isAlarm = mode == "alarm_wakeup"
                val uri = RingtoneManager.getDefaultUri(
                    if (isAlarm) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_RINGTONE
                ) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

                val rt = RingtoneManager.getRingtone(context, uri)
                if (rt != null) {
                    rt.audioAttributes = AudioAttributes.Builder()
                        .setUsage(
                            if (isAlarm) AudioAttributes.USAGE_ALARM
                            else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                        )
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        rt.isLooping = true
                    }
                    rt.play()
                    ringtone = rt
                }
            }

            runCatching {
                val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                val pattern = longArrayOf(0, 700, 350, 700)
                vib?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                vibrator = vib
            }
        }
    }

    /** 立即停止响铃与震动。 */
    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }
}
