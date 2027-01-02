// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationDiagnosticsStoreTest {

    @Before
    fun setUp() {
        NotificationDiagnosticsStore.clear()
    }

    @After
    fun tearDown() {
        NotificationDiagnosticsStore.clear()
    }

    @Test
    fun ringBufferCapsAtFiftyEntriesNewestFirst() {
        for (i in 1..65) {
            NotificationDiagnosticsStore.record(
                packageName = "com.example.app$i",
                appLabel = "应用$i",
                channelId = "ch_$i",
                contentType = NotificationContentType.CHAT,
                outcome = NotificationDiagnosticOutcome.FORWARDED,
                blockKind = NotificationDiagnosticBlockKind.NONE,
                reason = "已送达云端 Muse 通道",
                sanitizedPreview = "第 $i 条消息",
                timestampMs = 1_000L * i,
            )
        }
        val list = NotificationDiagnosticsStore.entries.value
        assertEquals(NotificationDiagnosticsStore.MAX_ENTRIES, list.size)
        assertEquals("应用65", list.first().appLabel)
        assertEquals("应用16", list.last().appLabel)
    }

    @Test
    fun privacyAndPreRedactionBlocksNeverRetainPreviewText() {
        val forbiddenKinds = listOf(
            NotificationDiagnosticBlockKind.APP_NOT_ALLOWED,
            NotificationDiagnosticBlockKind.CHANNEL_DISABLED,
            NotificationDiagnosticBlockKind.NOISE_FILTERED,
            NotificationDiagnosticBlockKind.PARSE_EMPTY,
            NotificationDiagnosticBlockKind.PRIVACY_REDACTED,
        )
        forbiddenKinds.forEach { kind ->
            val entry = NotificationDiagnosticsStore.record(
                packageName = "com.example.sensitive",
                appLabel = "敏感测试",
                channelId = "otp",
                contentType = null,
                outcome = NotificationDiagnosticOutcome.BLOCKED,
                blockKind = kind,
                reason = "拦截测试",
                sanitizedPreview = "绝不能保留的私密文本 123456",
            )
            assertEquals("阶段 $kind 不应保留正文", "", entry.preview)
        }
    }

    @Test
    fun allowedEntriesSanitizeNewlinesAndTruncatePreviewLength() {
        val longText = "第一行\n第二行\t" + "测".repeat(100)
        val entry = NotificationDiagnosticsStore.record(
            packageName = "com.example.chat",
            appLabel = "聊天应用",
            channelId = "msg",
            contentType = NotificationContentType.CHAT,
            outcome = NotificationDiagnosticOutcome.FORWARDED,
            blockKind = NotificationDiagnosticBlockKind.NONE,
            reason = "已送达云端 Muse 通道",
            sanitizedPreview = longText,
        )
        assertTrue(entry.preview.length <= NotificationDiagnosticsStore.MAX_PREVIEW_CHARS)
        assertTrue(!entry.preview.contains('\n'))
        assertTrue(entry.preview.startsWith("第一行 第二行 "))
    }
}
