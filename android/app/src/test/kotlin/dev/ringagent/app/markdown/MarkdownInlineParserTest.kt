// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownInlineParserTest {

    @Test
    fun backslashEscapesCommonMarkPunctuationAndPreservesNonPunctuation() {
        val nodes = MarkdownInlineParser.parse("""\*斜体\* \*\*粗体\*\* \[文案\]\(example.com\) \`code\` \| \\""")
        assertEquals(1, nodes.size)
        assertEquals(
            MarkdownInline.Text("""*斜体* **粗体** [文案](example.com) `code` | \"""),
            nodes.single(),
        )

        // 转义左方括号后，不会把 [文案](https://...) 误解析成以“文案”为标签的 Markdown 链接。
        val escapedLink = MarkdownInlineParser.parse("""\[文案\](https://example.com)""")
        assertTrue(escapedLink.first() is MarkdownInline.Text)
        assertEquals("[文案](", (escapedLink.first() as MarkdownInline.Text).value)

        // 非标点字符前的反斜杠（例如 Windows 路径）必须原样保留。
        val winPath = MarkdownInlineParser.parse("""路径 C:\Users\demo\notes.md""")
        assertEquals(listOf(MarkdownInline.Text("""路径 C:\Users\demo\notes.md""")), winPath)
    }

    @Test
    fun codeSpanIgnoresBackslashEscapesAndNestedMarkup() {
        val nodes = MarkdownInlineParser.parse("""行内 `\*not_escaped\* **raw**` 与 ``包含 `反引号` 文本``""")
        assertEquals(4, nodes.size)
        assertEquals(MarkdownInline.Text("行内 "), nodes[0])
        assertEquals(MarkdownInline.CodeSpan("""\*not_escaped\* **raw**"""), nodes[1])
        assertEquals(MarkdownInline.Text(" 与 "), nodes[2])
        assertEquals(MarkdownInline.CodeSpan("包含 `反引号` 文本"), nodes[3])
    }

    @Test
    fun parsesMarkdownLinksWithFormattedLabelsAndBalancedParentheses() {
        val nodes = MarkdownInlineParser.parse(
            """查看 [**Kotlin** 词条](https://en.wikipedia.org/wiki/Kotlin_(programming_language) "Wiki")""",
        )
        assertEquals(2, nodes.size)
        assertEquals(MarkdownInline.Text("查看 "), nodes[0])
        val link = nodes[1] as MarkdownInline.Link
        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(programming_language)", link.url)
        assertEquals(
            listOf(
                MarkdownInline.Strong(listOf(MarkdownInline.Text("Kotlin"))),
                MarkdownInline.Text(" 词条"),
            ),
            link.label,
        )
    }

    @Test
    fun parsesAutoLinksAndBareUrlsWithTrailingPunctuationTrimmed() {
        val nodes = MarkdownInlineParser.parse(
            "请访问 <https://example.com/a> 或 https://example.com/docs_(v2)，以及 (https://example.org/test)。",
        )
        val links = nodes.filterIsInstance<MarkdownInline.Link>()
        assertEquals(
            listOf(
                "https://example.com/a",
                "https://example.com/docs_(v2)",
                "https://example.org/test",
            ),
            links.map { it.url },
        )
        val joinedText = nodes.filterIsInstance<MarkdownInline.Text>().joinToString("") { it.value }
        assertTrue(joinedText.contains("，以及 ("))
        assertTrue(joinedText.endsWith(")。"))
    }

    @Test
    fun rejectsUnsafeUrlSchemesInMarkdownAndAutoLinks() {
        val unsafeCases = listOf(
            "[点我](javascript:alert(1))",
            "[文件](file:///etc/passwd)",
            "[内容](content://media/external/images/1)",
            "[跳转](intent://scan/#Intent;end)",
            "[数据](data:text/html,<script>alert(1)</script>)",
            "[凭据](https://user:pass@example.com)",
        )
        unsafeCases.forEach { sample ->
            val nodes = MarkdownInlineParser.parse(sample)
            assertTrue("不安全链接不应生成可点击节点: $sample", nodes.none { it is MarkdownInline.Link })
        }
        assertNull(MarkdownLinkPolicy.sanitizeSafeUrl("javascript:void(0)"))
        assertNull(MarkdownLinkPolicy.sanitizeSafeUrl("http://"))
        assertEquals("https://example.com/path?a=1", MarkdownLinkPolicy.sanitizeSafeUrl("  https://example.com/path?a=1  "))
    }

    @Test
    fun parsesNestedStrongEmphasisAndStrikethroughWithUnderscoreWordGuard() {
        val nodes = MarkdownInlineParser.parse("***粗斜*** ~~删~~ snake_case_var my__var__name _斜体_")
        assertTrue(nodes[0] is MarkdownInline.Strong)
        val strong = nodes[0] as MarkdownInline.Strong
        assertTrue(strong.children.single() is MarkdownInline.Emphasis)

        assertTrue(nodes.any { it is MarkdownInline.Strikethrough })
        val texts = nodes.filterIsInstance<MarkdownInline.Text>().joinToString("") { it.value }
        assertTrue(texts.contains("snake_case_var"))
        assertTrue(texts.contains("my__var__name"))
        assertEquals(
            MarkdownInline.Emphasis(listOf(MarkdownInline.Text("斜体"))),
            nodes.last(),
        )
    }

    @Test
    fun parseLinksOnlyExtractsSafeBareUrlsWithoutFormattingPlainText() {
        val nodes = MarkdownInlineParser.parseLinksOnly("**原文** https://example.com/a，保留 `星号`")
        assertEquals(3, nodes.size)
        assertEquals(MarkdownInline.Text("**原文** "), nodes[0])
        assertEquals(
            MarkdownInline.Link(listOf(MarkdownInline.Text("https://example.com/a")), "https://example.com/a"),
            nodes[1],
        )
        assertEquals(MarkdownInline.Text("，保留 `星号`"), nodes[2])
    }

    @Test
    fun parsesHighlightAndKbdInlineTags() {
        val nodes = MarkdownInlineParser.parse("按 <kbd>Ctrl</kbd> + <kbd>C</kbd> 复制 ==重点文本==")
        assertEquals(
            listOf(
                MarkdownInline.Text("按 "),
                MarkdownInline.Keycap("Ctrl"),
                MarkdownInline.Text(" + "),
                MarkdownInline.Keycap("C"),
                MarkdownInline.Text(" 复制 "),
                MarkdownInline.Highlight(listOf(MarkdownInline.Text("重点文本"))),
            ),
            nodes,
        )
    }

    @Test
    fun trailingBackslashBeforeNewlineProducesHardBreak() {
        val nodes = MarkdownInlineParser.parse("第一行\\\n第二行")
        assertEquals(
            listOf(
                MarkdownInline.Text("第一行"),
                MarkdownInline.HardBreak,
                MarkdownInline.Text("第二行"),
            ),
            nodes,
        )
    }
}
