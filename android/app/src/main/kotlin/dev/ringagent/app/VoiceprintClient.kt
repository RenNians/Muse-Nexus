package dev.ringagent.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/**
 * 手机端本地声纹录入专用 16kHz / 16-bit / 单声道 PCM 采集器。
 *
 * 与通话麦克风使用完全一致的 VOICE_COMMUNICATION + AEC + NS 声学链路，
 * 确保端侧录下的声纹特征与真实通话时高度匹配。
 */
class VoiceprintSampleRecorder(
    private val sampleRate: Int = 16_000,
    private val maxDurationSec: Float = 8.0f,
) {
    @Volatile
    private var recording = false
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private val output = ByteArrayOutputStream()

    @SuppressLint("MissingPermission")
    fun start(
        onDurationUpdate: (Float) -> Unit,
        onAutoStopped: (ByteArray) -> Unit,
        onError: (String) -> Unit,
    ): Boolean {
        if (recording) return false
        output.reset()

        val chunkBytes = 3200 // 100ms @ 16kHz 16-bit mono
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(chunkBytes * 2)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onError("麦克风初始化失败，请确认已授予录音权限")
            return false
        }

        val sessionId = recorder.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
        }

        audioRecord = recorder
        recording = true
        recorder.startRecording()

        val maxBytes = (sampleRate * 2 * maxDurationSec).toInt()
        worker = thread(start = true, name = "RingAgent-VoiceprintRec") {
            val buf = ByteArray(chunkBytes)
            var autoEnded = false
            while (recording) {
                val read = recorder.read(buf, 0, buf.size)
                if (read > 0) {
                    synchronized(output) {
                        output.write(buf, 0, read)
                    }
                    val totalBytes = synchronized(output) { output.size() }
                    val sec = (totalBytes / 2.0f) / sampleRate
                    onDurationUpdate(sec)
                    if (totalBytes >= maxBytes) {
                        recording = false
                        autoEnded = true
                        break
                    }
                }
            }
            if (autoEnded) {
                val bytes = synchronized(output) { output.toByteArray() }
                releaseHardware()
                onAutoStopped(bytes)
            }
        }
        return true
    }

    /** 停止录音并返回本次采集到的完整 16kHz PCM 字节流。 */
    fun stopAndCollect(): ByteArray {
        recording = false
        runCatching { worker?.join(350) }
        worker = null
        val bytes = synchronized(output) { output.toByteArray() }
        releaseHardware()
        return bytes
    }

    fun cancel() {
        recording = false
        runCatching { worker?.join(300) }
        worker = null
        releaseHardware()
        synchronized(output) { output.reset() }
    }

    private fun releaseHardware() {
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }
}
