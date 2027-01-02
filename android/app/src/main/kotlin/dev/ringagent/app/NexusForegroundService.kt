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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.ringagent.app.island.DynamicIslandAccessibilityService
import dev.ringagent.app.widget.NexusAppWidgetProvider
import dev.ringagent.call.CallNotificationHelper
import dev.ringagent.call.CallRinger
import dev.ringagent.call.IncomingCallActivity
import dev.ringagent.media.CallAudioRoute
import dev.ringagent.media.CallAudioRouter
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

/**
 * Nexus 前台常驻服务。
 *
 * 负责承载官方 Muse 直连语音通话、来电响铃、灵动岛、离线唤醒与管家工具入口。
 * 通话结束后统一释放音频路由、唤醒锁与前台通知。
 */
class NexusForegroundService : Service() {

    private data class PendingCallInvite(
        val callId: String,
        val callerName: String,
        val mode: String,
        val greetingText: String,
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var callRinger: CallRinger
    private lateinit var callAudioRouter: CallAudioRouter
    private lateinit var museController: MuseGadgetController
    private lateinit var fileTransferManager: FileTransferManager
    private lateinit var offlineWakeWord: OfflineWakeWordController
    private var dynamicIslandOverlay: DynamicIslandOverlay? = null
    private var callCpuWakeLock: PowerManager.WakeLock? = null
    private var callWifiLock: WifiManager.WifiLock? = null
    private var ringTimeoutJob: Job? = null

    @Volatile
    private var currentCallId: String? = null

    @Volatile
    private var currentInvite: PendingCallInvite? = null

    @Volatile
    private var isMuseOfficialCallActive: Boolean = false

    @Volatile
    private var isActiveCallVideo: Boolean = false

    @Volatile
    private var callConnectedAtMs: Long = 0L

    @Volatile
    private var latestCallSubtitle: String = ""

    private val callUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val callId = intent.getStringExtra(IncomingCallActivity.EXTRA_CALL_ID) ?: currentCallId ?: "muse-direct"
            if (callId != currentCallId) return

            when (action) {
                IncomingCallActivity.ACTION_UI_ACCEPT -> handleAccept(callId)
                IncomingCallActivity.ACTION_UI_REJECT -> handleReject(callId)
                IncomingCallActivity.ACTION_UI_HANGUP -> handleHangup(callId)
                IncomingCallActivity.ACTION_UI_TOGGLE_MUTE -> {
                    val muted = intent.getBooleanExtra(
                        IncomingCallActivity.EXTRA_MUTED,
                        !museController.isMuted(),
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
        DeviceStatusPermissions.init(this)
        MuseToolPermissionsStore.init(this)
        dev.ringagent.app.control.PhoneControlStore.init(this)
        val phoneControlCoordinator = dev.ringagent.app.control.PhoneControlCoordinator.getInstance(this)
        MuseAvatarRepository.setOnAvatarUpdatedListener { ctx ->
            NexusAppWidgetProvider.requestRefresh(ctx)
        }
        callRinger = CallRinger(this)
        callAudioRouter = CallAudioRouter(this)
        museController = MuseGadgetController.getInstance(this)
        fileTransferManager = FileTransferManager.getInstance(this)
        offlineWakeWord = OfflineWakeWordController(this)
        dynamicIslandOverlay = DynamicIslandOverlay(
            context = this,
            onReturnToCall = { reopenActiveCallUi() },
            onToggleSpeaker = {
                val nextRoute = when (callAudioRouter.currentRoute) {
                    CallAudioRoute.SPEAKER -> CallAudioRoute.EARPIECE
                    CallAudioRoute.EARPIECE -> if (callAudioRouter.isBluetoothAvailable()) {
                        CallAudioRoute.BLUETOOTH
                    } else {
                        CallAudioRoute.SPEAKER
                    }
                    CallAudioRoute.BLUETOOTH -> CallAudioRoute.SPEAKER
                }
                callAudioRouter.setRoute(nextRoute)
                broadcastAudioState()
            },
            onToggleMute = {
                applyMuteState(!museController.isMuted())
            },
            onHangup = {
                handleHangup(currentCallId ?: "muse-direct")
            },
            onConfirmFile = { transferId ->
                fileTransferManager.confirmDownload(transferId)
            },
            onConfirmAllFiles = {
                DynamicIslandController.pendingConfirmationFileIds().forEach { id ->
                    fileTransferManager.confirmDownload(id)
                }
            },
            onRejectFile = { transferId ->
                fileTransferManager.rejectTransfer(transferId)
            },
            onOpenFile = { transferId, forceChooser ->
                fileTransferManager.openSavedFile(this, transferId, forceChooser = forceChooser)
                    .onFailure { err ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            Toast.makeText(this, err.message ?: "无法打开文件", Toast.LENGTH_LONG).show()
                        }
                    }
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
            onPhoneControlEmergencyStop = {
                phoneControlCoordinator.triggerEmergencyStop("用户点击灵动岛急停")
            },
            onPhoneControlConfirm = { approved ->
                phoneControlCoordinator.resolvePendingConfirmation(approved)
            },
        ).also { it.start() }
        museController.setIncomingFileHandler { req ->
            fileTransferManager.handleIncomingOffer(req)
        }
        museController.setIncomingRingHandler { callerName, mode, greeting ->
            // 云端 Muse 直接通过官方加密指令 nexus.ring 触发全屏来电
            handleIncomingInvite(
                PendingCallInvite(
                    callId = "muse-cmd-${System.currentTimeMillis()}",
                    callerName = callerName,
                    mode = mode,
                    greetingText = greeting,
                )
            )
        }
        museController.setIncomingCloudReplyHandler { reply, completed ->
            val replyText = reply.text.ifBlank { reply.streamed }.trim()
            if (isMuseOfficialCallActive && isActiveCallVideo && replyText.isNotBlank()) {
                latestCallSubtitle = replyText
                MuseVideoCallBridge.onSubtitle(replyText)
                DynamicIslandController.onCallSubtitle(replyText)
            }
            if (completed && !MainActivity.isActivityInForeground) {
                val displayName = museController.uiState.value.museName?.ifBlank { "Muse" } ?: "Muse"
                DynamicIslandController.showBackgroundReply(
                    senderName = displayName,
                    rawReplyText = reply.text.ifBlank { reply.streamed },
                    showDetails = AppearanceStore.state.value.islandMessagePreviewDetails,
                )
            }
        }
        registerCallActionReceiver()
        observeOfficialLinkState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENSURE_CORE -> {
                // 保活官方 Muse 直连、灵动岛常驻胶囊与离线唤醒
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
            ACTION_STOP -> {
                offlineWakeWord.stop()
                cleanupActiveCall()
                museController.stopLink()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_WAKEUP_SHORTCUT -> {
                startForegroundNotification(buildIdleNotificationText(), includeMicrophone = offlineWakeWord.isEnabled() || isMuseOfficialCallActive)
                triggerIslandVoiceWakeup("shortcut")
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
            ACTION_START_MUSE_VIDEO_CALL -> {
                if (isMuseOfficialCallActive) {
                    reopenActiveCallUi()
                } else {
                    startMuseDirectVideoCall(
                        callerName = intent.getStringExtra(IncomingCallActivity.EXTRA_CALLER_NAME).orEmpty()
                            .ifBlank { museController.uiState.value.museName ?: "Muse" },
                    )
                }
            }
            ACTION_PREVIEW_DYNAMIC_ISLAND -> {
                startForegroundNotification(buildIdleNotificationText())
                dynamicIslandOverlay?.refreshAttachmentIfNeeded()
                when (intent.getStringExtra(EXTRA_DEMO_KIND)) {
                    "call" -> DynamicIslandController.showDemoCall()
                    "file" -> DynamicIslandController.showDemoFile()
                    "multi_file" -> DynamicIslandController.showDemoMultiFile()
                    "thinking" -> DynamicIslandController.showDemoThinking()
                    "wakeup" -> DynamicIslandController.showDemoWakeup()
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
                offlineWakeWord.stop()
                syncWakeWordListener()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        offlineWakeWord.stop()
        cleanupActiveCall()
        dynamicIslandOverlay?.destroy()
        dev.ringagent.app.control.PhoneControlCoordinator.getInstance(this).releaseEngineConnections()
        dynamicIslandOverlay = null
        museController.setIncomingRingHandler(null)
        museController.setIncomingFileHandler(null)
        museController.stopLink()
        runCatching { unregisterReceiver(callUiReceiver) }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeOfficialLinkState() {
        serviceScope.launch {
            museController.uiState.collect {
                syncIslandOnlineStatus()
                NexusAppWidgetProvider.requestRefresh(this@NexusForegroundService)
                if (!isMuseOfficialCallActive) {
                    updateForegroundNotification(buildIdleNotificationText())
                }
            }
        }
        serviceScope.launch {
            museController.cloudTurnState.collect { turn ->
                DynamicIslandController.onCloudTurnStateChanged(turn)
            }
        }
    }

    private fun handleIncomingInvite(invite: PendingCallInvite) {
        if (isMuseOfficialCallActive || currentCallId != null) {
            Log.i(TAG, "[Call] ignore incoming invite ${invite.callId}: another call is active or ringing")
            return
        }
        currentCallId = invite.callId
        currentInvite = invite

        // 1. 强力叫醒模式下若开启了 Root 防静音，先抬升闹钟音量；随后立即响铃震动
        if (invite.mode == "alarm_wakeup") {
            RootGuardManager.boostAlarmVolumeIfEnabled(this)
        }
        callRinger.start(invite.mode)
        ringTimeoutJob?.cancel()
        ringTimeoutJob = serviceScope.launch {
            delay(60_000L)
            if (currentCallId == invite.callId && !isMuseOfficialCallActive) {
                Log.i(TAG, "[Call] invite ${invite.callId} timed out after 60s")
                cleanupActiveCall()
            }
        }

        // 2. 短暂持有 WakeLock 点亮屏幕，适配 ColorOS 息屏唤醒
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            @Suppress("DEPRECATION")
            val wl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "Nexus:IncomingCallWakeLock",
            )
            wl?.acquire(5_000L)
        }

        val acceptPending = PendingIntent.getService(
            this,
            101,
            Intent(this, NexusForegroundService::class.java).apply {
                action = ACTION_NOTIF_ACCEPT
                putExtra(IncomingCallActivity.EXTRA_CALL_ID, invite.callId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val rejectPending = PendingIntent.getService(
            this,
            102,
            Intent(this, NexusForegroundService::class.java).apply {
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
        if (callId != currentCallId) return
        if (isMuseOfficialCallActive) {
            reopenActiveCallUi()
            return
        }
        if (currentInvite == null) return
        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
        currentCallId = callId
        callRinger.stop()
        CallNotificationHelper.cancelCallNotification(this)
        val invite = currentInvite
        val callerName = invite?.callerName?.ifBlank { museController.uiState.value.museName ?: "Muse" }
            ?: (museController.uiState.value.museName ?: "Muse")
        startMuseOfficialVoiceSession(
            callId = callId,
            callerName = callerName,
            greetingText = invite?.greetingText.orEmpty().trim(),
            openCallUi = true,
        )
    }

    /** 主动从 Nexus 界面或桌面小组件发起官方 H.264 实时视频通话。 */
    private fun startMuseDirectVideoCall(callerName: String) {
        val videoCallId = "muse-video-${System.currentTimeMillis()}"
        currentCallId = videoCallId
        currentInvite = PendingCallInvite(
            callId = videoCallId,
            callerName = callerName,
            mode = "video",
            greetingText = "",
        )
        offlineWakeWord.pauseForCall()
        MuseSoundPlayerBridge.setMutedForCall(true)
        isMuseOfficialCallActive = true
        isActiveCallVideo = true
        _museCallActive.value = true
        acquireCallWakeLocks()
        callConnectedAtMs = System.currentTimeMillis()
        latestCallSubtitle = "正在建立 Muse 官方实时视频通道..."

        MuseVideoCallBridge.onCallStarted(
            callId = videoCallId,
            callerName = callerName,
            connectedAtMs = callConnectedAtMs,
            initialSubtitle = latestCallSubtitle,
        )
        DynamicIslandController.onCallStarted(
            callId = videoCallId,
            callerName = callerName,
            connectedAtMs = callConnectedAtMs,
            initialSubtitle = latestCallSubtitle,
        )
        DynamicIslandController.onCallUiVisibilityChanged(inForeground = true)
        startForegroundNotification("正在与 $callerName 进行官方实时视频通话", includeMicrophone = true)
        reopenActiveCallUi()
        broadcastAudioState()

        val result = museController.startVideoCall(
            onSessionConnected = {
                callAudioRouter.startCallAudio()
                broadcastAudioState()
            },
            onConnected = { transport ->
                MuseVideoCallBridge.onConnected(transport)
                callAudioRouter.reapplyCurrentRoute()
                broadcastAudioState()
                serviceScope.launch {
                    delay(450L)
                    if (isMuseOfficialCallActive && isActiveCallVideo) {
                        callAudioRouter.reapplyCurrentRoute()
                        broadcastAudioState()
                    }
                }
            },
            onVideoFrame = { width, height ->
                MuseVideoCallBridge.onVideoFrame(width, height)
            },
            onStatusNote = { note ->
                latestCallSubtitle = note
                MuseVideoCallBridge.onSubtitle(note)
                DynamicIslandController.onCallSubtitle(note)
            },
            onAudioLevel = { level, speaking ->
                MuseVideoCallBridge.onAudioLevel(level, speaking)
                DynamicIslandController.onCallAudioLevel(level, speaking)
            },
            onEnded = { _ ->
                if (isMuseOfficialCallActive && currentCallId == videoCallId) {
                    cleanupActiveCall()
                }
            },
        )
        result.onFailure { err ->
            MuseVideoCallBridge.onSubtitle(err.message ?: "无法发起官方视频通话")
            cleanupActiveCall()
        }
    }

    /** 主动从 Nexus 主界面直接拨打云端 Muse 的官方原生语音电话。 */
    private fun startMuseDirectVoiceCall(
        callerName: String,
        greetingText: String,
        openCallUi: Boolean = true,
        expandIsland: Boolean = false,
    ) {
        val directCallId = "muse-direct-${System.currentTimeMillis()}"
        currentCallId = directCallId
        currentInvite = PendingCallInvite(
            callId = directCallId,
            callerName = callerName,
            mode = "normal",
            greetingText = greetingText,
        )
        startMuseOfficialVoiceSession(
            callId = directCallId,
            callerName = callerName,
            greetingText = greetingText,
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
        val canDrawIsland = Settings.canDrawOverlays(this) || DynamicIslandAccessibilityService.isServiceConnected()
        if (canDrawIsland) {
            DynamicIslandController.showWakeupListening(sourceLabel = "语音唤醒")
        }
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
     * 启动纯粹的 Meta 官方 Muse Gadget SDK 原生双向实时语音通话（0 延迟直通官方通道，无多余 TTS 干扰）。
     */
    private fun startMuseOfficialVoiceSession(
        callId: String,
        callerName: String,
        greetingText: String,
        openCallUi: Boolean,
        expandIsland: Boolean = false,
    ) {
        offlineWakeWord.pauseForCall()
        MuseSoundPlayerBridge.setMutedForCall(true)
        isMuseOfficialCallActive = true
        isActiveCallVideo = false
        _museCallActive.value = true
        acquireCallWakeLocks()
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
        startForegroundNotification("正在与 $callerName 进行官方语音通话", includeMicrophone = true)

        if (openCallUi) {
            reopenActiveCallUi()
        }
        broadcastAudioState()

        val result = museController.startVoiceCall(
            onSessionConnected = {
                // Noise XX 握手完成后立刻进入通话音频模式并锁设备（蓝牙 SCO / 扬声器），杜绝 5 秒空窗被系统重置
                callAudioRouter.startCallAudio()
                broadcastAudioState()
            },
            onReady = {
                // 官方音轨就绪后重申一次音频模式与出口（蓝牙 SCO / 免提），防止系统声道漂移导致无声
                callAudioRouter.reapplyCurrentRoute()
                callAudioRouter.logAudioDiagnostics("onReady")
                broadcastAudioState()
                serviceScope.launch {
                    delay(450L)
                    if (isMuseOfficialCallActive) {
                        callAudioRouter.reapplyCurrentRoute()
                        callAudioRouter.logAudioDiagnostics("onReady+450ms")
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
            cleanupActiveCall()
        }
    }

    /** 通话期间保持 CPU 与无线网络可用；锁屏或切到后台时不因系统休眠中断语音。 */
    private fun acquireCallWakeLocks() {
        if (callCpuWakeLock == null) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                callCpuWakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "Nexus:MuseCallCpu",
                )?.apply {
                    setReferenceCounted(false)
                    acquire(10 * 60 * 60 * 1000L)
                }
            }.onFailure { Log.w(TAG, "acquire cpu wake lock failed: ${it.message}") }
        }
        if (callWifiLock == null) {
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                callWifiLock = wm?.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    "Nexus:MuseCallWifi",
                )?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.onFailure { Log.w(TAG, "acquire wifi lock failed: ${it.message}") }
        }
    }

    private fun releaseCallWakeLocks() {
        runCatching { if (callCpuWakeLock?.isHeld == true) callCpuWakeLock?.release() }
            .onFailure { Log.w(TAG, "release cpu wake lock failed: ${it.message}") }
        callCpuWakeLock = null
        runCatching { if (callWifiLock?.isHeld == true) callWifiLock?.release() }
            .onFailure { Log.w(TAG, "release wifi lock failed: ${it.message}") }
        callWifiLock = null
    }

    private fun handleReject(callId: String) {
        if (callId != currentCallId) return
        cleanupActiveCall()
    }

    private fun handleHangup(callId: String) {
        if (callId != currentCallId) return
        if (isMuseOfficialCallActive) {
            museController.stopVoiceCall("user_hangup")
        }
        cleanupActiveCall()
    }

    private fun cleanupActiveCall() {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
        ChatVoicePlayer.stop()
        val endedCaller = currentInvite?.callerName?.ifBlank { museController.uiState.value.museName ?: "Muse" }
            ?: (museController.uiState.value.museName ?: "Muse")
        val endedWasVideo = isActiveCallVideo
        val callKindLabel = if (endedWasVideo) "视频通话" else "语音通话"
        val endedConnectedAt = callConnectedAtMs
        val endedSubtitle = latestCallSubtitle
        if (endedConnectedAt > 0L) {
            val sec = ((System.currentTimeMillis() - endedConnectedAt) / 1000L).coerceAtLeast(1L)
            val durationLabel = String.format("%02d:%02d", sec / 60L, sec % 60L)
            val summary = if (endedSubtitle.isNotBlank()) {
                "通话时长 $durationLabel · $endedSubtitle"
            } else {
                "实时${callKindLabel}已结束 · 时长 $durationLabel"
            }
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.CALL,
                title = "与 $endedCaller ${callKindLabel}（$durationLabel）",
                detail = summary.take(120),
            )
            RingChatAndFeedStore.appendMessage(
                ChatUiMessage(
                    id = "call_log_${System.currentTimeMillis()}",
                    role = ChatRole.SYSTEM,
                    text = "${callKindLabel}已结束 · 时长 $durationLabel",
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
        isActiveCallVideo = false
        _museCallActive.value = false
        MuseVideoCallBridge.onCallEnded()
        MuseSoundPlayerBridge.setMutedForCall(false)
        DynamicIslandController.onCallEnded()
        if (wasMuseOfficial) {
            museController.stopVoiceCall("cleanup")
        }
        callRinger.stop()
        releaseCallWakeLocks()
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
        val route = callAudioRouter.currentRoute
        val btAvail = callAudioRouter.isBluetoothAvailable()
        val muted = museController.isMuted()
        if (isActiveCallVideo) {
            MuseVideoCallBridge.onAudioState(
                route = route.wireValue,
                muted = muted,
                bluetoothAvailable = btAvail,
            )
        }
        DynamicIslandController.onCallAudioRouteChanged(
            speakerOn = route == CallAudioRoute.SPEAKER,
            bluetoothAvailable = btAvail,
            audioRouteWireValue = route.wireValue,
        )
        sendBroadcast(
            Intent(IncomingCallActivity.ACTION_SERVICE_AUDIO_STATE).apply {
                setPackage(packageName)
                putExtra(IncomingCallActivity.EXTRA_AUDIO_ROUTE, route.wireValue)
                putExtra(IncomingCallActivity.EXTRA_MUTED, muted)
                putExtra(IncomingCallActivity.EXTRA_BLUETOOTH_AVAILABLE, btAvail)
            }
        )
    }

    private fun applyMuteState(muted: Boolean) {
        if (isMuseOfficialCallActive) museController.setMuted(muted)
        DynamicIslandController.onCallMutedChanged(muted)
        broadcastAudioState()
    }

    /** 将后台或灵动岛中正在进行的通话重新恢复为全屏液态玻璃界面（按语音/视频模式自动路由）。 */
    private fun reopenActiveCallUi() {
        val callId = currentCallId ?: return
        val invite = currentInvite
        val intent = if (isActiveCallVideo) {
            Intent(this, MuseVideoCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
        } else {
            CallNotificationHelper.buildFullScreenIntent(
                context = this,
                callId = callId,
                callerName = invite?.callerName?.ifBlank { "Muse" } ?: "Muse",
                mode = invite?.mode ?: "normal",
                greetingText = invite?.greetingText.orEmpty(),
                autoAnswered = true,
            ).apply {
                putExtra(IncomingCallActivity.EXTRA_CONNECTED_AT_MS, callConnectedAtMs)
                putExtra(IncomingCallActivity.EXTRA_TRANSCRIPT_TEXT, latestCallSubtitle)
            }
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

    /** 官方通道已配对、常驻灵动岛开启、离线唤醒开启或正在通话时，保持核心前台服务常驻。 */
    private fun shouldKeepCoreServiceAlive(): Boolean {
        return isMuseOfficialCallActive ||
            museController.uiState.value.isPaired ||
            AppearanceStore.state.value.islandPersistentIdle ||
            offlineWakeWord.isEnabled()
    }

    private fun syncIslandOnlineStatus() {
        val museOnline = museController.uiState.value.connectedVmId != null
        DynamicIslandController.updateOnlineStatus(museOnline)
    }

    private fun buildIdleNotificationText(): String {
        val museOnline = museController.uiState.value.connectedVmId != null
        return when {
            museOnline -> "Muse 官方加密通道在线"
            museController.uiState.value.isPaired -> "正在保持官方通道连接..."
            AppearanceStore.state.value.islandPersistentIdle -> "灵动岛快捷胶囊运行中"
            else -> "Nexus 后台服务待命中"
        }
    }

    private fun buildNotificationContentIntent(): PendingIntent {
        val targetIntent = if (isMuseOfficialCallActive) {
            if (isActiveCallVideo) {
                Intent(this, MuseVideoCallActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            } else {
                CallNotificationHelper.buildFullScreenIntent(
                    context = this,
                    callId = currentCallId ?: "muse-direct",
                    callerName = currentInvite?.callerName ?: "Muse",
                    mode = currentInvite?.mode ?: "normal",
                    greetingText = currentInvite?.greetingText.orEmpty(),
                    autoAnswered = true,
                )
            }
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
        val notif = buildOngoingNotification(contentText)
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
        manager.notify(NOTIFICATION_ID_KEEPALIVE, buildOngoingNotification(contentText))
    }

    private fun buildOngoingNotification(contentText: String): android.app.Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_KEEPALIVE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Nexus")
            .setContentText(contentText)
            .setContentIntent(buildNotificationContentIntent())
            .setOngoing(true)
        if (isMuseOfficialCallActive) {
            val hangupIntent = PendingIntent.getService(
                this,
                103,
                Intent(this, NexusForegroundService::class.java).apply {
                    action = ACTION_HANGUP_ACTIVE_CALL
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "挂断", hangupIntent)
        }
        return builder.build()
    }

    private fun ensureKeepAliveChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_KEEPALIVE) != null) return
        val channel = NotificationChannel(
            CHANNEL_KEEPALIVE,
            "Nexus 后台运行",
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "NexusService"
        private const val CHANNEL_KEEPALIVE = "ringagent_keepalive_v1"
        private const val NOTIFICATION_ID_KEEPALIVE = 1001

        const val ACTION_ENSURE_CORE = "dev.ringagent.service.ENSURE_CORE"
        const val ACTION_STOP = "dev.ringagent.service.STOP"
        const val ACTION_WAKEUP_SHORTCUT = "dev.ringagent.service.WAKEUP_SHORTCUT"
        const val ACTION_NOTIF_ACCEPT = "dev.ringagent.service.NOTIF_ACCEPT"
        const val ACTION_NOTIF_REJECT = "dev.ringagent.service.NOTIF_REJECT"
        const val ACTION_START_MUSE_DIRECT_CALL = "dev.ringagent.service.START_MUSE_DIRECT_CALL"
        const val ACTION_START_MUSE_VIDEO_CALL = "dev.ringagent.service.START_MUSE_VIDEO_CALL"
        const val ACTION_PREVIEW_DYNAMIC_ISLAND = "dev.ringagent.service.PREVIEW_DYNAMIC_ISLAND"
        const val ACTION_WAKEUP_TO_ISLAND = "dev.ringagent.service.WAKEUP_TO_ISLAND"
        const val ACTION_HANGUP_ACTIVE_CALL = "dev.ringagent.service.HANGUP_ACTIVE_CALL"
        const val ACTION_SYNC_WAKEWORD = "dev.ringagent.service.SYNC_WAKEWORD"

        const val EXTRA_WAKEUP_SOURCE = "extra_wakeup_source"
        const val EXTRA_DEMO_KIND = "extra_demo_kind"

        private val _museCallActive = MutableStateFlow(false)
        val museCallActive: StateFlow<Boolean> = _museCallActive.asStateFlow()
    }
}
