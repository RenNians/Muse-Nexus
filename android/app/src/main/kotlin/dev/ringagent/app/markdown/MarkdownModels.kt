// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.markdown

import java.net.URI

/** 表格列对齐方式。 */
enum class TableAlignment {
    LEFT,
    CENTER,
    RIGHT,
}

/** 块级 Markdown 语法树节点（纯 Kotlin，不依赖 Android 框架）。 */
sealed interface MarkdownBlock {
    data class Heading(
        val level: Int,
        val inlines: List<MarkdownInline>,
    ) : MarkdownBlock

    data class CodeBlock(
        val language: String,
        val code: String,
    ) : MarkdownBlock

    data object ThematicBreak : MarkdownBlock

    data class BlockQuote(
        val blocks: List<MarkdownBlock>,
    ) : MarkdownBlock

    data class ListItem(
        val marker: String,
        val ordered: Boolean,
        val taskChecked: Boolean? = null,
        val indentLevel: Int = 0,
        val inlines: List<MarkdownInline>,
    ) : MarkdownBlock

    data class Table(
        val headers: List<List<MarkdownInline>>,
        val alignments: List<TableAlignment>,
        val rows: List<List<List<MarkdownInline>>>,
    ) : MarkdownBlock

    data class Collapsible(
        val summary: List<MarkdownInline>,
        val blocks: List<MarkdownBlock>,
        val initiallyOpen: Boolean = false,
    ) : MarkdownBlock

    data class DefinitionList(
        val items: List<DefinitionItem>,
    ) : MarkdownBlock

    data class Paragraph(
        val inlines: List<MarkdownInline>,
    ) : MarkdownBlock
}

/** 定义列表中的单组「术语 + 一条或多条解释」。 */
data class DefinitionItem(
    val term: List<MarkdownInline>,
    val definitions: List<List<MarkdownInline>>,
)

/** 行内 Markdown 语法树节点。 */
sealed interface MarkdownInline {
    data class Text(val value: String) : MarkdownInline
    data class CodeSpan(val code: String) : MarkdownInline
    data class Strong(val children: List<MarkdownInline>) : MarkdownInline
    data class Emphasis(val children: List<MarkdownInline>) : MarkdownInline
    data class Strikethrough(val children: List<MarkdownInline>) : MarkdownInline
    data class Highlight(val children: List<MarkdownInline>) : MarkdownInline
    data class Keycap(val key: String) : MarkdownInline
    data class Link(val label: List<MarkdownInline>, val url: String) : MarkdownInline
    data object HardBreak : MarkdownInline
}

/**
 * 聊天链接安全策略：仅放行 http/https 外链，拒绝脚本与本机文件协议，
 * 同时正确剥离中英文句末标点并保留链接内部的配对括号。
 */
object MarkdownLinkPolicy {

    private val TRAILING_PUNCTUATION = setOf(
        '.', ',', ';', ':', '!', '?', '\'', '"', ']', '}',
        '。', '，', '；', '：', '！', '？', '）', '】', '》', '」', '』', '、',
    )

    /** 校验并规整外部链接；不安全或格式非法的链接返回 null。 */
    fun sanitizeSafeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null

        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = uri.rawAuthority.orEmpty()
        if (authority.isEmpty() || uri.rawUserInfo != null || authority.contains('@')) return null
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) return null
        return trimmed
    }

    /**
     * 将正文中连续扫描到的裸网址拆分为「网址主体 + 需归还给正文的句末标点」。
     * 对包含括号的网址（如百科条目）按配对深度判断是否应保留末尾右括号。
     */
    fun splitBareUrl(candidate: String): Pair<String, String> {
        var end = candidate.length
        while (end > 0) {
            val ch = candidate[end - 1]
            if (ch in TRAILING_PUNCTUATION) {
                end--
                continue
            }
            if (ch == ')') {
                val slice = candidate.substring(0, end)
                val opens = slice.count { it == '(' }
                val closes = slice.count { it == ')' }
                if (closes > opens) {
                    end--
                    continue
                }
            }
            break
        }
        return candidate.substring(0, end) to candidate.substring(end)
    }
}
