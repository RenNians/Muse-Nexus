// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationMessageParserTest {

    @Test
    fun groupSummaryWithActiveSiblingIsSkippedToPreventDuplicate() {
        val outcome = NotificationMessageParser.parseWithReason(
            title = "示例群聊",
            text = "晚上七点集合",
            isGroupSummary = true,
            hasActiveSiblingContent = true,
        )
        assertTrue(outcome is NotificationMessageParser.ParseOutcome.Skipped)
        assertEquals(
            "同组已有单条子通知，跳过汇总外壳",
            (outcome as NotificationMessageParser.ParseOutcome.Skipped).reason,
        )
    }

    @Test
    fun standaloneGroupSummaryWithRealContentIsForwarded() {
        val outcome = NotificationMessageParser.parseWithReason(
            title = "快递提醒",
            textLines = listOf("包裹正在派送中", "快递已放入驿站，请凭取件码领取", "+ 2 more"),
            isGroupSummary = true,
            hasActiveSiblingContent = false,
        )
        assertTrue(outcome is NotificationMessageParser.ParseOutcome.Parsed)
        val parsed = (outcome as NotificationMessageParser.ParseOutcome.Parsed).notification
        assertEquals("快递提醒", parsed.sender)
        assertEquals("快递已放入驿站，请凭取件码领取", parsed.body)
    }

    @Test
    fun standaloneGroupSummaryWithCountOnlyShellIsSkipped() {
        val shells = listOf("3条新消息", "收到 5 条未读通知", "2 new messages", "4 unread messages from 2 chats")
        shells.forEach { shell ->
            val outcome = NotificationMessageParser.parseWithReason(
                title = "聊天应用",
                text = shell,
                isGroupSummary = true,
                hasActiveSiblingContent = false,
            )
            assertTrue("计数外壳应被跳过: $shell", outcome is NotificationMessageParser.ParseOutcome.Skipped)
        }
    }

    @Test
    fun messagingStyleTakesLatestItemByTimestamp() {
        val parsed = NotificationMessageParser.parse(
            title = "工作群",
            messages = listOf(
                NotificationMessageParser.MessageItem("成员A", "旧消息", 1_000L),
                NotificationMessageParser.MessageItem("成员B", "最新消息", 3_000L),
                NotificationMessageParser.MessageItem("成员C", "中间消息", 2_000L),
            ),
        )
        assertEquals(ParsedNotification("成员B", "最新消息"), parsed)
    }

    @Test
    fun fallsBackToSubTextTickerAndMeaningfulTitle() {
        val fromSubText = NotificationMessageParser.parse(
            title = "出行助手",
            subText = "登机口已变更为 B12",
        )
        assertEquals(ParsedNotification("出行助手", "登机口已变更为 B12"), fromSubText)

        val fromTicker = NotificationMessageParser.parse(
            title = "邮件",
            tickerText = "收到一封日程邀请",
        )
        assertEquals(ParsedNotification("邮件", "收到一封日程邀请"), fromTicker)

        val fromTitleOnly = NotificationMessageParser.parse(
            title = "您的包裹已签收",
            appLabel = "示例快递",
        )
        assertEquals(ParsedNotification("示例快递", "您的包裹已签收"), fromTitleOnly)

        val appNameOnly = NotificationMessageParser.parseWithReason(
            title = "示例快递",
            appLabel = "示例快递",
        )
        assertTrue(appNameOnly is NotificationMessageParser.ParseOutcome.Skipped)
        assertEquals("通知仅含应用名，无正文内容", (appNameOnly as NotificationMessageParser.ParseOutcome.Skipped).reason)
    }
}
