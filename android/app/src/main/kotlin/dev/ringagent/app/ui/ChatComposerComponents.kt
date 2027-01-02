// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ChatAttachmentPolicy
import dev.ringagent.app.PendingChatImage
import dev.ringagent.app.PendingChatImageState
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 聊天底部输入栏与待发图片缩略图托盘（从 [ChatScreen.kt] 拆离）。
 */
@Composable
internal fun PendingImageTray(
    images: List<PendingChatImage>,
    onRemove: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        images.forEachIndexed { index, item ->
            Box(modifier = Modifier.size(66.dp)) {
                val shape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .align(Alignment.BottomStart)
                        .clip(shape)
                        .background(theme.inputBg.copy(alpha = 0.90f))
                        .border(
                            1.dp,
                            if (item.state == PendingChatImageState.FAILED) theme.accentRed.copy(alpha = 0.75f)
                            else theme.divider,
                            shape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    when (item.state) {
                        PendingChatImageState.READY -> {
                            var bitmap by remember(item.localPath) { mutableStateOf<ImageBitmap?>(null) }
                            var finished by remember(item.localPath) { mutableStateOf(false) }
                            LaunchedEffect(item.localPath) {
                                bitmap = withContext(Dispatchers.IO) {
                                    item.localPath?.let { decodeSampledChatImage(it, maxEdgePx = 240) }
                                }
                                finished = true
                            }
                            val preview = bitmap
                            when {
                                preview != null -> ComposeImage(
                                    bitmap = preview,
                                    contentDescription = "待发送图片 ${index + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                !finished -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = theme.accentPrimary,
                                )
                                else -> Icon(
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = "待发送图片 ${index + 1} 预览不可用",
                                    tint = theme.textMuted,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        PendingChatImageState.PREPARING -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = theme.accentPrimary,
                            )
                            Text("准备中", color = theme.textSecondary, fontSize = 9.sp)
                        }
                        PendingChatImageState.FAILED -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Image,
                                contentDescription = "待发送图片 ${index + 1} 添加失败",
                                tint = theme.accentRed,
                                modifier = Modifier.size(21.dp),
                            )
                            Text("不可用", color = theme.accentRed, fontSize = 9.sp)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xD91C1C1E))
                        .border(1.dp, Color.White.copy(alpha = 0.82f), CircleShape)
                        .clickable { onRemove(item.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "移除第 ${index + 1} 张待发送图片",
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatComposerBar(
    text: State<String>,
    isRecordingVoice: Boolean,
    isPreparingVoice: Boolean,
    voiceDurationSec: Float,
    pendingImages: List<PendingChatImage>,
    onValueChange: (String) -> Unit,
    onInsertNewline: () -> Unit,
    onSend: () -> Unit,
    onStartVoice: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onPickImage: () -> Unit,
    onRemovePendingImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val value = text.value
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.08f).coerceIn(0.48f, 0.94f)
    } else {
        0.96f
    }

    Column(
        modifier = modifier
            .background(theme.navBarBg.copy(alpha = barBgAlpha)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )

        AnimatedContent(
            targetState = isRecordingVoice,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "composerMode",
        ) { recording ->
            if (recording) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(theme.divider.copy(alpha = 0.6f))
                            .bouncyClick(onClick = onCancelVoice),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "取消录音", tint = theme.textPrimary, modifier = Modifier.size(18.dp))
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(theme.accentRed.copy(alpha = 0.14f))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(theme.accentRed),
                            )
                            Text(
                                text = "正在录音...",
                                color = theme.accentRed,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Text(
                            text = String.format("%.1fs", voiceDurationSec),
                            color = theme.accentRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(theme.accentPrimary)
                            .bouncyClick(onClick = onStopAndSendVoice)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("发送语音", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (pendingImages.isNotEmpty()) {
                        PendingImageTray(
                            images = pendingImages,
                            onRemove = onRemovePendingImage,
                        )
                        val failedError = pendingImages.firstNotNullOfOrNull { item ->
                            if (item.state == PendingChatImageState.FAILED) item.error ?: "读取图片失败" else null
                        }
                        if (failedError != null) {
                            Text(
                                text = "图片未添加：$failedError（可点叉移除）",
                                color = theme.accentRed,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(theme.divider.copy(alpha = 0.45f))
                                .bouncyClick(onClick = onPickImage),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "选择图片",
                                tint = theme.textPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(theme.divider.copy(alpha = 0.45f))
                                .bouncyClick(onClick = { if (!isPreparingVoice) onStartVoice() }),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isPreparingVoice) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 1.8.dp,
                                    color = theme.accentPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Mic,
                                    contentDescription = "发送语音消息",
                                    tint = theme.textPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        val inputShape = RoundedCornerShape(18.dp)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(inputShape)
                                .background(theme.inputBg.copy(alpha = if (theme.appearance.hasWallpaper) 0.80f else 1f))
                                .border(0.6.dp, theme.divider, inputShape)
                                .padding(start = 13.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 2.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (value.isEmpty()) {
                                    Text(
                                        text = "输入消息...",
                                        color = theme.textMuted,
                                        fontSize = 14.5.sp,
                                    )
                                }
                                BasicTextField(
                                    value = value,
                                    onValueChange = onValueChange,
                                    textStyle = TextStyle(
                                        color = theme.textPrimary,
                                        fontSize = 14.5.sp,
                                        lineHeight = 20.sp,
                                    ),
                                    cursorBrush = SolidColor(theme.accentPrimary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                                    maxLines = 5,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            if (value.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = onInsertNewline),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                                        contentDescription = "换行",
                                        tint = theme.textMuted,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }

                        val canSend = ChatAttachmentPolicy.canSend(value, pendingImages)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (canSend) theme.accentPrimary else theme.divider)
                                .bouncyClick(enabled = canSend, onClick = onSend),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "发送",
                                tint = if (canSend) Color.White else theme.textMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
