// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.markdown.DefinitionItem
import dev.ringagent.app.markdown.MarkdownBlock
import dev.ringagent.app.markdown.MarkdownInline
import dev.ringagent.app.markdown.MarkdownInlineParser
import dev.ringagent.app.markdown.MarkdownLinkPolicy
import dev.ringagent.app.markdown.MarkdownParser
import dev.ringagent.app.markdown.TableAlignment
import dev.ringagent.call.LocalRingTheme

/**
 * 模块化纯 Compose Markdown 渲染器。
 *
 * 语法解析由纯 Kotlin 引擎 [MarkdownParser] / [MarkdownInlineParser] 完成，
 * 本组件专注主题视觉呈现与可点击外链、折叠块展开、代码块复制与横向滚表交互。
 */
@Composable
fun MarkdownText(
    markdown: String,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    val onOpenUrl = remember(context) { { url: String -> openSafeExternalUrl(context, url) } }

    MarkdownBlockColumn(
        blocks = blocks,
        textColor = textColor,
        onOpenUrl = onOpenUrl,
        modifier = modifier,
    )
}

/**
 * 用于用户气泡的纯文本链接高亮组件：保持原文不改动，但识别安全 http/https 链接支持点击跳转。
 */
@Composable
fun LinkifiedChatText(
    text: String,
    textColor: Color,
    linkColor: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 14.5.sp,
    lineHeight: TextUnit = 20.sp,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val inlines = remember(text) { MarkdownInlineParser.parseLinksOnly(text) }
    val onOpenUrl = remember(context) { { url: String -> openSafeExternalUrl(context, url) } }
    val annotated = remember(inlines, linkColor, theme.isDark, onOpenUrl) {
        buildInlineAnnotatedString(
            inlines = inlines,
            linkColor = linkColor,
            isDark = theme.isDark,
            onOpenUrl = onOpenUrl,
        )
    }
    Text(
        text = annotated,
        color = textColor,
        fontSize = fontSize,
        lineHeight = lineHeight,
        modifier = modifier,
    )
}

