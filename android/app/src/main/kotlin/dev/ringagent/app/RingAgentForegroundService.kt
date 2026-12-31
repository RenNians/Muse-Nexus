package dev.ringagent.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.ringagent.call.CallNotificationHelper
import dev.ringagent.call.CallRinger
import dev.ringagent.call.IncomingCallActivity
import dev.ringagent.media.CallAudioRoute
import dev.ringagent.media.CallAudioRouter
import dev.ringagent.media.PcmAudioPlayer
import dev.ringagent.media.PcmAudioRecorder
import dev.ringagent.network.ConnectionState
import dev.ringagent.network.RingAgentSocketClient
import dev.ringagent.network.SocketConfig
import dev.ringagent.protocol.AudioChunkPayload
import dev.ringagent.protocol.CallInvitePayload
import dev.ringagent.protocol.CallTranscriptPayload
import dev.ringagent.protocol.EventTypes
import dev.ringagent.protocol.FileOfferPayload
import dev.ringagent.protocol.RingProtocol
import dev.ringagent.root.RootGuardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File

/**
 * 灵响前台常驻保活服务（P1 全双工版）。
 *
 * 负责维护与桥接服务端的 WebSocket 长连接、接收 call.invite 立刻响铃亮屏并拉起全屏来电、
 * 在用户接听后同步启动双向语音流（上行麦克风 + 下行播放器）、处理打断指令与实时字幕，
 * 并在挂断或断线时干净释放全部硬件资源。
 */
class RingAgentForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socketClient = RingAgentSocketClient(serviceScope)
    private val audioPlayer = PcmAudioPlayer(sampleRate = 16_000)
    private val audioRecorder = PcmAudioRecorder(sampleRate = 16_000)
    private lateinit var callRinger: CallRinger
    private lateinit var callAudioRouter: CallAudioRouter
    private lateinit var museController: MuseGadgetController
    private lateinit var fileTransferManager: FileTransferManager
    private lateinit var offlineWakeWord: OfflineWakeWordController
    private var dynamicIslandOverlay: DynamicIslandOverlay? = null
    private var callVoiceGate: OnDeviceCallVoiceGate? = null
    private var officialCallSetupJob: Job? = null

    @Volatile
    private var currentCallId: String? = null

    @Volatile
    private var currentInvite: CallInvitePayload? = null

    @Volatile
    private var isMuseOfficialCallActive: Boolean = false

    @Volatile
    private var callConnectedAtMs: Long = 0L

    @Volatile
    private var latestCallSubtitle: String = ""

    private val callUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val callId = intent.getStringExtra(IncomingCallActivity.EXTRA_CALL_ID) ?: currentCallId ?: "muse-direct"

            when (action) {
                IncomingCallActivity.ACTION_UI_ACCEPT -> handleAccept(callId)
                IncomingCallActivity.ACTION_UI_REJECT -> handleReject(callId)
                IncomingCallActivity.ACTION_UI_HANGUP -> handleHangup(callId)
                IncomingCallActivity.ACTION_UI_TOGGLE_MUTE -> {
                    val muted = intent.getBooleanExtra(
                        IncomingCallActivity.EXTRA_MUTED,
                        if (isMuseOfficialCallActive) !museController.isMuted() else !audioRecorder.isMuted(),
                    )
                    applyMuteState(muted)
                }
                IncomingCallActivity.ACTION_UI_SET_AUDIO_ROUTE -> {
                    val target = CallAudioRoute.fromWireValue(
                        intent.getStringExtra(IncomingCallActivity.EXTRA_AUDIO_ROUTE)
                    )
                    callAudioRouter.setRoute(target)
                    broadcastAudioState()
                }
                IncomingCallActivity.ACTION_UI_MINIMIZE_CALL -> {
                    DynamicIslandController.onCallUiVisibilityChanged(inForeground = false)
                }
                IncomingCallActivity.ACTION_UI_CALL_FOREGROUND -> {
                    DynamicIslandController.onCallUiVisibilityChanged(inForeground = true)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppearanceStore.init(this)
        RingChatAndFeedStore.init(this)
        callRinger = CallRinger(this)
        callAudioRouter = CallAudioRouter(this)
        museController = MuseGadgetController.getInstance(this)
        fileTransferManager = FileTransferManager(this)
        offlineWakeWord = OfflineWakeWordController(this)
        dynamicIslandOverlay = DynamicIslandOverlay(
            context = this,
            onReturnToCall = { reopenActiveCallUi() },
            onToggleMute = {
                val nextMuted = if (isMuseOfficialCallActive) !museController.isMuted() else !audioRecorder.isMuted()
                applyMuteState(nextMuted)
            },
            onHangup = {
                handleHangup(currentCallId ?: "muse-direct")
            },
            onConfirmFile = { transferId ->
                fileTransferManager.confirmDownload(transferId)
            },
            onRejectFile = { transferId ->
                fileTransferManager.rejectTransfer(transferId)
            },
            onOpenAppChat = {
                runCatching {
                    startActivity(
                        Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                    )
                }
            },
            onQuickCall = {
                // 发起通话默认进入全屏通话页；当用户最小化或关闭全屏时自动切换至灵动岛
                startMuseDirectVoiceCall(
                    callerName = museController.uiState.value.museName ?: "Muse",
                    greetingText = "",
                    openCallUi = true,
                    expandIsland = false,
                )
            },
        ).also { it.start() }
        museController.setIncomingFileHandler { req ->
            fileTransferManager.handleIncomingOffer(req)
        }
        museController.setIncomingRingHandler { callerName, mode, greeting ->
            // 云端真·念念直接通过官方加密指令 ringagent.ring 触发全屏来电
            handleIncomingInvite(
                CallInvitePayload(
                    callId = "muse-cmd-${System.currentTimeMillis()}",
                    callerName = callerName,
                    mode = mode,
                    greetingText = greeting,
                )
            )
        }
        registerCallActionReceiver()
        observeSocketStateAndEvents()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENSURE_CORE -> {
                // 零 VPS 独立运行核心通道：保活官方 Muse 直连、灵动岛常驻胶囊与离线唤醒
                startForegroundNotification(
                    buildIdleNotificationText(),
                    includeMicrophone = offlineWakeWord.isEnabled() || isMuseOfficialCallActive,
                )
                DynamicIslandController.setPersistentIdleEnabled(AppearanceStore.state.value.islandPersistentIdle)
                syncIslandOnlineStatus()
                dynamicIslandOverlay?.refreshAttachmentIfNeeded()
                if (museController.uiState.value.isPaired) {
                    museController.ensureLinkRunning()
                }
                syncWakeWordListener()
            }
            ACTION_START -> {
                startForegroundNotification("正在连接桥接服务...", includeMicrophone = offlineWakeWord.isEnabled() || isMuseOfficialCallActive)
                DynamicIslandController.setPersistentIdleEnabled(AppearanceStore.state.value.islandPersistentIdle)
                dynamicIslandOverlay?.refreshAttachmentIfNeeded()
                if (museController.uiState.value.isPaired) {
                    museController.ensureLinkRunning()
                }
                syncWakeWordListener()
                val wsUrl = intent.getStringExtra(EXTRA_WS_URL).orEmpty()
                val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
                val token = intent.getStringExtra(EXTRA_DEVICE_TOKEN).orEmpty()
                if (wsUrl.isNotBlank() && deviceId.isNotBlank() && token.isNotBlank()) {
                    socketClient.connect(
                        SocketConfig(
                            serverWsUrl = wsUrl,
                            deviceId = deviceId,
                            deviceToken = token,
                        )
                    )
                }
            }
            ACTION_DISCONNECT_BRIDGE -> {
                // 仅断开可选的 VPS 桥接连接，绝不连带关闭官方 Muse 通道与常驻灵动岛
                socketClient.disconnect()
                syncIslandOnlineStatus()
                if (shouldKeepCoreServiceAlive()) {
                    updateForegroundNotification(buildIdleNotificationText())
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                offlineWakeWord.stop()
                cleanupActiveCall()
                museController.stopLink()
                socketClient.disconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_WAKEUP_SHORTCUT -> {
                socketClient.sendWakeupTrigger(source = "shortcut")
            }
            ACTION_NOTIF_ACCEPT -> {
                val callId = intent.getStringExtra(IncomingCallActivity.EXTRA_CALL_ID) ?: currentCallId
                if (callId != null) handleAccept(callId)
            }
            ACTION_NOTIF_REJECT -> {
                val callId = intent.getStringExtra(IncomingCallActivity.EXTRA_CALL_ID) ?: currentCallId
                if (callId != null) handleReject(callId)
            }
            ACTION_START_MUSE_DIRECT_CALL -> {
                if (isMuseOfficialCallActive) {
                    reopenActiveCallUi()
                } else {
                    startMuseDirectVoiceCall(
                        callerName = intent.getStringExtra(IncomingCallActivity.EXTRA_CALLER_NAME).orEmpty()
                            .ifBlank { museController.uiState.value.museName ?: "Muse" },
                        greetingText = intent.getStringExtra(IncomingCallActivity.EXTRA_GREETING_TEXT).orEmpty(),
                        openCallUi = true,
                        expandIsland = false,
                    )
                }
            }
            ACTION_PREVIEW_DYNAMIC_ISLAND -> {
                startForegroundNotification(buildIdleNotificationText())
                dynamicIslandOverlay?.refreshAttachmentIfNeeded()
                when (intent.getStringExtra(EXTRA_DEMO_KIND)) {
                    "call" -> DynamicIslandController.showDemoCall()
                    "file" -> DynamicIslandController.showDemoFile()
                    else -> DynamicIslandController.showDemoMessage()
                }
            }
            ACTION_WAKEUP_TO_ISLAND -> {
                val source = intent.getStringExtra(EXTRA_WAKEUP_SOURCE).orEmpty().ifBlank { "shortcut" }
                triggerIslandVoiceWakeup(source)
            }
            ACTION_HANGUP_ACTIVE_CALL -> {
                handleHangup(currentCallId ?: "muse-direct")
            }
            ACTION_SYNC_WAKEWORD -> {
                startForegroundNotification(
                    buildIdleNotificationText(),
                    includeMicrophone = offlineWakeWord.isEnabled() || isMuseOfficialCallActive,
                )
                syncWakeWordListener()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        offlineWakeWord.stop()
        cleanupActiveCall()
        dynamicIslandOverlay?.destroy()
        dynamicIslandOverlay = null
        museController.setIncomingRingHandler(null)
        museController.setIncomingFileHandler(null)
        museController.stopLink()
        socketClient.disconnect()
        runCatching { unregisterReceiver(callUiReceiver) }
        serviceScope.cancel()
        _connectionState.value = ConnectionState.DISCONNECTED
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeSocketStateAndEvents() {
        serviceScope.launch {
            socketClient.state.collect { state ->
                _connectionState.value = state
                syncIslandOnlineStatus()
                if (!isMuseOfficialCallActive) {
                    updateForegroundNotification(buildIdleNotificationText())
                }
            }
        }

        serviceScope.launch {
            museController.uiState.collect {
                syncIslandOnlineStatus()
                if (!isMuseOfficialCallActive) {
                    updateForegroundNotification(buildIdleNotificationText())
                }
            }
        }

        serviceScope.launch {
            socketClient.incomingEvents.collect { env ->
                when (env.type) {
                    EventTypes.CALL_INVITE -> {
                        val invite = runCatching {
                            RingProtocol.json.decodeFromJsonElement<CallInvitePayload>(env.payload)
                        }.getOrNull() ?: return@collect
                        handleIncomingInvite(invite)
                    }
                    EventTypes.AUDIO_CHUNK -> {
                        val chunk = runCatching {
                            RingProtocol.json.decodeFromJsonElement<AudioChunkPayload>(env.payload)
                        }.getOrNull() ?: return@collect
                        if (chunk.callId == currentCallId) {
                            audioPlayer.writeBase64Chunk(chunk.dataB64)
                        }
                    }
                    EventTypes.AUDIO_INTERRUPT -> {
                        // 服务端检测到用户插话打断，立刻清空本地待播缓冲
                        audioPlayer.flush()
                    }
                    EventTypes.CALL_TRANSCRIPT -> {
                        val tr = runCatching {
                            RingProtocol.json.decodeFromJsonElement<CallTranscriptPayload>(env.payload)
                        }.getOrNull() ?: return@collect
                        if (tr.callId == currentCallId) {
                            latestCallSubtitle = if (tr.role == "user") "我：${tr.text}" else tr.text
                            DynamicIslandController.onCallSubtitle(latestCallSubtitle)
                            sendBroadcast(
                                Intent(IncomingCallActivity.ACTION_SERVICE_TRANSCRIPT).apply {
                                    setPackage(packageName)
                                    putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_ROLE, tr.role)
                                    putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, tr.text)
                                }
                            )
                        }
                    }
                    EventTypes.CALL_END -> {
                        cleanupActiveCall()
                    }
                    EventTypes.FILE_OFFER -> {
                        val offer = runCatching {
                            RingProtocol.json.decodeFromJsonElement<FileOfferPayload>(env.payload)
                        }.getOrNull() ?: return@collect
                        fileTransferManager.handleIncomingOffer(
                            IncomingFileRequest(
                                transferId = offer.transferId,
                                fileName = offer.fileName,
                                mimeType = offer.mimeType,
                                sizeBytes = offer.sizeBytes,
                                url = offer.url,
                                contentBase64 = offer.contentB64,
                                caption = offer.caption,
                            )
                        )
                    }
                }
            }
        }
    }

    private fun handleIncomingInvite(invite: CallInvitePayload) {
        currentCallId = invite.callId
        currentInvite = invite

        // 1. 强力叫醒模式下若开启了 Root 防静音，先抬升闹钟音量；随后立即响铃震动
        if (invite.mode == "alarm_wakeup") {
            RootGuardManager.boostAlarmVolumeIfEnabled(this)
        }
        callRinger.start(invite.mode)

        // 2. 短暂持有 WakeLock 点亮屏幕，适配 ColorOS 息屏唤醒
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            @Suppress("DEPRECATION")
            val wl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "RingAgent:IncomingCallWakeLock",
            )
            wl?.acquire(5_000L)
        }

        val acceptPending = PendingIntent.getService(
            this,
            101,
            Intent(this, RingAgentForegroundService::class.java).apply {
                action = ACTION_NOTIF_ACCEPT
                putExtra(IncomingCallActivity.EXTRA_CALL_ID, invite.callId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val rejectPending = PendingIntent.getService(
            this,
            102,
            Intent(this, RingAgentForegroundService::class.java).apply {
                action = ACTION_NOTIF_REJECT
                putExtra(IncomingCallActivity.EXTRA_CALL_ID, invite.callId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 3. 发送高优先级 CallStyle + fullScreenIntent 通知
        CallNotificationHelper.showIncomingCallNotification(
            context = this,
            callId = invite.callId,
            callerName = invite.callerName,
            mode = invite.mode,
            greetingText = invite.greetingText,
            acceptIntent = acceptPending,
            rejectIntent = rejectPending,
        )

        // 4. 同时尝试直接拉起全屏界面（亮屏且已开后台弹出权限时可立刻全屏）
        runCatching {
            startActivity(
                CallNotificationHelper.buildFullScreenIntent(
                    context = this,
                    callId = invite.callId,
                    callerName = invite.callerName,
                    mode = invite.mode,
                    greetingText = invite.greetingText,
                )
            )
        }
    }

    private fun handleAccept(callId: String) {
        currentCallId = callId
        callRinger.stop()
        CallNotificationHelper.cancelCallNotification(this)

        val prefs = getSharedPreferences("ringagent_p0_prefs", MODE_PRIVATE)
        val callMode = prefs.getString(PREF_CALL_MODE, CALL_MODE_MUSE_OFFICIAL) ?: CALL_MODE_MUSE_OFFICIAL
        val isFromBridge = !callId.startsWith("muse-cmd-")
        if (callMode == CALL_MODE_MUSE_OFFICIAL) {
            // Meta 官方 Muse Gadget SDK 原生双向语音模式：
            // 1) 若来电来自 VPS 桥接，先应答并干净关闭桥接占位，避免 VPS TTS 与官方原声双轨冲突；
            // 2) 若来电携带开场白（greetingText），先在通话通道通过官方原声完整播报开场白，
            //    播报结束瞬间再无缝接入 RealtimeVoiceCall 双向实时语音，彻底杜绝 0.3s 切走吞掉开场白。
            val inviteSnapshot = currentInvite
            if (isFromBridge) {
                socketClient.sendCallAccept(callId)
                serviceScope.launch {
                    delay(120L)
                    socketClient.sendCallEnd(callId, reason = "handoff_muse_sdk")
                }
            }
            val callerName = inviteSnapshot?.callerName?.ifBlank { museController.uiState.value.museName ?: "Muse" }
                ?: (museController.uiState.value.museName ?: "Muse")
            val greeting = inviteSnapshot?.greetingText.orEmpty().trim()
            startMuseOfficialVoiceSession(
                callId = callId,
                callerName = callerName,
                greetingText = greeting,
                speakGreetingBeforeVoiceCall = greeting.isNotBlank(),
                openCallUi = true,
            )
            return
        }

        callAudioRouter.startCallAudio()
        audioRecorder.setMuted(false)
        audioPlayer.start()
        callConnectedAtMs = System.currentTimeMillis()
        latestCallSubtitle = ""
        DynamicIslandController.onCallStarted(
            callId = callId,
            callerName = currentInvite?.callerName?.ifBlank { "念念" } ?: "念念",
            connectedAtMs = callConnectedAtMs,
        )
        socketClient.sendCallAccept(callId)
        broadcastAudioState()

        // 已授予麦克风权限时立即升级前台服务为含 microphone 类型，并启动 P1 上行实时收音
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            startForegroundNotification("灵响通话中（实时双向语音）", includeMicrophone = true)
            callVoiceGate?.close()
            var gatedSeq = 0
            val gate = OnDeviceVoiceprintEngine.getInstance(this).createCallVoiceGate { gatedPcm ->
                if (currentCallId == callId) {
                    val b64 = android.util.Base64.encodeToString(gatedPcm, android.util.Base64.NO_WRAP)
                    socketClient.sendAudioUplink(callId, gatedSeq++, b64)
                }
            }
            callVoiceGate = gate

            audioRecorder.start { seq, base64Pcm ->
                if (currentCallId == callId) {
                    if (gate != null) {
                        val rawPcm = android.util.Base64.decode(base64Pcm, android.util.Base64.NO_WRAP)
                        gate.processPcmChunk(rawPcm)
                    } else {
                        socketClient.sendAudioUplink(callId, seq, base64Pcm)
                    }
                }
            }
        }

        // 若用户是从通知横幅点接听，同步打开全屏通话页方便查看字幕与挂断
        val invite = currentInvite
        if (invite != null && invite.callId == callId) {
            runCatching {
                startActivity(
                    CallNotificationHelper.buildFullScreenIntent(
                        context = this,
                        callId = invite.callId,
                        callerName = invite.callerName,
                        mode = invite.mode,
                        greetingText = invite.greetingText,
                        autoAnswered = true,
                    )
                )
            }
        }
    }

    /** 主动从灵响主界面直接拨打云端真·念念的官方原生语音电话。 */
    private fun startMuseDirectVoiceCall(
        callerName: String,
        greetingText: String,
        openCallUi: Boolean = true,
        expandIsland: Boolean = false,
    ) {
        val directCallId = "muse-direct-${System.currentTimeMillis()}"
        currentCallId = directCallId
        currentInvite = CallInvitePayload(
            callId = directCallId,
            callerName = callerName,
            mode = "normal",
            greetingText = greetingText,
        )
        startMuseOfficialVoiceSession(
            callId = directCallId,
            callerName = callerName,
            greetingText = greetingText,
            speakGreetingBeforeVoiceCall = false,
            openCallUi = openCallUi,
            expandIsland = expandIsland,
        )
    }

    /** 快捷键 / 磁贴 / 离线语音门卫触发：零打断直通顶部灵动岛通话胶囊（无边缘流光底栏）。 */
    private fun triggerIslandVoiceWakeup(source: String) {
        vibrateWakeupTick()
        if (isMuseOfficialCallActive) {
            DynamicIslandController.expandActiveCall()
            return
        }
        val canDrawIsland = Settings.canDrawOverlays(this)
        startMuseDirectVoiceCall(
            callerName = museController.uiState.value.museName ?: "Muse",
            greetingText = "",
            openCallUi = !canDrawIsland,
            expandIsland = canDrawIsland,
        )
    }

    private fun syncWakeWordListener() {
        if (offlineWakeWord.isEnabled() && !isMuseOfficialCallActive) {
            offlineWakeWord.start { ev ->
                triggerIslandVoiceWakeup(ev.keyword ?: ev.source)
            }
        } else {
            offlineWakeWord.stop()
        }
    }

    private fun vibrateWakeupTick() {
        runCatching {
            val effect = VibrationEffect.createOneShot(35L, VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(effect)
            }
        }
    }

    /**
     * 启动 Meta 官方 Muse Gadget SDK 双向 Opus 实时语音通话，并同步更新原生来电界面字幕与音频路由。
     *
     * 当 [speakGreetingBeforeVoiceCall] 为 true 且 [greetingText] 非空时，先用官方原声 `streamTts`
     * 通过通话音频通道（USAGE_VOICE_COMMUNICATION，自动跟随蓝牙 SCO / 免提 / 听筒）把开场白完整念完，
     * 随后立刻无缝接入 `RealtimeVoiceCall` 开始实时双向对话。
     */
    private fun startMuseOfficialVoiceSession(
        callId: String,
        callerName: String,
        greetingText: String,
        speakGreetingBeforeVoiceCall: Boolean = false,
        openCallUi: Boolean,
        expandIsland: Boolean = false,
    ) {
        officialCallSetupJob?.cancel()
        officialCallSetupJob = null

        offlineWakeWord.pauseForCall()
        isMuseOfficialCallActive = true
        _museCallActive.value = true
        callConnectedAtMs = System.currentTimeMillis()
        latestCallSubtitle = greetingText.ifBlank { "正在建立 Muse 官方加密语音通话..." }
        DynamicIslandController.onCallStarted(
            callId = callId,
            callerName = callerName,
            connectedAtMs = callConnectedAtMs,
            initialSubtitle = latestCallSubtitle,
        )
        if (expandIsland && !openCallUi) {
            DynamicIslandController.expandActiveCall()
        } else {
            DynamicIslandController.onCallUiVisibilityChanged(inForeground = openCallUi)
        }
        callAudioRouter.startCallAudio()
        startForegroundNotification("正在与 $callerName 进行官方语音通话", includeMicrophone = true)

        if (openCallUi) {
            reopenActiveCallUi()
        }
        broadcastAudioState()

        officialCallSetupJob = serviceScope.launch {
            if (speakGreetingBeforeVoiceCall && greetingText.isNotBlank()) {
                // 先在界面上展示开场白字幕，同时向官方原声通道拉取音频并完整播报
                latestCallSubtitle = greetingText
                DynamicIslandController.onCallSubtitle(greetingText)
                sendBroadcast(
                    Intent(IncomingCallActivity.ACTION_SERVICE_TRANSCRIPT).apply {
                        setPackage(packageName)
                        putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_ROLE, "assistant")
                        putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, greetingText)
                    }
                )

                val greetingFile = File(File(cacheDir, "call_greeting"), "$callId.mp3")
                val synthResult = withTimeoutOrNull(8_000L) {
                    museController.synthesizeReplySpeech(greetingText, greetingFile)
                }
                val audioFile = synthResult?.getOrNull()
                if (audioFile != null && isMuseOfficialCallActive && currentCallId == callId) {
                    callAudioRouter.reapplyCurrentRoute()
                    broadcastAudioState()
                    DynamicIslandController.onCallAudioLevel(0.68f, speaking = true)
                    sendBroadcast(
                        Intent(IncomingCallActivity.ACTION_SERVICE_AUDIO_LEVEL).apply {
                            setPackage(packageName)
                            putExtra(IncomingCallActivity.EXTRA_AUDIO_LEVEL, 0.68f)
                            putExtra(IncomingCallActivity.EXTRA_SPEAKING, true)
                        }
                    )
                    ChatVoicePlayer.playCallGreetingBlocking(audioFile)
                    runCatching { audioFile.delete() }
                    DynamicIslandController.onCallAudioLevel(0f, speaking = false)
                    sendBroadcast(
                        Intent(IncomingCallActivity.ACTION_SERVICE_AUDIO_LEVEL).apply {
                            setPackage(packageName)
                            putExtra(IncomingCallActivity.EXTRA_AUDIO_LEVEL, 0f)
                            putExtra(IncomingCallActivity.EXTRA_SPEAKING, false)
                        }
                    )
                }

                // 若用户在播报开场白期间已挂断，立刻停止，不再发起后续实时通话
                if (!isMuseOfficialCallActive || currentCallId != callId) {
                    return@launch
                }
                // 播完开场白后重锁通话音频路由，准备无缝切入 RealtimeVoiceCall
                callAudioRouter.reapplyCurrentRoute()
                broadcastAudioState()
            }

            if (!isMuseOfficialCallActive || currentCallId != callId) {
                return@launch
            }

            val result = museController.startVoiceCall(
                onReady = {
                    // 官方音轨就绪后重申一次音频出口（蓝牙 SCO / 免提），防止系统声道漂移导致无声
                    callAudioRouter.reapplyCurrentRoute()
                    broadcastAudioState()
                    serviceScope.launch {
                        delay(450L)
                        if (isMuseOfficialCallActive) {
                            callAudioRouter.reapplyCurrentRoute()
                            broadcastAudioState()
                        }
                    }
                },
                onTranscript = { role, text ->
                    latestCallSubtitle = if (role == "user") "我：$text" else text
                    DynamicIslandController.onCallSubtitle(latestCallSubtitle)
                    sendBroadcast(
                        Intent(IncomingCallActivity.ACTION_SERVICE_TRANSCRIPT).apply {
                            setPackage(packageName)
                            putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_ROLE, role)
                            putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, text)
                        }
                    )
                },
                onAudioLevel = { level, speaking ->
                    DynamicIslandController.onCallAudioLevel(level, speaking)
                    sendBroadcast(
                        Intent(IncomingCallActivity.ACTION_SERVICE_AUDIO_LEVEL).apply {
                            setPackage(packageName)
                            putExtra(IncomingCallActivity.EXTRA_AUDIO_LEVEL, level)
                            putExtra(IncomingCallActivity.EXTRA_SPEAKING, speaking)
                        }
                    )
                },
                onEnded = { _ ->
                    if (isMuseOfficialCallActive && currentCallId == callId) {
                        cleanupActiveCall()
                    }
                },
            )
            result.onFailure { err ->
                sendBroadcast(
                    Intent(IncomingCallActivity.ACTION_SERVICE_TRANSCRIPT).apply {
                        setPackage(packageName)
                        putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_ROLE, "assistant")
                        putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, err.message ?: "无法发起官方通话")
                    }
                )
                isMuseOfficialCallActive = false
                _museCallActive.value = false
                callAudioRouter.stopCallAudio()
            }
        }
    }

    private fun handleReject(callId: String) {
        if (!callId.startsWith("muse-")) {
            socketClient.sendCallReject(callId)
        }
        cleanupActiveCall()
    }

    private fun handleHangup(callId: String) {
        if (isMuseOfficialCallActive) {
            museController.stopVoiceCall("user_hangup")
        }
        if (!callId.startsWith("muse-")) {
            socketClient.sendCallEnd(callId)
        }
        cleanupActiveCall()
    }

    private fun cleanupActiveCall() {
        officialCallSetupJob?.cancel()
        officialCallSetupJob = null
        ChatVoicePlayer.stop()
        val endedCaller = currentInvite?.callerName?.ifBlank { museController.uiState.value.museName ?: "Muse" }
            ?: (museController.uiState.value.museName ?: "Muse")
        val endedConnectedAt = callConnectedAtMs
        val endedSubtitle = latestCallSubtitle
        if (endedConnectedAt > 0L) {
            val sec = ((System.currentTimeMillis() - endedConnectedAt) / 1000L).coerceAtLeast(1L)
            val durationLabel = String.format("%02d:%02d", sec / 60L, sec % 60L)
            val summary = if (endedSubtitle.isNotBlank()) {
                "通话时长 $durationLabel · $endedSubtitle"
            } else {
                "实时语音通话已结束 · 时长 $durationLabel"
            }
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.CALL,
                title = "与 $endedCaller 语音通话（$durationLabel）",
                detail = summary.take(120),
            )
            RingChatAndFeedStore.appendMessage(
                ChatUiMessage(
                    id = "call_log_${System.currentTimeMillis()}",
                    role = ChatRole.SYSTEM,
                    text = "语音通话已结束 · 时长 $durationLabel",
                    badge = "通话记录",
                )
            )
        }
        currentCallId = null
        currentInvite = null
        callConnectedAtMs = 0L
        latestCallSubtitle = ""
        val wasMuseOfficial = isMuseOfficialCallActive
        isMuseOfficialCallActive = false
        _museCallActive.value = false
        DynamicIslandController.onCallEnded()
        if (wasMuseOfficial) {
            museController.stopVoiceCall("cleanup")
        }
        callRinger.stop()
        audioRecorder.stop()
        callVoiceGate?.close()
        callVoiceGate = null
        audioPlayer.stop()
        callAudioRouter.stopCallAudio()
        CallNotificationHelper.cancelCallNotification(this)
        if (!shouldKeepCoreServiceAlive()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else if (wasMuseOfficial) {
            startForegroundNotification(
                buildIdleNotificationText(),
                includeMicrophone = offlineWakeWord.isEnabled(),
            )
        }
        offlineWakeWord.resumeAfterCall()
        sendBroadcast(
            Intent(IncomingCallActivity.ACTION_SERVICE_CALL_ENDED).apply {
                setPackage(packageName)
            }
        )
    }

    private fun broadcastAudioState() {
        sendBroadcast(
            Intent(IncomingCallActivity.ACTION_SERVICE_AUDIO_STATE).apply {
                setPackage(packageName)
                putExtra(IncomingCallActivity.EXTRA_AUDIO_ROUTE, callAudioRouter.currentRoute.wireValue)
                putExtra(
                    IncomingCallActivity.EXTRA_MUTED,
                    if (isMuseOfficialCallActive) museController.isMuted() else audioRecorder.isMuted(),
                )
                putExtra(IncomingCallActivity.EXTRA_BLUETOOTH_AVAILABLE, callAudioRouter.isBluetoothAvailable())
            }
        )
    }

    private fun applyMuteState(muted: Boolean) {
        if (isMuseOfficialCallActive) {
            museController.setMuted(muted)
        } else {
            audioRecorder.setMuted(muted)
        }
        DynamicIslandController.onCallMutedChanged(muted)
        broadcastAudioState()
    }

    /** 将后台或灵动岛中正在进行的通话重新恢复为全屏液态玻璃界面。 */
    private fun reopenActiveCallUi() {
        val callId = currentCallId ?: return
        val invite = currentInvite
        val intent = CallNotificationHelper.buildFullScreenIntent(
            context = this,
            callId = callId,
            callerName = invite?.callerName?.ifBlank { "念念" } ?: "念念",
            mode = invite?.mode ?: "normal",
            greetingText = invite?.greetingText.orEmpty(),
            autoAnswered = true,
        ).apply {
            putExtra(IncomingCallActivity.EXTRA_CONNECTED_AT_MS, callConnectedAtMs)
            putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, latestCallSubtitle)
        }
        DynamicIslandController.onCallUiVisibilityChanged(inForeground = true)
        runCatching { startActivity(intent) }
        broadcastAudioState()
    }

    private fun registerCallActionReceiver() {
        val filter = IntentFilter().apply {
            addAction(IncomingCallActivity.ACTION_UI_ACCEPT)
            addAction(IncomingCallActivity.ACTION_UI_REJECT)
            addAction(IncomingCallActivity.ACTION_UI_HANGUP)
            addAction(IncomingCallActivity.ACTION_UI_TOGGLE_MUTE)
            addAction(IncomingCallActivity.ACTION_UI_SET_AUDIO_ROUTE)
            addAction(IncomingCallActivity.ACTION_UI_MINIMIZE_CALL)
            addAction(IncomingCallActivity.ACTION_UI_CALL_FOREGROUND)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callUiReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(callUiReceiver, filter)
        }
    }

    /** 只要官方通道已配对、常驻灵动岛开启、离线唤醒开启、桥接在线或正在通话，就应保持核心前台服务常驻。 */
    private fun shouldKeepCoreServiceAlive(): Boolean {
        return isMuseOfficialCallActive ||
            museController.uiState.value.isPaired ||
            AppearanceStore.state.value.islandPersistentIdle ||
            offlineWakeWord.isEnabled() ||
            _connectionState.value != ConnectionState.DISCONNECTED
    }

    private fun syncIslandOnlineStatus() {
        val museOnline = museController.uiState.value.connectedVmId != null
        val bridgeOnline = _connectionState.value == ConnectionState.CONNECTED_AUTHED
        DynamicIslandController.updateOnlineStatus(museOnline || bridgeOnline)
    }

    private fun buildIdleNotificationText(): String {
        val museOnline = museController.uiState.value.connectedVmId != null
        val bridgeOnline = _connectionState.value == ConnectionState.CONNECTED_AUTHED
        return when {
            museOnline && bridgeOnline -> "官方通道与桥接双在线"
            museOnline -> "Muse 官方加密通道在线"
            bridgeOnline -> "桥接通道已在线待命"
            museController.uiState.value.isPaired -> "正在保持官方通道连接..."
            AppearanceStore.state.value.islandPersistentIdle -> "灵动岛快捷胶囊运行中"
            else -> "灵响后台服务待命中"
        }
    }

    private fun connectionStateLabel(state: ConnectionState): String {
        return when (state) {
            ConnectionState.DISCONNECTED -> "未连接"
            ConnectionState.CONNECTING -> "连接中..."
            ConnectionState.CONNECTED_AUTHED -> "已在线待命"
            ConnectionState.RECONNECTING -> "断线重连中..."
        }
    }

    private fun buildNotificationContentIntent(): PendingIntent {
        val targetIntent = if (isMuseOfficialCallActive) {
            CallNotificationHelper.buildFullScreenIntent(
                context = this,
                callId = currentCallId ?: "muse-direct",
                callerName = currentInvite?.callerName ?: "念念",
                mode = currentInvite?.mode ?: "normal",
                greetingText = currentInvite?.greetingText.orEmpty(),
                autoAnswered = true,
            )
        } else {
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
        return PendingIntent.getActivity(
            this,
            if (isMuseOfficialCallActive) 202 else 201,
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun startForegroundNotification(contentText: String, includeMicrophone: Boolean = false) {
        ensureKeepAliveChannel()
        val notif = NotificationCompat.Builder(this, CHANNEL_KEEPALIVE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("灵响 RingAgent")
            .setContentText(contentText)
            .setContentIntent(buildNotificationContentIntent())
            .setOngoing(true)
            .build()
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var flags = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (includeMicrophone && hasMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                flags = flags or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            flags
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID_KEEPALIVE, notif, serviceType)
    }

    private fun updateForegroundNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val notif = NotificationCompat.Builder(this, CHANNEL_KEEPALIVE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("灵响 RingAgent")
            .setContentText(contentText)
            .setContentIntent(buildNotificationContentIntent())
            .setOngoing(true)
            .build()
        manager.notify(NOTIFICATION_ID_KEEPALIVE, notif)
    }

    private fun ensureKeepAliveChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_KEEPALIVE) != null) return
        val channel = NotificationChannel(
            CHANNEL_KEEPALIVE,
            "灵响后台长连接保活",
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_KEEPALIVE = "ringagent_keepalive_v1"
        private const val NOTIFICATION_ID_KEEPALIVE = 1001

        const val ACTION_ENSURE_CORE = "dev.ringagent.service.ENSURE_CORE"
        const val ACTION_START = "dev.ringagent.service.START"
        const val ACTION_DISCONNECT_BRIDGE = "dev.ringagent.service.DISCONNECT_BRIDGE"
        const val ACTION_STOP = "dev.ringagent.service.STOP"
        const val ACTION_WAKEUP_SHORTCUT = "dev.ringagent.service.WAKEUP_SHORTCUT"
        const val ACTION_NOTIF_ACCEPT = "dev.ringagent.service.NOTIF_ACCEPT"
        const val ACTION_NOTIF_REJECT = "dev.ringagent.service.NOTIF_REJECT"
        const val ACTION_START_MUSE_DIRECT_CALL = "dev.ringagent.service.START_MUSE_DIRECT_CALL"
        const val ACTION_PREVIEW_DYNAMIC_ISLAND = "dev.ringagent.service.PREVIEW_DYNAMIC_ISLAND"
        const val ACTION_WAKEUP_TO_ISLAND = "dev.ringagent.service.WAKEUP_TO_ISLAND"
        const val ACTION_HANGUP_ACTIVE_CALL = "dev.ringagent.service.HANGUP_ACTIVE_CALL"
        const val ACTION_SYNC_WAKEWORD = "dev.ringagent.service.SYNC_WAKEWORD"

        const val EXTRA_WAKEUP_SOURCE = "extra_wakeup_source"
        const val EXTRA_DEMO_KIND = "extra_demo_kind"

        const val EXTRA_WS_URL = "extra_ws_url"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_TOKEN = "extra_device_token"

        const val PREF_CALL_MODE = "call_mode"
        const val CALL_MODE_MUSE_OFFICIAL = "muse_official"
        const val CALL_MODE_CUSTOM_TTS = "custom_tts"

        private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

        private val _museCallActive = MutableStateFlow(false)
        val museCallActive: StateFlow<Boolean> = _museCallActive.asStateFlow()
    }
}
