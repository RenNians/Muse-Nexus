package dev.ringagent.app

/** 从系统通知中解析出的“这一条”消息：发件人与最新正文。 */
data class ParsedNotification(val sender: String, val body: String)

/**
 * 通知正文解析的纯逻辑部分（不依赖 Android 类，便于 JVM 单元测试）。
 *
 * 关键原则：
 * 1. 只取最新一条消息，不把整段会话历史重复转发；
 * 2. 群组汇总通知（FLAG_GROUP_SUMMARY）仅在同组已有活跃子通知或仅含计数外壳时跳过，
 *    不再一刀切丢弃仅通过汇总通知下发正文的厂商/第三方推送；
 * 3. 正文提取按 MessagingStyle → InboxStyle → bigText → text → subText → tickerText → 有效标题回退。
 */
object NotificationMessageParser {
    data class MessageItem(val sender: String, val text: String, val timestamp: Long)

    sealed interface ParseOutcome {
        data class Parsed(val notification: ParsedNotification) : ParseOutcome
        data class Skipped(val reason: String) : ParseOutcome
    }

    private val countOnlyShellRegexes = listOf(
        Regex("""^(?:收到|您有|你有|共|新增|另有)?\s*\d+\s*(?:条|个|封|份)?\s*(?:新|未读|待读)?\s*(?:消息|通知|邮件|提醒|动态|私信|会话|留言)(?:\s*[（(].*[）)])?$"""),
        Regex("""^\d+\s+(?:new\s+|unread\s+)?(?:messages?|notifications?|emails?|alerts?)(?:\s+from\s+\d+\s+(?:chats?|conversations?))?$""", RegexOption.IGNORE_CASE),
        Regex("""^\+\s*\d+\s*(?:more|条|条更多|个)?$""", RegexOption.IGNORE_CASE),
    )

    internal fun isCountOnlyShell(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return countOnlyShellRegexes.any { it.matches(trimmed) }
    }

    fun parseWithReason(
        title: String,
        conversationTitle: String? = null,
        textLines: List<String> = emptyList(),
        bigText: String? = null,
        text: String? = null,
        messages: List<MessageItem> = emptyList(),
        isGroupSummary: Boolean = false,
        hasActiveSiblingContent: Boolean = false,
        subText: String? = null,
        tickerText: String? = null,
        appLabel: String? = null,
    ): ParseOutcome {
        if (isGroupSummary && hasActiveSiblingContent) {
            return ParseOutcome.Skipped("同组已有单条子通知，跳过汇总外壳")
        }

        val cleanTitle = title.trim()
        val cleanAppLabel = appLabel?.trim().orEmpty()
        val titleForSender = cleanTitle.ifBlank { conversationTitle.orEmpty().trim() }
        val fallbackSender = titleForSender.ifBlank { cleanAppLabel }.ifBlank { "未知发件人" }

        val nonEmptyMessages = messages.filter { it.text.isNotBlank() }
        if (nonEmptyMessages.isNotEmpty()) {
            // 同一通知里可能挂着整段会话；只取时间最新的一条，避免历史短信被反复转发。
            val latest = nonEmptyMessages.maxByOrNull { it.timestamp } ?: nonEmptyMessages.last()
            val body = latest.text.trim()
            if (isGroupSummary && isCountOnlyShell(body)) {
                return ParseOutcome.Skipped("仅含群组汇总计数，无实质正文")
            }
            val sender = latest.sender.trim().ifBlank { fallbackSender }
            return ParseOutcome.Parsed(ParsedNotification(sender, body))
        }

        val lines = textLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isNotEmpty()) {
            val meaningfulLine = lines.lastOrNull { !isCountOnlyShell(it) }
            if (meaningfulLine != null) {
                return ParseOutcome.Parsed(ParsedNotification(fallbackSender, meaningfulLine))
            }
            if (isGroupSummary) {
                return ParseOutcome.Skipped("仅含群组汇总计数，无实质正文")
            }
            return ParseOutcome.Parsed(ParsedNotification(fallbackSender, lines.last()))
        }

        val primaryBody = bigText?.trim().takeUnless { it.isNullOrEmpty() }
            ?: text?.trim().takeUnless { it.isNullOrEmpty() }
        if (primaryBody != null) {
            if (isGroupSummary && isCountOnlyShell(primaryBody)) {
                return ParseOutcome.Skipped("仅含群组汇总计数，无实质正文")
            }
            return ParseOutcome.Parsed(ParsedNotification(fallbackSender, primaryBody))
        }

        val fallbackBody = subText?.trim().takeUnless { it.isNullOrEmpty() || isCountOnlyShell(it) }
            ?: tickerText?.trim().takeUnless { it.isNullOrEmpty() || isCountOnlyShell(it) }
        if (fallbackBody != null) {
            return ParseOutcome.Parsed(ParsedNotification(fallbackSender, fallbackBody))
        }

        if (cleanTitle.isNotEmpty()) {
            if (isCountOnlyShell(cleanTitle)) {
                return ParseOutcome.Skipped(
                    if (isGroupSummary) "仅含群组汇总计数，无实质正文" else "仅含计数占位，无正文内容",
                )
            }
            if (cleanAppLabel.isNotEmpty() && cleanTitle.equals(cleanAppLabel, ignoreCase = true)) {
                return ParseOutcome.Skipped("通知仅含应用名，无正文内容")
            }
            val sender = cleanAppLabel.ifBlank { "通知" }
            return ParseOutcome.Parsed(ParsedNotification(sender, cleanTitle))
        }

        return ParseOutcome.Skipped("通知正文为空")
    }

    fun parse(
        title: String,
        conversationTitle: String? = null,
        textLines: List<String> = emptyList(),
        bigText: String? = null,
        text: String? = null,
        messages: List<MessageItem> = emptyList(),
        isGroupSummary: Boolean = false,
        hasActiveSiblingContent: Boolean = false,
        subText: String? = null,
        tickerText: String? = null,
        appLabel: String? = null,
    ): ParsedNotification? {
        return (parseWithReason(
            title = title,
            conversationTitle = conversationTitle,
            textLines = textLines,
            bigText = bigText,
            text = text,
            messages = messages,
            isGroupSummary = isGroupSummary,
            hasActiveSiblingContent = hasActiveSiblingContent,
            subText = subText,
            tickerText = tickerText,
            appLabel = appLabel,
        ) as? ParseOutcome.Parsed)?.notification
    }
}
