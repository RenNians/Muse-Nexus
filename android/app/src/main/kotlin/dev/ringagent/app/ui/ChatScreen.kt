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
