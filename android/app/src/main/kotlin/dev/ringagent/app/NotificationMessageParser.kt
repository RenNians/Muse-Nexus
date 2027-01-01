package dev.ringagent.app

/** 从系统通知中解析出的“这一条”消息：发件人与最新正文。 */
data class ParsedNotification(val sender: String, val body: String)

/**
 * 通知正文解析的纯逻辑部分（不依赖 Android 类，便于 JVM 单元测试）。
 *
 * 关键原则：只取最新一条消息；群聊/会话汇总通知不重复推送历史全文。
 */
object NotificationMessageParser {
    data class MessageItem(val sender: String, val text: String, val timestamp: Long)

    fun parse(
        title: String,
        conversationTitle: String? = null,
        textLines: List<String> = emptyList(),
        bigText: String? = null,
        text: String? = null,
        messages: List<MessageItem> = emptyList(),
        isGroupSummary: Boolean = false,
    ): ParsedNotification? {
        if (isGroupSummary) return null
        val cleanTitle = title.trim()
        val titleForSms = cleanTitle.ifBlank { conversationTitle.orEmpty().trim() }
        val nonEmptyMessages = messages.filter { it.text.isNotBlank() }
        if (nonEmptyMessages.isNotEmpty()) {
            // 同一通知里可能挂着整段会话；只取时间最新的一条，避免历史短信被反复转发。
            val latest = nonEmptyMessages.maxByOrNull { it.timestamp } ?: nonEmptyMessages.last()
            val sender = latest.sender.trim().ifBlank { titleForSms }.ifBlank { "未知发件人" }
            return ParsedNotification(sender, latest.text.trim()).takeIf { it.body.isNotEmpty() }
        }
        val lines = textLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isNotEmpty()) {
            val sender = titleForSms.ifBlank { "未知发件人" }
            return ParsedNotification(sender, lines.last())
        }
        val body = bigText?.trim().takeUnless { it.isNullOrEmpty() } ?: text?.trim().orEmpty()
        if (body.isEmpty()) return null
        val sender = titleForSms.ifBlank { "未知发件人" }
        return ParsedNotification(sender, body)
    }
}
