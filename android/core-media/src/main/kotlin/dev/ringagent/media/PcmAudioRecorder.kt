package dev.ringagent.media

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import kotlin.concurrent.thread

/**
 * P1 阶段 16kHz / 16-bit / 单声道流式麦克风采集器。
 *
 * 使用 VOICE_COMMUNICATION 音源并显式挂载系统硬件回声消除（AEC）与降噪（NS），
 * 防止外放的 AI 语音被麦克风二次录回导致误触发打断或自问自答。
 */
class PcmAudioRecorder(
    private val sampleRate: Int = 16_000,
    private val chunkBytes: Int = 3200, // 16kHz * 2字节 * 0.1秒 = 每帧 100ms
) {
    @Volatile
    private var isRecording: Boolean = false
    @Volatile
    private var isMuted: Boolean = false
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null

    /** 实时切换麦克风静音状态（静音时不向服务端发送任何音频分片）。 */
    fun setMuted(muted: Boolean) {
        isMuted = muted
    }

    fun isMuted(): Boolean = isMuted

    /** 开始采集麦克风音频，每攒满 100ms 回调一次 Base64 编码的 PCM 帧。 */
    @SuppressLint("MissingPermission")
    fun start(onChunkBase64: (seq: Int, base64Pcm: String) -> Unit) {
        if (isRecording) return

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
            return
        }

        // 挂载硬件回声消除与降噪（视机型硬件支持情况自动生效）
        val sessionId = recorder.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
        }

        audioRecord = recorder
        isRecording = true
        recorder.startRecording()

        recordThread = thread(start = true, name = "RingAgent-MicRecorder") {
            val buffer = ByteArray(chunkBytes)
            var seq = 0
            while (isRecording) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0 && !isMuted) {
                    val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                    onChunkBase64(seq++, b64)
                }
            }
        }
    }

    /** 停止录音并彻底释放麦克风及音效硬件资源。 */
    fun stop() {
        isRecording = false
        isMuted = false
        runCatching { recordThread?.join(300) }
        recordThread = null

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
