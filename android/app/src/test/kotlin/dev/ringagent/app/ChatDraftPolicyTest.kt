package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatDraftPolicyTest {
    private fun msg(id: String, cloudId: String? = null) = ChatUiMessage(
        id = id,
        role = ChatRole.ASSISTANT,
        text = "消息 $id",
        cloudMessageId = cloudId,
    )

    @Test
    fun normalizeKeepsDraftTextVerbatimIncludingWhitespace() {
        val text = "  第一行\n第二行  "
        val draft = ChatDraftPolicy.normalize(text, replyToId = "m1")
        assertEquals(text, draft.text)
        assertEquals("m1", draft.replyToId)
    }

    @Test
    fun normalizeDropsBlankReplyIdentifierButKeepsTypedText() {
        val draft = ChatDraftPolicy.normalize("还没写完", replyToId = "  ")
        assertEquals("还没写完", draft.text)
        assertNull(draft.replyToId)
    }

    @Test
    fun resolveReplyFindsLocalMessageById() {
        val messages = listOf(msg("u_1"), msg("cloud_c1", cloudId = "c1"))
        assertEquals("cloud_c1", ChatDraftPolicy.resolveReply(messages, "cloud_c1")?.id)
    }

    @Test
    fun resolveReplyAcceptsLegacyCloudIdentifier() {
        val messages = listOf(msg("cloud_c1", cloudId = "c1"))
        assertEquals("cloud_c1", ChatDraftPolicy.resolveReply(messages, "c1")?.id)
    }

    @Test
    fun missingOrBlankReplyTargetResolvesToNull() {
        val messages = listOf(msg("m1"))
        assertNull(ChatDraftPolicy.resolveReply(messages, "已被清理的消息"))
        assertNull(ChatDraftPolicy.resolveReply(messages, " "))
        assertNull(ChatDraftPolicy.resolveReply(messages, null))
        assertNull(ChatDraftPolicy.resolveReply(emptyList(), "m1"))
    }
}
