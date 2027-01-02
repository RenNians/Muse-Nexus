// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

import dev.ringagent.app.WakeWordKeywordCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OnboardingModelsTest {

    @Test
    fun summarizePermissionsAdaptsEssentialCountAcrossAndroid9To16() {
        // Android 10 (API 29)：仅需麦克风 + 忽略电池优化（无需运行时蓝牙与通知权限）
        val api29 = OnboardingContentCatalog.summarizePermissions(
            sdkInt = 29,
            hasRecordAudio = true,
            hasBluetooth = false,
            hasPostNotifications = false,
            hasBatteryOptimizationIgnored = true,
            hasOverlay = false,
            hasAccessibilityIsland = false,
            hasFullScreenIntent = false,
            hasNotificationListener = false,
        )
        assertEquals(2, api29.essentialTotal)
        assertEquals(2, api29.essentialGranted)
        assertTrue(api29.allEssentialReady)
        assertFalse(api29.needsRestrictedSettingsGuide)
        assertFalse(api29.needsBluetoothRuntimePermission)
        assertFalse(api29.needsNotificationRuntimePermission)

        // Android 12 (API 31)：新增附近蓝牙设备权限，无需通知运行时权限
        val api31 = OnboardingContentCatalog.summarizePermissions(
            sdkInt = 31,
            hasRecordAudio = true,
            hasBluetooth = false,
            hasPostNotifications = false,
            hasBatteryOptimizationIgnored = true,
            hasOverlay = true,
            hasAccessibilityIsland = false,
            hasFullScreenIntent = true,
            hasNotificationListener = false,
        )
        assertEquals(3, api31.essentialTotal)
        assertEquals(2, api31.essentialGranted)
        assertFalse(api31.allEssentialReady)
        assertTrue(api31.needsBluetoothRuntimePermission)
        assertFalse(api31.needsNotificationRuntimePermission)
        assertFalse(api31.needsRestrictedSettingsGuide)

        // Android 15 (API 35)：全部 4 项基础权限生效，且在未开无障碍/通知监听时主动高亮受限设置指引
        val api35NeedGuide = OnboardingContentCatalog.summarizePermissions(
            sdkInt = 35,
            hasRecordAudio = true,
            hasBluetooth = true,
            hasPostNotifications = true,
            hasBatteryOptimizationIgnored = true,
            hasOverlay = true,
            hasAccessibilityIsland = false,
            hasFullScreenIntent = true,
            hasNotificationListener = true,
        )
        assertEquals(4, api35NeedGuide.essentialTotal)
        assertTrue(api35NeedGuide.allEssentialReady)
        assertTrue(api35NeedGuide.needsRestrictedSettingsGuide)

        // 无障碍与通知监听均已开启时自动收起受限设置高亮
        val api35AllReady = OnboardingContentCatalog.summarizePermissions(
            sdkInt = 35,
            hasRecordAudio = true,
            hasBluetooth = true,
            hasPostNotifications = true,
            hasBatteryOptimizationIgnored = true,
            hasOverlay = true,
            hasAccessibilityIsland = true,
            hasFullScreenIntent = true,
            hasNotificationListener = true,
        )
        assertFalse(api35AllReady.needsRestrictedSettingsGuide)
        assertEquals(4, api35AllReady.optionalGranted)
    }

    @Test
    fun manualWidgetGuideHasThreeOrderedSteps() {
        val steps = OnboardingContentCatalog.manualWidgetSteps
        assertEquals(3, steps.size)
        steps.forEachIndexed { idx, step ->
            assertEquals(idx + 1, step.index)
            assertTrue(step.title.isNotBlank())
            assertTrue(step.detail.isNotBlank())
        }
    }

    @Test
    fun allPresetWakePhrasesCompileCleanlyAgainstProjectPhonemeTable() {
        val candidates = listOf(
            File("src/main/assets/kws_zh/hanzi_tokens.tsv"),
            File("app/src/main/assets/kws_zh/hanzi_tokens.tsv"),
            File("android/app/src/main/assets/kws_zh/hanzi_tokens.tsv"),
        )
        val hanziFile = candidates.firstOrNull { it.isFile }
        assertTrue("未找到项目内置汉字音素表 hanzi_tokens.tsv", hanziFile != null)

        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(hanziFile!!.readText(Charsets.UTF_8))
        val tokensFile = listOf(
            File("src/main/assets/models/kws/tokens.txt"),
            File("app/src/main/assets/models/kws/tokens.txt"),
            File("android/app/src/main/assets/models/kws/tokens.txt"),
        ).firstOrNull { it.isFile }
        val validTokens = if (tokensFile != null) {
            WakeWordKeywordCompiler.parseValidTokens(tokensFile.readText(Charsets.UTF_8))
        } else {
            hanziMap.values.flatten().toSet()
        }

        val raw = OnboardingContentCatalog.presetWakePhrases.joinToString(",")
        val compiled = WakeWordKeywordCompiler.compile(raw, hanziMap, validTokens)
        assertEquals(
            "全部引导预设中文唤醒词必须 100% 编译成功，跳过的词=${compiled.skippedPhrases}",
            OnboardingContentCatalog.presetWakePhrases.size,
            compiled.acceptedLabels.size,
        )
        assertTrue(compiled.skippedPhrases.isEmpty())
    }
}
