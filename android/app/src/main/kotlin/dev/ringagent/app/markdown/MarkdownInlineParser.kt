// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.markdown

/**
 * 线性扫描的行内 Markdown 解析器。
 *
 * 相比巨型正则替换，状态扫描器能够准确处理反斜杠转义、多反引号代码段、
 * 嵌套样式（如加粗中套链接与行内代码）、下划线词内保护以及括号配对网址。
 */
object MarkdownInlineParser {

    /** CommonMark 标准 ASCII 标点集合：反斜杠后紧跟这些字符时按字面输出。 */
    private const val ESCAPABLE_ASCII_PUNCT = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
    private const val MAX_NESTING_DEPTH = 6

    /** 解析完整的行内 Markdown 节点列表。 */
    fun parse(text: String): List<MarkdownInline> {
        if (text.isEmpty()) return emptyList()
        return parseInternal(text, depth = 0)
    }

    /**
     * 仅提取纯文本中的安全 http/https 裸链接，用于用户发送的普通消息气泡，
     * 避免对用户原文做意外的格式改写，同时保留链接可点击能力。
     */
    fun parseLinksOnly(text: String): List<MarkdownInline> {
        if (text.isEmpty()) return emptyList()
        val nodes = mutableListOf<MarkdownInline>()
        val buf = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') {
                flushText(buf, nodes)
                nodes.add(MarkdownInline.HardBreak)
                i++
                continue
            }
            val bare = tryMatchBareUrl(text, i)
            if (bare != null) {
                flushText(buf, nodes)
                nodes.add(MarkdownInline.Link(listOf(MarkdownInline.Text(bare.url)), bare.url))
                i = bare.nextIndex
                continue
            }
            buf.append(text[i])
            i++
        }
        flushText(buf, nodes)
        return coalesceTextNodes(nodes)
    }

    private fun parseInternal(text: String, depth: Int): List<MarkdownInline> {
        val nodes = mutableListOf<MarkdownInline>()
        val buf = StringBuilder()
        var i = 0
        val len = text.length

        while (i < len) {
            val ch = text[i]

            // 1. 显式换行
            if (ch == '\n') {
                flushText(buf, nodes)
                nodes.add(MarkdownInline.HardBreak)
                i++
                continue
            }

            // 2. 反斜杠转义（CommonMark ASCII 标点转字面；行尾反斜杠触发硬换行；普通字符保留原样以兼容路径）
            if (ch == '\\' && i + 1 < len) {
                val next = text[i + 1]
                if (next == '\n') {
                    flushText(buf, nodes)
                    nodes.add(MarkdownInline.HardBreak)
                    i += 2
                    continue
                }
                if (next in ESCAPABLE_ASCII_PUNCT) {
                    buf.append(next)
                    i += 2
                    continue
                }
            }

            // 3. 行内代码段（支持单反引号与多反引号；内部不做转义和嵌套样式解析）
            if (ch == '`') {
                val codeMatch = tryMatchCodeSpan(text, i)
                if (codeMatch != null) {
                    flushText(buf, nodes)
                    nodes.add(MarkdownInline.CodeSpan(codeMatch.code))
                    i = codeMatch.nextIndex
                    continue
                }
            }

            // 4. Markdown 链接 [文案](链接)
            if (ch == '[' && depth < MAX_NESTING_DEPTH) {
                val linkMatch = tryMatchMarkdownLink(text, i)
                if (linkMatch != null) {
                    flushText(buf, nodes)
                    val labelInlines = parseInternal(linkMatch.label, depth + 1)
                    val safeUrl = MarkdownLinkPolicy.sanitizeSafeUrl(linkMatch.url)
                    if (safeUrl != null) {
                        nodes.add(MarkdownInline.Link(labelInlines.ifEmpty { listOf(MarkdownInline.Text(safeUrl)) }, safeUrl))
                    } else {
                        // 不安全或非法协议降级为普通文本，不构造可点击外链。
                        nodes.addAll(labelInlines)
                    }
                    i = linkMatch.nextIndex
                    continue
                }
            }

            // 5. 尖括号自动链接 <https://...> 或键盘按键 <kbd>Ctrl</kbd>
            if (ch == '<') {
                val kbd = tryMatchKbdTag(text, i)
                if (kbd != null) {
                    flushText(buf, nodes)
                    nodes.add(MarkdownInline.Keycap(kbd.key))
                    i = kbd.nextIndex
                    continue
                }
                val autoLink = tryMatchAutoLink(text, i)
                if (autoLink != null) {
                    flushText(buf, nodes)
                    nodes.add(MarkdownInline.Link(listOf(MarkdownInline.Text(autoLink.url)), autoLink.url))
                    i = autoLink.nextIndex
                    continue
                }
            }

            // 6. 正文裸网址 https://... / http://...
            if (ch == 'h' || ch == 'H') {
                val bare = tryMatchBareUrl(text, i)
                if (bare != null) {
                    flushText(buf, nodes)
                    nodes.add(MarkdownInline.Link(listOf(MarkdownInline.Text(bare.url)), bare.url))
                    i = bare.nextIndex
                    continue
                }
            }

            // 7. 删除线 ~~text~~ 与高亮 ==text==
            if (ch == '~' && i + 1 < len && text[i + 1] == '~' && depth < MAX_NESTING_DEPTH) {
                val close = findClosingDelimiter(text, i + 2, "~~", checkWordBoundary = false)
                if (close > i + 2) {
                    flushText(buf, nodes)
                    val inner = parseInternal(text.substring(i + 2, close), depth + 1)
                    nodes.add(MarkdownInline.Strikethrough(inner))
                    i = close + 2
                    continue
                }
            }
            if (ch == '=' && i + 1 < len && text[i + 1] == '=' && depth < MAX_NESTING_DEPTH) {
                val close = findClosingDelimiter(text, i + 2, "==", checkWordBoundary = false)
                if (close > i + 2) {
                    flushText(buf, nodes)
                    val inner = parseInternal(text.substring(i + 2, close), depth + 1)
                    nodes.add(MarkdownInline.Highlight(inner))
                    i = close + 2
                    continue
                }
            }

            // 8. 粗体/斜体/粗斜体（* 与 _；下划线遵循词边界保护，避免误伤 snake_case）
            if ((ch == '*' || ch == '_') && depth < MAX_NESTING_DEPTH) {
                val delimMatch = tryMatchEmphasisOrStrong(text, i, ch, depth)
                if (delimMatch != null) {
                    flushText(buf, nodes)
                    nodes.add(delimMatch.node)
                    i = delimMatch.nextIndex
                    continue
                }
            }

            buf.append(ch)
            i++
        }

        flushText(buf, nodes)
        return coalesceTextNodes(nodes)
    }

    private data class CodeSpanMatch(val code: String, val nextIndex: Int)
    private data class LinkMatch(val label: String, val url: String, val nextIndex: Int)
    private data class UrlMatch(val url: String, val nextIndex: Int)
    private data class KbdMatch(val key: String, val nextIndex: Int)
    private data class DelimMatch(val node: MarkdownInline, val nextIndex: Int)

    private fun tryMatchKbdTag(text: String, start: Int): KbdMatch? {
        if (!text.regionMatches(start, "<kbd>", 0, 5, ignoreCase = true)) return null
        val close = text.indexOf("</kbd>", startIndex = start + 5, ignoreCase = true)
        if (close <= start + 5) return null
        val content = text.substring(start + 5, close).trim()
        if (content.isEmpty() || content.contains('\n')) return null
        return KbdMatch(key = content, nextIndex = close + 6)
    }

    private fun tryMatchCodeSpan(text: String, start: Int): CodeSpanMatch? {
        var tickCount = 0
        while (start + tickCount < text.length && text[start + tickCount] == '`') {
            tickCount++
        }
        var i = start + tickCount
        while (i < text.length) {
            if (text[i] == '`') {
                var closeCount = 0
                while (i + closeCount < text.length && text[i + closeCount] == '`') {
                    closeCount++
                }
                if (closeCount == tickCount) {
                    var content = text.substring(start + tickCount, i).replace('\n', ' ')
                    if (content.length >= 2 && content.startsWith(' ') && content.endsWith(' ') && content.any { it != ' ' }) {
                        content = content.substring(1, content.length - 1)
                    }
                    return CodeSpanMatch(content, i + closeCount)
                }
                i += closeCount
                continue
            }
            i++
        }
        return null
    }

    private fun tryMatchMarkdownLink(text: String, start: Int): LinkMatch? {
        // 扫描 [label]：跳过转义字符与代码段，并配对内部方括号。
        var i = start + 1
        var bracketDepth = 1
        while (i < text.length && bracketDepth > 0) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length -> i += 2
                c == '`' -> {
                    val span = tryMatchCodeSpan(text, i)
                    i = span?.nextIndex ?: (i + 1)
                }
                c == '[' -> {
                    bracketDepth++
                    i++
                }
                c == ']' -> {
                    bracketDepth--
                    if (bracketDepth == 0) break
                    i++
                }
                c == '\n' -> return null
                else -> i++
            }
        }
        if (bracketDepth != 0 || i + 1 >= text.length || text[i + 1] != '(') return null

        val label = text.substring(start + 1, i)
        var j = i + 2
        while (j < text.length && text[j] == ' ') j++
        if (j >= text.length) return null

        // 支持 <https://...> 或普通括号配对目的地，以及可选的 "title" 标题片段。
        val rawUrl: String
        if (text[j] == '<') {
            val closeAngle = text.indexOf('>', j + 1)
            if (closeAngle < 0) return null
            rawUrl = text.substring(j + 1, closeAngle)
            j = closeAngle + 1
        } else {
            val urlStart = j
            var parenDepth = 0
            while (j < text.length) {
                val c = text[j]
                if (c == '\\' && j + 1 < text.length) {
                    j += 2
                    continue
                }
                if (c == '(') {
                    parenDepth++
                    j++
                    continue
                }
                if (c == ')') {
                    if (parenDepth == 0) break
                    parenDepth--
                    j++
                    continue
                }
                if (c.isWhitespace()) break
                j++
            }
            rawUrl = text.substring(urlStart, j)
        }

        // 跳过可选标题并定位闭合右括号。
        while (j < text.length && text[j] == ' ') j++
        if (j < text.length && (text[j] == '"' || text[j] == '\'')) {
            val quote = text[j]
            j++
            while (j < text.length && text[j] != quote) {
                if (text[j] == '\\' && j + 1 < text.length) j += 2 else j++
            }
            if (j >= text.length) return null
            j++
            while (j < text.length && text[j] == ' ') j++
        }
        if (j >= text.length || text[j] != ')') return null

        return LinkMatch(label = label, url = rawUrl, nextIndex = j + 1)
    }

    private fun tryMatchAutoLink(text: String, start: Int): UrlMatch? {
        val close = text.indexOf('>', start + 1)
        if (close <= start + 1) return null
        val candidate = text.substring(start + 1, close)
        val safeUrl = MarkdownLinkPolicy.sanitizeSafeUrl(candidate) ?: return null
        return UrlMatch(url = safeUrl, nextIndex = close + 1)
    }

    private fun tryMatchBareUrl(text: String, start: Int): UrlMatch? {
        // 仅允许在行首或非字母数字边界后启动裸网址识别，防止从单词中间截断。
        if (start > 0 && isAsciiWordChar(text[start - 1])) return null
        val tail = text.substring(start)
        if (!tail.startsWith("https://", ignoreCase = true) && !tail.startsWith("http://", ignoreCase = true)) {
            return null
        }
        var end = start
        while (end < text.length) {
            val c = text[end]
            if (c.isWhitespace() || c == '<' || c == '>' || c == '"' || c == '\'' || isBareUrlStopPunctuation(c)) {
                break
            }
            end++
        }
        val raw = text.substring(start, end)
        val (urlPart, _) = MarkdownLinkPolicy.splitBareUrl(raw)
        val safeUrl = MarkdownLinkPolicy.sanitizeSafeUrl(urlPart) ?: return null
        return UrlMatch(url = safeUrl, nextIndex = start + urlPart.length)
    }

    private fun tryMatchEmphasisOrStrong(
        text: String,
        start: Int,
        markerChar: Char,
        depth: Int,
    ): DelimMatch? {
        val isUnderscore = markerChar == '_'
        if (isUnderscore && start > 0 && isUnderscoreBoundaryChar(text[start - 1])) {
            return null
        }

        // 按 3 -> 2 -> 1 长度优先尝试，保证 ***粗斜体*** 正确嵌套。
        val runLen = countRun(text, start, markerChar)
        val candidates = buildList {
            if (runLen >= 3) add(3)
            if (runLen >= 2) add(2)
            if (runLen >= 1) add(1)
        }

        for (delimLen in candidates) {
            val delim = markerChar.toString().repeat(delimLen)
            val contentStart = start + delimLen
            if (contentStart >= text.length || text[contentStart].isWhitespace()) continue
            val close = findClosingDelimiter(text, contentStart, delim, checkWordBoundary = isUnderscore)
            if (close > contentStart) {
                if (text[close - 1].isWhitespace()) continue
                val inner = parseInternal(text.substring(contentStart, close), depth + 1)
                val node: MarkdownInline = when (delimLen) {
                    3 -> MarkdownInline.Strong(listOf(MarkdownInline.Emphasis(inner)))
                    2 -> MarkdownInline.Strong(inner)
                    else -> MarkdownInline.Emphasis(inner)
                }
                return DelimMatch(node = node, nextIndex = close + delimLen)
            }
        }
        return null
    }

    private fun findClosingDelimiter(
        text: String,
        fromIndex: Int,
        delim: String,
        checkWordBoundary: Boolean,
    ): Int {
        val dLen = delim.length
        var i = fromIndex
        while (i <= text.length - dLen) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                i += 2
                continue
            }
            if (c == '`') {
                val span = tryMatchCodeSpan(text, i)
                i = span?.nextIndex ?: (i + 1)
                continue
            }
            if (text.regionMatches(i, delim, 0, dLen)) {
                val after = i + dLen
                val boundaryOk = !checkWordBoundary || after >= text.length || !isUnderscoreBoundaryChar(text[after])
                if (boundaryOk && i > fromIndex && !text[i - 1].isWhitespace()) {
                    return i
                }
            }
            i++
        }
        return -1
    }

    private fun countRun(text: String, start: Int, ch: Char): Int {
        var n = 0
        while (start + n < text.length && text[start + n] == ch) n++
        return n
    }

    private fun isAsciiWordChar(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9'

    /** 下划线强调的词内保护字符：含字母数字与下划线本身，避免 my__var__name 退化匹配内部 _var_。 */
    private fun isUnderscoreBoundaryChar(ch: Char): Boolean =
        ch == '_' || isAsciiWordChar(ch)

    /** 裸网址扫描遇到中文/全角标点或引号时立即终止，防止把中文句读吸进链接里。 */
    private fun isBareUrlStopPunctuation(ch: Char): Boolean =
        ch in "　，。！？；：、（）【】《》「」『』“”‘’"

    private fun flushText(buf: StringBuilder, out: MutableList<MarkdownInline>) {
        if (buf.isNotEmpty()) {
            out.add(MarkdownInline.Text(buf.toString()))
            buf.clear()
        }
    }

    private fun coalesceTextNodes(nodes: List<MarkdownInline>): List<MarkdownInline> {
        if (nodes.size <= 1) return nodes
        val merged = ArrayList<MarkdownInline>(nodes.size)
        for (node in nodes) {
            val last = merged.lastOrNull()
            if (last is MarkdownInline.Text && node is MarkdownInline.Text) {
                merged[merged.lastIndex] = MarkdownInline.Text(last.value + node.value)
            } else {
                merged.add(node)
            }
        }
        return merged
    }
}