@Composable
private fun MarkdownBlockColumn(
    blocks: List<MarkdownBlock>,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 17.5.sp
                        2 -> 16.sp
                        3 -> 15.sp
                        else -> 14.5.sp
                    }
                    Text(
                        text = rememberInlineAnnotated(block.inlines, theme.accentPrimary, theme.isDark, onOpenUrl),
                        color = textColor,
                        fontSize = size,
                        lineHeight = size * 1.35f,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                is MarkdownBlock.CodeBlock -> {
                    MarkdownCodeCard(language = block.language, code = block.code)
                }

                is MarkdownBlock.ThematicBreak -> {
                    HorizontalDivider(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        thickness = 1.dp,
                        color = theme.divider.copy(alpha = if (theme.isDark) 0.9f else 0.85f),
                    )
                }

                is MarkdownBlock.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(8.dp))
                            .background(theme.divider.copy(alpha = if (theme.isDark) 0.24f else 0.20f))
                            .padding(vertical = 7.dp, horizontal = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.8.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(theme.accentPrimary),
                        )
                        Spacer(Modifier.width(9.dp))
                        MarkdownBlockColumn(
                            blocks = block.blocks,
                            textColor = theme.textSecondary,
                            onOpenUrl = onOpenUrl,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.ListItem -> {
                    val indentDp = (block.indentLevel.coerceIn(0, 4) * 14).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = indentDp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (block.taskChecked != null) {
                            Icon(
                                imageVector = if (block.taskChecked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                contentDescription = if (block.taskChecked) "已完成" else "未完成",
                                tint = if (block.taskChecked) theme.accentEmerald else theme.textMuted,
                                modifier = Modifier
                                    .padding(top = 2.dp, end = 6.dp)
                                    .size(16.dp),
                            )
                        } else {
                            Text(
                                text = block.marker,
                                color = theme.accentPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                        Text(
                            text = rememberInlineAnnotated(block.inlines, theme.accentPrimary, theme.isDark, onOpenUrl),
                            color = textColor,
                            fontSize = 14.5.sp,
                            lineHeight = 20.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    MarkdownTableCard(
                        table = block,
                        textColor = textColor,
                        onOpenUrl = onOpenUrl,
                    )
                }

                is MarkdownBlock.Collapsible -> {
                    MarkdownCollapsibleCard(
                        block = block,
                        textColor = textColor,
                        onOpenUrl = onOpenUrl,
                    )
                }

                is MarkdownBlock.DefinitionList -> {
                    MarkdownDefinitionListView(
                        items = block.items,
                        textColor = textColor,
                        onOpenUrl = onOpenUrl,
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = rememberInlineAnnotated(block.inlines, theme.accentPrimary, theme.isDark, onOpenUrl),
                        color = textColor,
                        fontSize = 14.5.sp,
                        lineHeight = 20.5.sp,
                    )
                }
            }
        }
    }
}

private class TableGridMetrics {
    var colWidths: IntArray = IntArray(0)
    var rowHeights: IntArray = IntArray(0)
}

@Composable
private fun MarkdownTableCard(
    table: MarkdownBlock.Table,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(9.dp)
    val headerBg = if (theme.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    val stripeBg = if (theme.isDark) Color.White.copy(alpha = 0.03f) else Color.Black.copy(alpha = 0.02f)
    val dividerColor = theme.divider
    val colCount = table.headers.size
    if (colCount == 0) return
    val allRows = remember(table) { listOf(table.headers) + table.rows }
    val rowCount = allRows.size
    val metrics = remember(table) { TableGridMetrics() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(0.7.dp, dividerColor, shape)
            .horizontalScroll(rememberScrollState()),
    ) {
        Layout(
            modifier = Modifier.drawBehind {
                val colWidths = metrics.colWidths
                val rowHeights = metrics.rowHeights
                if (colWidths.isEmpty() || rowHeights.isEmpty()) return@drawBehind
                val totalW = size.width
                val totalH = size.height
                val strokePx = 0.7.dp.toPx()

                // 表头底色
                drawRect(
                    color = headerBg,
                    topLeft = Offset.Zero,
                    size = Size(totalW, rowHeights[0].toFloat()),
                )

                // 交替斑马行与水平分隔线
                var y = rowHeights[0].toFloat()
                for (r in 1 until rowHeights.size) {
                    val h = rowHeights[r].toFloat()
                    if ((r - 1) % 2 == 1) {
                        drawRect(
                            color = stripeBg,
                            topLeft = Offset(0f, y),
                            size = Size(totalW, h),
                        )
                    }
                    drawLine(
                        color = dividerColor,
                        start = Offset(0f, y),
                        end = Offset(totalW, y),
                        strokeWidth = strokePx,
                    )
                    y += h
                }

                // 垂直列分隔线（与测量出的列宽逐像素对齐）
                var x = 0f
                for (c in 0 until colWidths.lastIndex) {
                    x += colWidths[c].toFloat()
                    drawLine(
                        color = dividerColor,
                        start = Offset(x, 0f),
                        end = Offset(x, totalH),
                        strokeWidth = strokePx,
                    )
                }
            },
            content = {
                allRows.forEachIndexed { rowIndex, rowCells ->
                    val isHeader = rowIndex == 0
                    rowCells.forEachIndexed { colIndex, cellInlines ->
                        val align = table.alignments.getOrElse(colIndex) { TableAlignment.LEFT }
                        TableCellText(
                            inlines = cellInlines,
                            alignment = align,
                            textColor = textColor,
                            fontWeight = if (isHeader) FontWeight.SemiBold else FontWeight.Normal,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }
            },
        ) { measurables, _ ->
            val minColPx = 74.dp.roundToPx()
            val maxColPx = 196.dp.roundToPx()

            // 按整列最大固有宽度定列宽，并限制在舒适阅读范围内，确保所有行上下精准对齐。
            val colWidths = IntArray(colCount) { c ->
                var best = minColPx
                for (r in 0 until rowCount) {
                    val intrinsic = measurables[r * colCount + c].maxIntrinsicWidth(Int.MAX_VALUE)
                    if (intrinsic > best) best = intrinsic
                }
                best.coerceIn(minColPx, maxColPx)
            }

            val rowHeights = IntArray(rowCount)
            val placeables = Array(rowCount) { r ->
                Array(colCount) { c ->
                    val w = colWidths[c]
                    val p = measurables[r * colCount + c].measure(
                        Constraints(minWidth = w, maxWidth = w, minHeight = 0, maxHeight = Constraints.Infinity),
                    )
                    if (p.height > rowHeights[r]) rowHeights[r] = p.height
                    p
                }
            }

            metrics.colWidths = colWidths
            metrics.rowHeights = rowHeights

            val totalWidth = colWidths.sum()
            val totalHeight = rowHeights.sum()
            layout(totalWidth, totalHeight) {
                var y = 0
                for (r in 0 until rowCount) {
                    var x = 0
                    val rowH = rowHeights[r]
                    for (c in 0 until colCount) {
                        val p = placeables[r][c]
                        val offsetY = ((rowH - p.height) / 2).coerceAtLeast(0)
                        p.placeRelative(x, y + offsetY)
                        x += colWidths[c]
                    }
                    y += rowH
                }
            }
        }
    }
}

@Composable
private fun TableCellText(
    inlines: List<MarkdownInline>,
    alignment: TableAlignment,
    textColor: Color,
    fontWeight: FontWeight,
    onOpenUrl: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val textAlign = when (alignment) {
        TableAlignment.LEFT -> TextAlign.Start
        TableAlignment.CENTER -> TextAlign.Center
        TableAlignment.RIGHT -> TextAlign.End
    }
    Text(
        text = rememberInlineAnnotated(inlines, theme.accentPrimary, theme.isDark, onOpenUrl),
        color = textColor,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = fontWeight,
        textAlign = textAlign,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
private fun MarkdownCollapsibleCard(
    block: MarkdownBlock.Collapsible,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    var expanded by remember(block.summary, block.initiallyOpen) { mutableStateOf(block.initiallyOpen) }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(180),
        label = "detailsChevron",
    )
    val shape = RoundedCornerShape(9.dp)
    val cardBg = if (theme.isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardBg)
            .border(0.6.dp, theme.divider, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = if (expanded) "收起详情" else "展开详情",
                tint = theme.accentPrimary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(rotation),
            )
            Text(
                text = rememberInlineAnnotated(block.summary, theme.accentPrimary, theme.isDark, onOpenUrl),
                color = textColor,
                fontSize = 13.8.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
                modifier = Modifier.weight(1f),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = 0.5.dp, color = theme.divider)
                MarkdownBlockColumn(
                    blocks = block.blocks,
                    textColor = textColor,
                    onOpenUrl = onOpenUrl,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun MarkdownDefinitionListView(
    items: List<DefinitionItem>,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = rememberInlineAnnotated(item.term, theme.accentPrimary, theme.isDark, onOpenUrl),
                    color = textColor,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp,
                )
                item.definitions.forEach { defInlines ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(start = 6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp, bottom = 3.dp)
                                .width(2.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(1.dp))
                                .background(theme.accentPrimary.copy(alpha = 0.55f)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = rememberInlineAnnotated(defInlines, theme.accentPrimary, theme.isDark, onOpenUrl),
                            color = theme.textSecondary,
                            fontSize = 13.8.sp,
                            lineHeight = 19.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownCodeCard(language: String, code: String) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    var copied by remember(code) { mutableStateOf(false) }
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
        HorizontalDivider(thickness = 0.5.dp, color = theme.divider)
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

@Composable
private fun rememberInlineAnnotated(
    inlines: List<MarkdownInline>,
    linkColor: Color,
    isDark: Boolean,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = remember(inlines, linkColor, isDark, onOpenUrl) {
    buildInlineAnnotatedString(inlines, linkColor, isDark, onOpenUrl)
}

private fun buildInlineAnnotatedString(
    inlines: List<MarkdownInline>,
    linkColor: Color,
    isDark: Boolean,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    val codeBg = if (isDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.06f)
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            textDecoration = TextDecoration.Underline,
            fontWeight = FontWeight.Medium,
        ),
    )

    fun appendNodes(nodes: List<MarkdownInline>) {
        nodes.forEach { node ->
            when (node) {
                is MarkdownInline.Text -> append(node.value)
                is MarkdownInline.HardBreak -> append('\n')
                is MarkdownInline.CodeSpan -> {
                    val start = length
                    append(" ${node.code} ")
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
                is MarkdownInline.Strong -> {
                    val start = length
                    appendNodes(node.children)
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
                }
                is MarkdownInline.Emphasis -> {
                    val start = length
                    appendNodes(node.children)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                }
                is MarkdownInline.Strikethrough -> {
                    val start = length
                    appendNodes(node.children)
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
                }
                is MarkdownInline.Highlight -> {
                    val start = length
                    appendNodes(node.children)
                    addStyle(
                        SpanStyle(
                            background = if (isDark) Color(0x55F5B800) else Color(0x66FFE57F),
                        ),
                        start,
                        length,
                    )
                }
                is MarkdownInline.Keycap -> {
                    val start = length
                    append(" ${node.key} ")
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            background = if (isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.09f),
                        ),
                        start,
                        length,
                    )
                }
                is MarkdownInline.Link -> {
                    val start = length
                    appendNodes(node.label)
                    addLink(
                        url = LinkAnnotation.Url(
                            url = node.url,
                            styles = linkStyles,
                            linkInteractionListener = { onOpenUrl(node.url) },
                        ),
                        start = start,
                        end = length,
                    )
                }
            }
        }
    }

    appendNodes(inlines)
}

/** 通过系统浏览器安全打开外部 http/https 链接。 */
private fun openSafeExternalUrl(context: Context, rawUrl: String) {
    val safeUrl = MarkdownLinkPolicy.sanitizeSafeUrl(rawUrl) ?: return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "未找到可打开该链接的浏览器", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
    }
}
