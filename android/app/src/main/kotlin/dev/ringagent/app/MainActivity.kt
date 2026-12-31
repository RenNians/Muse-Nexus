package dev.ringagent.app

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppShell
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.root.RootGuardManager
import dev.ringagent.root.RootStatus
import kotlinx.coroutines.launch
import java.io.File

/**
 * 灵响 RingAgent 主入口（BETA 0.2 微信/Telegram 通讯级精装修版）。
 *
 * 彻底移除原生 ActionBar 顶条，开启透明 Edge-to-Edge 沉浸式状态栏（随深浅主题自动切换图标黑白），
 * 并将全部界面模块化拆分至 `dev.ringagent.app.ui` 包（对话 / 动态 / 独立设置 / 四步首次引导）。
 */
class MainActivity : ComponentActivity() {

    private lateinit var voiceprintRecorder: VoiceprintSampleRecorder
    private lateinit var chatVoiceRecorder: ChatVoiceRecorder
    private var hasOverlayPermission by mutableStateOf(false)
    private var hasNotificationListenerPermission by mutableStateOf(false)
    private var isInForeground by mutableStateOf(true)

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* 权限授权结果由系统自动生效 */ }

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

        voiceprintRecorder = VoiceprintSampleRecorder(this)
        chatVoiceRecorder = ChatVoiceRecorder(this)
        hasOverlayPermission = Settings.canDrawOverlays(this)
        hasNotificationListenerPermission = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)

        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            needed.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissionsLauncher.launch(needed.toTypedArray())

        val prefs = getSharedPreferences("ringagent_p0_prefs", MODE_PRIVATE)
        val defaultWs = "wss://your-bridge-domain.example/ws/v1/device"
        val vpEngine = OnDeviceVoiceprintEngine.getInstance(this)
        val museController = MuseGadgetController.getInstance(this)
        val fileTransferManager = FileTransferManager(this)
        val wakeWordController = OfflineWakeWordController(this)

        setContent {
            val appearance by AppearanceStore.state.collectAsState()
            val wallpaperFeedback by AppearanceStore.wallpaperFeedback.collectAsState()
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
                val connectionState by RingAgentForegroundService.connectionState.collectAsState()
                val museCallActive by RingAgentForegroundService.museCallActive.collectAsState()
                val museUi by museController.uiState.collectAsState()
                val chatMessages by RingChatAndFeedStore.messages.collectAsState()
                val feedItems by RingChatAndFeedStore.feed.collectAsState()
                val playingTtsMessageId by ChatVoicePlayer.playingMessageId.collectAsState()

                var pendingChatCount by remember { mutableIntStateOf(0) }
                var isRecordingChatVoice by remember { mutableStateOf(false) }
                var chatVoiceDurationSec by remember { mutableFloatStateOf(0f) }
                var chatVoiceHint by remember { mutableStateOf("") }
                var loadingTtsMessageId by remember { mutableStateOf<String?>(null) }
                var wsUrl by remember { mutableStateOf(prefs.getString("ws_url", defaultWs) ?: defaultWs) }
                var deviceId by remember { mutableStateOf(prefs.getString("device_id", "oneplus-ace3") ?: "oneplus-ace3") }
                var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "") ?: "") }
                var callMode by remember {
                    mutableStateOf(
                        prefs.getString(
                            RingAgentForegroundService.PREF_CALL_MODE,
                            RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL,
                        ) ?: RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                    )
                }
                var museSdkTokenInput by remember { mutableStateOf("") }
                var museTokenHintMsg by remember { mutableStateOf("") }
                var fileSettings by remember { mutableStateOf(fileTransferManager.loadSettings()) }
                var notifForwardEnabled by remember { mutableStateOf(NotificationForwardingStore.isEnabled(this)) }
                var notifWhitelist by remember { mutableStateOf(NotificationForwardingStore.getWhitelist(this)) }
                var notifStats by remember { mutableStateOf(NotificationForwardingStore.getStats(this)) }
                var kwsEnabled by remember { mutableStateOf(wakeWordController.isEnabled()) }
                var kwsScreenOnOnly by remember { mutableStateOf(wakeWordController.isScreenOnOnly()) }
                var rootStatus by remember { mutableStateOf<RootStatus?>(null) }
                var rootActionMsg by remember { mutableStateOf("") }
                var rootRunning by remember { mutableStateOf(false) }
                var rootForceUnmute by remember { mutableStateOf(RootGuardManager.isForceUnmuteAlarmEnabled(this)) }

                // 手机端本地声纹锁状态
                var vpStatus by remember { mutableStateOf<LocalVoiceprintStatus?>(null) }
                var vpMessage by remember { mutableStateOf("正在初始化端侧声纹引擎...") }
                var isRecordingVp by remember { mutableStateOf(false) }
                var isProcessingVp by remember { mutableStateOf(false) }
                var recordingSec by remember { mutableFloatStateOf(0f) }

                fun refreshLocalVoiceprintStatus() {
                    scope.launch {
                        val st = vpEngine.getStatus()
                        vpStatus = st
                        vpMessage = when {
                            !st.ready -> st.loadError.ifBlank { "本地声纹引擎未就绪" }
                            !st.enabled -> "声纹锁已关闭（自定义音色通话将直通服务端）"
                            st.enrolled -> "已生效（已录 ${st.enrolledCount} 句 · 旁人声音直接在手机端拦截）"
                            else -> "模型已就绪，录制 3 句你的声音即可开启端侧声纹锁"
                        }
                    }
                }

                fun enrollCollectedPcmLocally(pcmBytes: ByteArray) {
                    isProcessingVp = true
                    vpMessage = "正在手机本地提取 CAM++ 声纹特征..."
                    scope.launch {
                        vpEngine.enrollPcm(pcmBytes)
                            .onSuccess { newCount ->
                                vpStatus = LocalVoiceprintStatus(
                                    ready = true,
                                    enabled = vpEngine.isLockEnabled(),
                                    enrolled = newCount > 0,
                                    enrolledCount = newCount,
                                )
                                vpMessage = if (newCount >= 3) {
                                    "已录入第 $newCount 句，端侧声纹锁已全面生效"
                                } else {
                                    "已录入第 $newCount/3 句，建议再录 ${3 - newCount} 句不同语气的话"
                                }
                            }
                            .onFailure { err ->
                                vpMessage = "录入失败：${err.message ?: "未知错误"}"
                            }
                        isProcessingVp = false
                    }
                }

                fun triggerDynamicIslandDemo(kind: String) {
                    val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                        action = RingAgentForegroundService.ACTION_PREVIEW_DYNAMIC_ISLAND
                        putExtra(RingAgentForegroundService.EXTRA_DEMO_KIND, kind)
                    }
                    ContextCompat.startForegroundService(this, intent)
                }

                LaunchedEffect(Unit) {
                    refreshLocalVoiceprintStatus()
                    museController.refreshState()
                    if (museController.uiState.value.isPaired) {
                        museController.ensureLinkRunning()
                    }
                    // 零 VPS 自动拉起核心服务：官方已配对 / 开启灵动岛常驻 / 开启离线唤醒均无需连接 VPS 即可独立工作
                    if (museController.uiState.value.isPaired ||
                        AppearanceStore.state.value.islandPersistentIdle ||
                        wakeWordController.isEnabled()
                    ) {
                        ensureCoreServiceRunning()
                    }
                    rootStatus = RootGuardManager.checkRootStatus()
                }

                val uiState = RingAppUiState(
                    appearance = appearance,
                    wallpaperFeedback = wallpaperFeedback,
                    connectionState = connectionState,
                    museCallActive = museCallActive,
                    museUi = museUi,
                    chatMessages = chatMessages,
                    pendingChatCount = pendingChatCount,
                    isRecordingChatVoice = isRecordingChatVoice,
                    chatVoiceDurationSec = chatVoiceDurationSec,
                    chatVoiceHint = chatVoiceHint,
                    playingTtsMessageId = playingTtsMessageId,
                    loadingTtsMessageId = loadingTtsMessageId,
                    feedItems = feedItems,
                    hasOverlayPermission = hasOverlayPermission,
                    hasNotificationListenerPermission = hasNotificationListenerPermission,
                    callMode = callMode,
                    fileSettings = fileSettings,
                    notifForwardEnabled = notifForwardEnabled,
                    notifWhitelist = notifWhitelist,
                    notifStats = notifStats,
                    kwsEnabled = kwsEnabled,
                    kwsScreenOnOnly = kwsScreenOnOnly,
                    rootStatus = rootStatus,
                    rootActionMsg = rootActionMsg,
                    rootRunning = rootRunning,
                    rootForceUnmute = rootForceUnmute,
                    museSdkTokenInput = museSdkTokenInput,
                    museTokenHintMsg = museTokenHintMsg,
                    wsUrl = wsUrl,
                    deviceId = deviceId,
                    deviceToken = deviceToken,
                    vpStatus = vpStatus,
                    vpMessage = vpMessage,
                    isRecordingVp = isRecordingVp,
                    isProcessingVp = isProcessingVp,
                    recordingSec = recordingSec,
                )

                fun playOrSynthesizeTts(messageId: String, text: String, existingPath: String?) {
                    val cached = existingPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    if (cached != null) {
                        ChatVoicePlayer.playFile(messageId, cached) { err -> chatVoiceHint = err }
                        return
                    }
                    if (loadingTtsMessageId == messageId) return
                    loadingTtsMessageId = messageId
                    chatVoiceHint = ""
                    scope.launch {
                        val outFile = File(File(cacheDir, "tts"), "$messageId.mp3")
                        museController.synthesizeReplySpeech(text, outFile)
                            .onSuccess { file ->
                                RingChatAndFeedStore.attachTtsAudio(messageId, file.absolutePath)
                                ChatVoicePlayer.playFile(messageId, file) { err -> chatVoiceHint = err }
                            }
                            .onFailure { err ->
                                chatVoiceHint = err.message ?: "语音合成失败"
                            }
                        if (loadingTtsMessageId == messageId) {
                            loadingTtsMessageId = null
                        }
                    }
                }

                val actions = RingAppActions(
                    onSendChatMessage = { text ->
                        // 支持连续发送多条消息：每条消息独立异步走官方通道，不锁死输入框
                        val now = System.currentTimeMillis()
                        val rand = (100..999).random()
                        chatVoiceHint = ""
                        RingChatAndFeedStore.appendMessage(
                            ChatUiMessage(
                                id = "u_${now}_$rand",
                                role = ChatRole.USER,
                                text = text,
                                timestampMs = now,
                            )
                        )
                        val replyId = "a_${now}_$rand"
                        RingChatAndFeedStore.appendMessage(
                            ChatUiMessage(
                                id = replyId,
                                role = ChatRole.ASSISTANT,
                                text = "",
                                timestampMs = now + 1,
                                streaming = true,
                            )
                        )
                        pendingChatCount += 1
                        scope.launch {
                            val res = museController.sendTextChatToMuse(
                                messageText = text,
                                onPartialReply = { partial ->
                                    RingChatAndFeedStore.updateMessage(
                                        id = replyId,
                                        text = partial,
                                        streaming = true,
                                    )
                                },
                            )
                            res.onSuccess { reply ->
                                RingChatAndFeedStore.updateMessage(
                                    id = replyId,
                                    text = reply,
                                    streaming = false,
                                )
                                if (!isInForeground) {
                                    DynamicIslandController.showAlert(
                                        title = "${museUi.museName ?: "Muse"} 回复了消息",
                                        message = reply,
                                        accentHex = 0xFF0A84FFL,
                                        actionLabel = "打开对话",
                                    )
                                }
                            }.onFailure { err ->
                                RingChatAndFeedStore.updateMessage(
                                    id = replyId,
                                    text = err.message ?: "发送失败，请检查网络或配对状态",
                                    streaming = false,
                                )
                            }
                            pendingChatCount = (pendingChatCount - 1).coerceAtLeast(0)
                        }
                    },
                    onStartChatVoiceRecord = {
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
                        val recorded = chatVoiceRecorder.stopAndBuildWav()
                        if (recorded == null) {
                            chatVoiceHint = "说话时间太短，请重新录制"
                            return@RingAppActions
                        }
                        val (wavBytes, durationSec) = recorded
                        val now = System.currentTimeMillis()
                        val rand = (100..999).random()
                        chatVoiceHint = ""
                        RingChatAndFeedStore.appendMessage(
                            ChatUiMessage(
                                id = "uv_${now}_$rand",
                                role = ChatRole.USER,
                                text = "语音消息（${durationSec}秒）",
                                timestampMs = now,
                                voiceDurationSec = durationSec,
                            )
                        )
                        val replyId = "av_${now}_$rand"
                        RingChatAndFeedStore.appendMessage(
                            ChatUiMessage(
                                id = replyId,
                                role = ChatRole.ASSISTANT,
                                text = "",
                                timestampMs = now + 1,
                                streaming = true,
                            )
                        )
                        pendingChatCount += 1
                        scope.launch {
                            val res = museController.sendVoiceChatToMuse(
                                wavBytes = wavBytes,
                                onPartialReply = { partial ->
                                    RingChatAndFeedStore.updateMessage(
                                        id = replyId,
                                        text = partial,
                                        streaming = true,
                                    )
                                },
                            )
                            res.onSuccess { reply ->
                                RingChatAndFeedStore.updateMessage(
                                    id = replyId,
                                    text = reply,
                                    streaming = false,
                                )
                                // 用语音发送消息后，自动用官方原声播报云端回复
                                playOrSynthesizeTts(replyId, reply, null)
                            }.onFailure { err ->
                                RingChatAndFeedStore.updateMessage(
                                    id = replyId,
                                    text = err.message ?: "语音发送失败，请检查网络或配对状态",
                                    streaming = false,
                                )
                            }
                            pendingChatCount = (pendingChatCount - 1).coerceAtLeast(0)
                        }
                    },
                    onCancelChatVoiceRecord = {
                        isRecordingChatVoice = false
                        chatVoiceRecorder.cancel()
                        chatVoiceDurationSec = 0f
                    },
                    onPlayMessageTts = { msg ->
                        playOrSynthesizeTts(msg.id, msg.text, msg.ttsAudioPath)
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
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_START_MUSE_DIRECT_CALL
                            },
                        )
                    },
                    onWakeupToIsland = {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_WAKEUP_TO_ISLAND
                                putExtra(RingAgentForegroundService.EXTRA_WAKEUP_SOURCE, "manual_island")
                            },
                        )
                    },
                    onUpdateAppearance = { transform ->
                        val prevPersistent = AppearanceStore.state.value.islandPersistentIdle
                        AppearanceStore.update(this, transform)
                        val updatedPersistent = AppearanceStore.state.value.islandPersistentIdle
                        // 开启灵动岛常驻胶囊时立刻拉起核心前台服务，完全不依赖 VPS 桥接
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
                    onOpenOverlayPermission = {
                        startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName"),
                            )
                        )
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
                    onCallModeChange = { nextMode ->
                        callMode = nextMode
                        prefs.edit().putString(RingAgentForegroundService.PREF_CALL_MODE, nextMode).apply()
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
                    onToggleNotifPreset = { preset, checked ->
                        notifWhitelist = NotificationForwardingStore.togglePreset(this, preset, checked)
                    },
                    onToggleKws = { enabled ->
                        kwsEnabled = enabled
                        wakeWordController.setEnabled(enabled)
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_SYNC_WAKEWORD
                            },
                        )
                    },
                    onToggleKwsScreenOnOnly = { screenOnOnly ->
                        kwsScreenOnOnly = screenOnOnly
                        wakeWordController.setScreenOnOnly(screenOnOnly)
                    },
                    onApplyRootGuard = {
                        scope.launch {
                            rootRunning = true
                            rootActionMsg = "正在通过 KernelSU / Root 下发满血守护规则..."
                            val report = RootGuardManager.applyFullBloodGuard(
                                packageName = packageName,
                                notifListenerComponent = "$packageName/${RingNotificationListenerService::class.java.name}",
                            )
                            rootActionMsg = report.summary
                            hasOverlayPermission = Settings.canDrawOverlays(this@MainActivity)
                            hasNotificationListenerPermission = NotificationManagerCompat
                                .getEnabledListenerPackages(this@MainActivity)
                                .contains(packageName)
                            rootRunning = false
                        }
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
                    onUnpairMuse = {
                        museController.unpair()
                        museTokenHintMsg = "已解除 Muse 设备配对"
                    },
                    onWsUrlChange = { wsUrl = it },
                    onDeviceIdChange = { deviceId = it },
                    onDeviceTokenChange = { deviceToken = it },
                    onConnectBridge = {
                        prefs.edit()
                            .putString("ws_url", wsUrl.trim())
                            .putString("device_id", deviceId.trim())
                            .putString("device_token", deviceToken.trim())
                            .apply()
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_START
                                putExtra(RingAgentForegroundService.EXTRA_WS_URL, wsUrl.trim())
                                putExtra(RingAgentForegroundService.EXTRA_DEVICE_ID, deviceId.trim())
                                putExtra(RingAgentForegroundService.EXTRA_DEVICE_TOKEN, deviceToken.trim())
                            },
                        )
                    },
                    onDisconnectBridge = {
                        // 仅断开可选 VPS 桥接，保留官方 Muse 通道与常驻灵动岛
                        startService(
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_DISCONNECT_BRIDGE
                            }
                        )
                    },
                    onToggleVoiceprintRecord = {
                        if (!isRecordingVp) {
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
                                vpMessage = "正在录音，请用平时打电话的语气说一句 2~4 秒的话..."
                            }
                        } else {
                            isRecordingVp = false
                            val bytes = voiceprintRecorder.stopAndCollect()
                            enrollCollectedPcmLocally(bytes)
                        }
                    },
                    onToggleVoiceprintLock = { enabled ->
                        val st = vpEngine.setLockEnabled(enabled)
                        vpStatus = st
                        vpMessage = when {
                            !st.enabled -> "声纹锁已关闭（通话语音将直通服务端）"
                            st.enrolled -> "端侧声纹锁已开启（已录 ${st.enrolledCount} 句）"
                            else -> "端侧声纹锁已开启，请先录制 3 句你的声音"
                        }
                    },
                    onRefreshVoiceprint = { refreshLocalVoiceprintStatus() },
                    onClearVoiceprint = {
                        scope.launch {
                            isProcessingVp = true
                            vpEngine.clearEnrollment()
                                .onSuccess {
                                    vpStatus = (vpStatus ?: LocalVoiceprintStatus(ready = true)).copy(
                                        enrolled = false,
                                        enrolledCount = 0,
                                    )
                                    vpMessage = "已清空本地声纹，可以重新录制"
                                }
                                .onFailure { err -> vpMessage = "清空失败：${err.message ?: "未知错误"}" }
                            isProcessingVp = false
                        }
                    },
                )

                RingAppShell(ui = uiState, actions = actions)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        val prevOverlay = hasOverlayPermission
        hasOverlayPermission = Settings.canDrawOverlays(this)
        hasNotificationListenerPermission = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)
        // 若刚授予悬浮窗权限返回，或已开启灵动岛常驻/官方配对，立刻同步核心服务以秒出灵动岛
        if ((hasOverlayPermission && !prevOverlay) ||
            AppearanceStore.state.value.islandPersistentIdle ||
            MuseGadgetController.getInstance(this).uiState.value.isPaired
        ) {
            ensureCoreServiceRunning()
        }
    }

    private fun ensureCoreServiceRunning() {
        runCatching {
            ContextCompat.startForegroundService(
                this,
                Intent(this, RingAgentForegroundService::class.java).apply {
                    action = RingAgentForegroundService.ACTION_ENSURE_CORE
                },
            )
        }
    }

    override fun onPause() {
        isInForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        voiceprintRecorder.cancel()
        chatVoiceRecorder.cancel()
        ChatVoicePlayer.stop()
        super.onDestroy()
    }
}
