package dev.ringagent.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.call.LocalRingTheme

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class BulletItem(val marker: String, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
}

/**
 * 轻量级纯 Compose Markdown 渲染器（专为聊天气泡打造，零第三方重依赖）。
 * 支持标题、代码块（带一键复制）、引用、无序/有序列表、加粗、斜体、删除线、行内代码与链接高亮。
 */
@Composable
fun MarkdownText(
    markdown: String,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    // 聊天气泡已提供长按复制菜单；不再为每个气泡嵌套文本选择容器，减少长列表中的额外布局与手势节点。
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 17.sp
                            2 -> 16.sp
                            else -> 15.sp
                        }
                        Text(
                            text = rememberInlineMarkdown(block.text, theme.accentPrimary, theme.isDark),
                            color = textColor,
                            fontSize = size,
                            lineHeight = size * 1.35f,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    is MdBlock.CodeBlock -> {
                        MarkdownCodeCard(language = block.language, code = block.code)
                    }
                    is MdBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(theme.divider.copy(alpha = 0.25f))
                                .padding(vertical = 6.dp, horizontal = 10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .height(18.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(theme.accentPrimary),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = rememberInlineMarkdown(block.text, theme.accentPrimary, theme.isDark),
                                color = theme.textSecondary,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                    is MdBlock.BulletItem -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = block.marker,
                                color = theme.accentPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                            Text(
                                text = rememberInlineMarkdown(block.text, theme.accentPrimary, theme.isDark),
                                color = textColor,
                                fontSize = 14.5.sp,
                                lineHeight = 20.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MdBlock.Paragraph -> {
                        Text(
                            text = rememberInlineMarkdown(block.text, theme.accentPrimary, theme.isDark),
                            color = textColor,
                            fontSize = 14.5.sp,
                            lineHeight = 20.5.sp,
                        )
                    }
                }
            }
        }
}

@Composable
private fun MarkdownCodeCard(language: String, code: String) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val bg = if (theme.isDark) Color(0xFF0E0E10) else Color(0xFFF3F4F6)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(0.5.dp, theme.divider, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.ifBlank { "code" },
                color = theme.textMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .clickable {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("code", code))
                        copied = true
                    }
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = "复制代码",
                    tint = if (copied) theme.accentEmerald else theme.textMuted,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    color = if (copied) theme.accentEmerald else theme.textMuted,
                    fontSize = 11.sp,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )
        Text(
            text = code,
            color = theme.textPrimary,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val result = mutableListOf<MdBlock>()
    var i = 0
    val paragraphBuf = StringBuilder()

    fun flushParagraph() {
        val text = paragraphBuf.toString().trimEnd()
        if (text.isNotBlank()) {
            result.add(MdBlock.Paragraph(text))
        }
        paragraphBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()

        // 围栏代码块 ```lang ... ```
        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[i])
                i++
            }
            result.add(MdBlock.CodeBlock(lang, codeBuf.toString()))
            i++
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // 标题 # / ## / ###
        val headingMatch = HEADING_REGEX.find(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            result.add(MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2]))
            i++
            continue
        }

        // 引用块 >
        if (trimmed.startsWith("> ")) {
            flushParagraph()
            result.add(MdBlock.Quote(trimmed.removePrefix("> ").trim()))
            i++
            continue
        }

        // 无序列表 - / * / •
        val bulletMatch = BULLET_REGEX.find(trimmed)
        if (bulletMatch != null) {
            flushParagraph()
            result.add(MdBlock.BulletItem("•", bulletMatch.groupValues[1]))
            i++
            continue
        }

        // 有序列表 1. / 2.
        val orderedMatch = ORDERED_LIST_REGEX.find(trimmed)
        if (orderedMatch != null) {
            flushParagraph()
            result.add(MdBlock.BulletItem(orderedMatch.groupValues[1], orderedMatch.groupValues[2]))
            i++
            continue
        }

        if (paragraphBuf.isNotEmpty()) paragraphBuf.append('\n')
        paragraphBuf.append(line)
        i++
    }
    flushParagraph()
    return result
}

private val INLINE_TOKEN_REGEX = Regex(
    """(`[^`\n]+`)|(\*\*[^*\n]+\*\*)|(__[^_\n]+__)|(~~[^~\n]+~~)|(\*[^*\n]+\*)|(\[[^\]\n]+\]\((https?://[^)\s]+)\))|(https?://[^\s<>]+)"""
)
private val HEADING_REGEX = Regex("^(#{1,4})\\s+(.+)$")
private val BULLET_REGEX = Regex("^[-*•]\\s+(.+)$")
private val ORDERED_LIST_REGEX = Regex("^(\\d+\\.)\\s+(.+)$")

/**
 * 同一段 Markdown 只在文本或主题颜色变化时解析一次，滚动复用气泡时不再重复做正则匹配与样式构建。
 */
@Composable
private fun rememberInlineMarkdown(
    text: String,
    accentColor: Color,
    isDark: Boolean,
): AnnotatedString = remember(text, accentColor, isDark) {
    parseInlineMarkdown(text, accentColor, isDark)
}

private fun parseInlineMarkdown(
    text: String,
    accentColor: Color,
    isDark: Boolean,
): AnnotatedString = buildAnnotatedString {
    val codeBg = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("`") && token.endsWith("`") -> {
                val start = length
                append(" ${token.substring(1, token.length - 1)} ")
                addStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        background = codeBg,
                    ),
                    start,
                    length,
                )
            }
            (token.startsWith("**") && token.endsWith("**")) || (token.startsWith("__") && token.endsWith("__")) -> {
                val start = length
                append(token.substring(2, token.length - 2))
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
            }
            token.startsWith("~~") && token.endsWith("~~") -> {
                val start = length
                append(token.substring(2, token.length - 2))
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                val start = length
                append(token.substring(1, token.length - 1))
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
            }
            token.startsWith("[") && token.contains("](") -> {
                val label = token.substring(1, token.indexOf("]("))
                val start = length
                append(label)
                addStyle(
                    SpanStyle(
                        color = accentColor,
                        textDecoration = TextDecoration.Underline,
                    ),
                    start,
                    length,
                )
            }
            token.startsWith("http://") || token.startsWith("https://") -> {
                val start = length
                append(token)
                addStyle(
                    SpanStyle(
                        color = accentColor,
                        textDecoration = TextDecoration.Underline,
                    ),
                    start,
                    length,
                )
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}
