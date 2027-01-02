// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VoiceprintPolicyTest {

    @Test
    fun sensitivityThresholdsAreStrictlyOrderedAndParseSafely() {
        assertTrue(VoiceprintSensitivity.LENIENT.verifyThreshold < VoiceprintSensitivity.BALANCED.verifyThreshold)
        assertTrue(VoiceprintSensitivity.BALANCED.verifyThreshold < VoiceprintSensitivity.STRICT.verifyThreshold)
        assertTrue(VoiceprintSensitivity.LENIENT.bargeInThreshold < VoiceprintSensitivity.BALANCED.bargeInThreshold)
        assertTrue(VoiceprintSensitivity.BALANCED.bargeInThreshold < VoiceprintSensitivity.STRICT.bargeInThreshold)

        assertEquals(VoiceprintSensitivity.LENIENT, VoiceprintSensitivity.fromWireValue("lenient"))
        assertEquals(VoiceprintSensitivity.STRICT, VoiceprintSensitivity.fromWireValue("STRICT"))
        assertEquals(VoiceprintSensitivity.BALANCED, VoiceprintSensitivity.fromWireValue("unknown"))
        assertEquals(VoiceprintSensitivity.BALANCED, VoiceprintSensitivity.fromWireValue(null))
    }

    @Test
    fun enrollmentPromptsArePureNaturalChineseAndCycleCleanly() {
        assertEquals(3, VoiceprintPolicy.enrollmentPrompts.size)
        for (prompt in VoiceprintPolicy.enrollmentPrompts) {
            assertTrue("提词应有足够自然朗读长度: $prompt", prompt.length >= 20)
            assertFalse("提词不应混入英文单词以保证中文 CAM++ 质量: $prompt", Regex("[A-Za-z]").containsMatchIn(prompt))
        }
        assertEquals(1 to VoiceprintPolicy.enrollmentPrompts[0], VoiceprintPolicy.nextPromptFor(0))
        assertEquals(2 to VoiceprintPolicy.enrollmentPrompts[1], VoiceprintPolicy.nextPromptFor(1))
        assertEquals(3 to VoiceprintPolicy.enrollmentPrompts[2], VoiceprintPolicy.nextPromptFor(2))
        assertEquals(1 to VoiceprintPolicy.enrollmentPrompts[0], VoiceprintPolicy.nextPromptFor(3))
    }

    @Test
    fun trimSilenceByEnergyRemovesLeadingAndTrailingDeadAir() {
        val sampleRate = 16_000
        // 1 秒静音 + 1 秒 440Hz 正弦语音模拟 + 1 秒静音
        val total = FloatArray(sampleRate * 3)
        for (i in sampleRate until sampleRate * 2) {
            total[i] = (0.25 * sin(2.0 * Math.PI * 440.0 * i / sampleRate)).toFloat()
        }
        val trimmed = VoiceprintPolicy.trimSilenceByEnergy(total, sampleRate)
        val trimmedSec = VoiceprintPolicy.durationSeconds(trimmed.size, sampleRate)
        assertTrue("裁剪后应保留约 1 秒人声主体与过渡边界，实际=${trimmedSec}s", trimmedSec in 0.95f..1.30f)
    }

    @Test
    fun trimSilenceByEnergyReturnsEmptyForPureSilence() {
        val silence = FloatArray(16_000) { 0.0005f }
        val trimmed = VoiceprintPolicy.trimSilenceByEnergy(silence, 16_000)
        assertEquals(0, trimmed.size)
    }

    @Test
    fun formatSelfTestResultReflectsPassAndRejectClearly() {
        val pass = VoiceprintPolicy.formatSelfTestResult(
            LocalVoiceprintCheck(isOwner = true, score = 0.63f, threshold = 0.40f),
        )
        assertTrue(pass.contains("通过"))
        assertTrue(pass.contains("0.63"))

        val reject = VoiceprintPolicy.formatSelfTestResult(
            LocalVoiceprintCheck(isOwner = false, score = 0.22f, threshold = 0.40f),
        )
        assertTrue(reject.contains("拦截"))
        assertTrue(reject.contains("0.22"))
    }
}
