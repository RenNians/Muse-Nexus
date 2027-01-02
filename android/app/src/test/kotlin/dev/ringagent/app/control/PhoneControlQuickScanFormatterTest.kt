// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlQuickScanFormatterTest {

    @Test
    fun formatterIncludesOcrItemsAndNeverLeaksSensitiveFields() {
        val snap = UiTreeSnapshot(
            packageName = "com.example.demo",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1_000L,
            engine = PhoneControlEngineKind.ROOT,
            elements = listOf(
                UiNodeElement(1, text = "发现", bounds = UiNodeBounds(100, 2200, 300, 2350), clickable = true),
                UiNodeElement(2, text = "朋友圈动态", bounds = UiNodeBounds(120, 480, 520, 560), clickable = true, source = UiNodeElement.SOURCE_OCR),
                UiNodeElement(3, text = "secret_998877", bounds = UiNodeBounds(120, 900, 620, 980), password = true, sensitiveMasked = true),
            ),
            ocrApplied = true,
            ocrAddedCount = 1,
        )

        val textOnly = PhoneControlQuickScanFormatter.formatQuickScanMessage(snap, "示例应用", attachedHighResImage = false)
        assertTrue(textOnly.contains("[Nexus 一键帮扫]"))
        assertTrue(textOnly.contains("OCR 补盲 1 项"))
        assertTrue(textOnly.contains("#2 [OCR]朋友圈动态"))
        assertFalse("密码节点不得泄露", textOnly.contains("secret_998877"))

        val withImage = PhoneControlQuickScanFormatter.formatQuickScanMessage(snap, "示例应用", attachedHighResImage = true)
        assertTrue(withImage.contains("[Nexus 一键高清递图]"))
        assertFalse(withImage.contains("secret_998877"))
    }
}
