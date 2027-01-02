// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.markdown

/**
 * 纯 Kotlin 块级 Markdown 语法树解析器。
 *
 * 完整支持：标题、围栏代码块（``` / ~~~）、表格（对齐与转义管道符）、分割线、
 * `<details><summary>` 折叠块（支持嵌套 Markdown）、定义列表（Term / : Definition）、
 * 多行与嵌套引用块、无序/有序/任务列表以及段落。
 */
object MarkdownParser {

    private val HEADING_REGEX = Regex("^(#{1,6})(?:\\s+(.*?))?\\s*#*$")
    private val TASK_ITEM_REGEX = Regex("^(\\s*)[-*+•]\\s+\\[([ xX])]\\s+(.*)$")
    private val BULLET_ITEM_REGEX = Regex("^(\\s*)[-*+•]\\s+(.*)$")
    private val ORDERED_ITEM_REGEX = Regex("^(\\s*)(\\d+[.)])\\s+(.*)$")
    private val TABLE_SEP_CELL_REGEX = Regex("^:?-{1,}:?$")
    private val DETAILS_OPEN_REGEX = Regex("^<details(?:\\s+([^>]*))?>$", RegexOption.IGNORE_CASE)
    private val DETAILS_CLOSE_REGEX = Regex("^</details>$", RegexOption.IGNORE_CASE)
    private val SUMMARY_INLINE_REGEX = Regex("^<summary>(.*?)</summary>(.*)$", RegexOption.IGNORE_CASE)
    private val DEF_LINE_REGEX = Regex("^ {0,3}:[ \\t]+(.*)$")

    /** 将原始 Markdown 文本解析为块级节点列表。 */
    fun parse(raw: String): List<MarkdownBlock> {
        if (raw.isEmpty()) return emptyList()
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        return parseLines(normalized.split('\n'))
    }

    private fun parseLines(lines: List<String>): List<MarkdownBlock> {
        val result = mutableListOf<MarkdownBlock>()
        val paragraphLines = mutableListOf<String>()
        var i = 0

        fun flushParagraph() {
            if (paragraphLines.isEmpty()) return
            val joined = paragraphLines.joinToString("\n").trimEnd()
            paragraphLines.clear()
            if (joined.isNotBlank()) {
                result.add(MarkdownBlock.Paragraph(MarkdownInlineParser.parse(joined)))
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // 1. 空行结束当前段落
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            // 2. 围栏代码块（``` 或 ~~~）
            val fence = matchFenceOpen(line)
            if (fence != null) {
                flushParagraph()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !isFenceClose(lines[i], fence.char, fence.length)) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                result.add(MarkdownBlock.CodeBlock(fence.language, codeLines.joinToString("\n")))
                continue
            }

            // 3. HTML 折叠块 <details> ... </details>
            val detailsOpen = DETAILS_OPEN_REGEX.matchEntire(trimmed)
            if (detailsOpen != null) {
                flushParagraph()
                val parsedDetails = parseDetailsBlock(lines, i, detailsOpen.groupValues[1])
                result.add(parsedDetails.block)
                i = parsedDetails.nextIndex
                continue
            }

            // 4. 分割线（--- / *** / ___，优先于无序列表判定，避免 - - - 被误判为列表）
            if (isThematicBreak(line)) {
                flushParagraph()
                result.add(MarkdownBlock.ThematicBreak)
                i++
                continue
            }

            // 5. ATX 标题（# ~ ######）
            val headingMatch = matchHeading(line)
            if (headingMatch != null) {
                flushParagraph()
                result.add(headingMatch)
                i++
                continue
            }

            // 6. GFM 表格（当前行是表头，下一行是有效对齐分隔行）
            if (i + 1 < lines.size) {
                val alignments = parseTableSeparator(lines[i + 1], expectedPipeRequired = !lines[i].contains('|'))
                if (alignments != null && isValidTableHeader(lines[i], alignments.size)) {
                    flushParagraph()
                    val parsedTable = parseTableBlock(lines, i, alignments)
                    result.add(parsedTable.block)
                    i = parsedTable.nextIndex
                    continue
                }
            }

            // 7. 定义列表（Term 紧跟 `: Definition`，支持连续多组及同一术语多条定义）
            if (isDefinitionListStart(lines, i)) {
                flushParagraph()
                val parsedDef = parseDefinitionList(lines, i)
                result.add(parsedDef.block)
                i = parsedDef.nextIndex
                continue
            }

            // 8. 引用块（合并连续 > 行并递归解析内部块级结构）
            if (isBlockQuoteLine(line)) {
                flushParagraph()
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && isBlockQuoteLine(lines[i])) {
                    quoteLines.add(stripQuotePrefix(lines[i]))
                    i++
                }
                val innerBlocks = parseLines(quoteLines)
                if (innerBlocks.isNotEmpty()) {
                    result.add(MarkdownBlock.BlockQuote(innerBlocks))
                }
                continue
            }

            // 9. 任务列表 / 无序列表 / 有序列表
            val listItem = matchListItem(line)
            if (listItem != null) {
                flushParagraph()
                result.add(listItem)
                i++
                continue
            }

            // 10. 普通段落行
            paragraphLines.add(line)
            i++
        }

