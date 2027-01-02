// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import kotlin.math.sqrt

/**
 * 端侧声纹锁灵敏度档位（纯 Kotlin，可直接在 JVM 单测验证）。
 *
 * 针对真实通话的通信 DSP 频响标定：
 * - 宽松：优先确保主人不误拦，适合嘈杂环境或蓝牙耳机；
 * - 均衡：兼顾本人通过率与旁人拦截率（默认推荐）；
 * - 严格：更高余弦相似度门槛，适合与音色相近者同处一室的场景。
 */
enum class VoiceprintSensitivity(
    val wireValue: String,
    val label: String,
    val description: String,
    val verifyThreshold: Float,
    val bargeInThreshold: Float,
) {
    LENIENT(
        wireValue = "lenient",
        label = "宽松",
        description = "优先保证本人不误拦，适合嘈杂环境或蓝牙耳机",
        verifyThreshold = 0.34f,
        bargeInThreshold = 0.30f,
    ),
    BALANCED(
        wireValue = "balanced",
        label = "均衡",
        description = "兼顾通过率与旁人拦截（默认推荐）",
        verifyThreshold = 0.40f,
        bargeInThreshold = 0.36f,
    ),
    STRICT(
        wireValue = "strict",
        label = "严格",
        description = "严防相近音色误触，建议安静环境下录满 3 句",
        verifyThreshold = 0.48f,
        bargeInThreshold = 0.44f,
    );

    companion object {
        fun fromWireValue(raw: String?): VoiceprintSensitivity =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/**
 * 端侧声纹录入与自测纯领域策略（零 Android 依赖）：
 * - 提供纯自然中文标准提词句（避免中英混读降低中文 CAM++ 声纹特征质量）；
 * - 提供能量门限首尾静音裁剪，作为 Silero VAD 裁剪的兜底方案，防止录制空白底噪污染声纹质心。
 */
object VoiceprintPolicy {

    const val RECOMMENDED_SAMPLE_COUNT = 3
    const val MIN_EFFECTIVE_SPEECH_SEC = 0.45f
    private const val FRAME_MS = 20
    private const val PAD_FRAMES = 4

    /**
     * 3 句涵盖常见声调与停顿的自然中文日常提词（每句正常语速约 3–5 秒）。
     * 全程中立大众表述，不夹杂任何私人称呼或英文混合词。
     */
    val enrollmentPrompts: List<String> = listOf(
        "今天天气挺不错的，待会儿帮我看看日程安排，顺便提醒我多喝点水。",
        "先暂停一下，我刚想到一件重要的事情，麻烦帮我记到备忘录里。",
        "好的我明白了，如果晚上有新的消息或者快递提醒，记得第一时间告诉我。",
    )

    /** 根据已录入样本数返回下一句建议朗读的编号（1-based）与提词正文。 */
    fun nextPromptFor(enrolledCount: Int): Pair<Int, String> {
        val safeCount = enrolledCount.coerceAtLeast(0)
        val idx = safeCount % enrollmentPrompts.size
        return (idx + 1) to enrollmentPrompts[idx]
    }

    /**
     * 基于短时帧 RMS 能量裁去首尾持续静音，保留人声主体及前后约 80ms 过渡边界。
     * 用于 Silero VAD 未能检出语音段（如轻声朗读）时的安全兜底。
     */
    fun trimSilenceByEnergy(
        samples: FloatArray,
        sampleRate: Int,
        rmsThreshold: Float = 0.010f,
    ): FloatArray {
        if (samples.isEmpty() || sampleRate <= 0) return FloatArray(0)
        val frameSize = (sampleRate * FRAME_MS / 1000).coerceAtLeast(1)
        val totalFrames = (samples.size + frameSize - 1) / frameSize
        if (totalFrames <= 1) return samples.copyOf()

        var firstVoiced = -1
        var lastVoiced = -1
        for (f in 0 until totalFrames) {
            val start = f * frameSize
            val end = minOf(start + frameSize, samples.size)
            var sumSq = 0.0
            for (i in start until end) {
                val v = samples[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / (end - start).coerceAtLeast(1)).toFloat()
            if (rms >= rmsThreshold) {
                if (firstVoiced == -1) firstVoiced = f
                lastVoiced = f
            }
        }
        if (firstVoiced == -1 || lastVoiced < firstVoiced) {
            return FloatArray(0)
        }
        val startIdx = ((firstVoiced - PAD_FRAMES).coerceAtLeast(0)) * frameSize
        val endIdx = minOf(((lastVoiced + PAD_FRAMES + 1) * frameSize), samples.size)
        return samples.copyOfRange(startIdx, endIdx)
    }

    /** 计算音频片段时长（秒）。 */
    fun durationSeconds(sampleCount: Int, sampleRate: Int): Float {
        if (sampleCount <= 0 || sampleRate <= 0) return 0f
        return sampleCount.toFloat() / sampleRate.toFloat()
    }

    /** 格式化单次声纹自测的可读结果提示。 */
    fun formatSelfTestResult(check: LocalVoiceprintCheck): String {
        val scoreText = String.format("%.2f", check.score)
        val thresholdText = String.format("%.2f", check.threshold)
        return if (check.isOwner) {
            "自测通过 · 识别为本人（相似度 $scoreText >= 门槛 $thresholdText）"
        } else {
            "自测已拦截 · 未达本人门槛（相似度 $scoreText < $thresholdText；如为本人可切至「宽松」或重录清晰声音）"
        }
    }
}
