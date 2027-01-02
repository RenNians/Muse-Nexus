// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.InboundFilePolicy
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.bouncyClick

/**
 * 文件中心紧凑胶囊：
 * 左翼展示文件类型图标（及单文件短名），右翼按状态展示环形进度条、确认呼吸点或完成勾选与批量角标。
 */
@Composable
fun CompactFileHubPill(
    hub: DynamicIslandState.FileHub,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
) {
    val first = hub.primaryEntry
    val accent = fileStatusAccent(hub.primaryStatus)
    val icon = first?.let { resolveFileIcon(it.fileName, it.mimeType) } ?: Icons.Rounded.Description

    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(12.dp),
                )
            }
            if (!placement.useCutoutSplitWings) {
                Text(
                    text = if (hub.entries.size > 1) hub.summaryTitle else (first?.fileName ?: hub.summaryTitle),
                    color = tokens.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = when (hub.primaryStatus) {
                        IslandFileStatus.DOWNLOADING -> "下载中"
                        IslandFileStatus.AWAITING_CONFIRMATION -> "待确认"
                        IslandFileStatus.COMPLETED -> "已保存"
                        IslandFileStatus.FAILED -> "失败"
                        IslandFileStatus.CANCELLED -> "已取消"
                    },
                    color = tokens.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        rightContent = {
            when (hub.primaryStatus) {
                IslandFileStatus.DOWNLOADING -> {
                    IslandCircularProgressRing(progress = hub.aggregateProgress, accent = accent, size = 18.dp)
                }
                IslandFileStatus.AWAITING_CONFIRMATION -> {
                    IslandPulsingDot(color = LiquidColors.AccentAmber, size = 7.dp)
                    if (hub.entries.size > 1) {
                        Text(
                            text = "×${hub.entries.size}",
                            color = LiquidColors.AccentAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                IslandFileStatus.COMPLETED -> {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = LiquidColors.AccentEmerald,
                        modifier = Modifier.size(15.dp),
                    )
                    if (hub.entries.size > 1) {
                        Text(
                            text = "×${hub.entries.size}",
                            color = LiquidColors.AccentEmerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                IslandFileStatus.FAILED -> {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = LiquidColors.AccentRed,
                        modifier = Modifier.size(15.dp),
                    )
                }
                IslandFileStatus.CANCELLED -> {
                    Text("已取消", color = tokens.textSecondary, fontSize = 10.5.sp)
                }
            }
        },
    )
}

/**
 * 文件中心展开卡片：
 * 严格受 `placement.maxExpandedHeightDp`（≤ 屏幕 40%）约束；多文件时自动内部滚动；
 * 已完成条目清晰标明实际保存目录并提供一键「打开」与压缩包「打开方式」快捷入口。
 */
@Composable
fun ExpandedFileHubCard(
    hub: DynamicIslandState.FileHub,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onDismiss: () -> Unit,
    onConfirmFile: (String) -> Unit,
    onConfirmAllFiles: () -> Unit,
    onRejectFile: (String) -> Unit,
    onOpenFile: (transferId: String, forceChooser: Boolean) -> Unit,
    onOpenChat: () -> Unit,
) {
    val accent = fileStatusAccent(hub.primaryStatus)
    val listMaxHeight = (placement.maxExpandedHeightDp - 116f).coerceIn(72f, 228f).dp
    val awaitingCount = hub.entries.count { it.status == IslandFileStatus.AWAITING_CONFIRMATION }

    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .heightIn(max = placement.maxExpandedHeightDp.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部汇总头：单文件直出文件名与位置，多文件给出清晰批处理摘要。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = hub.primaryEntry?.let { resolveFileIcon(it.fileName, it.mimeType) }
                        ?: Icons.Rounded.Description,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = hub.summaryTitle,
                    color = tokens.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = hub.summarySubtitle,
                    color = tokens.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IslandClosePill(
                tokens = tokens,
                onClick = { if (hub.hasActiveDownloads) onCollapse() else onDismiss() },
            )
        }

        // 文件明细区：单文件直接展示操作条，多文件展示可滚动条目列表。
        if (hub.entries.size == 1) {
            val item = hub.entries.first()
            SingleFileActionArea(
                entry = item,
                tokens = tokens,
                onConfirm = { onConfirmFile(item.transferId) },
                onReject = { onRejectFile(item.transferId) },
                onOpen = { forceChooser -> onOpenFile(item.transferId, forceChooser) },
                onOpenChat = onOpenChat,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = listMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                hub.entries.forEach { item ->
                    MultiFileEntryRow(
                        entry = item,
                        tokens = tokens,
                        onConfirm = { onConfirmFile(item.transferId) },
                        onReject = { onRejectFile(item.transferId) },
                        onOpen = { onOpenFile(item.transferId, InboundFilePolicy.isArchiveFile(item.fileName, item.mimeType.orEmpty())) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (awaitingCount > 1) {
                    IslandActionButton(
                        label = "全部下载 ($awaitingCount)",
                        background = LiquidColors.AccentBlue,
                        contentColor = Color.White,
                        onClick = onConfirmAllFiles,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    IslandActionButton(
                        label = "打开对话",
                        background = tokens.secondaryButtonBg,
                        contentColor = tokens.textPrimary,
                        onClick = onOpenChat,
                        modifier = Modifier.weight(1f),
                    )
                }
                IslandActionButton(
                    label = "收起",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onCollapse,
                    modifier = Modifier.width(76.dp),
                )
            }
        }
    }
}

@Composable
private fun SingleFileActionArea(
    entry: IslandFileEntry,
    tokens: IslandSkinTokens,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    onOpen: (Boolean) -> Unit,
    onOpenChat: () -> Unit,
) {
    when (entry.status) {
        IslandFileStatus.AWAITING_CONFIRMATION -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IslandActionButton(
                    label = "取消",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onReject,
                    modifier = Modifier.weight(1f),
                )
                IslandActionButton(
                    label = "下载",
                    background = LiquidColors.AccentBlue,
                    contentColor = Color.White,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        IslandFileStatus.DOWNLOADING -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val p = entry.progress?.coerceIn(0f, 1f)
                if (p != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.14f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(p.coerceAtLeast(0.04f))
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(LiquidColors.AccentSky),
                        )
                    }
                } else {
                    Text(
                        text = entry.statusDetail.ifBlank { "正在接收..." },
                        color = tokens.textSecondary,
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                IslandActionButton(
                    label = "取消",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onReject,
                    modifier = Modifier.width(74.dp),
                )
            }
        }
        IslandFileStatus.COMPLETED -> {
            val isArchive = InboundFilePolicy.isArchiveFile(entry.fileName, entry.mimeType.orEmpty())
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IslandActionButton(
                    label = if (isArchive) "选择应用打开" else "打开文件",
                    background = LiquidColors.AccentEmerald,
                    contentColor = Color(0xFF04160B),
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { onOpen(isArchive) },
                    modifier = Modifier.weight(1.3f),
                )
                IslandActionButton(
                    label = "打开对话",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onOpenChat,
                    modifier = Modifier.weight(0.9f),
                )
            }
        }
        IslandFileStatus.FAILED, IslandFileStatus.CANCELLED -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IslandActionButton(
                    label = if (entry.status == IslandFileStatus.FAILED) "重试下载" else "重新下载",
                    background = LiquidColors.AccentBlue,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Refresh,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1.2f),
                )
                IslandActionButton(
                    label = "打开对话",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onOpenChat,
                    modifier = Modifier.weight(0.8f),
                )
            }
        }
    }
}

@Composable
private fun MultiFileEntryRow(
    entry: IslandFileEntry,
    tokens: IslandSkinTokens,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    onOpen: () -> Unit,
) {
    val accent = fileStatusAccent(entry.status)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(tokens.innerSurface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = resolveFileIcon(entry.fileName, entry.mimeType),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.fileName,
                color = tokens.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = when (entry.status) {
                IslandFileStatus.COMPLETED ->
                    "${entry.sizeLabel} · ${entry.savedLocationLabel ?: "下载/Nexus"}"
                IslandFileStatus.DOWNLOADING -> {
                    val pct = entry.progress?.let { "${(it * 100).toInt()}%" } ?: entry.statusDetail
                    "${entry.sizeLabel} · $pct"
                }
                else -> "${entry.sizeLabel} · ${entry.statusDetail.ifBlank { statusShortText(entry.status) }}"
            }
            Text(
                text = sub,
                color = tokens.textSecondary,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (entry.status) {
            IslandFileStatus.AWAITING_CONFIRMATION -> {
                MiniRowChip("下载", LiquidColors.AccentBlue, Color.White, onConfirm)
            }
            IslandFileStatus.DOWNLOADING -> {
                MiniRowChip("取消", tokens.secondaryButtonBg, tokens.textPrimary, onReject)
            }
            IslandFileStatus.COMPLETED -> {
                MiniRowChip("打开", LiquidColors.AccentEmerald, Color(0xFF04160B), onOpen)
            }
            IslandFileStatus.FAILED, IslandFileStatus.CANCELLED -> {
                MiniRowChip("重试", LiquidColors.AccentBlue, Color.White, onConfirm)
            }
        }
    }
}

@Composable
private fun MiniRowChip(
    label: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun IslandActionButton(
    label: String,
    background: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(background)
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun fileStatusAccent(status: IslandFileStatus): Color = when (status) {
    IslandFileStatus.AWAITING_CONFIRMATION -> LiquidColors.AccentAmber
    IslandFileStatus.DOWNLOADING -> LiquidColors.AccentSky
    IslandFileStatus.COMPLETED -> LiquidColors.AccentEmerald
    IslandFileStatus.FAILED -> LiquidColors.AccentRed
    IslandFileStatus.CANCELLED -> Color(0xFF8E96A8)
}

private fun statusShortText(status: IslandFileStatus): String = when (status) {
    IslandFileStatus.AWAITING_CONFIRMATION -> "待确认"
    IslandFileStatus.DOWNLOADING -> "下载中"
    IslandFileStatus.COMPLETED -> "已保存"
    IslandFileStatus.FAILED -> "下载失败"
    IslandFileStatus.CANCELLED -> "已取消"
}

private fun resolveFileIcon(fileName: String, mimeType: String?): ImageVector {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val mime = mimeType.orEmpty().lowercase()
    return when {
        ext == "pdf" || mime.contains("pdf") -> Icons.Rounded.PictureAsPdf
        ext in setOf("xls", "xlsx", "csv") || mime.contains("spreadsheet") -> Icons.Rounded.TableChart
        ext in setOf("zip", "rar", "7z", "tar", "gz") || mime.contains("zip") -> Icons.Rounded.FolderZip
        ext in setOf("png", "jpg", "jpeg", "webp", "gif", "heic") || mime.startsWith("image/") -> Icons.Rounded.Image
        else -> Icons.Rounded.Description
    }
}
