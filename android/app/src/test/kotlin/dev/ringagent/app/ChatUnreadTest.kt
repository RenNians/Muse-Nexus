package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatUnreadTest {
    private fun msg(id: String, role: ChatRole = ChatRole.ASSISTANT, ts: Long = 0L) =
        ChatUiMessage(id = id, role = role, text = id, timestampMs = ts)

    @Test
    fun countsOnlyIncomingMessagesNewerThanAnchor() {
        // 反序列表：最新的在最前
        val messages = listOf(
            msg("m5"),
            msg("u4", ChatRole.USER),
            msg("m3"),
            msg("call2", ChatRole.SYSTEM),
            msg("anchor"),
            msg("older"),
        )
        assertEquals(2, ChatUnread.countNewerIncoming(messages, "anchor"))
    }

    @Test
    fun streamingTextGrowthKeepsSameMessageIdAndCountsOnce() {
        val placeholder = listOf(msg("stream", ts = 100), msg("anchor", ts = 50))
        val grown = listOf(msg("stream", ts = 100).copy(text = "这是一段已经增长了很多的流式回复"), msg("anchor", ts = 50))
        assertEquals(1, ChatUnread.countNewerIncoming(placeholder, "anchor"))
        assertEquals(1, ChatUnread.countNewerIncoming(grown, "anchor"))
    }

    @Test
    fun newestAnchorOrMissingAnchorHasNoUnread() {
        val messages = listOf(msg("newest"), msg("older"))
        assertEquals(0, ChatUnread.countNewerIncoming(messages, "newest"))
        assertEquals(0, ChatUnread.countNewerIncoming(messages, "missing"))
        assertEquals(0, ChatUnread.countNewerIncoming(messages, null))
        assertEquals(0, ChatUnread.countNewerIncoming(emptyList(), "anchor"))
    }

    @Test
    fun ownMessageDoesNotCountAsIncoming() {
        val messages = listOf(msg("mine", ChatRole.USER), msg("anchor"))
        assertEquals(0, ChatUnread.countNewerIncoming(messages, "anchor"))
    }

    @Test
    fun badgeHidesZeroAndCapsAtNinetyNinePlus() {
        assertNull(ChatUnread.badgeText(0))
        assertNull(ChatUnread.badgeText(-1))
        assertEquals("1", ChatUnread.badgeText(1))
        assertEquals("99", ChatUnread.badgeText(99))
        assertEquals("99+", ChatUnread.badgeText(100))
    }
}
