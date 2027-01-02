// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ChatDeliveryPolicyTest {

    private fun failedTextMessage(
        text: String = "原始文本",
        replyToId: String? = "r1",
    ) = ChatUiMessage(
        id = "u_failed_1",
        role = ChatRole.USER,
        text = text,
        replyToId = replyToId,
        replyToSender = if (replyToId != null) "Muse" else null,
        replyToPreview = if (replyToId != null) "上一条消息" else null,
        deliveryStatus = ChatDeliveryStatus.FAILED,
        deliveryError = "连接超时，云端是否收到未知",
    )

    @Test
    fun retryAndEditEligibilityRespectsRoleStatusAndMediaType() {
        val failedText = failedTextMessage()
        assertTrue(ChatDeliveryPolicy.canRetry(failedText))
        assertTrue(ChatDeliveryPolicy.canEditAndResend(failedText))

        val failedImage = failedText.copy(localImagePath = "/tmp/a.jpg", localMimeType = "image/jpeg")
        assertTrue(ChatDeliveryPolicy.canRetry(failedImage))
        assertTrue(ChatDeliveryPolicy.canEditAndResend(failedImage))

        val failedVoice = failedText.copy(localVoicePath = "/tmp/v.wav", voiceDurationSec = 4)
        assertTrue(ChatDeliveryPolicy.canRetry(failedVoice))
        assertFalse(ChatDeliveryPolicy.canEditAndResend(failedVoice))

        val sending = failedText.copy(deliveryStatus = ChatDeliveryStatus.SENDING)
        assertFalse(ChatDeliveryPolicy.canRetry(sending))
        assertFalse(ChatDeliveryPolicy.canEditAndResend(sending))

        val sent = failedText.copy(deliveryStatus = ChatDeliveryStatus.SENT)
        assertFalse(ChatDeliveryPolicy.canRetry(sent))
        assertFalse(ChatDeliveryPolicy.canEditAndResend(sent))

        val assistantMsg = failedText.copy(role = ChatRole.ASSISTANT)
        assertFalse(ChatDeliveryPolicy.canRetry(assistantMsg))
        assertFalse(ChatDeliveryPolicy.canEditAndResend(assistantMsg))
    }

    @Test
    fun prepareEditedResendUpdatesInPlaceAndPreventsDuplicateSubmit() {
        val original = failedTextMessage(text = "错别字消息", replyToId = "cloud_99")
        val edited = ChatDeliveryPolicy.prepareEditedResend(original, "  修正后的消息  ")
        assertNotNull(edited)
        edited!!
        assertEquals(original.id, edited.id)
        assertEquals("修正后的消息", edited.text)
        assertEquals(ChatDeliveryStatus.SENDING, edited.deliveryStatus)
        assertNull(edited.deliveryError)
        assertEquals("cloud_99", edited.replyToId)
        assertEquals("Muse", edited.replyToSender)
        assertEquals("上一条消息", edited.replyToPreview)

        // 切回 sending 后再次调用必须被拦截，防止连点重复投递。
        assertNull(ChatDeliveryPolicy.prepareEditedResend(edited, "再次修改"))
    }

    @Test
    fun prepareEditedResendRejectsBlankTextOnlyButAllowsBlankImageCaption() {
        val textOnly = failedTextMessage(text = "原内容")
        assertNull(ChatDeliveryPolicy.prepareEditedResend(textOnly, "   "))

        val imageMsg = failedTextMessage(text = "旧配文", replyToId = null).copy(
            localImagePath = "/tmp/pic.png",
            localMimeType = "image/png",
        )
        val clearedCaption = ChatDeliveryPolicy.prepareEditedResend(imageMsg, "   ")
        assertNotNull(clearedCaption)
        assertEquals("", clearedCaption!!.text)
        assertEquals("/tmp/pic.png", clearedCaption.localImagePath)
        assertEquals("image/png", clearedCaption.localMimeType)
        assertEquals(ChatDeliveryStatus.SENDING, clearedCaption.deliveryStatus)
    }

    @Test
    fun wireTextForWrapsQuotedContextAndDescribeFailureTranslatesErrors() {
        val quoted = failedTextMessage(text = "好的收到", replyToId = "m1")
        assertEquals("[引用回复 Muse：「上一条消息」]\n好的收到", ChatDeliveryPolicy.wireTextFor(quoted))

        val plain = failedTextMessage(text = "普通消息", replyToId = null)
        assertEquals("普通消息", ChatDeliveryPolicy.wireTextFor(plain))

        assertEquals("网络不可用", ChatDeliveryPolicy.describeFailure(IOException()))
        assertEquals("连接超时，云端是否收到未知", ChatDeliveryPolicy.describeFailure(RuntimeException("Socket timed out")))
        assertEquals("图片超过官方通道 2 MB 上限", ChatDeliveryPolicy.describeFailure(RuntimeException("attachment must be <= 2 MiB")))
        assertEquals("加密连接失败", ChatDeliveryPolicy.describeFailure(RuntimeException("SSL handshake aborted")))
    }
}
