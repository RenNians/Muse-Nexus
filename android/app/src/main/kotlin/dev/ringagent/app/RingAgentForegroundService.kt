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
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
import dev.ringagent.protocol.RingProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.decodeFromJsonElement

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
    private var callVoiceGate: OnDeviceCallVoiceGate? = null

    @Volatile
    private var currentCallId: String? = null

    @Volatile
    private var currentInvite: CallInvitePayload? = null

    @Volatile
    private var isMuseEmbeddedCallActive: Boolean = false

    private val callUiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val callId = intent.getStringExtra(IncomingCallActivity.EXTRA_CALL_ID) ?: currentCallId ?: return

            when (action) {
                IncomingCallActivity.ACTION_UI_ACCEPT -> handleAccept(callId)
                IncomingCallActivity.ACTION_UI_REJECT -> handleReject(callId)
                IncomingCallActivity.ACTION_UI_HANGUP -> handleHangup(callId)
                IncomingCallActivity.ACTION_UI_TOGGLE_MUTE -> {
                    val muted = intent.getBooleanExtra(IncomingCallActivity.EXTRA_MUTED, !audioRecorder.isMuted())
                    audioRecorder.setMuted(muted)
                    broadcastAudioState()
                }
                IncomingCallActivity.ACTION_UI_SET_AUDIO_ROUTE -> {
                    val target = CallAudioRoute.fromWireValue(
                        intent.getStringExtra(IncomingCallActivity.EXTRA_AUDIO_ROUTE)
                    )
                    callAudioRouter.setRoute(target)
                    broadcastAudioState()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        callRinger = CallRinger(this)
        callAudioRouter = CallAudioRouter(this)
        registerCallActionReceiver()
        observeSocketStateAndEvents()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundNotification("正在连接灵响桥接服务...")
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
            ACTION_STOP -> {
                cleanupActiveCall()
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
            ACTION_MUSE_EMBEDDED_STARTED -> {
                isMuseEmbeddedCallActive = true
                _museCallActive.value = true
                val caller = intent.getStringExtra(MuseEmbeddedCallActivity.EXTRA_CALLER_NAME)
                    .orEmpty()
                    .ifBlank { "念念" }
                // 升级前台服务为含 microphone 类型，保证 Muse 内嵌通话切后台时系统不回收录音权限
                startForegroundNotification("正在与 $caller 进行 Muse 官方通话", includeMicrophone = true)
            }
            ACTION_MUSE_EMBEDDED_ENDED -> {
                isMuseEmbeddedCallActive = false
                _museCallActive.value = false
                if (_connectionState.value == ConnectionState.DISCONNECTED) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val label = connectionStateLabel(_connectionState.value)
                    startForegroundNotification("灵响通道：$label", includeMicrophone = false)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        cleanupActiveCall()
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
                if (!isMuseEmbeddedCallActive) {
                    updateForegroundNotification("灵响通道：${connectionStateLabel(state)}")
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
                }
            }
        }
    }

    private fun handleIncomingInvite(invite: CallInvitePayload) {
        currentCallId = invite.callId
        currentInvite = invite

        // 1. 立即响铃震动（无论是否弹窗或锁屏，确保必响）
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
        if (callMode == CALL_MODE_MUSE_OFFICIAL) {
            // Muse 官方内嵌通话模式：
            // 1) 向服务端确认接听（停止闹钟重呼）
            // 2) 直接在灵响 App 内拉起 MuseEmbeddedCallActivity 并自动触发官方「通话」
            // 3) 升级前台服务 microphone 保活，随后结束桥接侧音频占位避免重复播报
            val inviteSnapshot = currentInvite
            socketClient.sendCallAccept(callId)
            val museUrl = prefs.getString(PREF_MUSE_URL, DEFAULT_MUSE_URL)
                ?.trim()
                ?.ifBlank { DEFAULT_MUSE_URL }
                ?: DEFAULT_MUSE_URL
            isMuseEmbeddedCallActive = true
            _museCallActive.value = true
            val callerName = inviteSnapshot?.callerName?.ifBlank { "念念" } ?: "念念"
            val greeting = inviteSnapshot?.greetingText.orEmpty()
            startForegroundNotification("正在与 $callerName 进行 Muse 官方通话", includeMicrophone = true)
            launchMuseEmbeddedCall(
                targetUrl = museUrl,
                callerName = callerName,
                greetingText = greeting,
                autoStartCall = true,
            )
            serviceScope.launch {
                delay(250L)
                socketClient.sendCallEnd(callId, reason = "handoff_muse_official")
                cleanupActiveCall(preserveMuseEmbedded = true)
            }
            return
        }

        callAudioRouter.startCallAudio()
        audioRecorder.setMuted(false)
        audioPlayer.start()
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

    private fun launchMuseEmbeddedCall(
        targetUrl: String,
        callerName: String,
        greetingText: String,
        autoStartCall: Boolean,
    ) {
        val embeddedIntent = MuseEmbeddedCallActivity.createIntent(
            context = this,
            museUrl = targetUrl,
            callerName = callerName,
            greetingText = greetingText,
            autoStartCall = autoStartCall,
        )
        runCatching {
            startActivity(embeddedIntent)
        }.onFailure {
            // 极端系统限制下回退外部打开，确保不漏接
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    private fun handleReject(callId: String) {
        socketClient.sendCallReject(callId)
        cleanupActiveCall()
    }

    private fun handleHangup(callId: String) {
        socketClient.sendCallEnd(callId)
        cleanupActiveCall()
    }

    private fun cleanupActiveCall(preserveMuseEmbedded: Boolean = false) {
        currentCallId = null
        currentInvite = null
        callRinger.stop()
        audioRecorder.stop()
        callVoiceGate?.close()
        callVoiceGate = null
        audioPlayer.stop()
        callAudioRouter.stopCallAudio()
        CallNotificationHelper.cancelCallNotification(this)
        if (!preserveMuseEmbedded && isMuseEmbeddedCallActive) {
            isMuseEmbeddedCallActive = false
            _museCallActive.value = false
        }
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
                putExtra(IncomingCallActivity.EXTRA_MUTED, audioRecorder.isMuted())
                putExtra(IncomingCallActivity.EXTRA_BLUETOOTH_AVAILABLE, callAudioRouter.isBluetoothAvailable())
            }
        )
    }

    private fun registerCallActionReceiver() {
        val filter = IntentFilter().apply {
            addAction(IncomingCallActivity.ACTION_UI_ACCEPT)
            addAction(IncomingCallActivity.ACTION_UI_REJECT)
            addAction(IncomingCallActivity.ACTION_UI_HANGUP)
            addAction(IncomingCallActivity.ACTION_UI_TOGGLE_MUTE)
            addAction(IncomingCallActivity.ACTION_UI_SET_AUDIO_ROUTE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(callUiReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(callUiReceiver, filter)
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
        val targetIntent = if (isMuseEmbeddedCallActive) {
            Intent(this, MuseEmbeddedCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
        return PendingIntent.getActivity(
            this,
            if (isMuseEmbeddedCallActive) 202 else 201,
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

        const val ACTION_START = "dev.ringagent.service.START"
        const val ACTION_STOP = "dev.ringagent.service.STOP"
        const val ACTION_WAKEUP_SHORTCUT = "dev.ringagent.service.WAKEUP_SHORTCUT"
        const val ACTION_NOTIF_ACCEPT = "dev.ringagent.service.NOTIF_ACCEPT"
        const val ACTION_NOTIF_REJECT = "dev.ringagent.service.NOTIF_REJECT"
        const val ACTION_MUSE_EMBEDDED_STARTED = "dev.ringagent.service.MUSE_EMBEDDED_STARTED"
        const val ACTION_MUSE_EMBEDDED_ENDED = "dev.ringagent.service.MUSE_EMBEDDED_ENDED"

        const val EXTRA_WS_URL = "extra_ws_url"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_DEVICE_TOKEN = "extra_device_token"

        const val PREF_CALL_MODE = "call_mode"
        const val PREF_MUSE_URL = "muse_entry_url"
        const val CALL_MODE_MUSE_OFFICIAL = "muse_official"
        const val CALL_MODE_CUSTOM_TTS = "custom_tts"
        const val DEFAULT_MUSE_URL = "https://muse.ai"

        private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

        private val _museCallActive = MutableStateFlow(false)
        val museCallActive: StateFlow<Boolean> = _museCallActive.asStateFlow()
    }
}
