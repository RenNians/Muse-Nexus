// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ChatInboundFile
import dev.ringagent.app.InboundFilePolicy
import dev.ringagent.app.InboundFileStatus
import dev.ringagent.call.LocalRingTheme

/**
 * 聊天流附加卡片与操作层组件（从 [ChatScreen.kt] 拆离）：
 * 包含引用预览块、长按上下文菜单、入站文件气泡卡与跨天时间分隔线。
 */
@Composable
internal fun QuotedBubbleBlock(
    sender: String,
    preview: String,
    onUserBubble: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val bg = if (onUserBubble) Color.White.copy(alpha = 0.16f) else theme.divider.copy(alpha = 0.45f)
    val barColor = if (onUserBubble) Color.White.copy(alpha = 0.85f) else theme.accentPrimary
    val titleColor = if (onUserBubble) Color.White.copy(alpha = 0.92f) else theme.accentPrimary
    val textColor = if (onUserBubble) Color.White.copy(alpha = 0.80f) else theme.textSecondary

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(barColor),
        )
        Column {
            Text(
                text = sender,
                color = titleColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = preview.replace('\n', ' '),
                color = textColor,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun BubbleContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canPlayTts: Boolean,
    canRetry: Boolean = false,
    canEditAndResend: Boolean = false,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onPlayTts: () -> Unit,
    onRetry: () -> Unit = {},
    onEditAndResend: () -> Unit = {},
) {
    val theme = LocalRingTheme.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.background(theme.canvasElevated),
    ) {
        if (canRetry) {
            DropdownMenuItem(
                text = { Text("重新发送", color = theme.accentPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                },
                onClick = onRetry,
            )
        }
        if (canEditAndResend) {
            DropdownMenuItem(
                text = { Text("编辑后发送", color = theme.textPrimary, fontSize = 13.5.sp) },
                leadingIcon = {
                    Icon(Icons.Rounded.Edit, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                },
                onClick = onEditAndResend,
            )
        }
        DropdownMenuItem(
            text = { Text("回复这条消息", color = theme.textPrimary, fontSize = 13.5.sp) },
            leadingIcon = {
                Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
            },
            onClick = onReply,
        )
        DropdownMenuItem(
            text = { Text("复制全文", color = theme.textPrimary, fontSize = 13.5.sp) },
            leadingIcon = {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = theme.textSecondary, modifier = Modifier.size(17.dp))
            },
            onClick = onCopy,
        )
        if (canPlayTts) {
            DropdownMenuItem(
                text = { Text("官方原声朗读", color = theme.textPrimary, fontSize = 13.5.sp) },
                leadingIcon = {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = theme.accentEmerald, modifier = Modifier.size(18.dp))
                },
                onClick = onPlayTts,
            )
        }
    }
}

/**
 * 入站文件持久聊天气泡卡片。
 */
