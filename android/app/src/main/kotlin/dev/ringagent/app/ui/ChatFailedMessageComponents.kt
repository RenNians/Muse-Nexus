// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.ringagent.app.ChatDeliveryPolicy
import dev.ringagent.app.ChatUiMessage
import dev.ringagent.call.LocalRingTheme

/**
 * 发送失败消息下方的快捷操作栏：清晰提供「重新发送」与「编辑后发送」入口，并展示失败原因。
 */
@Composable
fun FailedMessageActionBar(
    message: ChatUiMessage,
    onRetry: () -> Unit,
    onEditAndResend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val canEdit = ChatDeliveryPolicy.canEditAndResend(message)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "未发送",
                color = theme.accentRed,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            FailedActionPill(
                label = "重新发送",
                icon = Icons.Rounded.Refresh,
                primary = true,
                onClick = onRetry,
            )
            if (canEdit) {
                FailedActionPill(
                    label = "编辑后发送",
                    icon = Icons.Rounded.Edit,
                    primary = false,
                    onClick = onEditAndResend,
                )
            }
        }
        Text(
            text = message.deliveryError?.takeIf { it.isNotBlank() } ?: "发送失败，请检查网络后重试",
            color = theme.accentRed.copy(alpha = 0.90f),
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun FailedActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val bg = if (primary) {
        theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)
    } else {
        if (theme.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    }
    val fg = if (primary) theme.accentPrimary else theme.textPrimary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(12.5.dp),
        )
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * 编辑发送失败消息并原地重发的独立弹窗。
 * 不覆盖主输入框里用户正在写的其他草稿，支持保留原有引用回复与图片附件。
 */
@Composable
fun EditFailedMessageDialog(
    message: ChatUiMessage,
    onDismiss: () -> Unit,
    onConfirmResend: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    var draft by remember(message.id) { mutableStateOf(message.text) }
    val hasImage = !message.localImagePath.isNullOrBlank()
    val canConfirm = hasImage || draft.isNotBlank()
    val cardShape = RoundedCornerShape(18.dp)
    val inputShape = RoundedCornerShape(12.dp)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(theme.canvasElevated)
                .border(0.8.dp, theme.divider, cardShape)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (hasImage) "编辑图片配文并重发" else "编辑后重新发送",
                    color = theme.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "将直接更新原消息气泡并重新投递，不会覆盖输入栏草稿",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            if (hasImage) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(theme.accentPrimary.copy(alpha = if (theme.isDark) 0.16f else 0.09f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = theme.accentPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "保留原图片附件（配文可留空）",
                        color = theme.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!message.replyToPreview.isNullOrBlank()) {
                Text(
                    text = "引用 ${message.replyToSender ?: "消息"}：${message.replyToPreview.replace('\n', ' ')}",
                    color = theme.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.divider.copy(alpha = 0.35f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 88.dp, max = 180.dp)
                    .clip(inputShape)
                    .background(theme.inputBg)
                    .border(0.8.dp, theme.divider, inputShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = if (hasImage) "输入图片配文（可留空）…" else "输入要发送的消息内容…",
                        color = theme.textMuted,
                        fontSize = 14.sp,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = TextStyle(
                        color = theme.textPrimary,
                        fontSize = 14.5.sp,
                        lineHeight = 20.5.sp,
                    ),
                    cursorBrush = SolidColor(theme.accentPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "取消",
                    color = theme.textSecondary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canConfirm) theme.accentPrimary else theme.divider)
                        .clickable(enabled = canConfirm) { onConfirmResend(draft.trim()) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "重新发送",
                        color = if (canConfirm) Color.White else theme.textMuted,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
