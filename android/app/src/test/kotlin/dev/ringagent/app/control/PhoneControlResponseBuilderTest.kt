// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlResponseBuilderTest {

    @Test
    fun attachedAfterUiIncludesFreshElementsAndRedactsPasswords() {
        val snap = UiTreeSnapshot(
            packageName = "com.example.shop",
            activityName = "com.example.shop.SearchActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1_000L,
            engine = PhoneControlEngineKind.ROOT,
            elements = listOf(
                UiNodeElement(ref = 1, text = "热销榜", className = "android.widget.TextView", bounds = UiNodeBounds(10, 10, 200, 60)),
                UiNodeElement(ref = 2, text = "下单", clickable = true, className = "android.widget.Button", bounds = UiNodeBounds(10, 100, 300, 180)),
                UiNodeElement(ref = 3, text = "", editable = true, password = true, sensitiveMasked = true, bounds = UiNodeBounds(10, 200, 300, 280)),
            ),
        )
        val payload = PhoneControlResponseBuilder.buildWriteActionOk(
            engine = PhoneControlEngineKind.ROOT,
            action = "tap",
            stepCount = 2,
            maxSteps = 20,
            extraFields = { put("target", "搜索") },
            afterUi = AfterUiAttachment.Attached(
                snapshot = snap,
                appLabel = "购物演示",
                readAcceleratedByAccessibility = true,
            ),
        )

        assertEquals("ok", payload.getString("status"))
        assertEquals("ok", payload.getString("after_ui_status"))
        assertEquals("accessibility", payload.getString("read_accel"))
        val afterUi = payload.getJSONObject("after_ui")
        assertEquals("com.example.shop", afterUi.getString("package"))
        assertEquals(3, afterUi.getInt("element_count"))
        assertTrue(afterUi.getString("security_note").contains("without redundant ui_inspect"))
    }

    @Test
    fun blockedAfterUiNeverLeaksScreenContent() {
        val payload = PhoneControlResponseBuilder.buildWriteActionOk(
            engine = PhoneControlEngineKind.ACCESSIBILITY,
            action = "key",
            stepCount = 4,
            maxSteps = 20,
            extraFields = { put("key", "home") },
            afterUi = AfterUiAttachment.BlockedByPolicy(
                errorCode = "app_not_whitelisted",
                reason = "当前前台应用不在白名单内",
                foregroundPackage = "com.android.launcher",
            ),
        )

        assertEquals("blocked_or_left_whitelist", payload.getString("after_ui_status"))
        assertEquals("app_not_whitelisted", payload.getString("after_ui_error"))
        assertFalse("命中策略拦截时绝不能包含 after_ui 节点载荷", payload.has("after_ui"))
    }
}
