package dev.ringagent.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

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
 * 聊天语音的统一播放状态。官方音频附件与 Muse 回复朗读共用同一套
 * 播放、暂停、进度和倍速控制，activeId 对应当前正在操作的音频或消息 ID。
 */
data class InboundVoicePlaybackState(
    val activeId: String? = null,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
)

object ChatVoicePlayer {
    private const val TAG = "ChatVoicePlayer"
    private const val PROGRESS_UPDATE_INTERVAL_MS = 80L
    val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    val INBOUND_SPEEDS = PLAYBACK_SPEEDS

    private val _playingMessageId = MutableStateFlow<String?>(null)
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()
    private val _inboundState = MutableStateFlow(InboundVoicePlaybackState())
    val inboundState: StateFlow<InboundVoicePlaybackState> = _inboundState.asStateFlow()

    private var player: MediaPlayer? = null
    private var progressHandler: Handler? = null
    private var progressRunnable: Runnable? = null

    /** 当前是否正在外放语音条或官方音频附件（供离线语音唤醒门卫抑制自播回声误触发）。 */
    fun isPlaying(): Boolean = _inboundState.value.isPlaying

    @Synchronized
    fun playFile(messageId: String, file: File, onError: (String) -> Unit = {}) {
        val current = _inboundState.value
        val speed = if (_playingMessageId.value == messageId && current.activeId == messageId) {
            current.speed
        } else {
            1f
        }
        togglePlayback(
            audioId = messageId,
            file = file,
            speed = speed,
            durationHintMs = 0L,
            onError = onError,
            ttsMessageId = messageId,
        )
    }

    /**
     * 官方生成语音的播放/暂停/继续。同一音频再次点击会在暂停与继续之间切换；
     * 点击另一段时停止上一段并从新文件开始。仅使用 MediaPlayer 原生能力，不自行合成音频。
     */
    @Synchronized
    fun toggleInbound(
        audioId: String,
        file: File,
        speed: Float = 1f,
        durationHintMs: Long = 0L,
        onError: (String) -> Unit = {},
    ) {
        togglePlayback(audioId, file, speed, durationHintMs, onError, ttsMessageId = null)
    }

