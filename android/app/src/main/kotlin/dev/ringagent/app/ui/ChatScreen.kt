package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ChatRole
import dev.ringagent.app.ChatUiMessage
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import dev.ringagent.network.ConnectionState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 简洁克制的「对话」主页面（参考 Apple Messages / Telegram 层次结构）。
 *
 * - 贴顶清爽顶栏 + 极细 0.5dp 分割线；
 * - 干掉所有多余默认消息模板，保留纯净的消息流与紧凑底部输入栏；
 * - 顶栏电话图标默认进入全屏实时语音通话，最小化或关闭全屏后再自动转入灵动岛。
 */
@Composable
fun ChatScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    bottomBarInset: Dp,
    onJumpToConnectionSettings: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val listState = rememberLazyListState()
    var draftText by rememberSaveable { mutableStateOf("") }

    val museOnline = ui.museUi.connectedVmId != null
    val bridgeOnline = ui.connectionState == ConnectionState.CONNECTED_AUTHED
    val displayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"

    LaunchedEffect(ui.chatMessages.size, ui.chatMessages.lastOrNull()?.text?.length) {
        if (ui.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(ui.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // 1. 贴顶 Apple 风格清爽导航栏
        ChatTopNavigationBar(
            name = displayName,
            museOnline = museOnline,
            bridgeOnline = bridgeOnline,
            isPaired = ui.museUi.isPaired,
            callActive = ui.museCallActive,
            onCallClick = actions.onStartMuseDirectCall,
            onHeaderClick = onJumpToConnectionSettings,
        )

        // 未配对时的克制横幅提示
        if (!ui.museUi.isPaired) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .bouncyClick(onClick = onJumpToConnectionSettings),
                cornerRadius = 12.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "尚未连接云端 Muse 设备",
                            color = theme.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "前往「设置 → 连接与配对」完成一次官方蓝牙配对",
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = theme.accentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // 2. 消息气泡列表
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(ui.chatMessages, key = { it.id }) { msg ->
                ChatBubbleRow(
                    message = msg,
                    assistantName = displayName,
                )
            }
        }

        // 3. 简洁底部输入栏（已彻底移除多余快捷模板）
        ChatComposerBar(
            value = draftText,
            isSending = ui.isSendingChat,
            onValueChange = { draftText = it },
            onSend = {
                val content = draftText.trim()
                if (content.isNotEmpty()) {
                    draftText = ""
                    actions.onSendChatMessage(content)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomBarInset),
        )
    }
}

@Composable
private fun ChatTopNavigationBar(
    name: String,
    museOnline: Boolean,
    bridgeOnline: Boolean,
    isPaired: Boolean,
    callActive: Boolean,
    onCallClick: () -> Unit,
    onHeaderClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val statusText = when {
        callActive -> "语音通话中"
        museOnline && bridgeOnline -> "在线 · 官方通道与桥接"
        museOnline -> "在线 · 官方加密通道"
        isPaired -> "已配对 · 连接中"
        else -> "未配对"
    }
    val dotColor = when {
        callActive || museOnline -> theme.accentEmerald
        isPaired -> theme.accentAmber
        else -> theme.textMuted
    }
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.06f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.navBarBg.copy(alpha = barBgAlpha))
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onHeaderClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = name.take(1).ifBlank { "M" },
                        color = theme.accentPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column {
                    Text(
                        text = name,
                        color = theme.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = statusText,
                            color = theme.textSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 单一清晰通话入口：默认拉起全屏语音通话
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (callActive) theme.accentEmerald.copy(alpha = 0.16f)
                        else theme.accentPrimary.copy(alpha = if (theme.isDark) 0.16f else 0.10f)
                    )
                    .bouncyClick(onClick = onCallClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (callActive) Icons.Rounded.GraphicEq else Icons.Rounded.Call,
                    contentDescription = "发起语音通话",
                    tint = if (callActive) theme.accentEmerald else theme.accentPrimary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )
    }
}

@Composable
private fun ChatBubbleRow(
    message: ChatUiMessage,
    assistantName: String,
) {
    val theme = LocalRingTheme.current
    var appeared by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { appeared = true }

    AnimatedVisibility(
        visible = appeared,
        enter = fadeIn(tween(180)) + slideInVertically(
            initialOffsetY = { it / 6 },
            animationSpec = tween(200, easing = FastOutSlowInEasing),
        ),
    ) {
        when (message.role) {
            ChatRole.SYSTEM -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = message.text,
                        color = theme.textMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                theme.glassSurface.copy(
                                    alpha = if (theme.appearance.hasWallpaper) 0.62f else 0.85f
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            ChatRole.USER -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 5.dp))
                            .background(theme.bubbleUserStart)
                            .padding(horizontal = 13.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = message.text,
                            color = theme.bubbleUserText,
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = formatShortTime(message.timestampMs),
                        color = theme.textMuted,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(end = 2.dp),
                    )
                }
            }
            ChatRole.ASSISTANT -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = assistantName.take(1).ifBlank { "M" },
                            color = theme.accentPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.widthIn(max = 278.dp)) {
                        val bubbleShape = RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = 5.dp,
                            bottomEnd = 16.dp,
                        )
                        val bubbleAlpha = if (theme.appearance.hasWallpaper) {
                            (theme.appearance.glassOpacity + 0.08f).coerceIn(0.42f, 0.94f)
                        } else {
                            1f
                        }
                        Box(
                            modifier = Modifier
                                .clip(bubbleShape)
                                .background(theme.bubbleAssistantBg.copy(alpha = bubbleAlpha))
                                .border(0.6.dp, theme.divider, bubbleShape)
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                        ) {
                            if (message.streaming && message.text.isBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 1.8.dp,
                                        color = theme.accentPrimary,
                                    )
                                    Text(
                                        text = "正在等待云端回复...",
                                        color = theme.textSecondary,
                                        fontSize = 13.sp,
                                    )
                                }
                            } else {
                                Text(
                                    text = message.text,
                                    color = theme.textPrimary,
                                    fontSize = 14.5.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = formatShortTime(message.timestampMs),
                            color = theme.textMuted,
                            fontSize = 10.5.sp,
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    value: String,
    isSending: Boolean,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val inputShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(inputShape)
                    .background(theme.inputBg.copy(alpha = if (theme.appearance.hasWallpaper) 0.78f else 1f))
                    .border(0.6.dp, theme.divider, inputShape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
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
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val canSend = value.isNotBlank() && !isSending
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (canSend) theme.accentPrimary else theme.divider)
                    .bouncyClick(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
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

internal fun formatShortTime(ts: Long): String {
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
