// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.util.Log
import jp.nuits.muse.protocol.RealtimeVoiceCall
import jp.nuits.muse.protocol.VoicePcmSink
import jp.nuits.muse.protocol.VoicePcmSource
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 支持通话静音与端侧声纹门控的 24 kHz 麦克风数据源包装器（从 [MuseGadgetController.kt] 拆离）。
 * 静音或未通过声纹验证期间向官方 Opus 编码链路发送等长全零静音帧，不中断连接时序。
 */
internal class VoiceprintGatedMicSource(
    private val delegate: VoicePcmSource,
    private val isMutedProvider: () -> Boolean,
) : VoicePcmSource, java.io.Closeable {
    @Volatile private var gate: OnDeviceCallVoiceGate? = null
    private val ready24kFrames = ArrayDeque<ByteArray>()
    private var pending24k = ByteArray(0)

    fun attachGate(value: OnDeviceCallVoiceGate?) {
        gate = value
    }

    /** 声纹门控同步回调：把放行的 16k PCM 升采样为官方上行要求的 24k、960 采样对齐帧。 */
    @Synchronized
    fun acceptGatedPcm(pcm16k: ByteArray) {
        if (pcm16k.isEmpty()) return
        val up = resamplePcm16(pcm16k, 16_000, 24_000)
        pending24k += up
        while (pending24k.size >= FRAME_BYTES_24K) {
            ready24kFrames.addLast(pending24k.copyOfRange(0, FRAME_BYTES_24K))
            pending24k = pending24k.copyOfRange(FRAME_BYTES_24K, pending24k.size)
        }
    }

    override suspend fun nextFrame(): ByteArray? {
        val frame = delegate.nextFrame() ?: return null
        if (isMutedProvider()) return ByteArray(frame.size)
        val activeGate = gate ?: return frame
        val pcm16k = resamplePcm16(frame, 24_000, 16_000)
        activeGate.processPcmChunk(pcm16k)
        synchronized(this) {
            ready24kFrames.removeFirstOrNull()?.let { return it }
        }
        // 尚未通过声纹验证或处于句尾缓冲时，用等长静音维持实时上行节奏。
        return ByteArray(frame.size)
    }

    override val realtime: Boolean get() = delegate.realtime
    override val wakePreRollBytes: Int? get() = delegate.wakePreRollBytes
    override fun backlogBytes(): Int? = delegate.backlogBytes()
    override val inputLatencyMs: Long get() = delegate.inputLatencyMs
    override val autoGainScale: Double get() = delegate.autoGainScale

    override fun close() {
        runCatching { gate?.close() }
        synchronized(this) {
            ready24kFrames.clear()
            pending24k = ByteArray(0)
        }
    }

    companion object {
        private const val FRAME_BYTES_24K = 1920

        fun resamplePcm16(input: ByteArray, fromRate: Int, toRate: Int): ByteArray {
            val inSamples = input.size / 2
            if (inSamples == 0 || fromRate == toRate) return input.copyOf(input.size / 2 * 2)
            val outSamples = (inSamples.toLong() * toRate / fromRate).toInt().coerceAtLeast(1)
            val out = ByteArray(outSamples * 2)
            for (i in 0 until outSamples) {
                val pos = i.toDouble() * fromRate / toRate
                val i0 = pos.toInt().coerceAtMost(inSamples - 1)
                val i1 = (i0 + 1).coerceAtMost(inSamples - 1)
                val frac = pos - i0
                val s0 = (((input[i0 * 2].toInt() and 0xFF) or (input[i0 * 2 + 1].toInt() shl 8)).toShort()).toFloat()
                val s1 = (((input[i1 * 2].toInt() and 0xFF) or (input[i1 * 2 + 1].toInt() shl 8)).toShort()).toFloat()
                val mixed = (s0 + (s1 - s0) * frac).toInt().coerceIn(-32768, 32767)
                out[i * 2] = (mixed and 0xFF).toByte()
                out[i * 2 + 1] = ((mixed shr 8) and 0xFF).toByte()
            }
            return out
        }
    }
}

/**
 * 下行 PCM 音频写入诊断包装器：记录官方 SDK 实际写入 AudioTrack 的帧数、字节数与首帧延迟。
 */
internal class DiagnosticVoicePcmSink(
    private val delegate: VoicePcmSink,
    private val tag: String,
) : VoicePcmSink {
    private val createdAtMs = System.currentTimeMillis()
    val totalFrames = AtomicLong(0)
    val audibleFrames = AtomicLong(0)
    val totalBytes = AtomicLong(0)
    private val loggedFirst = AtomicBoolean(false)
    private val loggedFirstAudible = AtomicBoolean(false)

    override val queueCapacityBytes: Int get() = delegate.queueCapacityBytes
    override val queuedBytes: Int get() = delegate.queuedBytes
    override val outputLatencyMs: Long get() = delegate.outputLatencyMs

    override fun writePcm(pcm: ByteArray): Int {
        val frameIdx = totalFrames.incrementAndGet()
        totalBytes.addAndGet(pcm.size.toLong())
        val rms = RealtimeVoiceCall.pcmRms(pcm)
        if (loggedFirst.compareAndSet(false, true)) {
            Log.i(tag, "[Sink] first PCM frame written! size=${pcm.size}B rms=$rms elapsed=${System.currentTimeMillis() - createdAtMs}ms")
        }
        if (rms > 80) {
            audibleFrames.incrementAndGet()
            if (loggedFirstAudible.compareAndSet(false, true)) {
                Log.i(tag, "[Sink] first AUDIBLE PCM frame! frame=#$frameIdx rms=$rms elapsed=${System.currentTimeMillis() - createdAtMs}ms")
            }
        }
        if (frameIdx % 100L == 0L) {
            Log.d(tag, "[Sink] progress frames=$frameIdx audible=${audibleFrames.get()} bytes=${totalBytes.get()} queued=${delegate.queuedBytes}")
        }
        return delegate.writePcm(pcm)
    }

    override fun flushPcm(): Int {
        val flushed = delegate.flushPcm()
        Log.d(tag, "[Sink] flushPcm flushedBytes=$flushed totalFrames=${totalFrames.get()}")
        return flushed
    }
}
