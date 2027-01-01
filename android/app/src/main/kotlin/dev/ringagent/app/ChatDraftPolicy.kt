package dev.ringagent.app

/** 尚未发送的聊天草稿。文字原样保存，只持久化引用目标的稳定 ID。 */
data class ChatDraft(
    val text: String = "",
    val replyToId: String? = null,
)

/** 聊天草稿的纯规则，便于单元测试且不依赖 Android 框架。 */
object ChatDraftPolicy {
    fun normalize(text: String, replyToId: String?): ChatDraft =
        ChatDraft(
            text = text,
            replyToId = replyToId?.takeIf { it.isNotBlank() },
        )

    /**
     * 根据草稿保存的 ID 找回引用消息。优先匹配本机消息 ID，同时兼容云端消息 ID；
     * 目标已被清理时返回 null，界面自动收起失效的引用预览。
     */
    fun resolveReply(messages: List<ChatUiMessage>, replyToId: String?): ChatUiMessage? {
        val targetId = replyToId?.takeIf { it.isNotBlank() } ?: return null
        return messages.firstOrNull { it.id == targetId }
            ?: messages.firstOrNull { it.cloudMessageId == targetId }
    }
}
