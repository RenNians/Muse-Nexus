package dev.ringagent.app

import java.io.IOException

/** 本机外发消息的纯逻辑：组织实际发送文本、失败编辑重发策略、以及把底层异常翻译为用户看得懂的原因。 */
object ChatDeliveryPolicy {
    fun canRetry(message: ChatUiMessage): Boolean =
        message.role == ChatRole.USER && message.deliveryStatus == ChatDeliveryStatus.FAILED

    /** 仅失败的本机用户文字/图片消息支持编辑后重发；语音消息仅支持原样重试。 */
    fun canEditAndResend(message: ChatUiMessage): Boolean =
        canRetry(message) && message.localVoicePath.isNullOrBlank()

    /**
     * 生成「编辑后原地重发」的消息快照：
     * - 仅允许从 failed 状态切回 sending，防止并发重复提交；
     * - 纯文本消息拒绝空内容；图片消息允许修改或清空配文并保留原图片副本与引用上下文；
     * - 保留原消息 ID，避免产生重复的幽灵失败气泡。
     */
    fun prepareEditedResend(message: ChatUiMessage, editedText: String): ChatUiMessage? {
        if (!canEditAndResend(message)) return null
        val normalized = editedText.trim()
        val hasImage = !message.localImagePath.isNullOrBlank()
        if (!hasImage && normalized.isEmpty()) return null
        return message.copy(
            text = normalized,
            deliveryStatus = ChatDeliveryStatus.SENDING,
            deliveryError = null,
        )
    }

    fun wireTextFor(message: ChatUiMessage): String {
        val preview = message.replyToPreview?.replace('\n', ' ')?.take(90)
        val sender = message.replyToSender ?: "消息"
        return if (message.replyToId != null && !preview.isNullOrBlank()) {
            "[引用回复 $sender：「$preview」]\n${message.text}"
        } else {
            message.text
        }
    }

    fun describeFailure(error: Throwable?, fallback: String = "发送失败"): String {
        val raw = error?.message?.trim().orEmpty()
        val lower = raw.lowercase()
        return when {
            raw.isBlank() -> when (error) {
                is IOException -> "网络不可用"
                else -> fallback
            }
            "尚未完成" in raw || "配对" in raw || "token" in lower -> raw.take(80)
            "不支持" in raw || "仅支持" in raw -> raw.take(80)
            "2 mib" in lower || "2 mb" in lower || "attachment must" in lower -> "图片超过官方通道 2 MB 上限"
            "unsupported image" in lower -> "官方通道不支持这种图片格式"
            "timeout" in lower || "timed out" in lower -> "连接超时，云端是否收到未知"
            "unable to resolve host" in lower || "unknownhost" in lower || "no address" in lower -> "网络不可用，找不到云端地址"
            "failed to connect" in lower || "connection refused" in lower || "connectexception" in lower -> "无法连接云端"
            "network is unreachable" in lower || "no route to host" in lower -> "当前网络不可用"
            "socket closed" in lower || "connection reset" in lower || "broken pipe" in lower || "closed" in lower -> "连接中断"
            "ssl" in lower || "handshake" in lower || "certificate" in lower -> "加密连接失败"
            else -> raw.lineSequence().firstOrNull()?.trim()?.take(64) ?: fallback
        }
    }
}
