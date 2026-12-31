package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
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
import androidx.compose.ui.graphics.Brush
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
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import dev.ringagent.network.ConnectionState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val QUICK_PROMPTS = listOf(
    "念念，在干嘛呢？",
    "帮我看看手机电量",
    "帮我定明早 8 点闹钟",
    "给我打个电话叫醒我",
)

/**
 * 微信 / Telegram 风格「对话」主页面。
 *
 * 设计要点：
 * - 单层清爽毛玻璃顶栏：念念头像 + 在线呼吸灯 + 一键语音通话 + 灵动岛演示入口，零多余配置堆砌；
 * - 中部自适应消息气泡流：直接走 Muse 官方加密通道与云端真·念念双向聊天，不夺舍；
 * - 底部悬浮毛玻璃输入栏：支持快捷话术胶囊、文字直发与一键语音通话。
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
    val displayName = ui.museUi.museName?.ifBlank { "念念" } ?: "念念"

    // 新消息到来或流式更新时平滑滚动到底部
    LaunchedEffect(ui.chatMessages.size, ui.chatMessages.lastOrNull()?.text?.length) {
        if (ui.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem(ui.chatMessages.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        // 1. 顶部清爽通讯栏（替代旧版丑陋的原生 ActionBar）
        ChatTopHeader(
            name = displayName,
            museOnline = museOnline,
            bridgeOnline = bridgeOnline,
            isPaired = ui.museUi.isPaired,
            callActive = ui.museCallActive,
            onCallClick = actions.onStartMuseDirectCall,
            onIslandWakeClick = actions.onWakeupToIsland,
            onStatusClick = onJumpToConnectionSettings,
        )

        // 若尚未配对，给出一张精致轻量的引导提示条，点一下直达配对页
        if (!ui.museUi.isPaired) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .bouncyClick(onClick = onJumpToConnectionSettings),
                cornerRadius = 18.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "尚未绑定云端真·念念",
                            color = theme.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "点此进入「设置 → 连接与配对」完成一次性蓝牙配对",
                            color = theme.textSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                    Text(
                        text = "去配对",
                        color = theme.accentPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(ui.chatMessages, key = { it.id }) { msg ->
                ChatBubbleRow(
                    message = msg,
                    assistantName = displayName,
                )
            }
        }

        // 3. 快捷话题建议胶囊
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QUICK_PROMPTS.forEach { prompt ->
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(theme.glassSurface.copy(alpha = (theme.appearance.glassOpacity * 0.85f).coerceIn(0.32f, 0.85f)))
                        .border(1.dp, theme.glassBorderTop, CircleShape)
                        .bouncyClick(enabled = !ui.isSendingChat) {
                            actions.onSendChatMessage(prompt)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = prompt,
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }

        // 4. 底部毛玻璃输入栏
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
            onVoiceCall = actions.onStartMuseDirectCall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomBarInset + 10.dp),
        )
    }
}

@Composable
private fun ChatTopHeader(
    name: String,
    museOnline: Boolean,
    bridgeOnline: Boolean,
    isPaired: Boolean,
    callActive: Boolean,
    onCallClick: () -> Unit,
    onIslandWakeClick: () -> Unit,
    onStatusClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val pulse = rememberInfiniteTransition(label = "onlineDot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotAlpha",
    )

    val statusText = when {
        callActive -> "正在语音通话中 · 点右侧回到通话"
        museOnline && bridgeOnline -> "云端官方通道 + 桥接双在线"
        museOnline -> "已直连云端真·$name（官方加密）"
        isPaired -> "已配对 · 正在连接云端..."
        else -> "未配对 · 点击前往配置"
    }
    val dotColor = when {
        callActive || museOnline -> theme.accentEmerald
        isPaired -> theme.accentAmber
        else -> theme.textMuted
    }

    LiquidGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        cornerRadius = 24.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 念念渐变头像 + 在线状态灯
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .bouncyClick(onClick = onStatusClick),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky)
                            )
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = name.take(1).ifBlank { "念" },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(theme.canvasElevated)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = if (museOnline || callActive) dotAlpha else 1f)),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onStatusClick),
            ) {
                Text(
                    text = name,
                    color = theme.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusText,
                    color = theme.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 顶部灵动岛快捷语音唤起按钮
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(theme.accentSky.copy(alpha = if (theme.isDark) 0.16f else 0.14f))
                    .border(1.dp, theme.accentSky.copy(alpha = 0.35f), CircleShape)
                    .bouncyClick(onClick = onIslandWakeClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = "灵动岛呼叫",
                    tint = theme.accentSky,
                    modifier = Modifier.size(19.dp),
                )
            }

            // 一键拨打真·念念语音电话按钮
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            if (callActive) {
                                listOf(LiquidColors.AccentEmerald, Color(0xFF059669))
                            } else {
                                listOf(LiquidColors.AccentBlue, LiquidColors.AccentIndigo)
                            }
                        )
                    )
                    .bouncyClick(onClick = onCallClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (callActive) Icons.Rounded.GraphicEq else Icons.Rounded.Call,
                    contentDescription = "拨打语音电话",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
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
        enter = fadeIn(tween(220)) + slideInVertically(
            initialOffsetY = { it / 4 },
            animationSpec = tween(240, easing = FastOutSlowInEasing),
        ),
    ) {
        when (message.role) {
            ChatRole.SYSTEM -> {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = message.text,
                        color = theme.textMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(theme.glassSurface.copy(alpha = 0.45f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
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
                            .widthIn(max = 286.dp)
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(theme.bubbleUserStart, theme.bubbleUserEnd)
                                )
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = message.text,
                            color = theme.bubbleUserText,
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = formatShortTime(message.timestampMs),
                        color = theme.textMuted,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(end = 4.dp),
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
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky))
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = assistantName.take(1).ifBlank { "念" },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.widthIn(max = 282.dp)) {
                        val bubbleShape = RoundedCornerShape(
                            topStart = 6.dp,
                            topEnd = 20.dp,
                            bottomStart = 20.dp,
                            bottomEnd = 20.dp,
                        )
                        Box(
                            modifier = Modifier
                                .clip(bubbleShape)
                                .background(
                                    theme.bubbleAssistantBg.copy(
                                        alpha = (theme.appearance.glassOpacity + 0.14f).coerceIn(0.45f, 0.94f)
                                    )
                                )
                                .border(1.dp, theme.glassBorderTop, bubbleShape)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (message.streaming && message.text.isBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = theme.accentSky,
                                        )
                                        Text(
                                            text = "念念正在思考回复...",
                                            color = theme.textSecondary,
                                            fontSize = 13.sp,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = message.text,
                                        color = theme.textPrimary,
                                        fontSize = 14.5.sp,
                                        lineHeight = 21.sp,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 4.dp),
                        ) {
                            Text(
                                text = formatShortTime(message.timestampMs),
                                color = theme.textMuted,
                                fontSize = 10.5.sp,
                            )
                            if (!message.badge.isNullOrBlank()) {
                                Text(
                                    text = "· ${message.badge}",
                                    color = theme.accentSky,
                                    fontSize = 10.5.sp,
                                )
                            }
                        }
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
    onVoiceCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(26.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(theme.inputBg.copy(alpha = (theme.appearance.glassOpacity + 0.16f).coerceIn(0.55f, 0.94f)))
            .border(1.dp, theme.glassBorderTop, shape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(theme.accentPrimary.copy(alpha = 0.14f))
                .bouncyClick(onClick = onVoiceCall),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = "语音通话",
                tint = theme.accentPrimary,
                modifier = Modifier.size(19.dp),
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = "给云端真·念念发消息...",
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
                .background(
                    if (canSend) {
                        Brush.linearGradient(listOf(LiquidColors.AccentBlue, LiquidColors.AccentIndigo))
                    } else {
                        Brush.linearGradient(listOf(theme.divider, theme.divider))
                    }
                )
                .bouncyClick(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            if (isSending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "发送",
                    tint = if (canSend) Color.White else theme.textMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

internal fun formatShortTime(ts: Long): String {
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