@Composable
internal fun InboundFileBubbleCard(
    file: ChatInboundFile,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onOpen: (forceChooser: Boolean) -> Unit,
) {
    val theme = LocalRingTheme.current
    val typeLabel = remember(file.fileName, file.mimeType) {
        InboundFilePolicy.displayTypeLabel(file.fileName, file.mimeType)
    }
    val sizeLabel = remember(file.sizeBytes, file.status) {
        InboundFilePolicy.formatSizeLabel(
            sizeBytes = file.sizeBytes,
            checking = file.status == InboundFileStatus.CHECKING_SIZE,
        )
    }
    val isArchive = remember(file.fileName, file.mimeType) {
        InboundFilePolicy.isArchiveFile(file.fileName, file.mimeType)
    }
    val progress = file.progressFraction

    val (eyebrowText, eyebrowColor) = when (file.status) {
        InboundFileStatus.CHECKING_SIZE,
        InboundFileStatus.AWAITING_CONFIRMATION,
        -> "文件已收到 · 等待确认" to theme.accentPrimary
        InboundFileStatus.DOWNLOADING -> {
            val pct = progress?.let { "${(it * 100).toInt().coerceIn(0, 100)}%" }
            (if (pct != null) "正在下载 · $pct" else "正在下载") to theme.accentPrimary
        }
        InboundFileStatus.COMPLETED -> {
            val loc = file.savedLocationLabel?.ifBlank { null } ?: "下载/Nexus"
            "已保存 · $loc" to theme.accentEmerald
        }
        InboundFileStatus.FAILED -> "下载失败" to theme.accentRed
        InboundFileStatus.CANCELLED -> "已取消" to theme.textSecondary
        InboundFileStatus.CLEANED -> "文件已清理" to theme.textMuted
    }

    val subDetail = when (file.status) {
        InboundFileStatus.DOWNLOADING -> {
            val dl = InboundFilePolicy.formatSizeLabel(file.bytesDownloaded.takeIf { it > 0L })
            if (file.bytesDownloaded > 0L && file.sizeBytes != null && file.sizeBytes > 0L) {
                "$dl / $sizeLabel"
            } else if (file.bytesDownloaded > 0L) {
                "已下载 $dl"
            } else {
                file.statusDetail ?: "正在连接..."
            }
        }
        InboundFileStatus.COMPLETED -> null
        else -> file.statusDetail
    }

    val fileIcon = remember(file.fileName, file.mimeType) {
        when (InboundFilePolicy.extensionOf(file.fileName)) {
            "pdf" -> Icons.Rounded.PictureAsPdf
            "md", "markdown", "doc", "docx", "txt" -> Icons.AutoMirrored.Rounded.Article
            "xls", "xlsx", "csv" -> Icons.Rounded.TableChart
            "zip", "rar", "7z", "tar", "gz", "tgz" -> Icons.Rounded.FolderZip
            "png", "jpg", "jpeg", "webp", "gif", "heic" -> Icons.Rounded.Image
            else -> Icons.Rounded.Description
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = eyebrowText,
            color = eyebrowColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (theme.isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.035f),
                )
                .clickable(
                    enabled = file.status == InboundFileStatus.COMPLETED ||
                        (file.status != InboundFileStatus.DOWNLOADING && file.hasDownloadSource),
                ) {
                    when (file.status) {
                        InboundFileStatus.COMPLETED -> onOpen(isArchive)
                        InboundFileStatus.DOWNLOADING -> onCancel()
                        else -> if (file.hasDownloadSource) onDownload()
                    }
                }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val circleBg = when (file.status) {
                InboundFileStatus.COMPLETED -> theme.accentEmerald.copy(alpha = 0.16f)
                InboundFileStatus.FAILED -> theme.accentRed.copy(alpha = 0.15f)
                InboundFileStatus.CLEANED -> theme.textMuted.copy(alpha = 0.14f)
                else -> theme.accentPrimary.copy(alpha = 0.15f)
            }
            val iconTint = when (file.status) {
                InboundFileStatus.COMPLETED -> theme.accentEmerald
                InboundFileStatus.FAILED -> theme.accentRed
                InboundFileStatus.CLEANED -> theme.textMuted
                else -> theme.accentPrimary
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(circleBg)
                    .clickable(
                        enabled = file.status == InboundFileStatus.DOWNLOADING ||
                            file.status == InboundFileStatus.COMPLETED ||
                            file.hasDownloadSource,
                    ) {
                        when (file.status) {
                            InboundFileStatus.DOWNLOADING -> onCancel()
                            InboundFileStatus.COMPLETED -> onOpen(isArchive)
                            else -> if (file.hasDownloadSource) onDownload()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (file.status) {
                    InboundFileStatus.DOWNLOADING -> {
                        if (progress != null) {
                            CircularProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.size(36.dp),
                                strokeWidth = 2.6.dp,
                                color = theme.accentPrimary,
                                trackColor = theme.accentPrimary.copy(alpha = 0.18f),
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(36.dp),
                                strokeWidth = 2.6.dp,
                                color = theme.accentPrimary,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "取消下载",
                            tint = theme.accentPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    InboundFileStatus.CHECKING_SIZE,
                    InboundFileStatus.AWAITING_CONFIRMATION,
                    -> Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "下载文件",
                        tint = iconTint,
                        modifier = Modifier.size(21.dp),
                    )
                    InboundFileStatus.FAILED,
                    InboundFileStatus.CANCELLED,
                    -> Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重新下载",
                        tint = iconTint,
                        modifier = Modifier.size(21.dp),
                    )
                    InboundFileStatus.COMPLETED -> Icon(
                        imageVector = fileIcon,
                        contentDescription = "打开文件",
                        tint = iconTint,
                        modifier = Modifier.size(21.dp),
                    )
                    InboundFileStatus.CLEANED -> Icon(
                        imageVector = fileIcon,
                        contentDescription = "文件已清理",
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = file.fileName,
                    color = theme.textPrimary,
                    fontSize = 13.8.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$typeLabel · $sizeLabel",
                    color = theme.textSecondary,
                    fontSize = 11.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subDetail.isNullOrBlank()) {
                    Text(
                        text = subDetail,
                        color = if (file.status == InboundFileStatus.FAILED) theme.accentRed else theme.textMuted,
                        fontSize = 11.2.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (file.status) {
                InboundFileStatus.CHECKING_SIZE,
                InboundFileStatus.AWAITING_CONFIRMATION,
                -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(label = "下载", primary = true, onClick = onDownload)
                    }
                    FileBubbleActionPill(label = "取消", primary = false, onClick = onCancel)
                }
                InboundFileStatus.DOWNLOADING -> {
                    FileBubbleActionPill(label = "取消下载", primary = false, onClick = onCancel)
                }
                InboundFileStatus.FAILED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(label = "重试", primary = true, onClick = onDownload)
                    }
                }
                InboundFileStatus.CANCELLED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(label = "重新下载", primary = true, onClick = onDownload)
                    }
                }
                InboundFileStatus.COMPLETED -> {
                    FileBubbleActionPill(
                        label = if (isArchive) "选择应用打开" else "打开",
                        primary = true,
                        leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                        onClick = { onOpen(isArchive) },
                    )
                    if (!isArchive) {
                        FileBubbleActionPill(label = "打开方式", primary = false, onClick = { onOpen(true) })
                    }
                }
                InboundFileStatus.CLEANED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(label = "重新下载", primary = false, onClick = onDownload)
                    }
                }
            }
        }

        if (!file.caption.isNullOrBlank()) {
            Text(
                text = file.caption,
                color = theme.textPrimary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun FileBubbleActionPill(
    label: String,
    primary: Boolean,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val bg = if (primary) {
        theme.accentPrimary.copy(alpha = if (theme.isDark) 0.24f else 0.14f)
    } else {
        if (theme.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    }
    val fg = if (primary) theme.accentPrimary else theme.textSecondary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** 聊天流里的跨天日期分隔。 */
@Composable
internal fun ChatTimeDivider(label: String) {
    val theme = LocalRingTheme.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (theme.appearance.hasWallpaper) theme.textSecondary else theme.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (theme.appearance.hasWallpaper) {
                        theme.glassSurface.copy(alpha = 0.72f)
                    } else {
                        Color.Transparent
                    }
                )
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
