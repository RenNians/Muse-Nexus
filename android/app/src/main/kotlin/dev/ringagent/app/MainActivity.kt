package dev.ringagent.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.ringagent.app.island.DynamicIslandAccessibilityService
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppShell
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.app.ui.SettingsRoute
import dev.ringagent.app.ui.VoiceprintWorkState
import dev.ringagent.root.RootGuardManager
import dev.ringagent.root.RootGuardRule
import dev.ringagent.root.RootStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Nexus 主入口。
 *
 * 彻底移除原生 ActionBar 顶条，开启透明 Edge-to-Edge 沉浸式状态栏（随深浅主题自动切换图标黑白），
 * 并将全部界面模块化拆分至 `dev.ringagent.app.ui` 包（对话 / 动态 / 独立设置 / 四步首次引导）。
 */
class MainActivity : ComponentActivity() {

    private lateinit var voiceprintRecorder: VoiceprintSampleRecorder
    private lateinit var chatVoiceRecorder: ChatVoiceRecorder
    private var hasOverlayPermission by mutableStateOf(false)
    private var hasAccessibilityIslandPermission by mutableStateOf(false)
    private var hasFullScreenPermission by mutableStateOf(false)
    private var hasNotificationListenerPermission by mutableStateOf(false)
    private var hasRecordAudioPermission by mutableStateOf(false)
    private var hasBluetoothPermission by mutableStateOf(true)
    private var hasPostNotificationsPermission by mutableStateOf(true)
    private var hasBatteryOptimizationIgnored by mutableStateOf(false)
    private var pendingSettingsRoute by mutableStateOf<SettingsRoute?>(null)
    private var isRecordingVp by mutableStateOf(false)
    private var isTestingVp by mutableStateOf(false)
    private var vpWorkState by mutableStateOf(VoiceprintWorkState.IDLE)
    private var recordingSec by mutableFloatStateOf(0f)
    private var isInForeground by mutableStateOf(true)

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionFlags()
    }

    private val pickWallpaperLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                AppearanceStore.importWallpaperFromUri(this@MainActivity, uri)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceStore.init(this)
        RingChatAndFeedStore.init(this)
        PendingChatImageStore.init(this)
        MuseExperienceStore.init(this)
        DeviceStatusPermissions.init(this)
        MuseToolPermissionsStore.init(this)
        dev.ringagent.app.control.PhoneControlStore.init(this)

        voiceprintRecorder = VoiceprintSampleRecorder(this)
        chatVoiceRecorder = ChatVoiceRecorder(this)
        refreshPermissionFlags()
        consumeNavigationIntent(intent)

        // 新用户首次安装进入引导页时，绝不在 onCreate 暴力弹出权限框；
        // 仅对已完成初始化引导的回访用户按需补齐缺失的核心运行时权限。
        if (AppearanceStore.state.value.onboardingCompleted) {
            val missing = collectMissingCorePermissions()
            if (missing.isNotEmpty()) {
                requestPermissionsLauncher.launch(missing.toTypedArray())
            }
        }

        val vpEngine = OnDeviceVoiceprintEngine.getInstance(this)
        val museController = MuseGadgetController.getInstance(this)
        val fileTransferManager = FileTransferManager.getInstance(this)
        val wakeWordController = OfflineWakeWordController(this)

        setContent {
            val appearance by AppearanceStore.state.collectAsState()
            val wallpaperFeedback by AppearanceStore.wallpaperFeedback.collectAsState()
            val wallpaperFeedbackTone by AppearanceStore.wallpaperFeedbackTone.collectAsState()
            val scope = rememberCoroutineScope()

            // 根据深色/浅色主题动态切换系统透明状态栏与导航栏图标颜色
            LaunchedEffect(appearance.isDark) {
                if (appearance.isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                    )
                }
            }

            val ringColorScheme = if (appearance.isDark) {
                darkColorScheme(
                    primary = Color(0xFF0A84FF),
                    onPrimary = Color.White,
                    secondary = Color(0xFF30D158),
                    onSecondary = Color.White,
                    background = Color(0xFF000000),
                    onBackground = Color(0xFFF5F5F7),
                    surface = Color(0xFF1C1C1E),
                    onSurface = Color(0xFFF5F5F7),
                    surfaceVariant = Color(0xFF2C2C2E),
                    onSurfaceVariant = Color(0xFF98989F),
                    outline = Color(0xFF48484A),
                    error = Color(0xFFFF453A),
                    onError = Color.White,
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF007AFF),
                    onPrimary = Color.White,
                    secondary = Color(0xFF34C759),
                    onSecondary = Color.White,
                    background = Color(0xFFF2F2F7),
                    onBackground = Color(0xFF1C1C1E),
                    surface = Color(0xFFFFFFFF),
                    onSurface = Color(0xFF1C1C1E),
                    surfaceVariant = Color(0xFFE5E5EA),
                    onSurfaceVariant = Color(0xFF6C6C70),
                    outline = Color(0xFFC6C6C8),
                    error = Color(0xFFFF3B30),
                    onError = Color.White,
                )
            }

            MaterialTheme(
                colorScheme = ringColorScheme
            ) {
                val museCallActive by NexusForegroundService.museCallActive.collectAsState()
                val museUi by museController.uiState.collectAsState()
                val cloudTurnState by museController.cloudTurnState.collectAsState()
                val kwsLiveStatus by OfflineWakeWordController.liveStatus.collectAsState()
                val chatMessages by RingChatAndFeedStore.messages.collectAsState()
                val pendingChatImages by PendingChatImageStore.images.collectAsState()
                val feedItems by RingChatAndFeedStore.feed.collectAsState()
                val playingTtsMessageId by ChatVoicePlayer.playingMessageId.collectAsState()
                val inboundPlayback by ChatVoicePlayer.inboundState.collectAsState()

                LaunchedEffect(Unit) {
                    PendingChatImageStore.notices.collect { notice ->
                        Toast.makeText(this@MainActivity, notice, Toast.LENGTH_LONG).show()
                    }
                }

            var pendingChatCount by remember { mutableIntStateOf(0) }
            var isRecordingChatVoice by remember { mutableStateOf(false) }
            var isPreparingChatVoice by remember { mutableStateOf(false) }
            var chatVoiceDurationSec by remember { mutableFloatStateOf(0f) }
                var chatVoiceHint by remember { mutableStateOf("") }
                var loadingTtsMessageId by remember { mutableStateOf<String?>(null) }
                // 多图批次、文字配文与普通连发统一排队，保证官方通道上的消息顺序与用户点击顺序一致。
                val outboundMutex = remember { Mutex() }
                var museSdkTokenInput by remember { mutableStateOf("") }
                var museTokenHintMsg by remember { mutableStateOf("") }
                var fileSettings by remember { mutableStateOf(fileTransferManager.loadSettings()) }
                var notifForwardEnabled by remember { mutableStateOf(NotificationForwardingStore.isEnabled(this)) }
                var notifStats by remember { mutableStateOf(NotificationForwardingStore.getStats(this)) }
                val notifStatsRevision by NotificationForwardingStore.statsRevision.collectAsState()
                LaunchedEffect(notifStatsRevision) {
                    notifStats = NotificationForwardingStore.getStats(this@MainActivity)
                }
                var kwsEnabled by remember { mutableStateOf(wakeWordController.isEnabled()) }
                var kwsScreenOnOnly by remember { mutableStateOf(wakeWordController.isScreenOnOnly()) }
                var kwsEngineMode by remember { mutableStateOf(wakeWordController.getEngineMode()) }
                var kwsCustomPhrases by remember { mutableStateOf(wakeWordController.getCustomPhrases()) }
                var rootStatus by remember { mutableStateOf<RootStatus?>(null) }
                var rootRuleStates by remember { mutableStateOf<Map<RootGuardRule, Boolean>>(emptyMap()) }
                var rootActionMsg by remember { mutableStateOf("") }
                var rootRunning by remember { mutableStateOf(false) }
                var rootForceUnmute by remember { mutableStateOf(RootGuardManager.isForceUnmuteAlarmEnabled(this)) }

                // 手机端本地声纹锁状态
                var vpStatus by remember { mutableStateOf<LocalVoiceprintStatus?>(null) }
                var vpMessage by remember { mutableStateOf("正在初始化端侧声纹引擎...") }
                var vpTestResult by remember { mutableStateOf("") }
                var vpTestPassed by remember { mutableStateOf<Boolean?>(null) }

                fun refreshLocalVoiceprintStatus() {
                    scope.launch {
                        val st = vpEngine.getStatus()
                        vpStatus = st
                        vpMessage = when {
                            !st.ready -> st.loadError.ifBlank { "本地声纹引擎未就绪" }
                            !st.enabled -> "声纹锁已关闭（官方通话会直接发送麦克风声音）"
                            st.enrolled -> "已生效（已录 ${st.enrolledCount} 句 · 灵敏度：${st.sensitivity.label}）"
                            else -> "模型已就绪，照着提词录满 3 句即可开启端侧声纹锁"
                        }
                    }
                }

                fun enrollCollectedPcmLocally(pcmBytes: ByteArray) {
                    vpWorkState = VoiceprintWorkState.ENROLLING
                    vpMessage = "正在手机本地裁剪静音并提取 CAM++ 声纹特征..."
                    scope.launch {
                        vpEngine.enrollPcm(pcmBytes)
                            .onSuccess { newCount ->
                                val st = vpEngine.getStatus()
                                vpStatus = st
                                vpTestResult = ""
                                vpTestPassed = null
                                vpMessage = if (newCount >= VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT) {
                                    "已录入第 $newCount 句，端侧声纹锁已全面生效，可点右侧「试说一句测准度」验证"
                                } else {
                                    "已录入第 $newCount/${VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT} 句，建议再录 ${VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT - newCount} 句"
                                }
                            }
                            .onFailure { err ->
                                vpMessage = "录入失败：${err.message ?: "未知错误"}"
                            }
                        vpWorkState = VoiceprintWorkState.IDLE
                    }
                }

                fun verifyCollectedTestPcmLocally(pcmBytes: ByteArray) {
                    vpWorkState = VoiceprintWorkState.VERIFYING
                    vpTestResult = "正在用本地 CAM++ 模型比对声纹..."
                    vpTestPassed = null
                    scope.launch {
                        vpEngine.verifySamplePcm(pcmBytes)
                            .onSuccess { check ->
                                vpTestPassed = check.isOwner
                                vpTestResult = VoiceprintPolicy.formatSelfTestResult(check)
                            }
                            .onFailure { err ->
                                vpTestPassed = false
                                vpTestResult = "自测未完成：${err.message ?: "请清晰说话后再试"}"
                            }
                        vpWorkState = VoiceprintWorkState.IDLE
                    }
                }

                fun triggerDynamicIslandDemo(kind: String) {
                    val intent = Intent(this, NexusForegroundService::class.java).apply {
                        action = NexusForegroundService.ACTION_PREVIEW_DYNAMIC_ISLAND
                        putExtra(NexusForegroundService.EXTRA_DEMO_KIND, kind)
                    }
                    ContextCompat.startForegroundService(this, intent)
                }

                val notifComponent = "$packageName/${RingNotificationListenerService::class.java.name}"

                fun refreshRootRulesState() {
                    scope.launch {
                        val st = RootGuardManager.checkRootStatus()
                        rootStatus = st
                        if (st.available) {
                            rootRuleStates = RootGuardManager.inspectRuleStates(packageName, notifComponent)
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    refreshLocalVoiceprintStatus()
                    museController.refreshState()
                    if (museController.uiState.value.isPaired) {
                        museController.ensureLinkRunning()
                    }
                    // 官方配对、灵动岛常驻或离线唤醒任一启用时，拉起核心前台服务
                    if (museController.uiState.value.isPaired ||
                        AppearanceStore.state.value.islandPersistentIdle ||
                        wakeWordController.isEnabled()
                    ) {
                        ensureCoreServiceRunning()
                    }
                    refreshRootRulesState()
                }

                val a11yServiceActive by DynamicIslandAccessibilityService.activeService.collectAsState()
                val uiState = RingAppUiState(
                    appearance = appearance,
                    wallpaperFeedback = wallpaperFeedback,
                    wallpaperFeedbackTone = wallpaperFeedbackTone,
                    museCallActive = museCallActive,
                    museUi = museUi,
                    chatMessages = chatMessages,
                    pendingChatCount = pendingChatCount,
                    cloudTurnState = cloudTurnState,
                    isRecordingChatVoice = isRecordingChatVoice,
                    isPreparingChatVoice = isPreparingChatVoice,
                    chatVoiceDurationSec = chatVoiceDurationSec,
                    chatVoiceHint = chatVoiceHint,
                    pendingChatImages = pendingChatImages,
                    playingTtsMessageId = playingTtsMessageId,
                    loadingTtsMessageId = loadingTtsMessageId,
                    inboundPlayback = inboundPlayback,
                    feedItems = feedItems,
                    hasOverlayPermission = hasOverlayPermission,
                    hasAccessibilityIslandPermission = hasAccessibilityIslandPermission || a11yServiceActive != null,
                    hasFullScreenPermission = hasFullScreenPermission,
                    hasNotificationListenerPermission = hasNotificationListenerPermission,
                    hasRecordAudioPermission = hasRecordAudioPermission,
                    hasBluetoothPermission = hasBluetoothPermission,
                    hasPostNotificationsPermission = hasPostNotificationsPermission,
                    hasBatteryOptimizationIgnored = hasBatteryOptimizationIgnored,
                    fileSettings = fileSettings,
                    notifForwardEnabled = notifForwardEnabled,
                    notifStats = notifStats,
                    kwsEnabled = kwsEnabled,
                    kwsScreenOnOnly = kwsScreenOnOnly,
                    kwsEngineMode = kwsEngineMode,
                    kwsCustomPhrases = kwsCustomPhrases,
                    kwsLiveStatus = kwsLiveStatus,
                    rootStatus = rootStatus,
                    rootRuleStates = rootRuleStates,
                    rootActionMsg = rootActionMsg,
                    rootRunning = rootRunning,
                    rootForceUnmute = rootForceUnmute,
                    museSdkTokenInput = museSdkTokenInput,
                    museTokenHintMsg = museTokenHintMsg,
                    vpStatus = vpStatus,
                    vpMessage = vpMessage,
                    isRecordingVp = isRecordingVp,
                    isTestingVp = isTestingVp,
                    isProcessingVp = vpWorkState != VoiceprintWorkState.IDLE,
                    vpWorkState = vpWorkState,
                    recordingSec = recordingSec,
                    vpTestResult = vpTestResult,
                    vpTestPassed = vpTestPassed,
                )

                fun playOrSynthesizeTts(msg: ChatUiMessage) {
                    // 原生音频附件走 ChatVoicePlayer 的 inbound 通道；绝不能再用旧接口重复拉取或播放。
                    if (MuseVoicePolicy.usesOfficialAudio(msg)) {
                        chatVoiceHint = ""
                        return
                    }
                    val cached = msg.ttsAudioPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    if (cached != null) {
                        ChatVoicePlayer.playFile(msg.id, cached) { err -> chatVoiceHint = err }
                        return
                    }
                    val cloudId = msg.cloudMessageId
                    if (cloudId.isNullOrBlank()) {
                        chatVoiceHint = "该历史消息无云端语音 ID，新回复支持官方原声朗读"
                        return
                    }
                    if (loadingTtsMessageId == msg.id) return
                    loadingTtsMessageId = msg.id
                    chatVoiceHint = ""
                    scope.launch {
                        val outFile = File(File(cacheDir, "tts"), "${msg.id}.mp3")
                        // 合成与媒体元数据读取都在 IO 线程完成，避免播放前卡住主线程。
                        val fetched = withContext(Dispatchers.IO) {
                            museController.synthesizeReplySpeech(cloudId, outFile).mapCatching { file ->
                                file to ChatVoicePlayer.readAudioDurationSec(file)
                            }
                        }
                        fetched
                            .onSuccess { (audioFile, dur) ->
                                RingChatAndFeedStore.attachTtsAudio(msg.id, audioFile.absolutePath, dur, asVoiceBubble = msg.isVoiceMessage)
                                ChatVoicePlayer.playFile(msg.id, audioFile) { err -> chatVoiceHint = err }
                            }
                            .onFailure { err ->
                                chatVoiceHint = MuseVoicePolicy.friendlySynthesisError(err)
                            }
                        if (loadingTtsMessageId == msg.id) {
                            loadingTtsMessageId = null
                        }
                    }
                }

                /** 按消息自身的本机副本选择通道重发；文本沿用同一条引用上下文。 */
                suspend fun performOutbound(msg: ChatUiMessage): Result<Unit> {
                    val imagePath = msg.localImagePath
                    if (!imagePath.isNullOrBlank()) {
                        val bytes = withContext(Dispatchers.IO) { runCatching { File(imagePath).readBytes() }.getOrNull() }
                        if (bytes == null) return Result.failure(IllegalStateException("本机图片副本已不可用，无法重试"))
                        val mime = msg.localMimeType ?: when (imagePath.substringAfterLast('.', "").lowercase()) {
                            "png" -> "image/png"
                            "gif" -> "image/gif"
                            "webp" -> "image/webp"
                            else -> "image/jpeg"
                        }
                        // 官方 sendImage 的 message 字段就是图片配文；重试同一条消息时原样带上。
                        return museController.sendImageChatNonBlocking(
                            bytes,
                            mime,
                            File(imagePath).name,
                            ChatAttachmentPolicy.imageCaptionFor(msg.text),
                        )
                    }
                    val voicePath = msg.localVoicePath
                    if (!voicePath.isNullOrBlank()) {
                        val bytes = withContext(Dispatchers.IO) { runCatching { File(voicePath).readBytes() }.getOrNull() }
                        if (bytes == null) return Result.failure(IllegalStateException("本机语音副本已不可用，无法重试"))
                        return museController.sendVoiceChatNonBlocking(bytes)
                    }
                    return museController.sendTextChatNonBlocking(ChatDeliveryPolicy.wireTextFor(msg))
                }

                suspend fun deliverOutbound(msg: ChatUiMessage) {
                    try {
                        val outcome = try {
                            outboundMutex.withLock { performOutbound(msg) }
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Result.failure(t)
                        }
                        outcome.onSuccess {
                            RingChatAndFeedStore.setDeliveryStatus(msg.id, ChatDeliveryStatus.SENT)
                        }.onFailure { err ->
                            val reason = ChatDeliveryPolicy.describeFailure(err)
                            RingChatAndFeedStore.setDeliveryStatus(msg.id, ChatDeliveryStatus.FAILED, reason)
                        }
                    } finally {
                        pendingChatCount = (pendingChatCount - 1).coerceAtLeast(0)
                    }
                }

                fun startOutbound(msg: ChatUiMessage) {
                    pendingChatCount += 1
                    scope.launch { deliverOutbound(msg) }
                }

                fun retryOutbound(msg: ChatUiMessage) {
                    // 只允许 failed → sending，连点按钮时第二次调用直接返回，避免重复提交。
                    if (!RingChatAndFeedStore.setDeliveryStatus(
                            id = msg.id,
                            status = ChatDeliveryStatus.SENDING,
                            onlyFromFailed = true,
                        )
                    ) return
                    chatVoiceHint = ""
                    pendingChatCount += 1
                    scope.launch { deliverOutbound(msg) }
                }

                fun editAndResendOutbound(msg: ChatUiMessage, newText: String) {
                    // 原子更新原失败消息正文并切回 sending，保留引用与图片附件，避免重复气泡。
                    val updated = RingChatAndFeedStore.editAndPrepareResend(msg.id, newText) ?: return
                    chatVoiceHint = ""
                    pendingChatCount += 1
                    scope.launch { deliverOutbound(updated) }
                }

                val actions = RingAppActions(
                    onSendChatDraft = { text, replyTo, pendingImageIds ->
                        // 输入栏一次提交：先原子认领已就绪图片，再按“文字+首图配文/其余图片”落为多条本机消息。
                        // 官方单次 sendImage 只携带一张附件；多图由同一批发送依次走官方通道，不伪造批次协议。
                        val now = System.currentTimeMillis()
                        chatVoiceHint = ""
                        val readyImages = PendingChatImageStore.takeReady(pendingImageIds)
                        val assistantLabel = museUi.museName?.ifBlank { "Muse" } ?: "Muse"
                        val quotedSender = replyTo?.let { if (it.role == ChatRole.USER) "我" else assistantLabel }
                        val quotedPreview = replyTo
                            ?.let { if (it.role == ChatRole.USER) DeviceStatusPermissions.splitStatusPrefix(it.text).body else it.text }
                            ?.replace('\n', ' ')
                            ?.take(90)
                        fun appendTextMessage(content: String) {
                            val msg = ChatUiMessage(
                                id = "u_${now}_${(100..999).random()}",
                                role = ChatRole.USER,
                                text = content,
                                timestampMs = now,
                                replyToId = replyTo?.id,
                                replyToSender = quotedSender,
                                replyToPreview = quotedPreview,
                                deliveryStatus = ChatDeliveryStatus.SENDING,
                            )
                            RingChatAndFeedStore.appendMessage(msg)
                            startOutbound(msg)
                        }

                        if (readyImages.isEmpty()) {
                            if (text.isNotBlank()) appendTextMessage(text)
                        } else {
                            // 引用回复依赖文字消息的引用字段，官方图片附件没有该字段；带引用时文字单独成条，仍与图片同一批发出。
                            val captionOnFirstImage = replyTo == null && text.isNotBlank()
                            if (text.isNotBlank() && !captionOnFirstImage) appendTextMessage(text)
                            readyImages.forEachIndexed { index, image ->
                                val msg = ChatUiMessage(
                                    id = "ui_${image.timestampMs}_${index}_${(100..999).random()}",
                                    role = ChatRole.USER,
                                    text = if (index == 0 && captionOnFirstImage) text else "",
                                    timestampMs = now + index,
                                    localImagePath = image.localPath,
                                    localMimeType = image.mime,
                                    deliveryStatus = ChatDeliveryStatus.SENDING,
                                )
                                RingChatAndFeedStore.appendMessage(msg)
                                startOutbound(msg)
                            }
                        }
                    },
                    onRetryChatMessage = { msg -> retryOutbound(msg) },
                    onEditAndResendChatMessage = { msg, newText -> editAndResendOutbound(msg, newText) },
                    onStartChatVoiceRecord = {
                        if (isPreparingChatVoice) return@RingAppActions
                        ChatVoicePlayer.stop()
                        chatVoiceHint = ""
                        chatVoiceDurationSec = 0f
                        val ok = chatVoiceRecorder.start(
                            onDurationTick = { sec -> runOnUiThread { chatVoiceDurationSec = sec } },
                            onError = { err ->
                                runOnUiThread {
                                    isRecordingChatVoice = false
                                    chatVoiceHint = err
                                }
                            },
                        )
                        if (ok) {
                            isRecordingChatVoice = true
                        }
                    },
                    onStopAndSendChatVoice = {
                        isRecordingChatVoice = false
                        if (isPreparingChatVoice) return@RingAppActions
                        isPreparingChatVoice = true
                        val now = System.currentTimeMillis()
                        val rand = (100..999).random()
                        val msgId = "uv_${now}_$rand"
                        chatVoiceHint = ""
                        // 停止采集、封装 WAV 与落盘都可能耗时数百毫秒，整体放到 IO 线程处理。
                        scope.launch {
                            val prepared = withContext(Dispatchers.IO) {
                                val recorded = chatVoiceRecorder.stopAndBuildWav()
                                    ?: return@withContext Result.failure<Pair<Int, File>>(IllegalStateException("说话时间太短，请重新录制"))
                                val (wavBytes, durationSec) = recorded
                                runCatching {
                                    val dir = File(filesDir, "chat_voice").apply { mkdirs() }
                                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(39)?.forEach { it.delete() }
                                    val file = File(dir, "$msgId.wav").also { it.writeBytes(wavBytes) }
                                    durationSec to file
                                }
                            }
                            isPreparingChatVoice = false
                            prepared.onSuccess { (durationSec, voiceFile) ->
                                val msg = ChatUiMessage(
                                    id = msgId,
                                    role = ChatRole.USER,
                                    text = "语音消息（${durationSec}秒）",
                                    timestampMs = now,
                                    voiceDurationSec = durationSec,
                                    localVoicePath = voiceFile.absolutePath,
                                    deliveryStatus = ChatDeliveryStatus.SENDING,
                                )
                                RingChatAndFeedStore.appendMessage(msg)
                                startOutbound(msg)
                            }.onFailure { err ->
                                chatVoiceHint = err.message ?: "本机无法保存这段语音，请检查存储空间后重试"
                            }
                        }
                    },
                    onCancelChatVoiceRecord = {
                        isRecordingChatVoice = false
                        chatVoiceRecorder.cancel()
                        chatVoiceDurationSec = 0f
                    },
                    onPickChatImages = { uris -> PendingChatImageStore.add(uris) },
                    onRemovePendingChatImage = { id -> PendingChatImageStore.remove(id) },
                    onPlayMessageTts = { msg ->
                        playOrSynthesizeTts(msg)
                    },
                    onSeekMessageTts = { messageId, positionMs ->
                        ChatVoicePlayer.seekInbound(messageId, positionMs)
                    },
                    onSetMessageTtsSpeed = { messageId, speed ->
                        ChatVoicePlayer.setInboundSpeed(messageId, speed)
                    },
                    onToggleInboundAudio = { _, audio ->
                        val path = audio.localPath
                        if (!path.isNullOrBlank()) {
                            // 用户开始操作原生语音后，不再保留之前旧 TTS 失败留下的全局红字。
                            chatVoiceHint = ""
                            val sameAudio = inboundPlayback.activeId == audio.id
                            ChatVoicePlayer.toggleInbound(
                                audioId = audio.id,
                                file = File(path),
                                speed = if (sameAudio) inboundPlayback.speed else 1f,
                                durationHintMs = audio.durationMs,
                                onError = { err -> chatVoiceHint = err },
                            )
                        }
                    },
                    onSeekInboundAudio = { audioId, positionMs ->
                        ChatVoicePlayer.seekInbound(audioId, positionMs)
                    },
                    onSetInboundAudioSpeed = { audioId, speed ->
                        ChatVoicePlayer.setInboundSpeed(audioId, speed)
                    },
                    onRetryInboundAudio = { cloudMessageId, audioId ->
                        museController.retryInboundAudio(cloudMessageId, audioId)
                    },
                    onSubmitWidgetSelection = { cloudMessageId, widgetId, label ->
                        museController.submitWidgetSelection(cloudMessageId, widgetId, label)
                    },
                    onRetryInboundImage = { cloudMessageId, imageId ->
                        museController.retryInboundImage(cloudMessageId, imageId)
                    },
                    onDownloadInboundFile = { transferId ->
                        chatVoiceHint = ""
                        fileTransferManager.confirmDownload(transferId)
                    },
                    onCancelInboundFile = { transferId ->
                        fileTransferManager.rejectTransfer(transferId)
                    },
                    onOpenInboundFile = { transferId, forceChooser ->
                        chatVoiceHint = ""
                        fileTransferManager.openSavedFile(this, transferId, forceChooser)
                            .onFailure { err -> chatVoiceHint = err.message ?: "无法打开该文件" }
                    },
                    onClearChat = {
                        ChatVoicePlayer.stop()
                        RingChatAndFeedStore.clearChat()
                    },
                    onDeleteFeedItems = { ids -> RingChatAndFeedStore.deleteFeedItems(ids) },
                    onClearFeed = { RingChatAndFeedStore.clearFeed() },
                    onStartMuseDirectCall = {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, NexusForegroundService::class.java).apply {
                                action = NexusForegroundService.ACTION_START_MUSE_DIRECT_CALL
                            },
                        )
                    },
                    onStartMuseVideoCall = {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, NexusForegroundService::class.java).apply {
                                action = NexusForegroundService.ACTION_START_MUSE_VIDEO_CALL
                            },
                        )
                    },
                    onWakeupToIsland = {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, NexusForegroundService::class.java).apply {
                                action = NexusForegroundService.ACTION_WAKEUP_TO_ISLAND
                                putExtra(NexusForegroundService.EXTRA_WAKEUP_SOURCE, "manual_island")
                            },
                        )
                    },
                    onUpdateAppearance = { transform ->
                        val prevPersistent = AppearanceStore.state.value.islandPersistentIdle
                        AppearanceStore.update(this, transform)
                        val updatedPersistent = AppearanceStore.state.value.islandPersistentIdle
                        // 开启灵动岛常驻胶囊时立刻拉起核心前台服务
                        if (updatedPersistent && (!prevPersistent || hasOverlayPermission)) {
                            ensureCoreServiceRunning()
                        }
                    },
                    onPickWallpaper = {
                        pickWallpaperLauncher.launch("image/*")
                    },
                    onClearWallpaper = { AppearanceStore.clearWallpaper(this) },
                    onCompleteOnboarding = { AppearanceStore.markOnboardingCompleted(this, true) },
                    onDemoIslandMessage = { triggerDynamicIslandDemo("message") },
                    onDemoIslandCall = { triggerDynamicIslandDemo("call") },
                    onDemoIslandFile = { triggerDynamicIslandDemo("file") },
                    onDemoIslandMultiFile = { triggerDynamicIslandDemo("multi_file") },
                    onDemoIslandThinking = { triggerDynamicIslandDemo("thinking") },
                    onDemoIslandWakeup = { triggerDynamicIslandDemo("wakeup") },
                    onOpenOverlayPermission = {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName"),
                            )
                        )
                    },
                    onOpenAccessibilitySettings = {
                        runCatching {
                            startActivity(DynamicIslandAccessibilityService.buildAccessibilitySettingsIntent())
                        }
                    },
                    onOpenFullScreenPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                    data = Uri.parse("package:$packageName")
                                }
                            )
                        }
                    },
                    onOpenNotifListenerSettings = {
                        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    },
                    onOpenDefaultAssistantSettings = {
                        runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                    },
                    onRequestCorePermissions = {
                        val missing = collectMissingCorePermissions()
                        if (missing.isNotEmpty()) {
                            requestPermissionsLauncher.launch(missing.toTypedArray())
                        } else {
                            refreshPermissionFlags()
                            Toast.makeText(this, "基础运行时权限已全部就绪", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRequestBluetoothPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            requestPermissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_CONNECT,
                                    Manifest.permission.BLUETOOTH_ADVERTISE,
                                ),
                            )
                        } else {
                            refreshPermissionFlags()
                        }
                    },
                    onRequestMicrophonePermission = {
                        requestPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    },
                    onOpenBatteryOptimizationSettings = {
                        openBatteryOptimizationSettings()
                    },
                    onOpenAppDetailsSettings = {
                        openAppDetailsSettings()
                    },
                    onFileSettingsChange = { updated ->
                        fileSettings = updated
                        fileTransferManager.saveSettings(updated)
                    },
                    onToggleNotifForward = { enabled ->
                        notifForwardEnabled = enabled
                        NotificationForwardingStore.setEnabled(this, enabled)
                        notifStats = NotificationForwardingStore.getStats(this)
                    },
                    onToggleKws = { enabled ->
                        if (enabled && !hasRecordAudioPermission) {
                            requestPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            Toast.makeText(this, "请先授予麦克风权限后再开启离线语音唤醒", Toast.LENGTH_SHORT).show()
                        } else {
                            kwsEnabled = enabled
                            wakeWordController.setEnabled(enabled)
                            ContextCompat.startForegroundService(
                                this,
                                Intent(this, NexusForegroundService::class.java).apply {
                                    action = NexusForegroundService.ACTION_SYNC_WAKEWORD
                                },
                            )
                        }
                    },
                    onToggleKwsScreenOnOnly = { screenOnOnly ->
                        kwsScreenOnOnly = screenOnOnly
                        wakeWordController.setScreenOnOnly(screenOnOnly)
                    },
                    onChangeKwsEngineMode = { mode ->
                        kwsEngineMode = mode
                        wakeWordController.setEngineMode(mode)
                        if (kwsEnabled) {
                            ContextCompat.startForegroundService(
                                this,
                                Intent(this, NexusForegroundService::class.java).apply {
                                    action = NexusForegroundService.ACTION_SYNC_WAKEWORD
                                },
                            )
                        }
                    },
                    onSaveKwsCustomPhrases = { phrases ->
                        val cleaned = phrases.trim().ifBlank { OfflineWakeWordController.DEFAULT_CUSTOM_PHRASE }
                        kwsCustomPhrases = cleaned
                        wakeWordController.setCustomPhrases(cleaned)
                        if (kwsEnabled && kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS) {
                            ContextCompat.startForegroundService(
                                this,
                                Intent(this, NexusForegroundService::class.java).apply {
                                    action = NexusForegroundService.ACTION_SYNC_WAKEWORD
                                },
                            )
                        }
                    },
                    onApplyRootGuard = {
                        scope.launch {
                            rootRunning = true
                            rootActionMsg = "正在通过 KernelSU / Root 下发全部 7 项守护规则..."
                            val report = RootGuardManager.applyFullBloodGuard(
                                packageName = packageName,
                                notifListenerComponent = notifComponent,
                            )
                            rootActionMsg = report.summary
                            rootRuleStates = RootGuardManager.inspectRuleStates(packageName, notifComponent)
                            hasOverlayPermission = Settings.canDrawOverlays(this@MainActivity)
                            hasNotificationListenerPermission = NotificationManagerCompat
                                .getEnabledListenerPackages(this@MainActivity)
                                .contains(packageName)
                            rootRunning = false
                        }
                    },
                    onToggleRootRule = { rule, enabled ->
                        scope.launch {
                            rootRunning = true
                            rootActionMsg = "${if (enabled) "正在开启" else "正在撤销"}「${rule.title}」..."
                            RootGuardManager.setRuleEnabled(rule, enabled, packageName, notifComponent)
                                .onSuccess {
                                    rootActionMsg = "已${if (enabled) "开启" else "撤销"}「${rule.title}」"
                                }
                                .onFailure { err ->
                                    rootActionMsg = err.message ?: "操作失败"
                                }
                            rootRuleStates = RootGuardManager.inspectRuleStates(packageName, notifComponent)
                            hasOverlayPermission = Settings.canDrawOverlays(this@MainActivity)
                            hasNotificationListenerPermission = NotificationManagerCompat
                                .getEnabledListenerPackages(this@MainActivity)
                                .contains(packageName)
                            rootRunning = false
                        }
                    },
                    onRefreshRootRules = {
                        rootActionMsg = "已刷新各项系统实时状态"
                        refreshRootRulesState()
                    },
                    onToggleRootForceUnmute = { enabled ->
                        rootForceUnmute = enabled
                        RootGuardManager.setForceUnmuteAlarmEnabled(this, enabled)
                    },
                    onMuseSdkTokenInputChange = { museSdkTokenInput = it },
                    onSaveMuseSdkToken = {
                        museController.saveSdkToken(museSdkTokenInput)
                            .onSuccess { hint ->
                                museSdkTokenInput = ""
                                museTokenHintMsg = "官方 SDK Token 已保存（$hint）"
                            }
                            .onFailure { err ->
                                museTokenHintMsg = err.message ?: "保存失败"
                            }
                    },
                    onStartMuseBlePairing = { force ->
                        if (museSdkTokenInput.trim().startsWith("mgst_")) {
                            museController.saveSdkToken(museSdkTokenInput)
                                .onSuccess { museSdkTokenInput = "" }
                        }
                        museController.startBlePairing(force = force)
                            .onSuccess { bleName -> museTokenHintMsg = "蓝牙广播已开启：$bleName" }
                            .onFailure { err -> museTokenHintMsg = err.message ?: "无法开启蓝牙配对" }
                    },
                    onStopMuseBlePairing = { museController.stopBlePairing() },
                    onForceReconnectMuse = { museController.wakeCloudVmAndReconnect() },
                    onOpenOfficialMuseApp = { openOfficialMuseForWake() },
                    onFlushToolPermissionSync = { museController.flushPendingToolSync() },
                    onForceSyncToolPermissions = { museController.forceSyncToolCapabilities() },
                    onUnpairMuse = {
                        museController.unpair()
                        museTokenHintMsg = "已解除 Muse 设备配对"
                    },
                    onToggleVoiceprintRecord = {
                        if (!isTestingVp) {
                            if (!hasRecordAudioPermission) {
                                requestPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else if (!isRecordingVp) {
                                recordingSec = 0f
                                val started = voiceprintRecorder.start(
                                    onDurationUpdate = { sec -> runOnUiThread { recordingSec = sec } },
                                    onAutoStopped = { bytes ->
                                        runOnUiThread {
                                            isRecordingVp = false
                                            enrollCollectedPcmLocally(bytes)
                                        }
                                    },
                                    onError = { msg ->
                                        runOnUiThread {
                                            isRecordingVp = false
                                            vpMessage = msg
                                        }
                                    },
                                )
                                if (started) {
                                    isRecordingVp = true
                                    vpMessage = "正在录音，请照着提词自然朗读 2~5 秒后点停止..."
                                }
                            } else {
                                isRecordingVp = false
                                val bytes = voiceprintRecorder.stopAndCollect()
                                enrollCollectedPcmLocally(bytes)
                            }
                        }
                    },
                    onToggleVoiceprintSelfTest = {
                        if (!isRecordingVp) {
                            if (!hasRecordAudioPermission) {
                                requestPermissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else if (!isTestingVp) {
                                recordingSec = 0f
                                vpTestPassed = null
                                val started = voiceprintRecorder.start(
                                    onDurationUpdate = { sec -> runOnUiThread { recordingSec = sec } },
                                    onAutoStopped = { bytes ->
                                        runOnUiThread {
                                            isTestingVp = false
                                            verifyCollectedTestPcmLocally(bytes)
                                        }
                                    },
                                    onError = { msg ->
                                        runOnUiThread {
                                            isTestingVp = false
                                            vpTestPassed = false
                                            vpTestResult = msg
                                        }
                                    },
                                )
                                if (started) {
                                    isTestingVp = true
                                    vpTestResult = "正在收音，请随便说一句 2~3 秒的话测试本人通过率（或播放旁人语音测试拦截）..."
                                }
                            } else {
                                isTestingVp = false
                                val bytes = voiceprintRecorder.stopAndCollect()
                                verifyCollectedTestPcmLocally(bytes)
                            }
                        }
                    },
                    onCancelVoiceprintCapture = { cancelActiveVoiceprintCapture() },
                    onToggleVoiceprintLock = { enabled ->
                        val st = vpEngine.setLockEnabled(enabled)
                        vpStatus = st
                        vpMessage = when {
                            !st.enabled -> "声纹锁已关闭（官方通话会直接发送麦克风声音）"
                            st.enrolled -> "端侧声纹锁已开启（已录 ${st.enrolledCount} 句 · 灵敏度：${st.sensitivity.label}）"
                            else -> "端侧声纹锁已开启，请先照着提词录制 3 句你的声音"
                        }
                    },
                    onChangeVoiceprintSensitivity = { sensitivity ->
                        val st = vpEngine.setSensitivity(sensitivity)
                        vpStatus = st
                        vpTestResult = ""
                        vpTestPassed = null
                        if (st.enabled && st.enrolled) {
                            vpMessage = "已生效（已录 ${st.enrolledCount} 句 · 灵敏度：${st.sensitivity.label}）"
                        }
                    },
                    onRefreshVoiceprint = { refreshLocalVoiceprintStatus() },
                    onClearVoiceprint = {
                        scope.launch {
                            vpWorkState = VoiceprintWorkState.CLEARING
                            vpEngine.clearEnrollment()
                                .onSuccess {
                                    vpStatus = (vpStatus ?: LocalVoiceprintStatus(ready = true)).copy(
                                        enrolled = false,
                                        enrolledCount = 0,
                                    )
                                    vpTestResult = ""
                                    vpTestPassed = null
                                    vpMessage = "已清空本地声纹，可以照着提词重新录制"
                                }
                                .onFailure { err -> vpMessage = "清空失败：${err.message ?: "未知错误"}" }
                            vpWorkState = VoiceprintWorkState.IDLE
                        }
                    },
                )

                RingAppShell(
                    ui = uiState,
                    actions = actions,
                    requestedSettingsRoute = pendingSettingsRoute,
                    onConsumeRequestedSettingsRoute = { pendingSettingsRoute = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNavigationIntent(intent)
    }

    private fun consumeNavigationIntent(intent: Intent?) {
        val rawRoute = intent?.getStringExtra(EXTRA_OPEN_SETTINGS_ROUTE).orEmpty().trim()
        if (rawRoute.isNotEmpty()) {
            runCatching { SettingsRoute.valueOf(rawRoute) }.getOrNull()?.let { route ->
                pendingSettingsRoute = route
            }
            intent?.removeExtra(EXTRA_OPEN_SETTINGS_ROUTE)
        }
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        isActivityInForeground = true
        DynamicIslandController.onAppForegroundChanged(true)
        val prevOverlay = hasOverlayPermission
        val prevA11y = hasAccessibilityIslandPermission
        refreshPermissionFlags()
        // 若刚授予悬浮窗/无障碍盖层权限返回，或已开启灵动岛常驻/手机操控/官方配对，立刻同步核心服务以秒出灵动岛
        if ((hasOverlayPermission && !prevOverlay) ||
            (hasAccessibilityIslandPermission && !prevA11y) ||
            AppearanceStore.state.value.islandPersistentIdle ||
            dev.ringagent.app.control.PhoneControlStore.currentConfig(this).masterEnabled ||
            MuseGadgetController.getInstance(this).uiState.value.isPaired
        ) {
            ensureCoreServiceRunning()
        }
    }

    private fun refreshPermissionFlags() {
        hasOverlayPermission = Settings.canDrawOverlays(this)
        hasAccessibilityIslandPermission = DynamicIslandAccessibilityService.isEnabledInSettings(this)
        hasFullScreenPermission = FullScreenIntentAccess.isGranted(this)
        hasNotificationListenerPermission = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)
        hasRecordAudioPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        hasBluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        hasPostNotificationsPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val pm = getSystemService(PowerManager::class.java)
        hasBatteryOptimizationIgnored = pm?.isIgnoringBatteryOptimizations(packageName) == true
    }

    private fun collectMissingCorePermissions(): List<String> = buildList {
        if (!hasRecordAudioPermission) add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothPermission) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openBatteryOptimizationSettings() {
        val opened = runCatching {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            true
        }.getOrDefault(false)
        if (!opened) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    private fun ensureCoreServiceRunning() {
        runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, NexusForegroundService::class.java).apply {
                    action = NexusForegroundService.ACTION_ENSURE_CORE
                },
            )
        }
    }

    private fun cancelActiveVoiceprintCapture() {
        if (isRecordingVp || isTestingVp) {
            voiceprintRecorder.cancel()
            isRecordingVp = false
            isTestingVp = false
            recordingSec = 0f
        }
    }

    override fun onPause() {
        isInForeground = false
        isActivityInForeground = false
        cancelActiveVoiceprintCapture()
        DynamicIslandController.onAppForegroundChanged(false)
        super.onPause()
    }

    /**
     * 一键拉起官方 Muse App 唤醒已休眠的云端实例；若未安装已知包名则降级通过系统浏览器打开 https://muse.ai
     * （Android App Links 也会在已安装时自动优先路由到官方应用）。
     */
    private fun openOfficialMuseForWake() {
        val candidatePackages = listOf(
            "com.facebook.aura",
            "com.meta.muse",
            "ai.muse.app",
        )
        for (pkg in candidatePackages) {
            val launch = runCatching { packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { startActivity(launch); true }.getOrDefault(false)) {
                    return
                }
            }
        }
        val webIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://muse.ai")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(webIntent) }
    }

    override fun onDestroy() {
        voiceprintRecorder.cancel()
        chatVoiceRecorder.cancel()
        ChatVoicePlayer.stop()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_SETTINGS_ROUTE = "extra_open_settings_route"

        @Volatile
        var isActivityInForeground: Boolean = false
    }
}
