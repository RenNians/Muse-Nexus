// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import dev.ringagent.app.control.PhoneControlEngineKind
import dev.ringagent.app.control.PhoneControlOcrMode
import dev.ringagent.app.control.UiNodeBounds
import dev.ringagent.app.control.UiNodeElement
import dev.ringagent.app.control.UiTreeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlOcrPolicyTest {

    private fun makeSnapshot(elements: List<UiNodeElement>): UiTreeSnapshot = UiTreeSnapshot(
        packageName = "com.example.chatapp",
        activityName = "MainActivity",
        screenWidth = 1080,
        screenHeight = 2400,
        capturedAtMs = 1_000L,
        engine = PhoneControlEngineKind.ACCESSIBILITY,
        elements = elements,
    )

    @Test
    fun halfBrokenChatAppWithTopAndBottomBarsTriggersMainContentBlindSpot() {
        // 典型半残无障碍页：顶栏 4 项 + 底栏 5 项共 9 项，但中间 10%~90% 聊天列表区 0 项可读文字
        val topAndBottomOnly = listOf(
            UiNodeElement(1, text = "消息", bounds = UiNodeBounds(40, 80, 200, 160), clickable = true),
            UiNodeElement(2, text = "搜索", bounds = UiNodeBounds(800, 80, 900, 160), clickable = true),
            UiNodeElement(3, text = "更多", bounds = UiNodeBounds(920, 80, 1040, 160), clickable = true),
            UiNodeElement(4, text = "未读", bounds = UiNodeBounds(220, 80, 320, 160)),
            UiNodeElement(5, text = "聊天", bounds = UiNodeBounds(40, 2240, 240, 2360), clickable = true),
            UiNodeElement(6, text = "联系人", bounds = UiNodeBounds(260, 2240, 480, 2360), clickable = true),
            UiNodeElement(7, text = "发现", bounds = UiNodeBounds(520, 2240, 740, 2360), clickable = true),
            UiNodeElement(8, text = "我的", bounds = UiNodeBounds(780, 2240, 1020, 2360), clickable = true),
            UiNodeElement(9, text = "状态", bounds = UiNodeBounds(500, 80, 620, 160)),
        )
        val report = PhoneControlOcrPolicy.detectSpatialBlindSpot(makeSnapshot(topAndBottomOnly))
        assertTrue(report.hasBlindSpot)
        assertEquals("main_content_blind_spot", report.reason)
        assertEquals(9, report.totalReadableCount)
        assertEquals(0, report.mainContentReadableCount)
    }

    @Test
    fun largeEmptyContainerTriggersThirdInsurance() {
        // 中间有几条悬浮角标满足数量，但主视图是个占屏超 60% 的无字自绘容器且内部不足 3 个文字
        val elements = listOf(
            UiNodeElement(1, text = "标题", bounds = UiNodeBounds(40, 80, 300, 150)),
            UiNodeElement(2, text = "设置", bounds = UiNodeBounds(900, 80, 1040, 150), clickable = true),
            UiNodeElement(3, text = "推荐", bounds = UiNodeBounds(40, 260, 220, 330), clickable = true),
            UiNodeElement(4, text = "热门", bounds = UiNodeBounds(260, 260, 420, 330), clickable = true),
            UiNodeElement(5, text = "底栏A", bounds = UiNodeBounds(40, 2100, 260, 2180), clickable = true),
            UiNodeElement(6, text = "底栏B", bounds = UiNodeBounds(320, 2100, 560, 2180), clickable = true),
            UiNodeElement(7, text = "底栏C", bounds = UiNodeBounds(620, 2100, 860, 2180), clickable = true),
            UiNodeElement(
                ref = 8,
                text = "",
                className = "android.webkit.WebView",
                bounds = UiNodeBounds(0, 400, 1080, 2000),
                scrollable = true,
            ),
        )
        val report = PhoneControlOcrPolicy.detectSpatialBlindSpot(makeSnapshot(elements))
        assertTrue(report.hasBlindSpot)
        assertEquals("large_empty_container", report.reason)
    }

    @Test
    fun richNativeAccessibilityTreeSkipsOcrInAutoMode() {
        val elements = (1..12).map { i ->
            val top = 260 + i * 150
            UiNodeElement(
                ref = i,
                text = "列表条目 $i",
                bounds = UiNodeBounds(40, top, 980, top + 100),
                clickable = true,
            )
        }
        val snap = makeSnapshot(elements)
        val report = PhoneControlOcrPolicy.detectSpatialBlindSpot(snap)
        assertFalse(report.hasBlindSpot)
        assertEquals("native_tree_sufficient", report.reason)

        val autoDecision = PhoneControlOcrPolicy.evaluateTrigger(
            requestOverride = OcrRequestOverride.AUTO,
            globalMode = PhoneControlOcrMode.AUTO,
            modelReady = true,
            packageName = snap.packageName,
            ocrForcedPackages = emptySet(),
            snapshot = snap,
        )
        assertFalse(autoDecision.shouldRun)

        // 但若模型显式请求 ocr=force 或白名单固定强扫，立即放行
        val forcedByTool = PhoneControlOcrPolicy.evaluateTrigger(
            requestOverride = OcrRequestOverride.FORCE,
            globalMode = PhoneControlOcrMode.AUTO,
            modelReady = true,
            packageName = snap.packageName,
            ocrForcedPackages = emptySet(),
            snapshot = snap,
        )
        assertTrue(forcedByTool.shouldRun)
        assertEquals("tool_request_force", forcedByTool.reason)

        val forcedByApp = PhoneControlOcrPolicy.evaluateTrigger(
            requestOverride = OcrRequestOverride.AUTO,
            globalMode = PhoneControlOcrMode.AUTO,
            modelReady = true,
            packageName = snap.packageName,
            ocrForcedPackages = setOf(snap.packageName),
            snapshot = snap,
        )
        assertTrue(forcedByApp.shouldRun)
        assertEquals("app_forced", forcedByApp.reason)
    }

    @Test
    fun mergeDeduplicatesNativeControlsAndRedactsSensitiveOcrText() {
        val native = listOf(
            UiNodeElement(1, text = "搜索", bounds = UiNodeBounds(40, 80, 200, 150), clickable = true),
            UiNodeElement(2, text = "", bounds = UiNodeBounds(100, 1200, 900, 1320), editable = true, password = true),
        )
        val ocrBoxes = listOf(
            // 与原生 #1 重叠，应跳过不重复
            OcrDetectedBox("搜索", 0.96f, UiNodeBounds(45, 84, 195, 146)),
            // 漏网的聊天列表条目，应追加为 ref=3 且标注 source=ocr
            OcrDetectedBox("项目群聊（3条未读）", 0.92f, UiNodeBounds(120, 420, 760, 490)),
            // 落在原生密码框内，必须强制脱敏且禁止 clickable
            OcrDetectedBox("123456", 0.95f, UiNodeBounds(150, 1220, 450, 1300)),
            // 文字本身含验证码敏感关键词，必须强制脱敏
            OcrDetectedBox("您的登录验证码 884210", 0.91f, UiNodeBounds(120, 700, 820, 770)),
            // 低置信度噪点应忽略
            OcrDetectedBox("噪点", 0.30f, UiNodeBounds(10, 10, 40, 30)),
        )

        val merged = PhoneControlOcrPolicy.mergeNativeAndOcr(
            snapshot = makeSnapshot(native),
            ocrBoxes = ocrBoxes,
            triggerReason = "main_content_blind_spot",
        )
        assertTrue(merged.ocrApplied)
        assertEquals(3, merged.ocrAddedCount)
        assertEquals(5, merged.elements.size)

        val chatRow = merged.findByRef(3)!!
        assertEquals("项目群聊（3条未读）", chatRow.text)
        assertEquals(UiNodeElement.SOURCE_OCR, chatRow.source)
        assertTrue(chatRow.clickable)
        assertFalse(chatRow.sensitiveMasked)

        val pwdOcr = merged.findByRef(4)!!
        assertTrue(pwdOcr.sensitiveMasked)
        assertTrue(pwdOcr.password)
        assertFalse(pwdOcr.clickable)
        assertEquals("", pwdOcr.text)

        val otpOcr = merged.findByRef(5)!!
        assertTrue(otpOcr.sensitiveMasked)
        assertFalse(otpOcr.clickable)
        assertEquals("", otpOcr.text)

        val jsonText = merged.toCompactJson().toString()
        assertFalse("密码原文绝不能出现在序列化 JSON 中", jsonText.contains("123456"))
        assertFalse("验证码原文绝不能出现在序列化 JSON 中", jsonText.contains("884210"))
        assertTrue(jsonText.contains("项目群聊（3条未读）"))
    }
}
