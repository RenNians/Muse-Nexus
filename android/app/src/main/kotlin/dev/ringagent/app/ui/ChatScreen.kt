package dev.ringagent.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import kotlin.math.roundToInt

/**
 * 简洁克制的「对话」主页面（v0.6 IM 级通讯体验版）。
 *
 * 核心体验修复与升级：
 * 1. 采用 IM 工业标准 `LazyColumn(reverseLayout = true)`，最新一条消息固定锚定 index=0 最底像素，
 *    彻底根除“进入不显示最新一条 / 分批跳动 / 点回到底部滚不到底”顽疾；
 * 2. 支持任意消息**左滑快捷引用**与**长按菜单（回复 / 复制 / 官方原声朗读）**，气泡顶部展示可点击跳回的引用块；
 * 3. 接入常驻 `/chat/subscribe` 与非阻塞连续发送，支持连发多条消息由云端 Muse 原生合并阅读；
 * 4. 去除每条文字气泡下常驻的语音播放按钮，仅将真正的语音消息渲染为简洁声波气泡。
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
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = 0)

    var draftText by rememberSaveable { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<ChatUiMessage?>(null) }

    val museOnline = ui.museUi.connectedVmId != null
    val bridgeOnline = ui.connectionState == ConnectionState.CONNECTED_AUTHED
    val displayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"

    // 反序供 reverseLayout=true 使用：index=0 永远是最新一条消息的底部
    val reversedMessages = remember(ui.chatMessages) { ui.chatMessages.asReversed() }

    val isAtBottom by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 90
        }
    }
    val showScrollToBottom by remember {
        derivedStateOf { reversedMessages.size > 1 && !isAtBottom }
    }

    // 仅当用户本来就停在底部时，新消息到达自动保持严丝合缝贴底
    LaunchedEffect(reversedMessages.firstOrNull()?.id, reversedMessages.firstOrNull()?.text?.length) {
        if (reversedMessages.isNotEmpty() && isAtBottom) {
            listState.scrollToItem(0, 0)
        }
    }

    fun submitDraft() {
        val content = draftText.trim()
        if (content.isNotEmpty()) {
            val quoted = replyTarget
            draftText = ""
            replyTarget = null
            actions.onSendChatMessage(content, quoted)
            scope.launch {
                listState.animateScrollToItem(0, 0)
            }
        }
    }

    fun jumpToMessageById(targetId: String) {
        val idx = reversedMessages.indexOfFirst { it.id == targetId || it.cloudMessageId == targetId }
        if (idx >= 0) {
            scope.launch {
                listState.animateScrollToItem(idx)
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
            isCloudTyping = ui.isCloudTyping || ui.pendingChatCount > 0,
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

        // 2. reverseLayout=true 消息流（首帧即钉死在最新一条消息底部，零分批跳动）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
            ) {
                items(reversedMessages, key = { it.id }) { msg ->
                    ChatBubbleRow(
                        message = msg,
                        assistantName = displayName,
                        isPlayingTts = ui.playingTtsMessageId == msg.id,
                        isLoadingTts = ui.loadingTtsMessageId == msg.id,
                        onPlayVoice = { actions.onPlayMessageTts(msg) },
                        onReply = { replyTarget = msg },
                        onCopy = {
                            if (msg.text.isNotBlank()) {
                                clipboard.setText(AnnotatedString(msg.text))
                            }
                        },
                        onClickQuote = { qid -> jumpToMessageById(qid) },
                    )
                }
            }

            // 自动检测显隐的「回到底部」悬浮按钮（点一下 100% 精准落回 index=0 最底像素）
            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom,
                enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.85f, animationSpec = tween(160)),
                exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.85f, animationSpec = tween(140)),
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
                                listState.animateScrollToItem(0, 0)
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

        // 录音或语音提示条
        if (ui.chatVoiceHint.isNotBlank()) {
            Text(
                text = ui.chatVoiceHint,
                color = theme.accentRed,
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        // 3. 选中引用回复时，在输入框正上方平滑展示紧凑引用预览条
        AnimatedVisibility(
            visible = replyTarget != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(110)),
        ) {
            val target = replyTarget
            if (target != null) {
                ReplyPreviewStrip(
                    sender = if (target.role == ChatRole.USER) "我" else displayName,
                    preview = if (target.isVoiceMessage || target.voiceDurationSec != null) {
                        "[语音消息 ${target.voiceDurationSec ?: 1}\"] ${target.text}".trim()
                    } else {
                        target.text
                    },
                    onCancel = { replyTarget = null },
                )
            }
        }

        // 4. 紧贴底栏/键盘上沿的清爽输入栏（支持语音条录音、回车直接发送、轻量换行、连发不锁死）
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
private fun ReplyPreviewStrip(
    sender: String,
    preview: String,
    onCancel: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val bgAlpha = if (theme.appearance.hasWallpaper) 0.88f else 0.96f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.navBarBg.copy(alpha = bgAlpha))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(theme.accentPrimary),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "回复 $sender",
                color = theme.accentPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = preview.replace('\n', ' '),
                color = theme.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onCancel),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "取消引用",
                tint = theme.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun ChatTopNavigationBar(
    name: String,
    museOnline: Boolean,
    bridgeOnline: Boolean,
    isPaired: Boolean,
    callActive: Boolean,
    isCloudTyping: Boolean,
    onCallClick: () -> Unit,
    onHeaderClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val statusText = when {
        callActive -> "语音通话中"
        isCloudTyping -> "对方正在输入..."
        museOnline -> "在线 · 官方加密通道"
        bridgeOnline -> "在线 · 桥接通道"
        isPaired -> "已配对 · 连接中"
        else -> "未配对"
    }
    val dotColor = when {
        callActive || museOnline || bridgeOnline -> theme.accentEmerald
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubbleRow(
    message: ChatUiMessage,
    assistantName: String,
    isPlayingTts: Boolean,
    isLoadingTts: Boolean,
    onPlayVoice: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onClickQuote: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val density = LocalDensity.current

    if (message.role == ChatRole.SYSTEM) {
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
        return
    }

    var menuExpanded by remember(message.id) { mutableStateOf(false) }
    val swipeOffsetPx = remember(message.id) { Animatable(0f) }
    val maxSwipePx = with(density) { 64.dp.toPx() }
    val triggerSwipePx = with(density) { 42.dp.toPx() }
    var hapticFired by remember(message.id) { mutableStateOf(false) }

    val swipeModifier = Modifier.pointerInput(message.id) {
        detectHorizontalDragGestures(
            onDragEnd = {
                val triggered = swipeOffsetPx.value <= -triggerSwipePx
                hapticFired = false
                if (triggered) {
                    onReply()
                }
                scope.launch {
                    swipeOffsetPx.animateTo(0f, spring(dampingRatio = 0.74f, stiffness = 700f))
                }
            },
            onDragCancel = {
                hapticFired = false
                scope.launch {
                    swipeOffsetPx.animateTo(0f, spring(dampingRatio = 0.74f, stiffness = 700f))
                }
            },
            onHorizontalDrag = { _, dragAmount ->
                val next = (swipeOffsetPx.value + dragAmount * 0.65f).coerceIn(-maxSwipePx, 0f)
                if (!hapticFired && next <= -triggerSwipePx) {
                    hapticFired = true
                    runCatching { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                }
                scope.launch { swipeOffsetPx.snapTo(next) }
            },
        )
    }

    val swipeFraction = (-swipeOffsetPx.value / triggerSwipePx).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(swipeModifier),
    ) {
        // 左滑时右侧淡入回复图标
        if (swipeFraction > 0.08f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 6.dp)
                    .size(30.dp)
                    .alpha(swipeFraction)
                    .clip(CircleShape)
                    .background(theme.accentPrimary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Reply,
                    contentDescription = "引用回复",
                    tint = theme.accentPrimary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(swipeOffsetPx.value.roundToInt(), 0) },
        ) {
            when (message.role) {
                ChatRole.USER -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.End,
                    ) {
                        Box {
                            val bubbleShape = RoundedCornerShape(
                                topStart = 16.dp,
                                topEnd = 16.dp,
                                bottomStart = 16.dp,
                                bottomEnd = 5.dp,
                            )
                            Column(
                                modifier = Modifier
                                    .widthIn(max = 280.dp)
                                    .clip(bubbleShape)
                                    .background(theme.bubbleUserStart)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = { menuExpanded = true },
                                    )
                                    .padding(horizontal = 13.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (!message.replyToPreview.isNullOrBlank()) {
                                    QuotedBubbleBlock(
                                        sender = message.replyToSender ?: "消息",
                                        preview = message.replyToPreview,
                                        onUserBubble = true,
                                        onClick = { message.replyToId?.let(onClickQuote) },
                                    )
                                }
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

                            BubbleContextMenu(
                                expanded = menuExpanded,
                                onDismiss = { menuExpanded = false },
                                canPlayTts = false,
                                onReply = {
                                    menuExpanded = false
                                    onReply()
                                },
                                onCopy = {
                                    menuExpanded = false
                                    onCopy()
                                },
                                onPlayTts = { menuExpanded = false },
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        TimeStampLabel(timestampMs = message.timestampMs, alignEnd = true)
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
                            Box {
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
                                Column(
                                    modifier = Modifier
                                        .clip(bubbleShape)
                                        .background(theme.bubbleAssistantBg.copy(alpha = bubbleAlpha))
                                        .border(0.6.dp, theme.divider, bubbleShape)
                                        .combinedClickable(
                                            onClick = {
                                                if (message.isVoiceMessage && !isLoadingTts) {
                                                    onPlayVoice()
                                                }
                                            },
                                            onLongClick = { menuExpanded = true },
                                        )
                                        .padding(horizontal = 13.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (!message.replyToPreview.isNullOrBlank()) {
                                        QuotedBubbleBlock(
                                            sender = message.replyToSender ?: "消息",
                                            preview = message.replyToPreview,
                                            onUserBubble = false,
                                            onClick = { message.replyToId?.let(onClickQuote) },
                                        )
                                    }

                                    if (message.isVoiceMessage) {
                                        // 真正的 Muse 语音消息气泡（声波 + 时长 + 可选字幕）
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isPlayingTts) theme.accentEmerald
                                                        else theme.accentPrimary
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (isLoadingTts) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(14.dp),
                                                        strokeWidth = 1.8.dp,
                                                        color = Color.White,
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = if (isPlayingTts) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                                        contentDescription = "播放语音",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(17.dp),
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.Rounded.GraphicEq,
                                                contentDescription = null,
                                                tint = if (isPlayingTts) theme.accentEmerald else theme.accentPrimary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = if (isPlayingTts) {
                                                    "正在播放..."
                                                } else {
                                                    "语音消息 · ${message.voiceDurationSec ?: 1}\""
                                                },
                                                color = theme.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        if (message.text.isNotBlank() && message.text != "语音消息") {
                                            Text(
                                                text = message.text,
                                                color = theme.textSecondary,
                                                fontSize = 12.5.sp,
                                                lineHeight = 18.sp,
                                            )
                                        }
                                    } else if (message.streaming && message.text.isBlank()) {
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
                                                text = "正在接收回复...",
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

                                BubbleContextMenu(
                                    expanded = menuExpanded,
                                    onDismiss = { menuExpanded = false },
                                    canPlayTts = !message.streaming && (!message.cloudMessageId.isNullOrBlank() || !message.ttsAudioPath.isNullOrBlank()),
                                    onReply = {
                                        menuExpanded = false
                                        onReply()
                                    },
                                    onCopy = {
                                        menuExpanded = false
                                        onCopy()
                                    },
                                    onPlayTts = {
                                        menuExpanded = false
                                        onPlayVoice()
                                    },
                                )
                            }

                            Spacer(Modifier.height(3.dp))
                            TimeStampLabel(timestampMs = message.timestampMs, alignEnd = false)
                        }
                    }
                }
                ChatRole.SYSTEM -> Unit
            }
        }
    }
}

@Composable
private fun QuotedBubbleBlock(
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
private fun BubbleContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canPlayTts: Boolean,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onPlayTts: () -> Unit,
) {
    val theme = LocalRingTheme.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.background(theme.canvasElevated),
    ) {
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

@Composable
private fun TimeStampLabel(timestampMs: Long, alignEnd: Boolean) {
    val theme = LocalRingTheme.current
    Text(
        text = formatShortTime(timestampMs),
        color = if (theme.appearance.hasWallpaper) theme.textSecondary else theme.textMuted,
        fontSize = 10.5.sp,
        modifier = if (theme.appearance.hasWallpaper) {
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(theme.glassSurface.copy(alpha = 0.72f))
                .padding(horizontal = 6.dp, vertical = 1.dp)
        } else {
            if (alignEnd) Modifier.padding(end = 2.dp) else Modifier.padding(start = 2.dp)
        },
    )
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
