package dev.ringagent.app.ui

import android.graphics.BitmapFactory
import android.view.HapticFeedbackConstants
import androidx.compose.ui.graphics.ImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.ContentScale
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
import dev.ringagent.app.ChatAttachmentPolicy
import dev.ringagent.app.ChatInboundAudio
import dev.ringagent.app.ChatInboundFile
import dev.ringagent.app.ChatDeliveryPolicy
import dev.ringagent.app.ChatDeliveryStatus
import dev.ringagent.app.ChatDraft
import dev.ringagent.app.ChatDraftPolicy
import dev.ringagent.app.ChatInboundImage
import dev.ringagent.app.ChatOptionWidget
import dev.ringagent.app.ChatTimeline
import dev.ringagent.app.ChatUnread
import dev.ringagent.app.ChatUiMessage
import dev.ringagent.app.ChatVoicePlayer
import dev.ringagent.app.DeviceStatusPermissions
import dev.ringagent.app.InboundFilePolicy
import dev.ringagent.app.InboundFileStatus
import dev.ringagent.app.InboundVoicePlaybackState
import dev.ringagent.app.MuseChatPresentation
import dev.ringagent.app.MuseTurnState
import dev.ringagent.app.MuseVoicePolicy
import dev.ringagent.app.PendingChatImage
import dev.ringagent.app.PendingChatImageState
import dev.ringagent.app.RingChatAndFeedStore
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.io.File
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
    avatarPreviewOpen: Boolean = false,
    onOpenAvatarPreview: () -> Unit = {},
    onJumpToConnectionSettings: () -> Unit,
    onOpenImagePreview: (ChatImagePreviewRequest) -> Unit,
) {
    val theme = LocalRingTheme.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = 0)
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ChatAttachmentPolicy.MAX_PENDING_IMAGES),
    ) { uris ->
        // 只把选择结果交给输入栏暂存；这里不准备发送，也不写聊天记录。
        if (uris.isNotEmpty()) actions.onPickChatImages(uris)
    }

    val initialDraft = remember { RingChatAndFeedStore.draft.value }
    // 草稿用可变状态对象持有，输入时只让输入栏和下面的快照监听读取它；
    // 不在本函数的组合作用域读取值，避免每敲一个字都重组整条消息时间线。
    val draftText = rememberSaveable { mutableStateOf(initialDraft.text) }
    val replyToId = rememberSaveable { mutableStateOf(initialDraft.replyToId) }
    val replyTarget = remember(ui.chatMessages, replyToId.value) {
        ChatDraftPolicy.resolveReply(ui.chatMessages, replyToId.value)
    }
    var editingFailedMessage by remember { mutableStateOf<ChatUiMessage?>(null) }

    // 输入停顿后落盘，切标签或进程被回收后可恢复；离开页面时立即补写最后一次改动。
    LaunchedEffect(Unit) {
        snapshotFlow { ChatDraft(draftText.value, replyToId.value) }
            .distinctUntilChanged()
            .collectLatest { draft ->
                delay(300)
                RingChatAndFeedStore.saveDraft(draft.text, draft.replyToId)
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            RingChatAndFeedStore.saveDraft(draftText.value, replyToId.value)
        }
    }

    val museOnline = ui.museUi.connectedVmId != null
    val displayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"

    // 反序供 reverseLayout=true 使用：index=0 永远是最新一条消息的底部。
    // 时间线用增量快照：流式正文变化不重算分隔，追加新消息时只计算新增的尾巴。
    val reversedMessages = remember(ui.chatMessages) { ui.chatMessages.asReversed() }
    var timelineNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            val zone = java.time.ZoneId.systemDefault()
            val nextMidnight = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            delay((nextMidnight - now).coerceAtLeast(1_000L))
            timelineNowMs = System.currentTimeMillis()
        }
    }
    val timelineCache = remember { object { var snapshot: dev.ringagent.app.ChatTimelineSnapshot? = null } }
    val timeline = remember(ui.chatMessages, timelineNowMs) {
        ChatTimeline.updateSnapshot(timelineCache.snapshot, ui.chatMessages, timelineNowMs).also {
            timelineCache.snapshot = it
        }
    }

    val isAtBottom by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 90
        }
    }
    val showScrollToBottom by remember {
        derivedStateOf { reversedMessages.size > 1 && !isAtBottom }
    }

    // 记录用户是否正在跟随最新消息。注意不能在“新消息插入后”才用 isAtBottom 判断：
    // 反序列表插入新项时 LazyColumn 可能先锚定旧项，使 firstVisibleItemIndex 瞬间变成 1，从而误判为已离开底部。
    var followNewest by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            followNewest = if (scrolling) {
                false
            } else {
                listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 90
            }
        }
    }

    // 用户停在底部时，新消息/流式增量自动贴底；用户主动上滑阅读历史后不抢滚动位置。
    // 自己发出的消息始终跳回最新一条。
    val newestMessage = reversedMessages.firstOrNull()
    LaunchedEffect(newestMessage?.id, newestMessage?.text?.length, newestMessage?.inboundAudios?.size) {
        val newest = reversedMessages.firstOrNull() ?: return@LaunchedEffect
        if (followNewest || newest.role == ChatRole.USER) {
            listState.scrollToItem(0, 0)
        }
    }

    // 离开底部后以“最后看到的最新消息”为锚点计算对方新消息数；回到底部即清零。
    var readUpToId by rememberSaveable { mutableStateOf(reversedMessages.firstOrNull()?.id) }
    LaunchedEffect(isAtBottom, reversedMessages.firstOrNull()?.id) {
        if (isAtBottom) {
            reversedMessages.firstOrNull()?.id?.let { readUpToId = it }
        }
    }
    val unreadBelowCount = if (isAtBottom) {
        0
    } else {
        ChatUnread.countNewerIncoming(reversedMessages, readUpToId)
    }

    fun submitDraft() {
        val content = draftText.value.trim()
        val pending = ui.pendingChatImages
        if (!ChatAttachmentPolicy.canSend(content, pending)) return
        val quoted = replyTarget
        val imageIds = ChatAttachmentPolicy.readyImageIds(pending)
        draftText.value = ""
        replyToId.value = null
        RingChatAndFeedStore.clearDraft()
        actions.onSendChatDraft(content, quoted, imageIds)
        scope.launch {
            listState.animateScrollToItem(0, 0)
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

    val statusTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val headerVisualHeight = (ui.appearance.chatAvatarSizeDp.coerceIn(54f, 96f) +
        ui.appearance.chatAvatarTopOffsetDp.coerceIn(0f, 28f) + 46f).dp
    val topOverlayClearance = statusTopPadding + headerVisualHeight + (if (!ui.museUi.isPaired) 64.dp else 0.dp)

    Column(modifier = Modifier.fillMaxSize()) {
        // 1. 沉浸式消息区 + 悬浮居中动态形象顶栏（聊天流柔和从顶栏下方穿行）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = topOverlayClearance,
                    bottom = 14.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
            ) {
                items(
                    items = reversedMessages,
                    key = { it.id },
                    contentType = { msg ->
                        when {
                            msg.role == ChatRole.SYSTEM -> "system"
                            msg.role == ChatRole.USER &&
                                (!msg.localImagePath.isNullOrBlank() || msg.inboundImages.isNotEmpty()) -> "user_image"
                            msg.isVoiceMessage && msg.inboundAudios.isEmpty() -> "assistant_voice"
                            msg.inboundFile != null -> "assistant_file"
                            msg.inboundImages.isNotEmpty() || msg.widgets.isNotEmpty() || msg.inboundAudios.isNotEmpty() -> "assistant_rich"
                            msg.role == ChatRole.USER -> "user_text"
                            else -> "assistant_text"
                        }
                    },
                ) { msg ->
                    val mark = timeline.marksById[msg.id]
                    ChatBubbleRow(
                        message = msg,
                        assistantName = displayName,
                        timeDividerLabel = mark?.takeIf { it.showDivider }?.label,
                        messageTimeLabel = mark?.timeLabel ?: ChatTimeline.formatMessageTime(msg.timestampMs),
                        isLoadingTts = ui.loadingTtsMessageId == msg.id,
                        inboundPlayback = ui.inboundPlayback,
                        onPlayVoice = { actions.onPlayMessageTts(msg) },
                        onSeekVoice = { positionMs -> actions.onSeekMessageTts(msg.id, positionMs) },
                        onSetVoiceSpeed = { speed -> actions.onSetMessageTtsSpeed(msg.id, speed) },
                        onRetry = { actions.onRetryChatMessage(msg) },
                        onEditAndResend = { editingFailedMessage = msg },
                        onPreviewImage = { path, mime ->
                            onOpenImagePreview(ChatImagePreviewRequest(localPath = path, mimeType = mime))
                        },
                        onSubmitWidget = actions.onSubmitWidgetSelection,
                        onRetryInboundImage = actions.onRetryInboundImage,
                        onToggleInboundAudio = { audio -> actions.onToggleInboundAudio(msg, audio) },
                        onSeekInboundAudio = actions.onSeekInboundAudio,
                        onSetInboundAudioSpeed = actions.onSetInboundAudioSpeed,
                        onRetryInboundAudio = actions.onRetryInboundAudio,
                        onDownloadInboundFile = actions.onDownloadInboundFile,
                        onCancelInboundFile = actions.onCancelInboundFile,
                        onOpenInboundFile = actions.onOpenInboundFile,
                        onReply = { replyToId.value = msg.id },
                        onCopy = {
                            val copyBody = if (msg.role == ChatRole.USER) {
                                DeviceStatusPermissions.splitStatusPrefix(msg.text).body
                            } else {
                                msg.text
                            }
                            if (copyBody.isNotBlank()) {
                                clipboard.setText(AnnotatedString(copyBody))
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
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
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
                            contentDescription = if (unreadBelowCount > 0) {
                                "回到底部最新消息，$unreadBelowCount 条新消息"
                            } else {
                                "回到底部最新消息"
                            },
                            tint = theme.accentPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    ChatUnread.badgeText(unreadBelowCount)?.let { badge ->
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 5.dp, y = (-5).dp)
                                .clip(CircleShape)
                                .background(theme.accentRed)
                                .padding(horizontal = 4.5.dp, vertical = 1.5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = badge,
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 11.sp,
                            )
                        }
                    }
                }
            }

            // 顶部居中悬浮动态 Muse 形象 + 右上双键玻璃胶囊（叠在消息流上方）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            ) {
                ChatFloatingHeader(
                    name = displayName,
                    museOnline = museOnline,
                    isPaired = ui.museUi.isPaired,
                    callActive = ui.museCallActive,
                    turnState = ui.cloudTurnState,
                    pendingCount = ui.pendingChatCount,
                    wakePhase = ui.museUi.wakePhase,
                    wakeChipLabel = ui.museUi.wakeChipLabel,
                    playbackEnabled = !avatarPreviewOpen,
                    onCallClick = actions.onStartMuseDirectCall,
                    onVideoCallClick = actions.onStartMuseVideoCall,
                    onAvatarClick = onOpenAvatarPreview,
                    onStatusClick = onJumpToConnectionSettings,
                )

                if (!ui.museUi.isPaired) {
                    LiquidGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .bouncyClick(onClick = onJumpToConnectionSettings),
                        cornerRadius = 12.dp,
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
                    } else if (target.role == ChatRole.USER) {
                        DeviceStatusPermissions.splitStatusPrefix(target.text).body
                    } else {
                        target.text
                    },
                    onCancel = { replyToId.value = null },
                )
            }
        }

        // 4. 紧贴底栏/键盘上沿的清爽输入栏（支持语音条录音、回车直接发送、轻量换行、连发不锁死）
        ChatComposerBar(
            text = draftText,
            isRecordingVoice = ui.isRecordingChatVoice,
            isPreparingVoice = ui.isPreparingChatVoice,
            voiceDurationSec = ui.chatVoiceDurationSec,
            pendingImages = ui.pendingChatImages,
            onValueChange = { draftText.value = it },
            onInsertNewline = { draftText.value += "\n" },
            onSend = { submitDraft() },
            onStartVoice = actions.onStartChatVoiceRecord,
            onStopAndSendVoice = actions.onStopAndSendChatVoice,
            onCancelVoice = actions.onCancelChatVoiceRecord,
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onRemovePendingImage = actions.onRemovePendingChatImage,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomBarInset),
        )
    }

    editingFailedMessage?.let { target ->
        EditFailedMessageDialog(
            message = target,
            onDismiss = { editingFailedMessage = null },
            onConfirmResend = { edited ->
                editingFailedMessage = null
                actions.onEditAndResendChatMessage(target, edited)
            },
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatBubbleRow(
    message: ChatUiMessage,
    assistantName: String,
    timeDividerLabel: String?,
    messageTimeLabel: String,
    isLoadingTts: Boolean,
    inboundPlayback: InboundVoicePlaybackState,
    onPlayVoice: () -> Unit,
    onSeekVoice: (Long) -> Unit,
    onSetVoiceSpeed: (Float) -> Unit,
    onRetry: () -> Unit,
    onEditAndResend: () -> Unit,
    onPreviewImage: (path: String, mimeType: String?) -> Unit,
    onSubmitWidget: (cloudMessageId: String, widgetId: String, label: String) -> Unit,
    onRetryInboundImage: (cloudMessageId: String, imageId: String) -> Unit,
    onToggleInboundAudio: (ChatInboundAudio) -> Unit,
    onSeekInboundAudio: (audioId: String, positionMs: Long) -> Unit,
    onSetInboundAudioSpeed: (audioId: String, speed: Float) -> Unit,
    onRetryInboundAudio: (cloudMessageId: String, audioId: String) -> Unit,
    onDownloadInboundFile: (transferId: String) -> Unit,
    onCancelInboundFile: (transferId: String) -> Unit,
    onOpenInboundFile: (transferId: String, forceChooser: Boolean) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onClickQuote: (String) -> Unit,
) {
    val theme = LocalRingTheme.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val density = LocalDensity.current

    // 必须用 Column 显式包裹日期分隔与气泡本体；若直接在 LazyColumn item 内并列发出两个根组件，
    // 它们会在同一槽位叠加渲染导致遮挡和定位错乱。
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!timeDividerLabel.isNullOrBlank()) {
            ChatTimeDivider(label = timeDividerLabel)
        }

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
            return@Column
        }

        var menuExpanded by remember(message.id) { mutableStateOf(false) }
        val swipeOffsetPx = remember(message.id) { Animatable(0f) }
        val maxSwipePx = with(density) { 64.dp.toPx() }
        val triggerSwipePx = with(density) { 42.dp.toPx() }
        var hapticFired by remember(message.id) { mutableStateOf(false) }
        val usesOfficialAudio = MuseVoicePolicy.usesOfficialAudio(message)
        val officialAudioCaption = remember(message.text, message.inboundAudios) {
            MuseChatPresentation.visibleAssistantCaption(message.text, message.inboundAudios)
        }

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
                    val parsedUserText = remember(message.text) {
                        DeviceStatusPermissions.splitStatusPrefix(message.text)
                    }
                    var statusDetailExpanded by remember(message.id) { mutableStateOf(false) }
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
                                when {
                                    !message.localImagePath.isNullOrBlank() -> {
                                        AsyncChatImage(
                                            path = message.localImagePath,
                                            tint = theme.bubbleUserText,
                                            onClick = { onPreviewImage(message.localImagePath, message.localMimeType) },
                                        )
                                        val caption = ChatAttachmentPolicy.imageCaptionFor(message.text)
                                        if (caption.isNotEmpty()) {
                                            LinkifiedChatText(
                                                text = caption,
                                                textColor = theme.bubbleUserText,
                                                linkColor = Color.White,
                                            )
                                        }
                                    }
                                    message.voiceDurationSec != null -> Row(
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
                                    message.inboundImages.isNotEmpty() -> {
                                        InboundImageStack(
                                            images = message.inboundImages,
                                            tint = theme.bubbleUserText,
                                            fromUser = true,
                                            onPreview = { path, mime -> onPreviewImage(path, mime) },
                                            onRetry = { imageId ->
                                                val cloudId = message.cloudMessageId
                                                if (!cloudId.isNullOrBlank()) onRetryInboundImage(cloudId, imageId)
                                            },
                                        )
                                        if (parsedUserText.body.isNotBlank()) {
                                            LinkifiedChatText(
                                                text = parsedUserText.body,
                                                textColor = theme.bubbleUserText,
                                                linkColor = Color.White,
                                            )
                                        }
                                    }
                                    else -> LinkifiedChatText(
                                        text = parsedUserText.body,
                                        textColor = theme.bubbleUserText,
                                        linkColor = Color.White,
                                    )
                                }
                                if (parsedUserText.statusSummary != null && statusDetailExpanded) {
                                    Text(
                                        text = parsedUserText.statusSummary,
                                        color = theme.bubbleUserText.copy(alpha = 0.78f),
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.Black.copy(alpha = 0.14f))
                                            .padding(horizontal = 7.dp, vertical = 4.dp),
                                    )
                                }
                                // 气泡右下角常驻精确时间与极简投递状态，附带状态标签收在同排低存在感展示，不再堆叠在正文上方。
                                if (messageTimeLabel.isNotBlank() || parsedUserText.statusSummary != null) {
                                    Row(
                                        modifier = Modifier.align(Alignment.End),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (parsedUserText.statusSummary != null) {
                                            Text(
                                                text = if (statusDetailExpanded) "收起状态" else "已附带状态",
                                                color = theme.bubbleUserText.copy(alpha = 0.72f),
                                                fontSize = 10.sp,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .clickable { statusDetailExpanded = !statusDetailExpanded }
                                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                            )
                                        }
                                        if (messageTimeLabel.isNotBlank()) {
                                            Text(
                                                text = messageTimeLabel,
                                                color = theme.bubbleUserText.copy(alpha = 0.74f),
                                                fontSize = 10.5.sp,
                                            )
                                        }
                                        when {
                                            message.deliveryStatus == ChatDeliveryStatus.SENDING -> {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(9.dp),
                                                    strokeWidth = 1.2.dp,
                                                    color = theme.bubbleUserText.copy(alpha = 0.80f),
                                                )
                                            }
                                            message.deliveryStatus == ChatDeliveryStatus.FAILED -> {
                                                Icon(
                                                    imageVector = Icons.Rounded.ErrorOutline,
                                                    contentDescription = "发送失败",
                                                    tint = Color(0xFFFFD6D6),
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                            message.deliveryStatus == ChatDeliveryStatus.SENT ||
                                                !message.cloudMessageId.isNullOrBlank() -> {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "已发送",
                                                    tint = theme.bubbleUserText.copy(alpha = 0.80f),
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (menuExpanded) {
                                BubbleContextMenu(
                                    expanded = true,
                                    onDismiss = { menuExpanded = false },
                                    canPlayTts = false,
                                    canRetry = ChatDeliveryPolicy.canRetry(message),
                                    canEditAndResend = ChatDeliveryPolicy.canEditAndResend(message),
                                    onReply = {
                                        menuExpanded = false
                                        onReply()
                                    },
                                    onCopy = {
                                        menuExpanded = false
                                        onCopy()
                                    },
                                    onPlayTts = { menuExpanded = false },
                                    onRetry = {
                                        menuExpanded = false
                                        onRetry()
                                    },
                                    onEditAndResend = {
                                        menuExpanded = false
                                        onEditAndResend()
                                    },
                                )
                            }
                        }
                        if (ChatDeliveryPolicy.canRetry(message)) {
                            Spacer(Modifier.height(4.dp))
                            FailedMessageActionBar(
                                message = message,
                                onRetry = onRetry,
                                onEditAndResend = onEditAndResend,
                            )
                        }
                    }
                }
                ChatRole.ASSISTANT -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.widthIn(max = 298.dp)) {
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
                                                if (MuseVoicePolicy.shouldUseLegacyTtsBubble(message) && !isLoadingTts) {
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

                                    if (message.inboundImages.isNotEmpty()) {
                                        InboundImageStack(
                                            images = message.inboundImages,
                                            tint = theme.textSecondary,
                                            onPreview = { path, mime -> onPreviewImage(path, mime) },
                                            onRetry = { imageId ->
                                                message.cloudMessageId?.takeIf { it.isNotBlank() }?.let {
                                                    onRetryInboundImage(it, imageId)
                                                }
                                            },
                                        )
                                    }

                                    if (message.inboundAudios.isNotEmpty()) {
                                        InboundAudioStack(
                                            audios = message.inboundAudios,
                                            cloudMessageId = message.cloudMessageId,
                                            playback = inboundPlayback,
                                            onToggle = onToggleInboundAudio,
                                            onSeek = onSeekInboundAudio,
                                            onSetSpeed = onSetInboundAudioSpeed,
                                            onRetry = onRetryInboundAudio,
                                        )
                                    }

                                    val inboundFile = message.inboundFile
                                    if (inboundFile != null) {
                                        InboundFileBubbleCard(
                                            file = inboundFile,
                                            onDownload = { onDownloadInboundFile(inboundFile.transferId) },
                                            onCancel = { onCancelInboundFile(inboundFile.transferId) },
                                            onOpen = { forceChooser -> onOpenInboundFile(inboundFile.transferId, forceChooser) },
                                        )
                                    } else if (usesOfficialAudio) {
                                        // 官方附件已是完整原声，只渲染这一条播放链路；相同标题不在气泡底部重复。
                                        if (officialAudioCaption.isNotBlank()) {
                                            MarkdownText(
                                                markdown = officialAudioCaption,
                                                textColor = theme.textPrimary,
                                            )
                                        }
                                    } else if (message.isVoiceMessage) {
                                        // 旧版语音气泡仅在缺少官方附件时作为手动回退，不再自动触发拉取。
                                        TtsVoiceBubble(
                                            isLoading = isLoadingTts,
                                            playback = inboundPlayback.takeIf { it.activeId == message.id },
                                            durationHintMs = (message.voiceDurationSec ?: 1).coerceAtLeast(1) * 1000L,
                                            transcript = message.text.takeIf { it.isNotBlank() && it != "语音消息" },
                                            onToggle = onPlayVoice,
                                            onSeek = onSeekVoice,
                                            onSetSpeed = onSetVoiceSpeed,
                                        )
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
                                    if (message.widgets.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            message.widgets.forEach { widget ->
                                                OptionWidgetCard(
                                                    widget = widget,
                                                    enabled = !message.cloudMessageId.isNullOrBlank(),
                                                    onSelect = { label ->
                                                        message.cloudMessageId?.takeIf { it.isNotBlank() }?.let {
                                                            onSubmitWidget(it, widget.id, label)
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    if (messageTimeLabel.isNotBlank()) {
                                        Row(
                                            modifier = Modifier.align(Alignment.End),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (message.streaming && message.text.isNotBlank()) {
                                                Text(
                                                    text = "生成中",
                                                    color = theme.textMuted,
                                                    fontSize = 10.sp,
                                                )
                                            }
                                            Text(
                                                text = messageTimeLabel,
                                                color = theme.textMuted,
                                                fontSize = 10.5.sp,
                                            )
                                        }
                                    }
                                }

                                if (menuExpanded) {
                                    BubbleContextMenu(
                                        expanded = true,
                                        onDismiss = { menuExpanded = false },
                                        canPlayTts = MuseVoicePolicy.canOfferLegacyTtsMenu(message),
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
                            }

                        }
                    }
                }
                ChatRole.SYSTEM -> Unit
            }
        }
    }
    }
}

/**
 * 旧版官方原声回退控件：仅在回复没有原生音频附件时，才允许手动经 `streamTts` 拉取。
 * 播放、暂停、拖动进度和倍速共用 [ChatVoicePlayer] 的单实例播放器；正文是随回复返回的
 * 原始文字稿，并非对音频做本机语音识别，因此不把它标成识别结果。
 */
@Composable
private fun TtsVoiceBubble(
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
private fun OptionWidgetCard(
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
private fun InboundAudioStack(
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
private fun InboundImageStack(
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
    // 用户气泡是蓝底，错误态与加载占位沿用白字和半透明浅底，避免主题红色叠在蓝色上发暗。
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
 *
 * 完整呈现文件名、类型、大小三要素与生命周期状态；左侧圆圈与底部按钮提供清晰的
 * 下载 / 取消 / 重试 / 重新下载 / 系统快捷打开操作，并明确标示真实保存位置。
 */
@Composable
private fun InboundFileBubbleCard(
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
            // 左侧 44dp 圆形状态/快捷操作按钮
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

        // 底部明确操作按钮行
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
                        FileBubbleActionPill(
                            label = "下载",
                            primary = true,
                            onClick = onDownload,
                        )
                    }
                    FileBubbleActionPill(
                        label = "取消",
                        primary = false,
                        onClick = onCancel,
                    )
                }
                InboundFileStatus.DOWNLOADING -> {
                    FileBubbleActionPill(
                        label = "取消下载",
                        primary = false,
                        onClick = onCancel,
                    )
                }
                InboundFileStatus.FAILED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(
                            label = "重试",
                            primary = true,
                            onClick = onDownload,
                        )
                    }
                }
                InboundFileStatus.CANCELLED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(
                            label = "重新下载",
                            primary = true,
                            onClick = onDownload,
                        )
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
                        FileBubbleActionPill(
                            label = "打开方式",
                            primary = false,
                            onClick = { onOpen(true) },
                        )
                    }
                }
                InboundFileStatus.CLEANED -> {
                    if (file.hasDownloadSource) {
                        FileBubbleActionPill(
                            label = "重新下载",
                            primary = false,
                            onClick = onDownload,
                        )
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

/** 聊天流里的跨天日期分隔：仅在首条消息或自然日变化时出现，单条消息精确时间展示在气泡右下角。 */
@Composable
private fun ChatTimeDivider(label: String) {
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

/**
 * 聊天图片在 IO 线程按显示尺寸采样解码，避免大图在主线程解码造成掉帧和额外内存峰值。
 * 加载期间保留原气泡位置，文件缺失或损坏时才显示不可用提示。
 */
@Composable
private fun AsyncChatImage(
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

private fun decodeSampledChatImage(path: String, maxEdgePx: Int = 1080): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        // 气泡按 1080px 长边解码；输入栏小缩略图传入更小上限，避免为 60dp 预览展开整张大图。
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxEdgePx || bounds.outHeight / sampleSize > maxEdgePx) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeFile(path, options)?.asImageBitmap()
    }.getOrNull()
}

/** 输入栏待发送缩略图：横向可滚动，逐张显示进度/失败态，右上角始终提供明确的移除叉号。 */
@Composable
private fun PendingImageTray(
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
private fun ChatComposerBar(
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
    // 只在这里读取输入状态：每次按键仅重组输入栏，不牵动上方的聊天消息列表。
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

internal fun formatShortTime(ts: Long): String {
    return runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
