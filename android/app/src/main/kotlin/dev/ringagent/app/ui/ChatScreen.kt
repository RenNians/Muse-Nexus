package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 简洁克制的「对话」主页面（BETA 0.4 完整通讯体验版）。
 *
 * 新增与修复亮点：
 * 1. Markdown 原生渲染（标题、加粗、斜体、列表、行内代码与可复制代码块）；
 * 2. 支持连续发送多条消息，不因云端正在生成而锁死输入框；
 * 3. 回车/输入法发送键直接发送，旁置轻量换行键支持多行输入；
 * 4. 聊天框双向语音：左侧一键录语音发送给云端 Muse，助手每条回复均可点击播放官方原声语音；
 * 5. 默认定位至最新消息 + 离开底部时自动淡出「回到底部」悬浮按钮（到达底部自动隐藏）；
 * 6. 键盘弹起时由外层 Shell 自动收起底栏，输入框严丝合缝贴紧键盘无多余空隙。
 */
@Composable
fun ChatScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    bottomBarInset: Dp,
    onJumpToConnectionSettings: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (ui.chatMessages.size - 1).coerceAtLeast(0),
    )
    var draftText by rememberSaveable { mutableStateOf("") }
    var hasInitializedScroll by remember { mutableStateOf(false) }

    val museOnline = ui.museUi.connectedVmId != null
    val bridgeOnline = ui.connectionState == ConnectionState.CONNECTED_AUTHED
    val displayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"

    // 自动检测列表是否处于底部附近；仅当用户向上翻阅历史记录时才显示「回到底部」按钮
    val isAtBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            if (total <= 1) return@derivedStateOf true
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= total - 2
        }
    }
    val showScrollToBottom by remember {
        derivedStateOf { ui.chatMessages.size > 2 && !isAtBottom }
    }

    // 首次进入直接定位到最底最新消息；后续仅在用户处于底部附近时自动平滑跟滚
    LaunchedEffect(ui.chatMessages.size, ui.chatMessages.lastOrNull()?.text?.length) {
        val lastIdx = ui.chatMessages.lastIndex
        if (lastIdx < 0) return@LaunchedEffect
        if (!hasInitializedScroll) {
            listState.scrollToItem(lastIdx)
            hasInitializedScroll = true
        } else if (isAtBottom) {
            listState.animateScrollToItem(lastIdx)
        }
    }

    fun submitDraft() {
        val content = draftText.trim()
        if (content.isNotEmpty()) {
            draftText = ""
            actions.onSendChatMessage(content)
            scope.launch {
                val target = ui.chatMessages.size
                if (target > 0) listState.animateScrollToItem(target)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 1. 贴顶 Apple 风格导航栏
        ChatTopNavigationBar(
            name = displayName,
            museOnline = museOnline,
            bridgeOnline = bridgeOnline,
            isPaired = ui.museUi.isPaired,
            callActive = ui.museCallActive,
            pendingCount = ui.pendingChatCount,
            onCallClick = actions.onStartMuseDirectCall,
            onHeaderClick = onJumpToConnectionSettings,
        )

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

        // 2. 消息流 + 自动显隐的「跳至最新消息」悬浮按钮
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(ui.chatMessages, key = { it.id }) { msg ->
                    ChatBubbleRow(
                        message = msg,
                        assistantName = displayName,
                        isPlayingTts = ui.playingTtsMessageId == msg.id,
                        isLoadingTts = ui.loadingTtsMessageId == msg.id,
                        onPlayTts = { actions.onPlayMessageTts(msg) },
                    )
                }
            }

            // 自动检测显隐的「回到底部」悬浮按钮（平时隐藏，仅在离开底部时平滑淡出）
            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom,
                enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.85f, animationSpec = tween(180)),
                exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.85f, animationSpec = tween(150)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(theme.canvasElevated)
                        .border(0.6.dp, theme.divider, CircleShape)
                        .bouncyClick {
                            scope.launch {
                                val last = ui.chatMessages.lastIndex
                                if (last >= 0) listState.animateScrollToItem(last)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = "回到底部最新消息",
                        tint = theme.accentPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        // 录音状态错误或提示条
        if (ui.chatVoiceHint.isNotBlank()) {
            Text(
                text = ui.chatVoiceHint,
                color = theme.accentRed,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        // 3. 紧贴底栏/键盘上沿的清爽输入栏（支持语音条录音、回车直接发送、轻量换行、连发不锁死）
        ChatComposerBar(
            value = draftText,
            isRecordingVoice = ui.isRecordingChatVoice,
            voiceDurationSec = ui.chatVoiceDurationSec,
            onValueChange = { draftText = it },
            onInsertNewline = { draftText += "\n" },
            onSend = { submitDraft() },
            onStartVoice = actions.onStartChatVoiceRecord,
            onStopAndSendVoice = actions.onStopAndSendChatVoice,
            onCancelVoice = actions.onCancelChatVoiceRecord,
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
    pendingCount: Int,
    onCallClick: () -> Unit,
    onHeaderClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val statusText = when {
        callActive -> "语音通话中"
        pendingCount > 0 -> "正在回复中..."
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
                .height(54.dp)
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
    isPlayingTts: Boolean,
    isLoadingTts: Boolean,
    onPlayTts: () -> Unit,
) {
    val theme = LocalRingTheme.current
    var appeared by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { appeared = true }

    AnimatedVisibility(
        visible = appeared,
        enter = fadeIn(tween(170)) + slideInVertically(
            initialOffsetY = { it / 6 },
            animationSpec = tween(190, easing = FastOutSlowInEasing),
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
                        color = if (theme.appearance.hasWallpaper) theme.textSecondary else theme.textMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                theme.glassSurface.copy(
                                    alpha = if (theme.appearance.hasWallpaper) 0.78f else 0.90f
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
                        if (message.voiceDurationSec != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "语音消息 · ${message.voiceDurationSec}\"",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        } else {
                            Text(
                                text = message.text,
                                color = theme.bubbleUserText,
                                fontSize = 14.5.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = formatShortTime(message.timestampMs),
                        color = if (theme.appearance.hasWallpaper) theme.textSecondary else theme.textMuted,
                        fontSize = 10.5.sp,
                        modifier = if (theme.appearance.hasWallpaper) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(theme.glassSurface.copy(alpha = 0.70f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        } else {
                            Modifier.padding(end = 2.dp)
                        },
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
                    Column(modifier = Modifier.widthIn(max = 282.dp)) {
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
                                MarkdownText(
                                    markdown = message.text,
                                    textColor = theme.textPrimary,
                                )
                            }
                        }

                        // 底部时间 + 官方原声语音朗读按钮（壁纸模式下加柔底确保高对比可读）
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp, start = 2.dp)
                                .then(
                                    if (theme.appearance.hasWallpaper) {
                                        Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(theme.glassSurface.copy(alpha = 0.72f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    } else {
                                        Modifier
                                    }
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = formatShortTime(message.timestampMs),
                                color = if (theme.appearance.hasWallpaper) theme.textSecondary else theme.textMuted,
                                fontSize = 10.5.sp,
                            )
                            if (!message.streaming && message.text.isNotBlank()) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(enabled = !isLoadingTts, onClick = onPlayTts)
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (isLoadingTts) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(11.dp),
                                            strokeWidth = 1.6.dp,
                                            color = theme.accentPrimary,
                                        )
                                        Text("合成语音中...", color = theme.accentPrimary, fontSize = 11.sp)
                                    } else {
                                        Icon(
                                            imageVector = if (isPlayingTts) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                                            contentDescription = "播放语音",
                                            tint = if (isPlayingTts) theme.accentEmerald else theme.textSecondary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = if (isPlayingTts) "停止播放" else "语音播放",
                                            color = if (isPlayingTts) theme.accentEmerald else theme.textSecondary,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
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
    isRecordingVoice: Boolean,
    voiceDurationSec: Float,
    onValueChange: (String) -> Unit,
    onInsertNewline: () -> Unit,
    onSend: () -> Unit,
    onStartVoice: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onCancelVoice: () -> Unit,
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

        AnimatedContent(
            targetState = isRecordingVoice,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "composerMode",
        ) { recording ->
            if (recording) {
                // 语音录制状态条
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
                // 文字 + 换行 + 语音入口输入栏（绝不因等待回复而锁死，支持连续发送）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    // 录制语音消息按钮
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(theme.divider.copy(alpha = 0.45f))
                            .bouncyClick(onClick = onStartVoice),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "发送语音消息",
                            tint = theme.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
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

                        // 轻量换行辅助键（因为键盘回车已绑定直接发送，点此可随时插入换行）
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

                    val canSend = value.isNotBlank()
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

internal fun formatShortTime(ts: Long): String {
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
