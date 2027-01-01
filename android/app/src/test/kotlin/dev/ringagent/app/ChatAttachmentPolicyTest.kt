package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAttachmentPolicyTest {
    private fun image(id: String, state: PendingChatImageState) = PendingChatImage(id = id, state = state)

    @Test
    fun textOnlyDraftCanSendLikeBefore() {
        assertTrue(ChatAttachmentPolicy.canSend("你好", emptyList()))
        assertFalse(ChatAttachmentPolicy.canSend("   ", emptyList()))
    }

    @Test
    fun readyImageAloneIsSendableButFailedOneIsNot() {
        assertTrue(ChatAttachmentPolicy.canSend("", listOf(image("a", PendingChatImageState.READY))))
        assertFalse(ChatAttachmentPolicy.canSend("", listOf(image("a", PendingChatImageState.FAILED))))
        assertFalse(ChatAttachmentPolicy.canSend("", listOf(image("a", PendingChatImageState.PREPARING))))
    }

    @Test
    fun preparingImageBlocksWholeBatchToAvoidSilentPartialSend() {
        val pending = listOf(
            image("ready", PendingChatImageState.READY),
            image("busy", PendingChatImageState.PREPARING),
        )
        assertFalse(ChatAttachmentPolicy.canSend("配文", pending))
    }

    @Test
    fun readyIdsKeepSelectionOrderAndSkipFailedOrPendingItems() {
        val pending = listOf(
            image("first", PendingChatImageState.READY),
            image("failed", PendingChatImageState.FAILED),
            image("second", PendingChatImageState.READY),
            image("busy", PendingChatImageState.PREPARING),
        )
        assertEquals(listOf("first", "second"), ChatAttachmentPolicy.readyImageIds(pending))
    }

    @Test
    fun captionTrimsTextAndNeverLeaksLegacyPlaceholder() {
        assertEquals("照片配文", ChatAttachmentPolicy.imageCaptionFor("  照片配文 \n"))
        assertEquals("", ChatAttachmentPolicy.imageCaptionFor("[图片]"))
        assertEquals("", ChatAttachmentPolicy.imageCaptionFor("   "))
    }

    @Test
    fun pendingLimitKeepsBatchBoundaryStable() {
        assertEquals(9, ChatAttachmentPolicy.MAX_PENDING_IMAGES)
    }

    @Test
    fun unavailableGalleryEntryGetsFriendlyChineseMessage() {
        val error = java.io.FileNotFoundException("open failed: ENOENT (No such file or directory)")
        assertEquals(
            "系统相册未能提供这张图片，可能已被移动或仍在云端，请重新选择",
            ChatAttachmentPolicy.describePickFailure(error),
        )
    }

    @Test
    fun knownPreparationFailureKeepsChineseReasonAndUnknownIoIsNotLeaked() {
        assertEquals(
            "仅支持 JPG、PNG、GIF、WebP 图片",
            ChatAttachmentPolicy.describePickFailure(IllegalArgumentException("仅支持 JPG、PNG、GIF、WebP 图片")),
        )
        assertEquals(
            "读取图片失败，请重新选择",
            ChatAttachmentPolicy.describePickFailure(java.io.IOException("read failed: EIO")),
        )
    }
}
