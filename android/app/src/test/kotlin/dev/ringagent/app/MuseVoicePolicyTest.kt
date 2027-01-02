package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseVoicePolicyTest {
    private val officialAudio = ChatInboundAudio(
        id = "audio:voice-1",
        remotePath = "workspace/generated/voice.mp3",
        mimeType = "audio/mpeg",
        durationMs = 6040L,
        label = "Voice message",
    )

    @Test
    fun officialAttachmentWinsEvenIfLegacyVoiceFlagsWerePersisted() {
        val message = ChatUiMessage(
            id = "assistant-1",
            role = ChatRole.ASSISTANT,
            text = "Voice message",
            cloudMessageId = "cloud-1",
            isVoiceMessage = true,
            inboundAudios = listOf(officialAudio),
        )
        assertTrue(MuseVoicePolicy.usesOfficialAudio(message))
        assertFalse(MuseVoicePolicy.shouldUseLegacyTtsBubble(message))
        assertFalse(MuseVoicePolicy.canOfferLegacyTtsMenu(message))
    }

    @Test
    fun legacyReplayRemainsManualOnlyForMessagesWithoutOfficialAudio() {
        val legacy = ChatUiMessage(
            id = "legacy-1",
            role = ChatRole.ASSISTANT,
            text = "旧语音",
            cloudMessageId = "cloud-old",
            isVoiceMessage = true,
        )
        assertFalse(MuseVoicePolicy.usesOfficialAudio(legacy))
        assertTrue(MuseVoicePolicy.shouldUseLegacyTtsBubble(legacy))
        assertTrue(MuseVoicePolicy.canOfferLegacyTtsMenu(legacy))

        val textOnly = legacy.copy(isVoiceMessage = false)
        assertFalse(MuseVoicePolicy.shouldUseLegacyTtsBubble(textOnly))
        assertTrue(MuseVoicePolicy.canOfferLegacyTtsMenu(textOnly))
        assertFalse(MuseVoicePolicy.canOfferLegacyTtsMenu(textOnly.copy(streaming = true)))
    }

    @Test
    fun protocolErrorsBecomeActionableChineseWithoutRawServerText() {
        val refused = MuseVoicePolicy.friendlySynthesisError(
            IllegalStateException("TTS request refused: HTTP 400"),
        )
        assertEquals("这条消息没有可用的官方原声，已保留文字内容", refused)
        val empty = MuseVoicePolicy.friendlySynthesisError(IllegalStateException("云端未返回原声语音流"))
        assertEquals("这条消息没有可用的官方原声，已保留文字内容", empty)
        val network = MuseVoicePolicy.friendlySynthesisError(java.io.IOException("socket closed"))
        assertEquals("官方原声暂时不可用，请稍后重试", network)
        assertEquals("官方原声暂时不可用，请稍后重试", MuseVoicePolicy.friendlySynthesisError(null))
    }
}