        flushParagraph()
        return result
    }

    private data class FenceOpen(val char: Char, val length: Int, val language: String)
    private data class ParsedBlock<T : MarkdownBlock>(val block: T, val nextIndex: Int)

    private fun matchFenceOpen(line: String): FenceOpen? {
        val leadingSpaces = line.takeWhile { it == ' ' }.length
        if (leadingSpaces > 3) return null
        val rest = line.substring(leadingSpaces)
        if (rest.length < 3) return null
        val ch = rest[0]
        if (ch != '`' && ch != '~') return null
        val runLen = rest.takeWhile { it == ch }.length
        if (runLen < 3) return null
        val info = rest.substring(runLen).trim()
        // 反引号围栏的语言标识中不能再包含反引号（否则属于行内代码段）。
        if (ch == '`' && info.contains('`')) return null
        return FenceOpen(char = ch, length = runLen, language = info.substringBefore(' '))
    }

    private fun isFenceClose(line: String, fenceChar: Char, minLength: Int): Boolean {
        val leadingSpaces = line.takeWhile { it == ' ' }.length
        if (leadingSpaces > 3) return false
        val rest = line.substring(leadingSpaces).trimEnd()
        return rest.length >= minLength && rest.all { it == fenceChar }
    }

    private fun isThematicBreak(line: String): Boolean {
        val leadingSpaces = line.takeWhile { it == ' ' }.length
        if (leadingSpaces > 3) return false
        val stripped = line.substring(leadingSpaces).filterNot { it == ' ' || it == '\t' }
        if (stripped.length < 3) return false
        val marker = stripped[0]
        return (marker == '-' || marker == '*' || marker == '_') && stripped.all { it == marker }
    }

    private fun matchHeading(line: String): MarkdownBlock.Heading? {
        val leadingSpaces = line.takeWhile { it == ' ' }.length
        if (leadingSpaces > 3) return null
        val rest = line.substring(leadingSpaces)
        if (!rest.startsWith('#')) return null
        val match = HEADING_REGEX.matchEntire(rest) ?: return null
        val hashes = match.groupValues[1]
        // 紧跟非空白字符的 #foo（如标签）不是标题。
        if (rest.length > hashes.length && !rest[hashes.length].isWhitespace()) return null
        val rawTitle = match.groupValues[2].trim()
        if (rawTitle.isEmpty()) return null
        return MarkdownBlock.Heading(
            level = hashes.length,
            inlines = MarkdownInlineParser.parse(rawTitle),
        )
    }

    private fun isBlockQuoteLine(line: String): Boolean {
        val leadingSpaces = line.takeWhile { it == ' ' }.length
        if (leadingSpaces > 3) return false
        return line.substring(leadingSpaces).startsWith('>')
    }

    private fun stripQuotePrefix(line: String): String {
        val idx = line.indexOf('>')
        val after = line.substring(idx + 1)
        return if (after.startsWith(' ')) after.substring(1) else after
    }

    private fun matchListItem(line: String): MarkdownBlock.ListItem? {
        TASK_ITEM_REGEX.matchEntire(line)?.let { m ->
            val indent = m.groupValues[1].length / 2
            val checked = m.groupValues[2].equals("x", ignoreCase = true)
            return MarkdownBlock.ListItem(
                marker = if (checked) "☑" else "☐",
                ordered = false,
                taskChecked = checked,
                indentLevel = indent,
                inlines = MarkdownInlineParser.parse(m.groupValues[3]),
            )
        }
        BULLET_ITEM_REGEX.matchEntire(line)?.let { m ->
            val indent = m.groupValues[1].length / 2
            return MarkdownBlock.ListItem(
                marker = "•",
                ordered = false,
                indentLevel = indent,
                inlines = MarkdownInlineParser.parse(m.groupValues[2]),
            )
        }
        ORDERED_ITEM_REGEX.matchEntire(line)?.let { m ->
            val indent = m.groupValues[1].length / 2
            return MarkdownBlock.ListItem(
                marker = m.groupValues[2],
                ordered = true,
                indentLevel = indent,
                inlines = MarkdownInlineParser.parse(m.groupValues[3]),
            )
        }
        return null
    }

    private fun parseDetailsBlock(
        lines: List<String>,
        startIndex: Int,
        attrs: String,
    ): ParsedBlock<MarkdownBlock.Collapsible> {
        val initiallyOpen = Regex("\\bopen\\b", RegexOption.IGNORE_CASE).containsMatchIn(attrs)
        val innerLines = mutableListOf<String>()
        var depth = 1
        var i = startIndex + 1
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (DETAILS_OPEN_REGEX.matches(trimmed)) {
                depth++
                innerLines.add(lines[i])
            } else if (DETAILS_CLOSE_REGEX.matches(trimmed)) {
                depth--
                if (depth == 0) {
                    i++
                    break
                }
                innerLines.add(lines[i])
            } else {
                innerLines.add(lines[i])
            }
            i++
        }

        // 从折叠块头部提取 <summary>...</summary>（支持单行与多行）。
        var summaryText = "展开详情"
        val bodyLines = mutableListOf<String>()
        var idx = 0
        while (idx < innerLines.size && innerLines[idx].isBlank()) idx++

        if (idx < innerLines.size) {
            val firstTrimmed = innerLines[idx].trim()
            val singleLineSummary = SUMMARY_INLINE_REGEX.matchEntire(firstTrimmed)
            if (singleLineSummary != null) {
                summaryText = singleLineSummary.groupValues[1].trim().ifEmpty { "展开详情" }
                val trailing = singleLineSummary.groupValues[2].trim()
                if (trailing.isNotEmpty()) bodyLines.add(trailing)
                idx++
            } else if (firstTrimmed.startsWith("<summary>", ignoreCase = true)) {
                val sumBuf = StringBuilder(firstTrimmed.substring("<summary>".length).trim())
                idx++
                while (idx < innerLines.size) {
                    val current = innerLines[idx]
                    val closePos = current.indexOf("</summary>", ignoreCase = true)
                    if (closePos >= 0) {
                        val before = current.substring(0, closePos).trim()
                        if (before.isNotEmpty()) {
                            if (sumBuf.isNotEmpty()) sumBuf.append(' ')
                            sumBuf.append(before)
                        }
                        val after = current.substring(closePos + "</summary>".length).trim()
                        if (after.isNotEmpty()) bodyLines.add(after)
                        idx++
                        break
                    } else {
                        val part = current.trim()
                        if (part.isNotEmpty()) {
                            if (sumBuf.isNotEmpty()) sumBuf.append(' ')
                            sumBuf.append(part)
                        }
                        idx++
                    }
                }
                summaryText = sumBuf.toString().trim().ifEmpty { "展开详情" }
            }
        }
        while (idx < innerLines.size) {
            bodyLines.add(innerLines[idx])
            idx++
        }

        val block = MarkdownBlock.Collapsible(
            summary = MarkdownInlineParser.parse(summaryText),
            blocks = parseLines(bodyLines),
            initiallyOpen = initiallyOpen,
        )
        return ParsedBlock(block, i)
    }

    private fun isValidTableHeader(headerLine: String, expectedCols: Int): Boolean {
        if (!headerLine.contains('|')) return false
        val cells = splitTableRow(headerLine)
        return cells.size == expectedCols && cells.isNotEmpty()
    }

    private fun parseTableSeparator(line: String, expectedPipeRequired: Boolean): List<TableAlignment>? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        if (expectedPipeRequired && !trimmed.contains('|')) return null
        if (!trimmed.contains('|') && !trimmed.contains('-')) return null
        val cells = splitTableRow(trimmed)
        if (cells.isEmpty()) return null
        val alignments = mutableListOf<TableAlignment>()
        for (cell in cells) {
            val c = cell.trim()
            if (!TABLE_SEP_CELL_REGEX.matches(c)) return null
            val left = c.startsWith(':')
            val right = c.endsWith(':')
            alignments.add(
                when {
                    left && right -> TableAlignment.CENTER
                    right -> TableAlignment.RIGHT
                    else -> TableAlignment.LEFT
                }
            )
        }
        return alignments
    }

    private fun parseTableBlock(
        lines: List<String>,
        startIndex: Int,
        alignments: List<TableAlignment>,
    ): ParsedBlock<MarkdownBlock.Table> {
        val colCount = alignments.size
        val headers = normalizeRowCells(splitTableRow(lines[startIndex]), colCount)
            .map { MarkdownInlineParser.parse(it) }
        val rows = mutableListOf<List<List<MarkdownInline>>>()
        var i = startIndex + 2
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || !line.contains('|')) break
            if (matchFenceOpen(line) != null || isThematicBreak(line) || matchHeading(line) != null) break
            if (DETAILS_OPEN_REGEX.matches(trimmed) || isBlockQuoteLine(line)) break
            val cells = normalizeRowCells(splitTableRow(line), colCount)
            rows.add(cells.map { MarkdownInlineParser.parse(it) })
            i++
        }
        return ParsedBlock(
            block = MarkdownBlock.Table(headers = headers, alignments = alignments, rows = rows),
            nextIndex = i,
        )
    }

    /**
     * 按 GFM 规则拆分表格单元格：
     * 尊重 `\|` 转义管道符与反引号代码段内部的 `|`，不把单元格内竖线误拆成多列。
     */
    internal fun splitTableRow(line: String): List<String> {
        val trimmed = line.trim()
        val cells = mutableListOf<String>()
        val buf = StringBuilder()
        var i = 0
        val start = if (trimmed.startsWith('|')) 1 else 0
        // 仅当末尾竖线不是转义的 `\|` 时才剥离行尾竖线。
        val end = if (trimmed.endsWith('|') && !isEscapedChar(trimmed, trimmed.length - 1)) {
            trimmed.length - 1
        } else {
            trimmed.length
        }
        i = start
        var inCodeSpanTicks = 0
        while (i < end) {
            val c = trimmed[i]
            if (c == '\\' && i + 1 < end && trimmed[i + 1] == '|') {
                // 按 GFM 表格规范，表格行中的 `\|` 在行内解析前即还原为字面 `|`。
                buf.append('|')
                i += 2
                continue
            }
            if (c == '`') {
                var ticks = 0
                while (i + ticks < end && trimmed[i + ticks] == '`') ticks++
                if (inCodeSpanTicks == 0) {
                    inCodeSpanTicks = ticks
                } else if (inCodeSpanTicks == ticks) {
                    inCodeSpanTicks = 0
                }
                buf.append(trimmed.substring(i, i + ticks))
                i += ticks
                continue
            }
            if (c == '|' && inCodeSpanTicks == 0) {
                cells.add(buf.toString().trim())
                buf.clear()
                i++
                continue
            }
            buf.append(c)
            i++
        }
        cells.add(buf.toString().trim())
        return cells
    }

    private fun isEscapedChar(text: String, index: Int): Boolean {
        var backslashes = 0
        var j = index - 1
        while (j >= 0 && text[j] == '\\') {
            backslashes++
            j--
        }
        return backslashes % 2 == 1
    }

    private fun normalizeRowCells(cells: List<String>, colCount: Int): List<String> {
        if (cells.size == colCount) return cells
        return List(colCount) { idx -> cells.getOrElse(idx) { "" } }
    }

    private fun isDefinitionListStart(lines: List<String>, index: Int): Boolean {
        val termLine = lines[index]
        if (termLine.isBlank()) return false
        if (isNonTermBlockStarter(termLine)) return false
        if (DEF_LINE_REGEX.matches(termLine)) return false
        val nextDefIdx = findNextDefinitionLineIndex(lines, index)
        return nextDefIdx != null
    }

    private fun findNextDefinitionLineIndex(lines: List<String>, termIndex: Int): Int? {
        if (termIndex + 1 < lines.size && DEF_LINE_REGEX.matches(lines[termIndex + 1])) {
            return termIndex + 1
        }
        // 允许术语与 `: 定义` 之间隔一行空行（Pandoc / PHP Markdown Extra 写法）。
        if (termIndex + 2 < lines.size && lines[termIndex + 1].isBlank() && DEF_LINE_REGEX.matches(lines[termIndex + 2])) {
            return termIndex + 2
        }
        return null
    }

    private fun isNonTermBlockStarter(line: String): Boolean {
        val trimmed = line.trim()
        return matchFenceOpen(line) != null ||
            DETAILS_OPEN_REGEX.matches(trimmed) ||
            isThematicBreak(line) ||
            matchHeading(line) != null ||
            isBlockQuoteLine(line) ||
            matchListItem(line) != null
    }

    private fun parseDefinitionList(
        lines: List<String>,
        startIndex: Int,
    ): ParsedBlock<MarkdownBlock.DefinitionList> {
        val items = mutableListOf<DefinitionItem>()
        var i = startIndex

        while (i < lines.size && isDefinitionListStart(lines, i)) {
            val termText = lines[i].trim()
            val defIdx = findNextDefinitionLineIndex(lines, i) ?: break
            i = defIdx
            val definitions = mutableListOf<List<MarkdownInline>>()

            while (i < lines.size) {
                val defMatch = DEF_LINE_REGEX.matchEntire(lines[i]) ?: break
                val defBuf = StringBuilder(defMatch.groupValues[1].trim())
                i++
                // 吸收紧随其后的缩进续行（至少 2 个空格或制表符）。
                while (i < lines.size && lines[i].isNotBlank() &&
                    (lines[i].startsWith("  ") || lines[i].startsWith("\t")) &&
                    !DEF_LINE_REGEX.matches(lines[i])
                ) {
                    defBuf.append('\n').append(lines[i].trim())
                    i++
                }
                definitions.add(MarkdownInlineParser.parse(defBuf.toString()))
                // 允许同一术语的多条定义之间隔一行空行。
                if (i + 1 < lines.size && lines[i].isBlank() && DEF_LINE_REGEX.matches(lines[i + 1])) {
                    i++
                }
            }

            if (definitions.isNotEmpty()) {
                items.add(
                    DefinitionItem(
                        term = MarkdownInlineParser.parse(termText),
                        definitions = definitions,
                    )
                )
            }

            // 若空行后紧跟下一组术语定义，则合并到同一个 DefinitionList 块内。
            if (i + 1 < lines.size && lines[i].isBlank() && isDefinitionListStart(lines, i + 1)) {
                i++
            }
        }

        return ParsedBlock(MarkdownBlock.DefinitionList(items), i)
    }
}