    /**
     * 单实例播放核心。ttsMessageId 非空表示 Muse 回复朗读，为空表示官方音频附件。
     * 同一段语音再次点击时切换播放/暂停；点击另一段时释放上一段再从头播放。
     */
    @Synchronized
    private fun togglePlayback(
        audioId: String,
        file: File,
        speed: Float,
        durationHintMs: Long,
        onError: (String) -> Unit,
        ttsMessageId: String?,
    ) {
        if (!file.exists() || file.length() <= 0L) {
            onError("语音文件不存在")
            return
        }
        val current = _inboundState.value
        val mp = player
        if (mp != null && current.activeId == audioId) {
            val safeSpeed = normalizeSpeed(speed)
            runCatching {
                if (current.isPlaying) {
                    mp.pause()
                    cancelProgressUpdates()
                    _inboundState.value = current.copy(
                        isPlaying = false,
                        isPaused = true,
                        positionMs = mp.currentPosition.toLong().coerceAtLeast(0L),
                        speed = safeSpeed,
                    )
                } else {
                    applySpeed(mp, safeSpeed)
                    mp.start()
                    _inboundState.value = current.copy(
                        isPlaying = true,
                        isPaused = false,
                        speed = safeSpeed,
                    )
                    scheduleProgressUpdates(audioId)
                }
            }.onFailure { err ->
                Log.e(TAG, "Failed to toggle inbound audio: ${err.message}", err)
                releasePlayer()
                onError("无法继续播放这段语音")
            }
            return
        }

        stop()
        val safeSpeed = normalizeSpeed(speed)
        runCatching {
            val created = MediaPlayer()
            // MediaPlayer() 一旦创建就登记到单实例字段；后续 prepare、倍速或 start 抛错时，
            // onFailure 的 releasePlayer() 才能释放它，避免失败设备上残留未释放的底层解码器。
            player = created
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            created.setDataSource(file.absolutePath)
            created.setOnCompletionListener {
                if (_inboundState.value.activeId == audioId) releasePlayer()
            }
            created.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "Inbound MediaPlayer error what=$what extra=$extra")
                if (_inboundState.value.activeId == audioId) {
                    releasePlayer()
                    onError("这段语音无法播放，文件可能不受支持")
                }
                true
            }
            created.prepare()
            applySpeed(created, safeSpeed)
            created.start()
            _playingMessageId.value = ttsMessageId
            val duration = created.duration.toLong().coerceAtLeast(0L).let { if (it > 0L) it else durationHintMs }
            _inboundState.value = InboundVoicePlaybackState(
                activeId = audioId,
                isPlaying = true,
                isPaused = false,
                positionMs = created.currentPosition.toLong().coerceAtLeast(0L),
                durationMs = duration,
                speed = safeSpeed,
            )
            scheduleProgressUpdates(audioId)
        }.onFailure { err ->
            Log.e(TAG, "Failed to play chat voice: ${err.message}", err)
            releasePlayer()
            onError(if (ttsMessageId != null) "播放语音失败，请稍后重试" else "这段语音无法播放，文件可能不受支持")
        }
    }

    /** 拖动聊天语音的播放进度（毫秒）；仅对当前已激活的语音生效。 */
    @Synchronized
    fun seekInbound(audioId: String, positionMs: Long) {
        val mp = player ?: return
        val current = _inboundState.value
        if (current.activeId != audioId) return
        val duration = current.durationMs.coerceAtLeast(0L)
        val target = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        runCatching {
            mp.seekTo(target.toInt())
            _inboundState.value = current.copy(positionMs = target)
        }.onFailure { Log.w(TAG, "seekInbound failed: ${it.message}") }
    }

    /** 切换当前聊天语音的倍速，暂停状态下保持暂停。 */
    @Synchronized
    fun setInboundSpeed(audioId: String, speed: Float) {
        val mp = player ?: return
        val current = _inboundState.value
        if (current.activeId != audioId) return
        val safeSpeed = normalizeSpeed(speed)
        runCatching {
            val wasPlaying = current.isPlaying
            applySpeed(mp, safeSpeed)
            // Android 部分版本设置 PlaybackParams 会隐式 start，因此暂停态要显式恢复暂停。
            if (!wasPlaying) mp.pause()
            _inboundState.value = current.copy(speed = safeSpeed)
        }.onFailure { Log.w(TAG, "setInboundSpeed failed: ${it.message}") }
    }

    @Synchronized
    fun stop() {
        releasePlayer()
    }

    @Synchronized
    private fun releasePlayer() {
        cancelProgressUpdates()
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        _playingMessageId.value = null
        _inboundState.value = InboundVoicePlaybackState()
    }

    private fun normalizeSpeed(speed: Float): Float {
        if (!speed.isFinite()) return 1f
        return PLAYBACK_SPEEDS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1f
    }

    private fun applySpeed(mp: MediaPlayer, speed: Float) {
        val params = mp.playbackParams
        params.setSpeed(speed)
        mp.playbackParams = params
    }

    private fun scheduleProgressUpdates(audioId: String) {
        cancelProgressUpdates()
        val handler = Handler(Looper.getMainLooper())
        progressHandler = handler
        val ticker = object : Runnable {
            override fun run() {
                synchronized(this@ChatVoicePlayer) {
                    val mp = player ?: return
                    val current = _inboundState.value
                    if (current.activeId != audioId || !current.isPlaying) return
                    val duration = mp.duration.toLong().coerceAtLeast(0L).let {
                        if (it > 0L) it else current.durationMs
                    }
                    _inboundState.value = current.copy(
                        positionMs = mp.currentPosition.toLong().coerceAtLeast(0L),
                        durationMs = duration,
                    )
                    handler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
                }
            }
        }
        progressRunnable = ticker
        handler.postDelayed(ticker, PROGRESS_UPDATE_INTERVAL_MS)
    }

    private fun cancelProgressUpdates() {
        progressRunnable?.let { progressHandler?.removeCallbacks(it) }
        progressRunnable = null
        progressHandler = null
    }

    /** 读取本地语音文件的真实播放时长（秒），至少返回 1 秒。 */
    fun readAudioDurationSec(file: File): Int {
        if (!file.exists() || file.length() <= 0L) return 1
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 1000L
                ((ms + 500L) / 1000L).toInt().coerceAtLeast(1)
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrDefault(1)
    }
}
