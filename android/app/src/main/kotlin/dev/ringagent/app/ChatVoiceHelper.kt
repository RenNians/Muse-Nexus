package dev.ringagent.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * 聊天框双向语音工具：
 * 1. [ChatVoiceRecorder]：录制 16 kHz 单声道 16-bit PCM 并封装为标准 WAV 字节流（直通 Muse 官方 `ChatMessage.Voice`）；
 * 2. [ChatVoicePlayer]：播放由 Muse 官方 `streamTts` 合成的 MP3 语音条（走高清媒体通道，蓝牙耳机 A2DP 原生高保真）。
 */
class ChatVoiceRecorder(private val context: Context) {

    private val recording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null
    private val pcmBuffer = ByteArrayOutputStream()
    private var startTimeMs: Long = 0L

    fun start(
        onDurationTick: (Float) -> Unit,
        onError: (String) -> Unit,
    ): Boolean {
        if (recording.get()) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError("未授予麦克风权限，请先允许录音权限")
            return false
        }
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError("无法初始化手机麦克风录音器")
            return false
        }

        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 6400),
            )
        }.getOrNull()

        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            onError("麦克风当前被占用，请稍后重试")
            return false
        }

        synchronized(pcmBuffer) { pcmBuffer.reset() }
        audioRecord = rec
        recording.set(true)
        startTimeMs = System.currentTimeMillis()

        runCatching { rec.startRecording() }.onFailure {
            recording.set(false)
            rec.release()
            audioRecord = null
            onError("启动录音失败：${it.message ?: "未知错误"}")
            return false
        }

        workerThread = Thread({
            val chunk = ByteArray(1600)
            var lastTick = 0L
            while (recording.get()) {
                val read = rec.read(chunk, 0, chunk.size)
                if (read > 0) {
                    synchronized(pcmBuffer) { pcmBuffer.write(chunk, 0, read) }
                }
                val now = System.currentTimeMillis()
                if (now - lastTick >= 100L) {
                    lastTick = now
                    val sec = (now - startTimeMs) / 1000f
                    onDurationTick(sec)
                    if (sec >= MAX_DURATION_SEC) {
                        recording.set(false)
                    }
                }
            }
        }, "ChatVoiceRecorder").apply { start() }

        return true
    }

    /** 停止录音并返回 (WAV 完整字节流, 录音秒数)；若录音过短或为空返回 null。 */
    fun stopAndBuildWav(): Pair<ByteArray, Int>? {
        recording.set(false)
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { workerThread?.join(400L) }
        workerThread = null
        runCatching { rec?.release() }

        val pcm = synchronized(pcmBuffer) { pcmBuffer.toByteArray() }
        if (pcm.size < MIN_PCM_BYTES) {
            return null
        }
        val durationSec = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt().coerceAtLeast(1)
        return wrapPcmAsWav(pcm, SAMPLE_RATE, channels = 1, bitsPerSample = 16) to durationSec
    }

    fun cancel() {
        recording.set(false)
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { workerThread?.join(200L) }
        workerThread = null
        runCatching { rec?.release() }
        synchronized(pcmBuffer) { pcmBuffer.reset() }
    }

    private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val dataSize = pcm.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM fmt chunk size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return ByteArray(44 + dataSize).apply {
            System.arraycopy(header, 0, this, 0, 44)
            System.arraycopy(pcm, 0, this, 44, dataSize)
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MAX_DURATION_SEC = 55f
        private const val MIN_PCM_BYTES = SAMPLE_RATE * 2 / 3 // 约 0.33 秒
    }
}

/**
 * 聊天语音条单实例播放器（支持点击播放/停止、自动释放与蓝牙 A2DP 媒体声道播放）。
 */
object ChatVoicePlayer {
    private const val TAG = "ChatVoicePlayer"

    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private var player: MediaPlayer? = null

    @Synchronized
    fun playFile(messageId: String, file: File, onError: (String) -> Unit = {}) {
        if (!file.exists() || file.length() <= 0L) {
            onError("语音文件不存在")
            return
        }
        val wasSame = _playingMessageId.value == messageId
        stop()
        if (wasSame) return

        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener { stop() }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                    stop()
                    true
                }
                prepare()
                start()
            }
            player = mp
            _playingMessageId.value = messageId
        }.onFailure { err ->
            Log.e(TAG, "Failed to play tts audio: ${err.message}", err)
            stop()
            onError("播放语音失败：${err.message ?: "格式异常"}")
        }
    }

    @Synchronized
    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        _playingMessageId.value = null
    }

    /**
     * 在语音通话场景下阻塞播放开场白音频（走 USAGE_VOICE_COMMUNICATION 通话通道，
     * 跟随 CallAudioRouter 锁定的蓝牙 SCO / 听筒 / 免提），播放完毕后自动释放资源；
     * 若通话被用户提前挂断导致协程取消，会立即中断播报并释放 MediaPlayer。
     */
    suspend fun playCallGreetingBlocking(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        stop()
        return suspendCancellableCoroutine { cont ->
            var localPlayer: MediaPlayer? = null
            fun releaseQuietly() {
                val p = localPlayer
                localPlayer = null
                if (p != null) {
                    runCatching { if (p.isPlaying) p.stop() }
                    runCatching { p.release() }
                }
            }
            cont.invokeOnCancellation { releaseQuietly() }

            runCatching {
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        releaseQuietly()
                        if (cont.isActive) cont.resume(true)
                    }
                    setOnErrorListener { _, what, extra ->
                        Log.e(TAG, "Call greeting playback error what=$what extra=$extra")
                        releaseQuietly()
                        if (cont.isActive) cont.resume(false)
                        true
                    }
                    prepare()
                    start()
                }
                localPlayer = mp
            }.onFailure { err ->
                Log.e(TAG, "Failed to start call greeting playback: ${err.message}", err)
                releaseQuietly()
                if (cont.isActive) cont.resume(false)
            }
        }
    }
}
