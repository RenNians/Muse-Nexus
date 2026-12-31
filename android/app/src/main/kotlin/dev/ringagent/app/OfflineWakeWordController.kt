package dev.ringagent.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.ringagent.wakeup.WakeupEvent
import dev.ringagent.wakeup.WakeupProvider
import jp.nuits.muse.wakeword.WakeSensitivity
import jp.nuits.muse.wakeword.WakeWordDetector
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 端侧离线关键词唤醒门卫（基于官方 `muse-gadget-android:wakeword` "Hey Muse" 离线引擎）。
 *
 * 特点：
 * 1. 全程离线推理，不上传录音、不消耗 API 费用，仅当门口保安；
 * 2. 默认开启「仅亮屏时监听」省电保护，息屏自动释放麦克风；
 * 3. 通话期间自动暂停让出麦克风，挂断后无缝恢复待命。
 */
class OfflineWakeWordController(context: Context) : WakeupProvider {

    override val providerId: String = "kws_hey_muse"

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("ringagent_p0_prefs", Context.MODE_PRIVATE)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    private val running = AtomicBoolean(false)
    private val pausedForCall = AtomicBoolean(false)
    @Volatile
    private var workerThread: Thread? = null
    @Volatile
    private var callback: ((WakeupEvent) -> Unit)? = null

    fun isEnabled(): Boolean = prefs.getBoolean(PREF_KWS_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_KWS_ENABLED, enabled).apply()
    }

    fun isScreenOnOnly(): Boolean = prefs.getBoolean(PREF_KWS_SCREEN_ON_ONLY, true)

    fun setScreenOnOnly(screenOnOnly: Boolean) {
        prefs.edit().putBoolean(PREF_KWS_SCREEN_ON_ONLY, screenOnOnly).apply()
    }

    override fun start(onTriggered: (WakeupEvent) -> Unit) {
        callback = onTriggered
        if (!isEnabled() || pausedForCall.get()) return
        val hasMic = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            Log.w(TAG, "RECORD_AUDIO missing, cannot start offline wake-word listener")
            return
        }
        if (!running.compareAndSet(false, true)) return

        workerThread = thread(start = true, name = "RingAgent-OfflineKWS") {
            runLoop()
        }
    }

    override fun stop() {
        running.set(false)
        runCatching { workerThread?.join(600) }
        workerThread = null
    }

    /** 通话开始前立刻暂停并释放麦克风，避免与实时语音通话冲突。 */
    fun pauseForCall() {
        pausedForCall.set(true)
        stop()
    }

    /** 通话结束后若用户仍开启离线唤醒，则自动恢复门卫监听。 */
    fun resumeAfterCall() {
        pausedForCall.set(false)
        val cb = callback ?: return
        if (isEnabled()) {
            start(cb)
        }
    }

    @SuppressLint("MissingPermission")
    private fun runLoop() {
        val detector = runCatching { WakeWordDetector(WakeSensitivity.DEFAULT) }
            .onFailure { Log.e(TAG, "Failed to init WakeWordDetector: ${it.message}", it) }
            .getOrNull() ?: run {
                running.set(false)
                return
            }

        var recorder: AudioRecord? = null
        val frameShorts = ShortArray(320) // 20ms @ 16kHz
        val minBuf = AudioRecord.getMinBufferSize(
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(frameShorts.size * 4)

        try {
            Log.i(TAG, "Offline KWS listener started (Hey Muse)")
            while (running.get()) {
                val shouldListen = !isScreenOnOnly() || (powerManager?.isInteractive == true)
                if (!shouldListen) {
                    if (recorder != null) {
                        releaseRecorder(recorder)
                        recorder = null
                        detector.reset()
                    }
                    Thread.sleep(600L)
                    continue
                }

                if (recorder == null) {
                    val created = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        16_000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                    if (created.state != AudioRecord.STATE_INITIALIZED) {
                        created.release()
                        Thread.sleep(1000L)
                        continue
                    }
                    created.startRecording()
                    recorder = created
                }

                val read = recorder.read(frameShorts, 0, frameShorts.size)
                if (read > 0) {
                    val detected = detector.feed16k(frameShorts, read)
                    if (detected) {
                        Log.i(TAG, "Offline wake-word triggered: Hey Muse")
                        releaseRecorder(recorder)
                        recorder = null
                        running.set(false)
                        callback?.invoke(WakeupEvent(source = "kws", keyword = "Hey Muse"))
                        break
                    }
                }
            }
        } catch (err: Throwable) {
            Log.w(TAG, "Offline KWS loop stopped: ${err.message}")
        } finally {
            releaseRecorder(recorder)
            runCatching { detector.close() }
            running.set(false)
            Log.i(TAG, "Offline KWS listener stopped")
        }
    }

    private fun releaseRecorder(rec: AudioRecord?) {
        if (rec == null) return
        runCatching {
            rec.stop()
            rec.release()
        }
    }

    companion object {
        private const val TAG = "OfflineKWS"
        const val PREF_KWS_ENABLED = "kws_hey_muse_enabled"
        const val PREF_KWS_SCREEN_ON_ONLY = "kws_screen_on_only"
    }
}
