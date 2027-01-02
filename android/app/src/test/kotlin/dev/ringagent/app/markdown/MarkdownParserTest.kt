// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    private fun plainText(inlines: List<MarkdownInline>): String = buildString {
        fun visit(nodes: List<MarkdownInline>) {
            for (n in nodes) {
                when (n) {
                    is MarkdownInline.Text -> append(n.value)
                    is MarkdownInline.CodeSpan -> append(n.code)
                    is MarkdownInline.Strong -> visit(n.children)
                    is MarkdownInline.Emphasis -> visit(n.children)
                    is MarkdownInline.Strikethrough -> visit(n.children)
                    is MarkdownInline.Highlight -> visit(n.children)
                    is MarkdownInline.Keycap -> append(n.key)
                    is MarkdownInline.Link -> visit(n.label)
                    is MarkdownInline.HardBreak -> append('\n')
                }
            }
        }
        visit(inlines)
    }

    @Test
    fun parsesGfmTableWithAlignmentsAndInlineFormatting() {
        val md = """
            | 通道 | 状态 | 延迟 |
            | :--- | :---: | ---: |
            | 聊天 | **正常** | `12ms` |
            | 文件 | [文档](https://example.com) | 34ms |
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertEquals(1, blocks.size)
        val table = blocks.single() as MarkdownBlock.Table
        assertEquals(listOf(TableAlignment.LEFT, TableAlignment.CENTER, TableAlignment.RIGHT), table.alignments)
        assertEquals(listOf("通道", "状态", "延迟"), table.headers.map(::plainText))
        assertEquals(2, table.rows.size)
        assertEquals(listOf("聊天", "正常", "12ms"), table.rows[0].map(::plainText))
        assertTrue(table.rows[0][1].single() is MarkdownInline.Strong)
        assertTrue(table.rows[0][2].single() is MarkdownInline.CodeSpan)
        val link = table.rows[1][1].single() as MarkdownInline.Link
        assertEquals("https://example.com", link.url)
    }

    @Test
    fun tablePreservesEscapedPipesAndCodeSpanPipes() {
        val md = """
            | 表达式 | 说明 |
            | --- | --- |
            | a \| b | 逻辑或 |
            | `x | y` | 代码内竖线 |
        """.trimIndent()

        val table = MarkdownParser.parse(md).single() as MarkdownBlock.Table
        assertEquals(2, table.rows.size)
        assertEquals("a | b", plainText(table.rows[0][0]))
        assertEquals("逻辑或", plainText(table.rows[0][1]))
        assertEquals("x | y", plainText(table.rows[1][0]))
        assertEquals("代码内竖线", plainText(table.rows[1][1]))
    }

    @Test
    fun tableWithoutOuterPipesAndUnevenColumnsNormalizesCleanly() {
        val md = """
            项目 | 结果 | 备注
            --- | :---: | ---
            A | 通过
            B | 通过 | 完整 | 多余列
        """.trimIndent()

        val table = MarkdownParser.parse(md).single() as MarkdownBlock.Table
        assertEquals(3, table.headers.size)
        assertEquals(listOf("A", "通过", ""), table.rows[0].map(::plainText))
        assertEquals(listOf("B", "通过", "完整"), table.rows[1].map(::plainText))
    }

    @Test
    fun parsesAllHorizontalRuleVariantsWithoutConfusingLists() {
        val md = """
            第一段
            ---
            ***
            ___
            - - -
            - 列表项
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertEquals(6, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        assertTrue(blocks[1] is MarkdownBlock.ThematicBreak)
        assertTrue(blocks[2] is MarkdownBlock.ThematicBreak)
        assertTrue(blocks[3] is MarkdownBlock.ThematicBreak)
        assertTrue(blocks[4] is MarkdownBlock.ThematicBreak)
        val item = blocks[5] as MarkdownBlock.ListItem
        assertEquals("列表项", plainText(item.inlines))
    }

    @Test
    fun parsesDetailsCollapsibleBlockWithNestedMarkdown() {
        val md = """
            <details>
            <summary>点击查看**详情**</summary>

            - 条目一
            - 条目二

            | 列1 | 列2 |
            | --- | --- |
            | 值1 | 值2 |
            </details>
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertEquals(1, blocks.size)
        val details = blocks.single() as MarkdownBlock.Collapsible
        assertFalse(details.initiallyOpen)
        assertEquals("点击查看详情", plainText(details.summary))
        assertEquals(3, details.blocks.size)
        assertTrue(details.blocks[0] is MarkdownBlock.ListItem)
        assertTrue(details.blocks[1] is MarkdownBlock.ListItem)
        assertTrue(details.blocks[2] is MarkdownBlock.Table)
    }

    @Test
    fun parsesOpenAttributeMultiLineSummaryNestedAndStreamingDetails() {
        val md = """
            <details open>
            <summary>
            外层标题
            </summary>
            <details>
            <summary>内层标题</summary>
            内层正文
            </details>
            </details>
        """.trimIndent()

        val outer = MarkdownParser.parse(md).single() as MarkdownBlock.Collapsible
        assertTrue(outer.initiallyOpen)
        assertEquals("外层标题", plainText(outer.summary))
        val inner = outer.blocks.single() as MarkdownBlock.Collapsible
        assertFalse(inner.initiallyOpen)
        assertEquals("内层标题", plainText(inner.summary))
        assertEquals("内层正文", plainText((inner.blocks.single() as MarkdownBlock.Paragraph).inlines))

        val streaming = MarkdownParser.parse("<details>\n<summary>流式块</summary>\n尚未闭合的正文")
        val partial = streaming.single() as MarkdownBlock.Collapsible
        assertEquals("流式块", plainText(partial.summary))
        assertEquals("尚未闭合的正文", plainText((partial.blocks.single() as MarkdownBlock.Paragraph).inlines))
    }

    @Test
    fun detailsWithoutSummaryUsesNeutralDefaultTitle() {
        val md = "<details>\n隐藏内容\n</details>"
        val details = MarkdownParser.parse(md).single() as MarkdownBlock.Collapsible
        assertEquals("展开详情", plainText(details.summary))
        assertEquals("隐藏内容", plainText((details.blocks.single() as MarkdownBlock.Paragraph).inlines))
    }

    @Test
    fun parsesDefinitionListWithMultipleTermsDefinitionsAndContinuations() {
        val md = """
            **Nexus**
            : 面向 Android 的开源伴侣应用
              支持实时对话与语音交互
            : 提供跨机型适配的灵动岛体验

            Noise XX
            : 端到端加密握手协议
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertEquals(1, blocks.size)
        val defList = blocks.single() as MarkdownBlock.DefinitionList
        assertEquals(2, defList.items.size)
        assertEquals("Nexus", plainText(defList.items[0].term))
        assertEquals(2, defList.items[0].definitions.size)
        assertEquals(
            "面向 Android 的开源伴侣应用\n支持实时对话与语音交互",
            plainText(defList.items[0].definitions[0]),
        )
        assertEquals("提供跨机型适配的灵动岛体验", plainText(defList.items[0].definitions[1]))
        assertEquals("Noise XX", plainText(defList.items[1].term))
        assertEquals("端到端加密握手协议", plainText(defList.items[1].definitions.single()))
    }

    @Test
    fun normalColonTextIsNotMisparsedAsDefinitionList() {
        val md = "时间: 16:45\n状态: 已连接"
        val blocks = MarkdownParser.parse(md)
        assertEquals(1, blocks.size)
        assertTrue(blocks.single() is MarkdownBlock.Paragraph)
    }

    @Test
    fun parsesMultiLineAndNestedBlockQuotes() {
        val md = """
            > 第一行引用
            > > 嵌套引用
            > - 引用内列表
        """.trimIndent()

        val quote = MarkdownParser.parse(md).single() as MarkdownBlock.BlockQuote
        assertEquals(3, quote.blocks.size)
        assertTrue(quote.blocks[0] is MarkdownBlock.Paragraph)
        assertTrue(quote.blocks[1] is MarkdownBlock.BlockQuote)
        assertTrue(quote.blocks[2] is MarkdownBlock.ListItem)
    }

    @Test
    fun parsesHeadingsTaskListsOrderedListsAndFencedCodeBlocks() {
        val md = """
            ## 小节标题 ##
            #标签不是标题
            - [x] 已完成任务
            - [ ] 待完成任务
              1. 缩进有序项
            ~~~kotlin
            val a = "```"
            ~~~
        """.trimIndent()

        val blocks = MarkdownParser.parse(md)
        assertEquals(6, blocks.size)
        val heading = blocks[0] as MarkdownBlock.Heading
        assertEquals(2, heading.level)
        assertEquals("小节标题", plainText(heading.inlines))

        val hashtag = blocks[1] as MarkdownBlock.Paragraph
        assertEquals("#标签不是标题", plainText(hashtag.inlines))

        val doneTask = blocks[2] as MarkdownBlock.ListItem
        assertEquals(true, doneTask.taskChecked)
        val todoTask = blocks[3] as MarkdownBlock.ListItem
        assertEquals(false, todoTask.taskChecked)

        val nestedOrdered = blocks[4] as MarkdownBlock.ListItem
        assertTrue(nestedOrdered.ordered)
        assertEquals(1, nestedOrdered.indentLevel)

        val code = blocks[5] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val a = \"```\"", code.code)
    }
}
