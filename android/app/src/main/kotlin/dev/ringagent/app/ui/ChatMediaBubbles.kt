// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image as ComposeImage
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ChatInboundAudio
import dev.ringagent.app.ChatInboundImage
import dev.ringagent.app.ChatOptionWidget
import dev.ringagent.app.ChatVoicePlayer
import dev.ringagent.app.InboundVoicePlaybackState
import dev.ringagent.app.MuseChatPresentation
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 对话流富媒体气泡组件集合（从 [ChatScreen.kt] 拆离）：
 * 包含官方语音播放器（含倍速与拖动）、交互选项卡片、入站图片展示与采样解码工具。
 */
@Composable
internal fun TtsVoiceBubble(
    isLoading: Boolean,
    playback: InboundVoicePlaybackState?,
    durationHintMs: Long,
    transcript: String?,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
) {
    val theme = LocalRingTheme.current
    val active = playback != null
    val isPlaying = active && playback?.isPlaying == true
    val isPaused = active && playback?.isPaused == true
    var dragging by remember { mutableStateOf(false) }
    var draggedMs by remember { mutableLongStateOf(0L) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (!active) dragging = false
    }

    val durationMs = (if (active) playback?.durationMs?.takeIf { it > 0L } ?: durationHintMs else durationHintMs)
        .coerceAtLeast(0L)
    val currentMs = if (active) playback?.positionMs?.coerceIn(0L, durationMs) ?: 0L else 0L
    val shownMs = if (dragging && active) draggedMs.coerceIn(0L, durationMs) else currentMs
    val speed = if (active) playback?.speed ?: 1f else 1f

    Column(
        modifier = Modifier.width(250.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) theme.accentEmerald else theme.accentPrimary)
                    .clickable(enabled = !isLoading, onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.8.dp,
                        color = Color.White,
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = when {
                            isPlaying -> "暂停官方语音"
                            isPaused -> "继续播放官方语音"
                            else -> "播放官方语音"
                        },
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isLoading -> "正在获取官方语音…"
                        isPlaying -> "正在播放官方语音"
                        isPaused -> "已暂停 · 官方语音"
                        else -> "Muse 官方语音"
                    },
                    color = theme.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isLoading) "由官方语音合成" else "${formatPlaybackClock(shownMs)} / ${formatPlaybackClock(durationMs)}",
                    color = theme.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Box {
                Text(
                    text = formatPlaybackSpeed(speed),
                    color = if (active) theme.accentPrimary else theme.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.glassSurface.copy(alpha = if (theme.isDark) 0.46f else 0.78f))
                        .clickable(enabled = active && !isLoading) { speedMenuExpanded = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false },
                ) {
                    ChatVoicePlayer.PLAYBACK_SPEEDS.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = formatPlaybackSpeed(option),
                                    color = if (option == speed) theme.accentPrimary else theme.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (option == speed) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                speedMenuExpanded = false
                                onSetSpeed(option)
                            },
                        )
                    }
                }
            }
        }
        Slider(
            value = shownMs.toFloat(),
            onValueChange = { value ->
                dragging = true
                draggedMs = value.toLong()
            },
            onValueChangeFinished = {
                dragging = false
                onSeek(draggedMs)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            enabled = active && !isLoading && durationMs > 0L,
            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = theme.accentPrimary,
                activeTrackColor = theme.accentPrimary,
                inactiveTrackColor = theme.divider,
                disabledThumbColor = theme.textMuted,
                disabledActiveTrackColor = theme.divider,
                disabledInactiveTrackColor = theme.divider.copy(alpha = 0.55f),
            ),
        )
        if (!transcript.isNullOrBlank()) {
            Column(
                modifier = Modifier.padding(top = 3.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "语音文字稿",
                    color = theme.accentPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = transcript,
                    color = theme.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
internal fun OptionWidgetCard(
    widget: ChatOptionWidget,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val locked = widget.selectedText != null ||
        widget.pendingSelection != null ||
        (widget.sendError != null && !widget.retryable)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        widget.title?.takeIf { it.isNotBlank() }?.let { title ->
            Text(
                text = title,
                color = theme.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp,
            )
        }
        widget.options.forEach { option ->
            val selected = widget.selectedText == option
            val pending = widget.pendingSelection == option
            val canTap = enabled && !locked
            val shape = RoundedCornerShape(10.dp)
            val container = when {
                selected -> theme.accentEmerald.copy(alpha = if (theme.isDark) 0.18f else 0.13f)
                pending -> theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)
                else -> theme.glassSurface.copy(alpha = if (theme.isDark) 0.50f else 0.72f)
            }
            val outline = when {
                selected -> theme.accentEmerald.copy(alpha = 0.50f)
                pending -> theme.accentPrimary.copy(alpha = 0.55f)
                else -> theme.divider
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (!selected && !pending && locked) 0.58f else 1f)
                    .clip(shape)
                    .background(container)
                    .border(0.8.dp, outline, shape)
                    .clickable(enabled = canTap) { onSelect(option) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (pending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.6.dp,
                        color = theme.accentPrimary,
                    )
                } else if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "已选择",
                        tint = theme.accentEmerald,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = option,
                    color = if (selected) theme.textPrimary else theme.textPrimary.copy(alpha = 0.92f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = if (selected || pending) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        widget.pendingSelection?.let { pending ->
            Text(
                text = "正在发送「$pending」…",
                color = theme.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
        widget.sendError?.takeIf { it.isNotBlank() }?.let { error ->
            Text(
                text = if (widget.retryable) "发送失败：$error（点选项重试）" else error,
                color = theme.accentRed,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
internal fun InboundAudioStack(
    audios: List<ChatInboundAudio>,
    cloudMessageId: String?,
    playback: InboundVoicePlaybackState,
    onToggle: (ChatInboundAudio) -> Unit,
    onSeek: (String, Long) -> Unit,
    onSetSpeed: (String, Float) -> Unit,
    onRetry: (cloudMessageId: String, audioId: String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        audios.forEach { audio ->
            InboundAudioPlayerCard(
                audio = audio,
                cloudMessageId = cloudMessageId,
                playback = playback,
                onToggle = { onToggle(audio) },
                onSeek = { positionMs -> onSeek(audio.id, positionMs) },
                onSetSpeed = { speed -> onSetSpeed(audio.id, speed) },
                onRetry = onRetry,
            )
        }
    }
}

/**
 * Muse 云端生成的音频附件：只播放官方原文件，提供暂停、拖动进度和倍速。
 * 下载失败时保留重试入口；不用本地合成音替代官方资源。
 */
@Composable
private fun InboundAudioPlayerCard(
    audio: ChatInboundAudio,
    cloudMessageId: String?,
    playback: InboundVoicePlaybackState,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onRetry: (cloudMessageId: String, audioId: String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val active = playback.activeId == audio.id
    val isPlaying = active && playback.isPlaying
    val isPaused = active && playback.isPaused
    val readyFile = audio.localPath?.let { path -> File(path).let { it.isFile && it.length() > 0L } } == true

    if (!readyFile) {
        Column(
            modifier = Modifier
                .width(248.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(theme.accentPrimary.copy(alpha = if (theme.isDark) 0.12f else 0.07f))
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (audio.localPath == null && audio.error == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = theme.accentPrimary,
                    )
                    Text(
                        text = "正在加载官方语音…",
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                    )
                }
            } else {
                Text(
                    text = audio.error?.let { "语音加载失败：$it" } ?: "语音文件不可用，请重新获取",
                    color = theme.accentRed,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                val cloudId = cloudMessageId
                if (!cloudId.isNullOrBlank()) {
                    Text(
                        text = "重试",
                        color = theme.accentPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onRetry(cloudId, audio.id) }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
        }
        return
    }

    var dragging by remember(audio.id) { mutableStateOf(false) }
    var draggedMs by remember(audio.id) { mutableLongStateOf(0L) }
    var speedMenuExpanded by remember(audio.id) { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (!active) dragging = false
    }

    val durationMs = (if (active && playback.durationMs > 0L) playback.durationMs else audio.durationMs)
        .coerceAtLeast(0L)
    val currentMs = if (active) playback.positionMs.coerceIn(0L, durationMs) else 0L
    val shownMs = if (dragging && active) draggedMs.coerceIn(0L, durationMs) else currentMs
    val speed = if (active) playback.speed else 1f
    val controlShape = RoundedCornerShape(12.dp)

    Column(
        modifier = Modifier
            .width(248.dp)
            .clip(controlShape)
            .background(theme.accentPrimary.copy(alpha = if (theme.isDark) 0.12f else 0.07f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) theme.accentEmerald else theme.accentPrimary)
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = when {
                        isPlaying -> "暂停语音"
                        isPaused -> "继续播放语音"
                        else -> "播放语音"
                    },
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isPlaying -> "正在播放官方语音"
                        isPaused -> "已暂停"
                        else -> "官方语音"
                    },
                    color = theme.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatPlaybackClock(shownMs)} / ${formatPlaybackClock(durationMs)}",
                    color = theme.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Box {
                Text(
                    text = formatPlaybackSpeed(speed),
                    color = if (active) theme.accentPrimary else theme.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.glassSurface.copy(alpha = if (theme.isDark) 0.46f else 0.78f))
                        .clickable(enabled = active) { speedMenuExpanded = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false },
                ) {
                    ChatVoicePlayer.INBOUND_SPEEDS.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = formatPlaybackSpeed(option),
                                    color = if (option == speed) theme.accentPrimary else theme.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (option == speed) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                speedMenuExpanded = false
                                onSetSpeed(option)
                            },
                        )
                    }
                }
            }
        }
        val visibleLabel = MuseChatPresentation.visibleAudioLabel(audio)
        if (visibleLabel != null) {
            Text(
                text = visibleLabel,
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
            )
        }
        Slider(
            value = shownMs.toFloat(),
            onValueChange = { value ->
                dragging = true
                draggedMs = value.toLong()
            },
            onValueChangeFinished = {
                dragging = false
                onSeek(draggedMs)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            enabled = active && durationMs > 0L,
            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = theme.accentPrimary,
                activeTrackColor = theme.accentPrimary,
                inactiveTrackColor = theme.divider,
                disabledThumbColor = theme.textMuted,
                disabledActiveTrackColor = theme.divider,
                disabledInactiveTrackColor = theme.divider.copy(alpha = 0.55f),
            ),
        )
    }
}

private fun formatPlaybackClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(Locale.US, minutes, seconds)
}

private fun formatPlaybackSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

@Composable
internal fun InboundImageStack(
    images: List<ChatInboundImage>,
    tint: Color,
    fromUser: Boolean = false,
    onPreview: (path: String, mimeType: String?) -> Unit,
    onRetry: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        images.forEach { image ->
            InboundImageItem(
                image = image,
                tint = tint,
                fromUser = fromUser,
                onPreview = onPreview,
                onRetry = { onRetry(image.id) },
            )
        }
    }
}

@Composable
private fun InboundImageItem(
    image: ChatInboundImage,
    tint: Color,
    fromUser: Boolean,
    onPreview: (path: String, mimeType: String?) -> Unit,
    onRetry: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    val localPath = image.localPath
    val errorBg = if (fromUser) Color.White.copy(alpha = 0.14f)
        else theme.accentRed.copy(alpha = if (theme.isDark) 0.12f else 0.07f)
    val errorBorder = if (fromUser) Color.White.copy(alpha = 0.28f) else theme.accentRed.copy(alpha = 0.28f)
    val errorTitle = if (fromUser) Color.White else theme.textPrimary
    val errorDetail = if (fromUser) Color.White.copy(alpha = 0.82f) else theme.textSecondary
    val retryColor = if (fromUser) Color.White else theme.accentPrimary
    when {
        !localPath.isNullOrBlank() -> AsyncChatImage(
            path = localPath,
            tint = tint,
            contentDescription = if (fromUser) "我发送的图片" else "Muse 发送的图片",
            onClick = { onPreview(localPath, image.mimeType) },
        )
        !image.error.isNullOrBlank() -> Column(
            modifier = Modifier
                .width(230.dp)
                .clip(shape)
                .background(errorBg)
                .border(0.8.dp, errorBorder, shape)
                .padding(horizontal = 11.dp, vertical = 9.dp),
        ) {
            Text(
                text = "图片没能加载",
                color = errorTitle,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = image.error,
                color = errorDetail,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "重试",
                color = retryColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        else -> Row(
            modifier = Modifier
                .width(220.dp)
                .height(108.dp)
                .clip(shape)
                .background(if (fromUser) Color.White.copy(alpha = 0.12f) else theme.divider.copy(alpha = 0.22f))
                .border(0.8.dp, if (fromUser) Color.White.copy(alpha = 0.22f) else theme.divider, shape),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.7.dp,
                color = if (fromUser) Color.White else theme.accentPrimary,
            )
            Spacer(Modifier.width(8.dp))
            Text("正在加载图片…", color = tint, fontSize = 12.sp)
        }
    }
}

/**
 * 聊天图片在 IO 线程按显示尺寸采样解码，避免大图在主线程解码造成掉帧和额外内存峰值。
 */
@Composable
internal fun AsyncChatImage(
    path: String,
    tint: Color,
    contentDescription: String = "我发送的图片",
    onClick: (() -> Unit)? = null,
) {
    var bitmap by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) { decodeSampledChatImage(path) }
        bitmap = loaded
        failed = loaded == null
    }
    val image = bitmap
    when {
        image != null -> ComposeImage(
            bitmap = image,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = 236.dp)
                .heightIn(max = 300.dp)
                .clip(RoundedCornerShape(10.dp))
                .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod },
        )
        failed -> Text("图片在本机已不可用", color = tint, fontSize = 14.sp)
        else -> Box(
            modifier = Modifier
                .width(150.dp)
                .height(104.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("图片加载中…", color = tint.copy(alpha = 0.78f), fontSize = 12.5.sp)
        }
    }
}

internal fun decodeSampledChatImage(path: String, maxEdgePx: Int = 1080): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxEdgePx || bounds.outHeight / sampleSize > maxEdgePx) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeFile(path, options)?.asImageBitmap()
    }.getOrNull()
}
