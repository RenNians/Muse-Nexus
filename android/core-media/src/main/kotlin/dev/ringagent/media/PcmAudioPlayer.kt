package dev.ringagent.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 16kHz / 16-bit / 单声道流式 PCM 音频播放器（基于独立高优先级播放线程 + AudioTrack）。
 *
 * 采用无阻塞入队 + 专用消费线程架构，彻底避免 AudioTrack.write() 阻塞 WebSocket 接收协程导致丢帧、
 * 电流声或打断延迟；支持毫秒级 flush() 清空待播队列与硬件缓冲。
 */
class PcmAudioPlayer(
    private val sampleRate: Int = 16_000,
) {
    private data class QueuedFrame(val generation: Long, val pcm: ByteArray)

    private val lock = Any()
    private var audioTrack: AudioTrack? = null
    private var playbackThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private val queue = LinkedBlockingQueue<QueuedFrame>(256)

    /** 初始化底层 AudioTrack 并启动独立高优先级音频播放线程，重复调用幂等安全。 */
    fun start() {
        synchronized(lock) {
            if (audioTrack != null) return
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(6400)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track.play()
            audioTrack = track
            queue.clear()
            running.set(true)

            playbackThread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                while (running.get()) {
                    val item = try {
                        queue.poll(50, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    } ?: continue

                    if (item.generation != generation.get()) continue
                    val currentTrack = synchronized(lock) { audioTrack } ?: break
                    runCatching {
                        currentTrack.write(item.pcm, 0, item.pcm.size, AudioTrack.WRITE_BLOCKING)
                    }
                }
            }, "RingAgent-PcmPlayer").apply { start() }
        }
    }

    /** 将协议中的 Base64 PCM 分片非阻塞解码并放入播放队列。 */
    fun writeBase64Chunk(base64Pcm: String) {
        if (!running.get()) return
        val pcmBytes = runCatching { Base64.decode(base64Pcm, Base64.DEFAULT) }.getOrNull() ?: return
        if (pcmBytes.isEmpty()) return
        val gen = generation.get()
        if (!queue.offer(QueuedFrame(gen, pcmBytes))) {
            queue.poll()
            queue.offer(QueuedFrame(gen, pcmBytes))
        }
    }

    /** 收到打断指令时立刻清空待播队列与硬件缓冲区，保持硬件就绪以便下一句瞬间出声。 */
    fun flush() {
        generation.incrementAndGet()
        queue.clear()
        synchronized(lock) {
            val track = audioTrack ?: return
            runCatching {
                track.pause()
                track.flush()
                track.play()
            }
        }
    }

    /** 立即停止播放线程并释放底层硬件音频资源。 */
    fun stop() {
        running.set(false)
        generation.incrementAndGet()
        queue.clear()
        val threadToJoin: Thread?
        synchronized(lock) {
            threadToJoin = playbackThread
            playbackThread = null
            val track = audioTrack
            audioTrack = null
            if (track != null) {
                runCatching {
                    track.pause()
                    track.flush()
                    track.stop()
                    track.release()
                }
            }
        }
        threadToJoin?.interrupt()
    }
}
