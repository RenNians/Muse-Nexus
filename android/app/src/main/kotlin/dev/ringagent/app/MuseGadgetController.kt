package dev.ringagent.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import jp.nuits.muse.audio.AndroidMic24kCapture
import jp.nuits.muse.audio.AndroidPcm24kTrack
import jp.nuits.muse.ble.AndroidBlePairingServer
import jp.nuits.muse.protocol.ChatMessage
import jp.nuits.muse.protocol.ChatReceipt
import jp.nuits.muse.protocol.ChatReply
import jp.nuits.muse.protocol.Command
import jp.nuits.muse.protocol.DeviceDescription
import jp.nuits.muse.protocol.GadgetService
import jp.nuits.muse.protocol.GadgetStateStore
import jp.nuits.muse.protocol.JsonType
import jp.nuits.muse.protocol.LinkSession
import jp.nuits.muse.protocol.LiveReplies
import jp.nuits.muse.protocol.MuseApi
import jp.nuits.muse.protocol.NoiseHeader
import jp.nuits.muse.protocol.Parameter
import jp.nuits.muse.protocol.RealtimeCall
import jp.nuits.muse.protocol.RealtimeVoiceCall
import jp.nuits.muse.protocol.ResponseSizeException
import jp.nuits.muse.protocol.ServerHosts
import jp.nuits.muse.protocol.ServiceEvent
import jp.nuits.muse.protocol.VoiceCallEvent
import jp.nuits.muse.protocol.VoicePcmSink
import jp.nuits.muse.protocol.VoicePcmSource
import jp.nuits.muse.protocol.sendChat
import jp.nuits.muse.protocol.sendImage
import jp.nuits.muse.protocol.sendVoice
import jp.nuits.muse.protocol.streamTts
import jp.nuits.muse.protocol.subscribeChat
import jp.nuits.muse.protocol.withCallSession
import jp.nuits.muse.rtc.RealtimeVideoCall
import jp.nuits.muse.rtc.VideoCallEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.net.URLEncoder

/**
 * Muse 官方 Gadget SDK 实时运行状态快照（供主界面与前台服务展示）。
 */
data class MuseSdkUiState(
    val hasSdkToken: Boolean = false,
    val sdkTokenHint: String = "",
    val isPaired: Boolean = false,
    val bleName: String = "",
    val pairedNodeId: String = "",
    val isPairingWindowOpen: Boolean = false,
    val pairingStatus: String = "未开始配对",
    val linkStatus: String = "未连接",
    val connectedVmId: String? = null,
    val museName: String? = null,
    val isVoiceCallActive: Boolean = false,
    val lastCallNote: String = "",
    val toolSyncStatus: MuseToolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE,
    val lastToolSyncTimeLabel: String = "",
    val wakePhase: WakePhase = WakePhase.IDLE,
    val wakeStatusMessage: String = "",
    val wakeChipLabel: String? = null,
    val wakeCooldownSeconds: Int = 0,
    val wakeVmSuspended: Boolean = false,
    val wakeDiagnosticTrace: String = "",
)

/**
 * 支持通话静音的 24 kHz 麦克风数据源包装器。
 * 静音时向官方 Opus 编码链路发送等长全零静音帧，不中断连接时序。
 */
private class VoiceprintGatedMicSource(
    private val delegate: VoicePcmSource,
    private val isMutedProvider: () -> Boolean,
) : VoicePcmSource, java.io.Closeable {
    @Volatile private var gate: OnDeviceCallVoiceGate? = null
    private val ready24kFrames = ArrayDeque<ByteArray>()
    private var pending24k = ByteArray(0)

    fun attachGate(value: OnDeviceCallVoiceGate?) {
        gate = value
    }

    /** 声纹门控同步回调：把放行的 16k PCM 升采样为官方上行要求的 24k、960 采样对齐帧。 */
    @Synchronized
    fun acceptGatedPcm(pcm16k: ByteArray) {
        if (pcm16k.isEmpty()) return
        val up = resamplePcm16(pcm16k, 16_000, 24_000)
        pending24k += up
        while (pending24k.size >= FRAME_BYTES_24K) {
            ready24kFrames.addLast(pending24k.copyOfRange(0, FRAME_BYTES_24K))
            pending24k = pending24k.copyOfRange(FRAME_BYTES_24K, pending24k.size)
        }
    }

    override suspend fun nextFrame(): ByteArray? {
        val frame = delegate.nextFrame() ?: return null
        if (isMutedProvider()) return ByteArray(frame.size)
        val activeGate = gate ?: return frame
        val pcm16k = resamplePcm16(frame, 24_000, 16_000)
        activeGate.processPcmChunk(pcm16k)
        synchronized(this) {
            ready24kFrames.removeFirstOrNull()?.let { return it }
        }
        // 尚未通过声纹验证或处于句尾缓冲时，用等长静音维持实时上行节奏。
        return ByteArray(frame.size)
    }

    override val realtime: Boolean get() = delegate.realtime
    override val wakePreRollBytes: Int? get() = delegate.wakePreRollBytes
    override fun backlogBytes(): Int? = delegate.backlogBytes()
    override val inputLatencyMs: Long get() = delegate.inputLatencyMs
    override val autoGainScale: Double get() = delegate.autoGainScale

    override fun close() {
        runCatching { gate?.close() }
        synchronized(this) {
            ready24kFrames.clear()
            pending24k = ByteArray(0)
        }
    }

    companion object {
        private const val FRAME_BYTES_24K = 1920
        private const val FRAME_BYTES_16K = 1280

        /** 门控内部固定按 100ms（3200 字节）消费；按 1280 字节切帧，单帧调用时门控自行累积。 */
        fun resamplePcm16(input: ByteArray, fromRate: Int, toRate: Int): ByteArray {
            val inSamples = input.size / 2
            if (inSamples == 0 || fromRate == toRate) return input.copyOf(input.size / 2 * 2)
            val outSamples = (inSamples.toLong() * toRate / fromRate).toInt().coerceAtLeast(1)
            val out = ByteArray(outSamples * 2)
            for (i in 0 until outSamples) {
                val pos = i.toDouble() * fromRate / toRate
                val i0 = pos.toInt().coerceAtMost(inSamples - 1)
                val i1 = (i0 + 1).coerceAtMost(inSamples - 1)
                val frac = pos - i0
                val s0 = (((input[i0 * 2].toInt() and 0xFF) or (input[i0 * 2 + 1].toInt() shl 8)).toShort()).toFloat()
                val s1 = (((input[i1 * 2].toInt() and 0xFF) or (input[i1 * 2 + 1].toInt() shl 8)).toShort()).toFloat()
                val mixed = (s0 + (s1 - s0) * frac).toInt().coerceIn(-32768, 32767)
                out[i * 2] = (mixed and 0xFF).toByte()
                out[i * 2 + 1] = ((mixed shr 8) and 0xFF).toByte()
            }
            return out
        }
    }
}

/**
 * 下行 PCM 音频写入诊断包装器：精确记录官方 SDK 实际写入 AudioTrack 的帧数、字节数与首帧延迟，
 * 便于真机排查通话无声或缓冲区丢帧问题。
 */
private class DiagnosticVoicePcmSink(
    private val delegate: VoicePcmSink,
    private val tag: String,
) : VoicePcmSink {
    private val createdAtMs = System.currentTimeMillis()
    val totalFrames = AtomicLong(0)
    val audibleFrames = AtomicLong(0)
    val totalBytes = AtomicLong(0)
    private val loggedFirst = AtomicBoolean(false)
    private val loggedFirstAudible = AtomicBoolean(false)

    override val queueCapacityBytes: Int get() = delegate.queueCapacityBytes
    override val queuedBytes: Int get() = delegate.queuedBytes
    override val outputLatencyMs: Long get() = delegate.outputLatencyMs

    override fun writePcm(pcm: ByteArray): Int {
        val frameIdx = totalFrames.incrementAndGet()
        totalBytes.addAndGet(pcm.size.toLong())
        val rms = RealtimeVoiceCall.pcmRms(pcm)
        if (loggedFirst.compareAndSet(false, true)) {
            Log.i(tag, "[Sink] first PCM frame written! size=${pcm.size}B rms=$rms elapsed=${System.currentTimeMillis() - createdAtMs}ms")
        }
        if (rms > 80) {
            audibleFrames.incrementAndGet()
            if (loggedFirstAudible.compareAndSet(false, true)) {
                Log.i(tag, "[Sink] first AUDIBLE PCM frame! frame=#$frameIdx rms=$rms elapsed=${System.currentTimeMillis() - createdAtMs}ms")
            }
        }
        if (frameIdx % 100L == 0L) {
            Log.d(tag, "[Sink] progress frames=$frameIdx audible=${audibleFrames.get()} bytes=${totalBytes.get()} queued=${delegate.queuedBytes}")
        }
        return delegate.writePcm(pcm)
    }

    override fun flushPcm(): Int {
        val flushed = delegate.flushPcm()
        Log.d(tag, "[Sink] flushPcm flushedBytes=$flushed totalFrames=${totalFrames.get()}")
        return flushed
    }
}

/**
 * Meta 官方 Muse Gadget SDK 核心控制器。
 *
 * 负责：
 * 1. 管理官方 SDK Token（保存在应用私有不备份目录 `noBackupFilesDir/muse`，绝不进日志或云备份）；
 * 2. 开启/停止 BLE 蓝牙配对广播，与手机官方 Muse App 完成一次性密钥配对；
 * 3. 维护常驻 `GadgetService`（Noise XX 加密通道），向云端 Muse 注册 Nexus 原生设备指令；
 * 4. 维护常驻 `/chat/subscribe` 实时消息流，支持多条连续发送（云端原生合并阅读）与云端消息实时同步；
 * 5. 发起与控制官方原生双向实时语音通话（`RealtimeVoiceCall`），并实时输出字幕与音量事件。
 */
class MuseGadgetController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val store = GadgetStateStore(File(appContext.noBackupFilesDir, "muse"))
    private val butlerSkills = ButlerSkillExecutor(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 通知转发专用串行互斥锁：防止多条通知在瞬间并发握手多个短连接造成顺序错乱或通道竞争。
    private val notifForwardMutex = Mutex()

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<MuseSdkUiState> = _uiState.asStateFlow()

    private val _cloudTyping = MutableStateFlow(false)
    val cloudTyping: StateFlow<Boolean> = _cloudTyping.asStateFlow()
    private val turnTracker = MuseTurnActivityTracker()
    private val _cloudTurnState = MutableStateFlow(MuseTurnState())
    val cloudTurnState: StateFlow<MuseTurnState> = _cloudTurnState.asStateFlow()

    private var pairingServer: AndroidBlePairingServer? = null
    private var gadgetService: GadgetService? = null
    private var gadgetServiceJob: Job? = null
    private var chatSubJob: Job? = null
    private var turnExpiryJob: Job? = null

    @Volatile
    private var lastDisconnectReason: String? = null

    /** 最近一次已知的云端 VM ID（在 Connecting/Registered 时记住，供离线唤醒与续连复用）。 */
    @Volatile
    private var lastKnownVmId: String? = null

    @Volatile
    private var lastNetworkHandle: Long = -1L

    @Volatile
    private var isInWaitingBackoff: Boolean = false

    @Volatile
    private var networkCallbackRegistered: Boolean = false

    @Volatile
    private var networkReconnectJob: Job? = null

    private val vmWakeController by lazy {
        MuseVmWakeController(
            store = store,
            scope = scope,
            isOnlineProvider = { isChannelOnline() },
            isInWaitingBackoffProvider = { isInWaitingBackoff },
            onWakeStateChanged = { wakeState -> applyWakeStateToUi(wakeState) },
            onRequestGentleReconnect = { reason -> triggerGentleWakeReconnect(reason) },
            onWakeFeedbackToIsland = { title, message, isSuccess ->
                DynamicIslandController.showAlert(
                    title = title,
                    message = message,
                    kind = if (isSuccess) dev.ringagent.app.island.IslandAlertKind.INFO else dev.ringagent.app.island.IslandAlertKind.WAKEUP,
                    accentHex = if (isSuccess) 0xFF34D399L else 0xFFF59E0BL,
                    actionLabel = "打开对话",
                    sourceLabel = "云端连接",
                    startExpanded = false,
                    durationMs = 3_000L,
                )
            },
        )
    }

    /** 当前已创建官方通道所对应的能力指纹（工具开关 + status 字段）；用于避免无意义重连。 */
    @Volatile
    private var activeLinkFingerprint: String? = null

    /** 是否存在因实时语音通话延后、或防抖等待中的协议层工具清单同步任务。 */
    @Volatile
    private var pendingCapabilitySync: Boolean = false

    private var capabilitySyncJob: Job? = null

    private val defaultNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val handle = network.networkHandle
            val prev = lastNetworkHandle
            lastNetworkHandle = handle
            // 仅在真正发生默认网络/VPN 切换（非首次注册回调，且绝不响应信号强度抖动）时才触发快速重连。
            if (prev != -1L && prev != handle) {
                scheduleNetworkTriggeredReconnect("network_switched")
            }
        }
    }

    @Volatile
    private var activeChatLink: LinkSession? = null

    @Volatile
    private var activeCall: RealtimeCall? = null
    private var voiceCallJob: Job? = null
    private val voiceCallGeneration = AtomicLong(0)
    private val micMuted = AtomicBoolean(false)

    @Volatile
    private var incomingRingHandler: ((callerName: String, mode: String, greeting: String) -> Unit)? = null

    @Volatile
    private var incomingFileHandler: ((IncomingFileRequest) -> String)? = null

    @Volatile
    private var incomingCloudReplyHandler: ((reply: ChatReply, completed: Boolean) -> Unit)? = null

    /** 本次实时连接已触发过历史补齐的会话 ID，避免每条推送都重复拉取。 */
    @Volatile
    private var historySyncSessionId: String? = null

    /** 以 "云消息ID::图片ID" 为键去重，避免历史补齐与实时推送同时下载同一张图。 */
    private val inboundImageJobs = ConcurrentHashMap<String, Job>()
    private val inboundAudioJobs = ConcurrentHashMap<String, Job>()
    private val widgetSelectionJobs = ConcurrentHashMap<String, Job>()

    init {
        MuseToolPermissionsStore.init(appContext)
        DeviceStatusPermissions.init(appContext)
        dev.ringagent.app.control.PhoneControlStore.init(appContext)
        // 启动时立刻预读本机磁盘已缓存的 Muse 专属官方形象，确保首帧即可展示。
        store.loadPairing()?.let { saved ->
            MuseAvatarRepository.warmLoadCached(
                appContext,
                MuseAvatarRepository.buildOwnerKey(saved.nodeId, saved.preferredVmId),
            )
        }
        // 把官方 Noise XX 工作区文件流式读取器注入 FileTransferManager，
        // 使官方聊天流 delta.presentation(kind=file) 与 nexus.send_file 共用同一套总账本与下载保存能力。
        FileTransferManager.getInstance(appContext).setWorkspaceFileFetcher { remotePath, maxBytes, output, onChunk ->
            downloadOfficialWorkspaceFile(remotePath, maxBytes, output, onChunk)
        }
        observeToolCapabilityChanges()
    }

    private fun effectiveAuthorizedTools(): Set<String> {
        val pc = dev.ringagent.app.control.PhoneControlStore.currentConfig(appContext)
        return MuseToolPermissionPolicy.effectiveEnabledTools(
            enabledToolIds = MuseToolPermissionsStore.currentEnabled(appContext),
            phoneControlMasterEnabled = pc.masterEnabled && pc.riskAccepted,
            phoneControlScreenshotEnabled = pc.screenshotEnabled,
        )
    }

    private fun currentCapabilityFingerprint(): String {
        val pc = dev.ringagent.app.control.PhoneControlStore.currentConfig(appContext)
        return MuseToolPermissionPolicy.buildCapabilityFingerprint(
            enabledToolIds = MuseToolPermissionsStore.currentEnabled(appContext),
            authorizedStatusFields = DeviceStatusPermissions.allowed.value,
            phoneControlMasterEnabled = pc.masterEnabled && pc.riskAccepted,
            phoneControlScreenshotEnabled = pc.screenshotEnabled,
        )
    }

    private fun observeToolCapabilityChanges() {
        scope.launch {
            combine(
                MuseToolPermissionsStore.enabledTools,
                DeviceStatusPermissions.allowed,
                dev.ringagent.app.control.PhoneControlStore.config,
            ) { enabledIds, allowedFields, pc ->
                MuseToolPermissionPolicy.buildCapabilityFingerprint(
                    enabledToolIds = enabledIds,
                    authorizedStatusFields = allowedFields,
                    phoneControlMasterEnabled = pc.masterEnabled && pc.riskAccepted,
                    phoneControlScreenshotEnabled = pc.screenshotEnabled,
                )
            }.collect { latestFingerprint ->
                val registered = activeLinkFingerprint ?: return@collect
                if (latestFingerprint == registered) {
                    // 用户在防抖窗口内把开关拨回原状态时，取消待同步重连，避免无意义断线。
                    capabilitySyncJob?.cancel()
                    capabilitySyncJob = null
                    pendingCapabilitySync = false
                    val restored = if (_uiState.value.connectedVmId != null) {
                        MuseToolSyncStatus.SYNCED
                    } else {
                        MuseToolSyncStatus.IDLE_OFFLINE
                    }
                    _uiState.value = _uiState.value.copy(toolSyncStatus = restored)
                    return@collect
                }
                handleCapabilityChange(immediate = false, forceResync = false)
            }
        }
    }

    /**
     * 离开工具授权页时调用：若仍有防抖等待中的权限同步，立即刷新云端控制通道，
     * 避免用户改完权限切回聊天页后还要多等防抖倒计时。
     */
    fun flushPendingToolSync() {
        if (!pendingCapabilitySync && capabilitySyncJob?.isActive != true) return
        handleCapabilityChange(immediate = true, forceResync = false)
    }

    /**
     * 用户手动点击「立即同步」：强制后台重建 `GadgetService` 控制通道并推送最新工具清单。
     * 不影响独立会话上的实时语音通话。
     */
    fun forceSyncToolCapabilities() {
        handleCapabilityChange(immediate = true, forceResync = true)
    }

    private fun handleCapabilityChange(immediate: Boolean, forceResync: Boolean) {
        val isPaired = store.loadPairing() != null
        val hasRunningLink = gadgetService?.isRunning == true && gadgetServiceJob?.isActive == true
        val fingerprintChanged = activeLinkFingerprint != null && currentCapabilityFingerprint() != activeLinkFingerprint
        when (
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = isPaired,
                hasRunningLink = hasRunningLink,
                fingerprintChanged = fingerprintChanged,
                immediate = immediate,
                forceResync = forceResync,
            )
        ) {
            MuseToolSyncDecision.NO_ACTION -> {
                capabilitySyncJob?.cancel()
                capabilitySyncJob = null
                pendingCapabilitySync = false
                if (!isPaired) {
                    _uiState.value = _uiState.value.copy(toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE)
                }
            }
            MuseToolSyncDecision.OFFLINE_STORED_ONLY -> {
                capabilitySyncJob?.cancel()
                capabilitySyncJob = null
                pendingCapabilitySync = false
                _uiState.value = _uiState.value.copy(toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE)
            }
            MuseToolSyncDecision.SCHEDULE_DEBOUNCED_RECONNECT -> {
                pendingCapabilitySync = true
                _uiState.value = _uiState.value.copy(toolSyncStatus = MuseToolSyncStatus.PENDING_DEBOUNCE)
                capabilitySyncJob?.cancel()
                capabilitySyncJob = scope.launch {
                    delay(MuseToolPermissionPolicy.SYNC_DEBOUNCE_MS)
                    if (currentCapabilityFingerprint() != activeLinkFingerprint) {
                        handleCapabilityChange(immediate = true, forceResync = false)
                    }
                }
            }
            MuseToolSyncDecision.IMMEDIATE_RECONNECT -> {
                capabilitySyncJob?.cancel()
                capabilitySyncJob = null
                pendingCapabilitySync = false
                executeCapabilityReconnect()
            }
        }
    }

    /**
     * 官方 Gadget SDK v0.5.0 在 LinkSession.openControlStream 时一次性快照 DeviceDescription.guide 与
     * commands_v2/device.skills，不支持会话内热更新；因此必须后台重建 GadgetService 重连以同步新工具清单。
     * 该过程仅操作控制长连接，绝不触碰独立语音通话会话 `activeVoiceCall`。
     */
    private fun executeCapabilityReconnect() {
        if (store.loadPairing() == null) return
        Log.i(TAG, "[ToolSync] rebuilding GadgetService to sync updated tool permissions")
        ensureLinkRunning(forceRebuildForToolSync = true)
    }

    private fun formatSyncClock(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nowMs))

    /** 同步维护旧布尔流与新的生成阶段快照，两个入口读到的始终是同一事实。 */
    private fun publishTurnState(state: MuseTurnState = turnTracker.state): MuseTurnState {
        turnExpiryJob?.cancel()
        turnExpiryJob = null
        _cloudTurnState.value = state
        _cloudTyping.value = state.active
        if (state.active) {
            MuseAvatarRepository.updateLiveActivity(
                activityCode = state.activityCode,
                activityText = state.label,
                isBusy = true,
            )
        } else if (!MuseAvatarRepository.liveActivity.value.isBusy) {
            MuseAvatarRepository.resetLiveActivity()
        }
        if (state.active) {
            val delayMs = turnTracker.nextDeadlineDelayMs()
            if (delayMs != null) {
                // 没有新推送时也要在兜底期限到达后重算一次，避免界面停留在旧的“思考中”。
                turnExpiryJob = scope.launch {
                    delay(delayMs + 25L)
                    publishTurnState(turnTracker.state)
                }
            }
        }
        return state
    }

    private fun resetTurnState() {
        MuseAvatarRepository.resetLiveActivity()
        publishTurnState(turnTracker.reset())
    }

    /** 注册云端 Muse 通过官方 Gadget 指令主动触发来电时的回调。 */
    fun setIncomingRingHandler(handler: ((callerName: String, mode: String, greeting: String) -> Unit)?) {
        incomingRingHandler = handler
    }

    /** 注册云端 Muse 通过官方 Gadget 指令向手机灵动岛发送文件/图片时的回调。 */
    fun setIncomingFileHandler(handler: ((IncomingFileRequest) -> String)?) {
        incomingFileHandler = handler
    }

    /** 注册 `/chat/subscribe` 收到云端 Muse 回复完成时的回调（用于后台灵动岛提示与语音合成）。 */
    fun setIncomingCloudReplyHandler(handler: ((reply: ChatReply, completed: Boolean) -> Unit)?) {
        incomingCloudReplyHandler = handler
    }

    /** 刷新持久化状态（Token / 配对状态 / BLE 广播名）。 */
    fun refreshState() {
        val identity = store.loadOrCreateIdentity()
        val token = store.loadSdkToken()
        val pairing = store.loadPairing()
        _uiState.value = _uiState.value.copy(
            hasSdkToken = !token.isNullOrBlank(),
            sdkTokenHint = if (token.isNullOrBlank()) "" else GadgetStateStore.sdkTokenHint(token),
            isPaired = pairing != null,
            bleName = identity.bleName,
            pairedNodeId = pairing?.nodeId.orEmpty(),
        )
    }

    /** 校验并安全保存官方 SDK Token（`mgst_...`）。 */
    fun saveSdkToken(rawToken: String): Result<String> {
        val trimmed = rawToken.trim()
        if (!GadgetStateStore.isValidSdkToken(trimmed)) {
            return Result.failure(IllegalArgumentException("Token 格式不正确，应为 mgst_ 开头的官方 SDK Token"))
        }
        return runCatching {
            store.saveSdkToken(trimmed)
            refreshState()
            GadgetStateStore.sdkTokenHint(trimmed)
        }
    }

    /**
     * 开启一次性 BLE 蓝牙配对窗口。
     * 配对成功后会自动落盘长期密钥并立即启动官方加密常驻通道。
     */
    fun startBlePairing(force: Boolean = false): Result<String> {
        val token = store.loadSdkToken()
        if (token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("请先保存官方 SDK Token（mgst_...）再开启蓝牙配对"))
        }
        stopBlePairing("重新开启配对窗口")

        val identity = store.loadOrCreateIdentity()
        val server = AndroidBlePairingServer(
            context = appContext,
            store = store,
            onStatusUpdate = { status ->
                _uiState.value = _uiState.value.copy(
                    isPairingWindowOpen = true,
                    pairingStatus = status,
                )
            },
            onPairedSuccess = { saved ->
                pairingServer = null
                _uiState.value = _uiState.value.copy(
                    isPaired = true,
                    pairedNodeId = saved.nodeId,
                    isPairingWindowOpen = false,
                    pairingStatus = "配对成功！设备节点：${saved.nodeId}，正在建立官方加密通道...",
                )
                ensureLinkRunning()
            },
            onClosed = { reason ->
                pairingServer = null
                _uiState.value = _uiState.value.copy(
                    isPairingWindowOpen = false,
                    pairingStatus = if (store.loadPairing() != null) {
                        "已配对（$reason）"
                    } else {
                        "配对窗口已关闭：$reason"
                    },
                )
            },
        )
        pairingServer = server

        return runCatching {
            server.start(force = force)
            _uiState.value = _uiState.value.copy(
                bleName = identity.bleName,
                isPairingWindowOpen = true,
                pairingStatus = "蓝牙广播已开启（设备名：${identity.bleName}），请打开 Muse App → 设置 → Devices → Add Device 完成配对",
            )
            identity.bleName
        }.onFailure { err ->
            pairingServer = null
            _uiState.value = _uiState.value.copy(
                isPairingWindowOpen = false,
                pairingStatus = "无法开启蓝牙配对：${err.message ?: "请检查蓝牙开关与蓝牙广播权限"}",
            )
        }
    }

    /** 主动关闭 BLE 蓝牙配对窗口。 */
    fun stopBlePairing(reason: String = "用户手动停止") {
        val current = pairingServer
        pairingServer = null
        runCatching { current?.stop(reason) }
        _uiState.value = _uiState.value.copy(
            isPairingWindowOpen = false,
            pairingStatus = if (store.loadPairing() != null) "已配对" else "配对已停止",
        )
    }

    /** 解除当前配对并停止官方长连接。 */
    fun unpair() {
        stopVoiceCall("unpaired")
        MuseSoundPlayerBridge.interruptForCall()
        MuseAvatarRepository.clear(appContext)
        lastKnownVmId = null
        vmWakeController.reset()
        stopLink()
        stopBlePairing("已解除配对")
        store.unpair()
        _uiState.value = _uiState.value.copy(
            isPaired = false,
            pairedNodeId = "",
            connectedVmId = null,
            museName = null,
            linkStatus = "未配对",
            pairingStatus = "已解除配对，可重新开启蓝牙配对",
        )
    }

    /**
     * 若已完成配对且常驻连接尚未运行，则拉起官方 `GadgetService`（Noise XX 加密长连接）。
     * 当权限变更需要刷新协议层注册清单时，允许传入 [forceRebuildForToolSync] 强制重建通道实例。
     */
    fun ensureLinkRunning(forceRebuildForToolSync: Boolean = false) {
        val pairing = store.loadPairing()
        if (pairing == null) {
            activeLinkFingerprint = null
            pendingCapabilitySync = false
            _uiState.value = _uiState.value.copy(
                isPaired = false,
                linkStatus = "未配对（请先完成一次蓝牙配对）",
                toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE,
            )
            return
        }
        if (!forceRebuildForToolSync && gadgetService?.isRunning == true && gadgetServiceJob?.isActive == true) {
            registerNetworkWatcherIfNeeded()
            return
        }

        stopLink(keepNetworkWatcher = true, forCapabilitySync = forceRebuildForToolSync, preserveWakeState = true)
        registerNetworkWatcherIfNeeded()
        lastDisconnectReason = null
        val enabledToolIds = effectiveAuthorizedTools()
        val authorizedStatusFields = DeviceStatusPermissions.allowed.value
        val pcConfig = dev.ringagent.app.control.PhoneControlStore.currentConfig(appContext)
        activeLinkFingerprint = MuseToolPermissionPolicy.buildCapabilityFingerprint(
            enabledToolIds = MuseToolPermissionsStore.currentEnabled(appContext),
            authorizedStatusFields = authorizedStatusFields,
            phoneControlMasterEnabled = pcConfig.masterEnabled && pcConfig.riskAccepted,
            phoneControlScreenshotEnabled = pcConfig.screenshotEnabled,
        )
        val device = DeviceDescription(
            nodeId = pairing.nodeId,
            displayName = "Nexus Phone",
            version = BuildConfig.VERSION_NAME,
            modelId = "ringagent-android",
            modelName = "${Build.MANUFACTURER} ${Build.MODEL}".take(64).replace("\"", ""),
            guide = MuseToolPermissionPolicy.buildDeviceGuide(enabledToolIds),
        )

        val service = GadgetService(
            store = store,
            device = device,
            commands = { buildDeviceCommands(this) },
            reportCrashes = false,
            onEvent = { event -> handleServiceEvent(event) },
        )
        gadgetService = service
        val wakeOverride = resolveActiveWakeLinkStatus()
        _uiState.value = _uiState.value.copy(
            isPaired = true,
            pairedNodeId = pairing.nodeId,
            linkStatus = when {
                forceRebuildForToolSync -> "正在重新连接以同步最新工具权限清单..."
                wakeOverride != null -> wakeOverride
                else -> "正在连接云端 Muse 官方加密通道..."
            },
            toolSyncStatus = if (forceRebuildForToolSync) {
                MuseToolSyncStatus.SYNCING
            } else {
                MuseToolSyncStatus.IDLE_OFFLINE
            },
        )
        gadgetServiceJob = scope.launch {
            runCatching { service.run() }
                .onFailure { err ->
                    if (err !is CancellationException) {
                        _uiState.value = _uiState.value.copy(
                            connectedVmId = null,
                            linkStatus = "官方通道异常：${err.message ?: err.javaClass.simpleName}",
                        )
                    }
                }
        }
        // 不在此处抢跑另建 withCallSession，等待 GadgetService 注册成功后由 ServiceEvent.Registered 直接复用主通道，
        // 避免同设备双 Noise 会话在启动阶段互相踢线。
    }

    /**
     * 启动并保持常驻 `/chat/subscribe` 实时聊天推送流。
     * 一条加密通道同时复用为非阻塞连发消息入口与云端流式回复监听，支持连续多条发送、合并阅读与网页端消息实时同步。
     */
    /**
     * 优先复用已在线的官方主加密通道（GadgetService.session），其次复用当前聊天订阅会话。
     * 官方 Noise XX 通道原生支持多路复用，复用主通道可避免 VPN 或弱网下另开第二条会话被断开（Noise session ended）。
     */
    private fun activeReusableLink(): LinkSession? {
        gadgetService?.session?.takeIf { it.isReadyAndOpen }?.let { return it }
        return activeChatLink?.takeIf { it.isReadyAndOpen }
    }

    /**
     * 启动并保持常驻 `/chat/subscribe` 实时聊天推送流。
     * 优先复用 GadgetService 已认证在线的主加密通道；若主通道尚未就绪再回退到独立会话。
     */
    fun ensureChatSubscriptionRunning(forceRestart: Boolean = false) {
        if (store.loadPairing() == null) return
        if (chatSubJob?.isActive == true) {
            if (!forceRestart) return
            val currentLink = activeChatLink
            val sharedLink = gadgetService?.session?.takeIf { it.isReadyAndOpen }
            // 已经跑在当前主通道上时不重复重启；若仍在退避或跑在旧/回退会话上则立刻切到新主通道。
            if (sharedLink != null && currentLink === sharedLink && currentLink.isReadyAndOpen) return
            chatSubJob?.cancel()
            chatSubJob = null
        }
        chatSubJob = scope.launch {
            var backoffMs = 1_500L
            while (isActive) {
                val curPairing = store.loadPairing() ?: break
                try {
                    val sharedLink = gadgetService?.session?.takeIf { it.isReadyAndOpen }
                    if (sharedLink != null) {
                        val targetVmId = sharedLink.vmId.ifBlank { _uiState.value.connectedVmId.orEmpty() }
                        Log.i(TAG, "[ChatSub] reusing GadgetService session for /chat/subscribe vmId=$targetVmId")
                        runChatSubscriptionOnLink(sharedLink, targetVmId) { backoffMs = 1_500L }
                    } else if (gadgetServiceJob?.isActive == true) {
                        // 主通道正在自动重连，短暂让出等待主通道就绪，避免另起第二条连接互相抢占。
                        delay(1_000L)
                        continue
                    } else {
                        val targetVmId = _uiState.value.connectedVmId
                            ?: resolveVmId(curPairing.accessToken, curPairing.apiUrlV2, curPairing.preferredVmId)
                        Log.i(TAG, "[ChatSub] opening fallback /chat/subscribe vmId=$targetVmId")
                        store.withCallSession(targetVmId) { link ->
                            runChatSubscriptionOnLink(link, targetVmId) { backoffMs = 1_500L }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    Log.w(TAG, "[ChatSub] stream ended (${err.message}), retrying in ${backoffMs}ms")
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2L).coerceAtMost(20_000L)
                }
            }
        }
    }

    private suspend fun runChatSubscriptionOnLink(
        link: LinkSession,
        targetVmId: String,
        onReady: () -> Unit,
    ) {
        activeChatLink = link
        onReady()
        val live = LiveReplies()
        val completedIds = LinkedHashSet<String>()
        try {
            link.subscribeChat(
                null,
                {
                    Log.i(TAG, "[ChatSub] READY on vmId=$targetVmId")
                },
            ) { ev ->
                handleLiveChatEvent(ev, live, completedIds)
            }
        } finally {
            if (activeChatLink === link) {
                activeChatLink = null
            }
            historySyncSessionId = null
            resetTurnState()
        }
    }

    private fun handleLiveChatEvent(
        ev: JSONObject,
        live: LiveReplies,
        completedIds: MutableSet<String>,
    ) {
        val eventName = ev.optString("event", "").ifBlank { ev.optString("event_name", "") }
        val payload = ev.optJSONObject("payload")
        // 先交给官方 MuseTurn 按本机回执过滤，再分发给界面；没有规则命中时它不会改动其他会话。
        publishTurnState(turnTracker.consumeEvent(ev))
        val sessionId = payload?.optString("session_id").orEmpty()
        if (sessionId.isNotBlank()) ensureCanonicalHistorySync(sessionId)
        if (eventName == "agent.status" || eventName == "task.status") {
            val rawStatus = payload?.optString("status", "").orEmpty().trim().lowercase()
            val rawActivityCode = payload?.optString("activity_code", "").orEmpty().trim()
            val rawActivityText = payload?.optString("activity_text", "").orEmpty().trim()
            val terminal = rawStatus in setOf("completed", "failed", "errored", "cancelled", "canceled")
            val idleCode = rawActivityCode.lowercase() in setOf("", "idle", "online")
            val busy = !terminal && (!idleCode || (rawStatus.isNotEmpty() && rawStatus != "idle"))
            MuseAvatarRepository.updateLiveActivity(
                activityCode = rawActivityCode.ifBlank { rawStatus.ifBlank { null } },
                activityText = rawActivityText.ifBlank { null },
                isBusy = busy,
            )
            return
        }

        if (eventName == "widget.state_updated") {
            MuseChatPresentation.parseWidgetStateUpdate(ev)?.let { update ->
                RingChatAndFeedStore.applyRemoteWidgetState(update.widgetId, update.selectedText, update.version)
            }
            return
        }
        if (!isPublicChatRow(ev)) return
        if (eventName == "message.user") {
            handleUserMessage(ev, payload)
            return
        }
        if (eventName == "delta.presentation" || eventName == "message.presentation") {
            when (payload?.optString("kind", "").orEmpty().lowercase()) {
                "image" -> handleImagePresentation(ev, payload)
                "audio", "voice", "voice_note" -> handleAudioPresentation(ev, payload)
                "file", "document", "attachment" -> handleFilePresentation(ev, payload)
            }
            return
        }

        val reply = live.feed(ev) ?: return
        val content = MuseChatPresentation.stripWidgetMarkers(reply.text.ifBlank { reply.streamed })
        val widgets = MuseChatPresentation.parseOptionWidgets(ev)
        val audios = MuseChatPresentation.parseAudios(ev)
        val eventTimestampMs = MuseChatPresentation.eventTimestampMsOrNull(ev, payload)
        if (content.isBlank()) {
            if (reply.done && (widgets.isNotEmpty() || audios.isNotEmpty())) {
                RingChatAndFeedStore.upsertCloudAssistantMessage(
                    cloudMessageId = reply.messageId,
                    text = "",
                    streaming = false,
                    widgets = widgets.takeIf { it.isNotEmpty() },
                    inboundAudios = audios.takeIf { it.isNotEmpty() },
                    timestampMs = eventTimestampMs,
                    isLive = true,
                )
                if (audios.isNotEmpty()) {
                    val stored = RingChatAndFeedStore.findMessageByCloudId(reply.messageId)
                    scheduleMissingInboundAudios(reply.messageId, stored?.inboundAudios ?: audios)
                }
            }
            // 空白完成帧也要收尾：把之前流式展示的气泡落盘为已完成，避免永远转圈。
            else if (reply.done) {
                RingChatAndFeedStore.finalizeCloudAssistantMessage(reply.messageId)
            }
            return
        }

        if (!reply.done) {
            RingChatAndFeedStore.upsertCloudAssistantMessage(
                cloudMessageId = reply.messageId,
                text = content,
                streaming = true,
                inboundAudios = audios.takeIf { it.isNotEmpty() },
                timestampMs = eventTimestampMs,
                isLive = true,
            )
            if (audios.isNotEmpty()) scheduleMissingInboundAudios(reply.messageId, audios)
        } else {
            val firstCompletion = completedIds.add(reply.messageId)
            if (completedIds.size > 200) {
                completedIds.iterator().let { it.next(); it.remove() }
            }
            RingChatAndFeedStore.upsertCloudAssistantMessage(
                cloudMessageId = reply.messageId,
                text = content,
                streaming = false,
                widgets = widgets.takeIf { it.isNotEmpty() },
                inboundAudios = audios.takeIf { it.isNotEmpty() },
                timestampMs = eventTimestampMs,
                isLive = true,
            )
            if (audios.isNotEmpty()) {
                val stored = RingChatAndFeedStore.findMessageByCloudId(reply.messageId)
                scheduleMissingInboundAudios(reply.messageId, stored?.inboundAudios ?: audios)
            }
            if (firstCompletion) {
                incomingCloudReplyHandler?.invoke(reply, true)
            }
        }
    }

    /** 公开消息才允许进入界面与本地持久化；内部上下文及工具原文一律跳过。 */
    private fun isPublicChatRow(row: JSONObject): Boolean {
        val payload = row.optJSONObject("payload")
        val visibility = row.optString("visibility").ifBlank { payload?.optString("visibility").orEmpty() }
        return visibility.isBlank() || visibility == "public"
    }

    private fun ensureCanonicalHistorySync(sessionId: String) {
        if (historySyncSessionId == sessionId) return
        val link = activeReusableLink() ?: return
        historySyncSessionId = sessionId
        scope.launch(Dispatchers.IO) {
            try {
                syncCanonicalHistory(link, sessionId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (historySyncSessionId == sessionId) historySyncSessionId = null
                Log.w(TAG, "[ChatSync] canonical history failed: ${err.javaClass.simpleName}")
            }
        }
    }

    /**
     * 实时流只负责增量展示；每次连接拿到 session_id 后，再从官方 canonical 历史补齐
     * 离线期间的回复、选项状态与图片展示事件，避免漏帧后永久缺消息或丢组件。
     */
    private suspend fun syncCanonicalHistory(link: LinkSession, sessionId: String) {
        val headers = listOf(
            NoiseHeader("x-request-id", UUID.randomUUID().toString()),
            NoiseHeader("x-app-id", "musegadget"),
        )
        val encoded = URLEncoder.encode(sessionId, "UTF-8")
        val (status, bytes) = link.request("GET", "/chat/history?session_id=$encoded&limit=100", headers = headers)
        if (status != 200) {
            if (historySyncSessionId == sessionId) historySyncSessionId = null
            Log.w(TAG, "[ChatSync] history HTTP $status")
            return
        }
        val rows = runCatching {
            JSONObject(String(bytes, Charsets.UTF_8)).optJSONObject("result")?.optJSONArray("chat_events")
        }.getOrNull() ?: return
        // 先整批解析为有序列表再一次性原子合并，既保证严格遵循官方顺序，也避免循环里高频落盘。
        val entries = ArrayList<CanonicalHistoryEntry>(rows.length())
        val widgetUpdates = ArrayList<MuseChatPresentation.WidgetStateUpdate>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!isPublicChatRow(row)) continue
            val eventName = row.optString("event_name", "").ifBlank { row.optString("event", "") }
            val payload = row.optJSONObject("payload")
            val timestamp = MuseChatPresentation.eventTimestampMsOrNull(row, payload)
            when (eventName) {
                "message.user" -> {
                    val role = row.optString("role").ifBlank { payload?.optString("role").orEmpty() }
                    if (role != "user") continue
                    val id = row.optString("message_id", "").ifBlank { payload?.optString("message_id", "").orEmpty() }
                    if (id.isBlank()) continue
                    val text = MuseChatPresentation.userText(row)
                    val images = MuseChatPresentation.parseUserImages(row)
                    if (text.isBlank() && images.isEmpty()) continue
                    entries += CanonicalHistoryEntry.UserMessage(
                        cloudMessageId = id,
                        text = text,
                        timestampMs = timestamp,
                        inboundImages = images,
                    )
                }
                "message.assistant" -> {
                    if (!MuseChatPresentation.isPublicAssistant(row)) continue
                    val state = payload?.optString("status", "").orEmpty()
                    if (state.isNotBlank() && state != "completed") continue
                    val rawId = row.optString("message_id", "").ifBlank { payload?.optString("message_id", "").orEmpty() }
                    val id = ChatHistoryMerger.canonicalCloudMessageId(rawId).orEmpty()
                    if (id.isBlank()) continue
                    val text = MuseChatPresentation.assistantText(row)
                    val widgets = MuseChatPresentation.parseOptionWidgets(row)
                    val audios = MuseChatPresentation.parseAudios(row)
                    if (text.isBlank() && widgets.isEmpty() && audios.isEmpty()) continue
                    entries += CanonicalHistoryEntry.AssistantMessage(
                        cloudMessageId = id,
                        text = text,
                        timestampMs = timestamp,
                        widgets = widgets,
                        inboundAudios = audios,
                        isPresentationSupplement = false,
                    )
                }
                "delta.presentation" -> {
                    val kind = payload?.optString("kind", "").orEmpty().lowercase()
                    when (kind) {
                        "image" -> {
                            val images = MuseChatPresentation.parseImages(row)
                            val rawCloudId = row.optString("message_id", "").ifBlank {
                                payload?.optString("message_id", "").orEmpty()
                            }.ifBlank { row.optString("id", "") }
                            val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
                            if (images.isNotEmpty() && cloudId.isNotBlank()) {
                                val label = MuseChatPresentation.assistantText(row).ifBlank {
                                    images.firstOrNull()?.label.orEmpty()
                                }.ifBlank { "图片" }
                                entries += CanonicalHistoryEntry.AssistantMessage(
                                    cloudMessageId = cloudId,
                                    text = label,
                                    timestampMs = timestamp,
                                    inboundImages = images,
                                    isPresentationSupplement = true,
                                )
                            }
                        }
                        "audio", "voice", "voice_note" -> {
                            val audios = MuseChatPresentation.parseAudios(row)
                            val rawCloudId = row.optString("message_id", "").ifBlank {
                                payload?.optString("message_id", "").orEmpty()
                            }.ifBlank { payload?.optString("host_message_id", "").orEmpty() }
                                .ifBlank { row.optString("id", "") }
                                .ifBlank { payload?.optString("id", "").orEmpty() }
                            val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
                            if (audios.isNotEmpty() && cloudId.isNotBlank()) {
                                val label = MuseChatPresentation.assistantText(row).ifBlank {
                                    audios.firstOrNull()?.label.orEmpty()
                                }.ifBlank { "语音" }
                                entries += CanonicalHistoryEntry.AssistantMessage(
                                    cloudMessageId = cloudId,
                                    text = label,
                                    timestampMs = timestamp,
                                    inboundAudios = audios,
                                    isPresentationSupplement = true,
                                )
                            }
                        }
                        "file", "document", "attachment" -> {
                            val inboundFile = MuseChatPresentation.parseInboundFile(row)
                            val rawCloudId = row.optString("message_id", "").ifBlank {
                                payload?.optString("message_id", "").orEmpty()
                            }.ifBlank { payload?.optString("id", "").orEmpty() }
                                .ifBlank { row.optString("id", "") }
                            val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
                            if (inboundFile != null && cloudId.isNotBlank()) {
                                entries += CanonicalHistoryEntry.AssistantMessage(
                                    cloudMessageId = cloudId,
                                    text = inboundFile.caption.orEmpty(),
                                    timestampMs = timestamp,
                                    inboundFile = inboundFile,
                                    isPresentationSupplement = true,
                                )
                            }
                        }
                    }
                }
                "widget.state_updated" -> {
                    MuseChatPresentation.parseWidgetStateUpdate(row)?.let { widgetUpdates += it }
                }
            }
        }
        val merged = RingChatAndFeedStore.mergeCanonicalHistory(entries, widgetUpdates)
        for (msg in merged) {
            val cid = msg.cloudMessageId ?: continue
            if (msg.inboundImages.isNotEmpty() && msg.localImagePath.isNullOrBlank()) {
                scheduleInboundImageDownloads(cid, msg.inboundImages)
            }
            if (msg.inboundAudios.isNotEmpty()) {
                scheduleMissingInboundAudios(cid, msg.inboundAudios)
            }
        }
        Log.i(TAG, "[ChatSync] canonical history merged rows=${rows.length()} entries=${entries.size} total=${merged.size}")
    }

    /**
     * 合并官方用户消息正文与图片附件。实时回显命中的是本机乐观图片时继续显示本地副本，
     * 其余官方图片交给与助手图片相同的加密下载管线；下载结果由商店按消息 ID 回填。
     */
    private fun handleUserMessage(
        row: JSONObject,
        payload: JSONObject?,
        timestampMs: Long? = MuseChatPresentation.eventTimestampMsOrNull(row, payload),
    ): Boolean {
        val id = row.optString("message_id", "").ifBlank { payload?.optString("message_id", "").orEmpty() }
        if (id.isBlank()) return false
        val text = MuseChatPresentation.userText(row)
        val images = MuseChatPresentation.parseUserImages(row)
        if (text.isBlank() && images.isEmpty()) return false
        val changed = RingChatAndFeedStore.importCloudUserMessage(id, text, timestampMs, images, isLive = true)
        if (changed) {
            val stored = RingChatAndFeedStore.findMessageByCloudId(id)
            if (stored?.localImagePath.isNullOrBlank()) scheduleInboundImageDownloads(id, images)
        }
        return changed
    }

    private fun handleImagePresentation(row: JSONObject, payload: JSONObject?): Boolean {
        if (payload?.optString("kind") != "image") return false
        val images = MuseChatPresentation.parseImages(row)
        if (images.isEmpty()) return false
        val rawCloudId = row.optString("message_id", "").ifBlank {
            payload.optString("message_id", "")
        }.ifBlank { row.optString("id", "") }
        val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
        if (cloudId.isBlank()) return false
        val label = MuseChatPresentation.assistantText(row).ifBlank {
            images.firstOrNull()?.label.orEmpty()
        }.ifBlank { "图片" }
        RingChatAndFeedStore.upsertCloudAssistantMessage(
            cloudMessageId = cloudId,
            text = label,
            streaming = false,
            inboundImages = images,
            timestampMs = MuseChatPresentation.eventTimestampMsOrNull(row, payload),
            isPresentationSupplement = true,
            isLive = true,
        )
        scheduleInboundImageDownloads(cloudId, images)
        return true
    }

    /** 官方生成语音以独立资源呈现时入库；文字说明与音频资源各自保留，不伪造转写。 */
    private fun handleAudioPresentation(row: JSONObject, payload: JSONObject?): Boolean {
        val kind = payload?.optString("kind", "").orEmpty().lowercase()
        if (kind !in setOf("audio", "voice", "voice_note")) return false
        val audios = MuseChatPresentation.parseAudios(row)
        if (audios.isEmpty()) return false
        val rawCloudId = row.optString("message_id", "").ifBlank {
            payload?.optString("message_id", "").orEmpty()
        }.ifBlank { payload?.optString("host_message_id", "").orEmpty() }
            .ifBlank { row.optString("id", "") }
            .ifBlank { payload?.optString("id", "").orEmpty() }
        val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
        if (cloudId.isBlank()) return false
        val label = MuseChatPresentation.assistantText(row).ifBlank {
            audios.firstOrNull()?.label.orEmpty()
        }.ifBlank { "语音" }
        RingChatAndFeedStore.upsertCloudAssistantMessage(
            cloudMessageId = cloudId,
            text = label,
            streaming = false,
            inboundAudios = audios,
            timestampMs = MuseChatPresentation.eventTimestampMsOrNull(row, payload),
            isPresentationSupplement = true,
            isLive = true,
        )
        val stored = RingChatAndFeedStore.findMessageByCloudId(cloudId)
        scheduleMissingInboundAudios(cloudId, stored?.inboundAudios ?: audios)
        return true
    }

    /** 官方聊天流下发的文件展示事件（delta.presentation kind=file）写入总账本并按自动策略决定是否立即下载。 */
    private fun handleFilePresentation(row: JSONObject, payload: JSONObject?): Boolean {
        val inboundFile = MuseChatPresentation.parseInboundFile(row) ?: return false
        val rawCloudId = row.optString("message_id", "").ifBlank {
            payload?.optString("message_id", "").orEmpty()
        }.ifBlank { payload?.optString("id", "").orEmpty() }
            .ifBlank { row.optString("id", "") }
        val cloudId = ChatHistoryMerger.canonicalCloudMessageId(rawCloudId).orEmpty()
        if (cloudId.isBlank()) return false
        RingChatAndFeedStore.upsertCloudAssistantMessage(
            cloudMessageId = cloudId,
            text = inboundFile.caption.orEmpty(),
            streaming = false,
            inboundFile = inboundFile,
            timestampMs = MuseChatPresentation.eventTimestampMsOrNull(row, payload),
            isPresentationSupplement = true,
            isLive = true,
        )
        FileTransferManager.getInstance(appContext).onLiveOfficialChatFileArrived(inboundFile.transferId)
        return true
    }

    /** 通过官方 Noise XX 加密通道流式拉取工作区文件（GET /fs/raw/<remotePath>）。 */
    private suspend fun downloadOfficialWorkspaceFile(
        remotePath: String,
        maxBytes: Long,
        output: java.io.OutputStream,
        onChunk: (receivedBytes: Long) -> Unit,
    ): Long {
        val link = activeReusableLink()
            ?: throw IllegalStateException("官方加密通道未连接，请稍后重试")
        val headers = listOf(
            NoiseHeader("x-request-id", UUID.randomUUID().toString()),
            NoiseHeader("x-app-id", "musegadget"),
        )
        val bufferLimit = maxBytes.coerceAtMost(256L * 1024L * 1024L).toInt() + 64 * 1024
        var httpStatus = 0
        val written = link.streamHttp(
            method = "GET",
            path = "/fs/raw/$remotePath",
            headers = headers,
            maxBufferBytes = bufferLimit,
        ) { status, stream ->
            httpStatus = status
            if (status != 200) {
                -1L
            } else {
                var total = 0L
                val buffered = output.buffered(32 * 1024)
                while (true) {
                    val chunk = stream.readChunk() ?: break
                    total += chunk.size
                    if (total > maxBytes) {
                        throw IllegalStateException("文件超过安全下载上限 ${InboundFilePolicy.formatSizeLabel(maxBytes)}，已中止")
                    }
                    buffered.write(chunk)
                    onChunk(total)
                }
                buffered.flush()
                total
            }
        }
        if (httpStatus != 200) {
            throw IllegalStateException("官方文件拉取失败（HTTP $httpStatus）")
        }
        if (written < 0L) {
            throw IllegalStateException("官方文件读取异常，请点击重试")
        }
        return written
    }

    private fun scheduleMissingInboundAudios(cloudMessageId: String, audios: List<ChatInboundAudio>) {
        for (audio in audios) {
            if (audio.localPath != null) continue
            val key = "$cloudMessageId::${audio.id}"
            if (inboundAudioJobs[key]?.isActive == true) continue
            val job = scope.launch(Dispatchers.IO) {
                try {
                    downloadInboundAudio(cloudMessageId, audio)
                } finally {
                    inboundAudioJobs.remove(key)
                }
            }
            inboundAudioJobs[key] = job
        }
    }

    /**
     * 生成语音只走官方 Noise XX 会话的加密 GET，使用流式接口边下载边落盘，避免缓冲上限把长讲解截断。
     * 文件扩展名来自已校验 MIME，与远端路径解耦；失败只标记该语音，不影响文字与其他资源。
     */
    private suspend fun downloadInboundAudio(cloudMessageId: String, audio: ChatInboundAudio) {
        val link = activeReusableLink() ?: return
        val headers = listOf(
            NoiseHeader("x-request-id", UUID.randomUUID().toString()),
            NoiseHeader("x-app-id", "musegadget"),
        )
        val target = inboundAudioFile(audio)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.part")
        try {
            var httpStatus = 0
            val bytesWritten = link.streamHttp(
                method = "GET",
                path = "/fs/raw/${audio.remotePath}",
                headers = headers,
                maxBufferBytes = MAX_INBOUND_AUDIO_BYTES.toInt() + 64 * 1024,
            ) { status, stream ->
                httpStatus = status
                if (status != 200) {
                    -1L
                } else {
                    var total = 0L
                    tmp.outputStream().buffered().use { output ->
                        while (true) {
                            val chunk = stream.readChunk() ?: break
                            total += chunk.size
                            if (total > MAX_INBOUND_AUDIO_BYTES) throw InboundAudioTooLargeException()
                            output.write(chunk)
                        }
                    }
                    total
                }
            }
            if (httpStatus != 200) {
                tmp.delete()
                RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音加载失败（HTTP $httpStatus）")
                return
            }
            if (bytesWritten <= 0L) {
                tmp.delete()
                RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音为空或超出本机安全上限")
                return
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (target.length() == bytesWritten) {
                RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, localPath = target.absolutePath)
                Log.i(TAG, "[ChatSync] audio cached bytes=${target.length()} mime=${audio.mimeType ?: "unknown"}")
            } else {
                tmp.delete()
                RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音保存失败")
            }
        } catch (ce: CancellationException) {
            tmp.delete()
            throw ce
        } catch (_: InboundAudioTooLargeException) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音超出本机安全上限")
            Log.w(TAG, "[ChatSync] audio skipped: over safety limit")
        } catch (_: ResponseSizeException) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音超出本机安全上限")
            Log.w(TAG, "[ChatSync] audio skipped: SDK buffer limit")
        } catch (err: Throwable) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundAudio(cloudMessageId, audio.id, error = "语音下载中断，重连后可重试")
            Log.w(TAG, "[ChatSync] audio download interrupted: ${err.javaClass.simpleName}")
        }
    }

    private fun inboundAudioFile(audio: ChatInboundAudio): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(audio.remotePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        val ext = when (audio.mimeType?.lowercase()) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
            "audio/aac" -> "aac"
            "audio/ogg", "audio/opus" -> "ogg"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/webm" -> "webm"
            else -> audio.remotePath.substringAfterLast('.', "").lowercase()
                .takeIf { it in setOf("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac", "webm") } ?: "audio"
        }
        return File(File(appContext.noBackupFilesDir, "muse_chat_audio"), "$digest.$ext")
    }

    /** 用户点击失败语音上的重试：清错误并重新进入去重下载队列。 */
    fun retryInboundAudio(cloudMessageId: String, audioId: String) {
        val audio = RingChatAndFeedStore.findMessageByCloudId(cloudMessageId)?.inboundAudios
            ?.firstOrNull { it.id == audioId } ?: return
        if (audio.localPath != null && java.io.File(audio.localPath).let { it.isFile && it.length() > 0L }) return
        RingChatAndFeedStore.clearInboundAudioError(cloudMessageId, audioId)
        scheduleMissingInboundAudios(cloudMessageId, listOf(audio.copy(localPath = null, error = null)))
    }

    /** 下载官方工作区图片到应用私有目录；同图去重，失败只影响对应图片，不阻塞聊天流。 */
    private fun scheduleInboundImageDownloads(cloudMessageId: String, images: List<ChatInboundImage>) {
        for (image in images) {
            if (image.localPath != null) continue
            val key = "$cloudMessageId::${image.id}"
            if (inboundImageJobs[key]?.isActive == true) continue
            val job = scope.launch(Dispatchers.IO) {
                try {
                    downloadInboundImage(cloudMessageId, image)
                } finally {
                    inboundImageJobs.remove(key)
                }
            }
            inboundImageJobs[key] = job
        }
    }

    private suspend fun downloadInboundImage(cloudMessageId: String, image: ChatInboundImage) {
        val link = activeReusableLink() ?: return
        val headers = listOf(
            NoiseHeader("x-request-id", UUID.randomUUID().toString()),
            NoiseHeader("x-app-id", "musegadget"),
        )
        val target = inboundImageFile(image)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.part")
        try {
            // 官方工作区原图可能超过缓冲式 request 的 1 MiB 上限；改用 SDK 的流式响应边读边落盘。
            var httpStatus = 0
            val bytesWritten = link.streamHttp(
                method = "GET",
                path = "/fs/raw/${image.remotePath}",
                headers = headers,
                maxBufferBytes = MAX_INBOUND_IMAGE_BYTES.toInt() + 64 * 1024,
            ) { status, stream ->
                httpStatus = status
                if (status != 200) {
                    -1L
                } else {
                    var total = 0L
                    tmp.outputStream().buffered().use { output ->
                        while (true) {
                            val chunk = stream.readChunk() ?: break
                            total += chunk.size
                            if (total > MAX_INBOUND_IMAGE_BYTES) throw InboundImageTooLargeException()
                            output.write(chunk)
                        }
                    }
                    total
                }
            }
            if (httpStatus != 200) {
                tmp.delete()
                RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片加载失败（HTTP $httpStatus）")
                return
            }
            if (bytesWritten <= 0L) {
                tmp.delete()
                RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片为空或体积超出本机安全上限")
                return
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (target.length() == bytesWritten) {
                RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, localPath = target.absolutePath)
                Log.i(TAG, "[ChatSync] image cached bytes=${target.length()} mime=${image.mimeType ?: "unknown"}")
            } else {
                tmp.delete()
                RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片保存失败")
            }
        } catch (ce: CancellationException) {
            tmp.delete()
            throw ce
        } catch (_: InboundImageTooLargeException) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片超出本机安全上限")
            Log.w(TAG, "[ChatSync] image skipped: over safety limit")
        } catch (_: ResponseSizeException) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片超出本机安全上限")
            Log.w(TAG, "[ChatSync] image skipped: SDK buffer limit")
        } catch (err: Throwable) {
            tmp.delete()
            RingChatAndFeedStore.attachInboundImage(cloudMessageId, image.id, error = "图片下载中断，重连后可重试")
            Log.w(TAG, "[ChatSync] image download interrupted: ${err.javaClass.simpleName}")
        }
    }

    private fun inboundImageFile(image: ChatInboundImage): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(image.remotePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(32)
        val ext = when (image.mimeType?.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> image.remotePath.substringAfterLast('.', "").lowercase()
                .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif") } ?: "img"
        }
        return File(File(appContext.noBackupFilesDir, "muse_chat_media"), "$digest.$ext")
    }

    /** 图片下载失败后的手动重试入口；仅清理错误态并重新排队，不阻塞调用线程。 */
    fun retryInboundImage(cloudMessageId: String, imageId: String) {
        val image = RingChatAndFeedStore.findMessageByCloudId(cloudMessageId)?.inboundImages
            ?.firstOrNull { it.id == imageId } ?: return
        if (image.localPath != null) return
        RingChatAndFeedStore.clearInboundImageError(cloudMessageId, imageId)
        scheduleInboundImageDownloads(cloudMessageId, listOf(image.copy(error = null)))
    }

    /**
     * 提交官方选项卡片的一次选择。先在本机原子锁定，再走官方 /chat/stream；
     * 只有明确成功才标记已选，明确被拒绝才允许重试，超时等结果未知的情况保持锁定。
     */
    fun submitWidgetSelection(cloudMessageId: String, widgetId: String, label: String) {
        val message = RingChatAndFeedStore.findMessageByCloudId(cloudMessageId) ?: return
        val widget = message.widgets.firstOrNull { it.id == widgetId } ?: return
        val optionIndex = widget.options.indexOf(label)
        if (optionIndex < 0) return
        if (!RingChatAndFeedStore.beginWidgetSelection(cloudMessageId, widgetId, label)) return
        val key = "$cloudMessageId::$widgetId"
        val job = scope.launch {
            try {
                val outcome = postWidgetSelection(cloudMessageId, widgetId, label, optionIndex)
                when (outcome.accepted) {
                    true -> {
                        RingChatAndFeedStore.finishWidgetSelection(
                            cloudMessageId = cloudMessageId,
                            widgetId = widgetId,
                            selectedText = label,
                        )
                        persistWidgetStateBestEffort(widgetId, widget.stateVersion, label)
                        val receipt = outcome.receipt
                        publishTurnState(
                            if (receipt != null) {
                                turnTracker.onReceiptAccepted(receipt)
                            } else {
                                turnTracker.onLocalSendAccepted()
                            },
                        )
                    }
                    false -> RingChatAndFeedStore.finishWidgetSelection(
                        cloudMessageId = cloudMessageId,
                        widgetId = widgetId,
                        error = outcome.error ?: "发送失败",
                        retryable = true,
                    )
                    null -> RingChatAndFeedStore.finishWidgetSelection(
                        cloudMessageId = cloudMessageId,
                        widgetId = widgetId,
                        error = outcome.error
                            ?: "连接中断，无法确认云端是否收到；为避免重复回答，本次不会自动重发",
                        retryable = false,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                RingChatAndFeedStore.finishWidgetSelection(
                    cloudMessageId = cloudMessageId,
                    widgetId = widgetId,
                    error = "发送中断，结果未知；为避免重复回答，本次不会自动重发",
                    retryable = false,
                )
                Log.w(TAG, "[Widget] selection stopped: ${err.javaClass.simpleName}")
            } finally {
                widgetSelectionJobs.remove(key)
            }
        }
        widgetSelectionJobs[key] = job
    }

    private data class WidgetSubmitOutcome(
        val accepted: Boolean?,
        val error: String? = null,
        val receipt: ChatReceipt? = null,
    )

    /** 官方 /chat/stream 的成功回执可能位于 result 内，也兼容直接平铺的响应。 */
    private fun parseWidgetReceipt(json: JSONObject?): ChatReceipt? {
        val ack = json?.optJSONObject("result") ?: json ?: return null
        fun field(name: String): String? = runCatching {
            ack.optString(name, "").trim().takeIf { it.isNotEmpty() && it.length <= MAX_RECEIPT_ID_LENGTH }
        }.getOrNull()
        val alias = field("reply_to_message_id")
        val messageId = field("message_id") ?: alias ?: return null
        val sessionId = field("session_id")
        return runCatching {
            ChatReceipt(
                messageId = messageId,
                sessionId = sessionId,
                replyToMessageId = alias,
                isThread = ack.optBoolean("is_thread", false),
            )
        }.getOrNull()
    }

    private suspend fun postWidgetSelection(
        cloudMessageId: String,
        widgetId: String,
        label: String,
        optionIndex: Int,
    ): WidgetSubmitOutcome = withContext(Dispatchers.IO) {
        val pairing = store.loadPairing()
            ?: return@withContext WidgetSubmitOutcome(false, "尚未完成 Muse 官方蓝牙配对")
        ensureChatSubscriptionRunning()
        val interactionId = UUID.randomUUID().toString()
        val metadata = JSONObject().put(
            "message_origin",
            JSONObject()
                .put("kind", "options_widget")
                .put("widget_id", widgetId)
                .put("message_id", cloudMessageId)
                .put("option_index", optionIndex)
                .put("interaction_id", interactionId),
        )
        val headers = listOf(
            NoiseHeader("x-request-id", UUID.randomUUID().toString()),
            NoiseHeader("x-app-id", "musegadget"),
        )
        fun buildBody(deviceId: String): ByteArray = JSONObject()
            .put("message", label)
            .put("device_id", deviceId)
            .put("metadata", metadata)
            .toString()
            .toByteArray(Charsets.UTF_8)
        try {
            val existing = activeReusableLink()
            val (status, bytes) = if (existing != null) {
                existing.request("POST", "/chat/stream", body = buildBody(existing.device.nodeId), headers = headers)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.request("POST", "/chat/stream", body = buildBody(link.device.nodeId), headers = headers)
                }
            }
            val text = String(bytes, Charsets.UTF_8)
            val json = runCatching { JSONObject(text) }.getOrNull()
            val ok = json?.optBoolean("ok", false) == true
            val message = extractServerError(json).ifBlank { "服务端未受理（HTTP $status）" }.take(100)
            when {
                status in 200..299 && ok -> WidgetSubmitOutcome(true, receipt = parseWidgetReceipt(json))
                status in 200..299 && json != null && json.has("ok") -> WidgetSubmitOutcome(false, message)
                status in 400..499 && status != 408 && status != 409 -> WidgetSubmitOutcome(false, message)
                status in 400..499 -> WidgetSubmitOutcome(null, "请求超时或状态冲突，无法确认云端是否收到；本次不会自动重发")
                else -> WidgetSubmitOutcome(null, "服务端响应异常（HTTP $status），无法确认是否收到；本次不会自动重发")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Log.w(TAG, "[Widget] submit network result unknown: ${err.javaClass.simpleName}")
            WidgetSubmitOutcome(null, "网络中断，无法确认云端是否收到；为避免重复回答，本次不会自动重发")
        }
    }

    private fun extractServerError(json: JSONObject?): String {
        if (json == null) return ""
        val result = json.optJSONObject("result")
        val direct = json.optString("error").ifBlank { json.optString("message") }
        val nested = result?.optString("error").orEmpty()
            .ifBlank { result?.optString("message").orEmpty() }
        val detail = json.optJSONObject("detail")?.optString("message").orEmpty()
        return direct.ifBlank { nested }.ifBlank { detail }.trim()
    }

    /**
     * 官方固件同款的跨端状态保存是尽力而为：部分服务器会返回 403，
     * 但既已收到成功 ack，本机仍应显示已选；这里失败只记日志，不打扰用户也不重试。
     */
    private fun persistWidgetStateBestEffort(widgetId: String, baseVersion: Int, label: String) {
        val pairing = store.loadPairing() ?: return
        scope.launch(Dispatchers.IO) {
            try {
                ensureChatSubscriptionRunning()
                val headers = listOf(
                    NoiseHeader("x-request-id", UUID.randomUUID().toString()),
                    NoiseHeader("x-app-id", "musegadget"),
                )
                val body = JSONObject()
                    .put("widget_id", widgetId)
                    .put("base_version", baseVersion)
                    .put("mutation_id", UUID.randomUUID().toString())
                    .put("state", JSONObject().put("selectedText", label))
                    .toString()
                    .toByteArray(Charsets.UTF_8)
                val existing = activeReusableLink()
                val status = if (existing != null) {
                    existing.request("POST", "/widgets/state", body = body, headers = headers).first
                } else {
                    val targetVmId = _uiState.value.connectedVmId
                        ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                    store.withCallSession(targetVmId) { link ->
                        link.request("POST", "/widgets/state", body = body, headers = headers).first
                    }
                }
                Log.i(TAG, "[Widget] remote state sync HTTP $status (best effort)")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Log.w(TAG, "[Widget] remote state sync failed (best effort): ${err.javaClass.simpleName}")
            }
        }
    }

    /** 停止官方常驻长连接与实时聊天订阅。 */
    /**
     * 立即中断退避等待（例如刚开启/切换代理或网络恢复后），重新建立官方加密通道。
     */
    fun forceReconnect() {
        if (store.loadPairing() == null) return
        Log.i(TAG, "[Link] forceReconnect requested by user or network change")
        stopLink(keepNetworkWatcher = true, preserveWakeState = true)
        ensureLinkRunning()
    }

    /**
     * 用户主动点击「唤醒 Muse / 立即重连」：
     * 先经由可观测唤醒控制器探测并主动唤醒云端实例（命中 401 时自动刷新 Token 打破死锁），
     * 再在不粗暴打断正常握手的前提下按需拉起或加速重连。
     */
    fun wakeCloudVmAndReconnect() {
        if (store.loadPairing() == null) return
        Log.i(TAG, "[Link] wakeCloudVmAndReconnect requested by user")
        scope.launch {
            val outcome = vmWakeController.requestWake(WakeTrigger.USER_MANUAL)
            if (isChannelOnline()) return@launch
            when (outcome.phase) {
                WakePhase.COOLDOWN,
                WakePhase.AUTH_EXPIRED,
                WakePhase.VM_UNAVAILABLE,
                -> return@launch
                WakePhase.WAKING,
                WakePhase.SLEEPING_MANUAL_WAKE,
                WakePhase.NETWORK_ERROR,
                WakePhase.IDLE,
                WakePhase.CHECKING,
                -> {
                    if (gadgetService?.isRunning != true || gadgetServiceJob?.isActive != true) {
                        ensureLinkRunning()
                    } else if (isInWaitingBackoff) {
                        stopLink(keepNetworkWatcher = true, preserveWakeState = true)
                        ensureLinkRunning()
                    }
                }
            }
        }
    }

    private fun isChannelOnline(): Boolean =
        gadgetService?.session?.isReadyAndOpen == true

    private fun resolveActiveWakeLinkStatus(nowMs: Long = System.currentTimeMillis()): String? {
        val wakeState = vmWakeController.state.value
        return when (wakeState.phase) {
            WakePhase.IDLE -> null
            WakePhase.WAKING -> if (wakeState.isWakingActive(nowMs)) wakeState.formatStatusMessage(nowMs) else null
            WakePhase.COOLDOWN -> if (wakeState.remainingCooldownSec(nowMs) > 0) wakeState.formatStatusMessage(nowMs) else null
            WakePhase.CHECKING,
            WakePhase.SLEEPING_MANUAL_WAKE,
            WakePhase.NETWORK_ERROR,
            WakePhase.AUTH_EXPIRED,
            WakePhase.VM_UNAVAILABLE,
            -> wakeState.formatStatusMessage(nowMs).takeIf { it.isNotBlank() }
        }
    }

    private fun applyWakeStateToUi(wakeState: CloudVmWakeState) {
        val nowMs = System.currentTimeMillis()
        val formattedMessage = wakeState.formatStatusMessage(nowMs)
        val cooldownSec = wakeState.remainingCooldownSec(nowMs)
        val chipLabel = wakeState.formatShortChip(nowMs)
        val current = _uiState.value
        val online = isChannelOnline()

        // 苏醒中驱动官方动态形象播放 WAKING 短片；离开苏醒态且未处于云端忙态时恢复待机。
        if (!online && wakeState.isWakingActive(nowMs)) {
            MuseAvatarRepository.updateLiveActivity(
                activityCode = null,
                activityText = "云端苏醒中",
                isBusy = false,
                isWaking = true,
            )
        } else if (MuseAvatarRepository.liveActivity.value.isWaking) {
            MuseAvatarRepository.resetLiveActivity()
        }

        val updatedLinkStatus = if (!online && wakeState.phase != WakePhase.IDLE && formattedMessage.isNotBlank()) {
            formattedMessage
        } else {
            current.linkStatus
        }
        _uiState.value = current.copy(
            linkStatus = updatedLinkStatus,
            wakePhase = wakeState.phase,
            wakeStatusMessage = formattedMessage,
            wakeChipLabel = if (online) null else chipLabel,
            wakeCooldownSeconds = cooldownSec,
            wakeVmSuspended = !online && wakeState.vmSuspended,
            wakeDiagnosticTrace = if (online) "" else wakeState.diagnosticTrace,
        )
    }

    private fun triggerGentleWakeReconnect(reason: String) {
        if (store.loadPairing() == null) return
        if (isChannelOnline()) return
        if (!isInWaitingBackoff) return
        Log.i(TAG, "[Link] gentle wake reconnect triggered reason=$reason")
        stopLink(keepNetworkWatcher = true, preserveWakeState = true)
        ensureLinkRunning()
    }

    private fun registerNetworkWatcherIfNeeded() {
        if (networkCallbackRegistered) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(defaultNetworkCallback)
            networkCallbackRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "[Link] registerDefaultNetworkCallback failed: ${err.message}")
        }
    }

    private fun unregisterNetworkWatcher() {
        networkReconnectJob?.cancel()
        networkReconnectJob = null
        if (!networkCallbackRegistered) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(defaultNetworkCallback) }
        networkCallbackRegistered = false
    }

    private fun scheduleNetworkTriggeredReconnect(trigger: String) {
        if (store.loadPairing() == null) return
        // 仅在已经进入退避等待且主通道未就绪时才打断等待，绝不打断正在握手中的 Connecting 过程。
        if (!isInWaitingBackoff) return
        if (_uiState.value.connectedVmId != null && gadgetService?.session?.isReadyAndOpen == true) return
        networkReconnectJob?.cancel()
        networkReconnectJob = scope.launch {
            delay(1_200L)
            if (store.loadPairing() != null &&
                isInWaitingBackoff &&
                (_uiState.value.connectedVmId == null || gadgetService?.session?.isReadyAndOpen != true)
            ) {
                Log.i(TAG, "[Link] triggering fast reconnect on $trigger")
                stopLink(keepNetworkWatcher = true)
                ensureLinkRunning()
            }
        }
    }

    fun stopLink(
        keepNetworkWatcher: Boolean = false,
        forCapabilitySync: Boolean = false,
        preserveWakeState: Boolean = false,
    ) {
        if (!keepNetworkWatcher) {
            unregisterNetworkWatcher()
        }
        if (!preserveWakeState) {
            vmWakeController.reset()
        }
        if (!forCapabilitySync) {
            capabilitySyncJob?.cancel()
            capabilitySyncJob = null
            pendingCapabilitySync = false
            activeLinkFingerprint = null
        }
        chatSubJob?.cancel()
        chatSubJob = null
        activeChatLink = null
        resetTurnState()
        gadgetService?.stop()
        gadgetService = null
        gadgetServiceJob?.cancel()
        gadgetServiceJob = null
        val wakeStatus = if (preserveWakeState) resolveActiveWakeLinkStatus() else null
        _uiState.value = _uiState.value.copy(
            connectedVmId = null,
            linkStatus = when {
                forCapabilitySync -> "正在刷新官方通道工具清单..."
                wakeStatus != null -> wakeStatus
                store.loadPairing() != null -> "已断开"
                else -> "未配对"
            },
            toolSyncStatus = if (forCapabilitySync) {
                MuseToolSyncStatus.SYNCING
            } else {
                MuseToolSyncStatus.IDLE_OFFLINE
            },
        )
    }

    fun isMuted(): Boolean = micMuted.get()

    fun setMuted(muted: Boolean) {
        micMuted.set(muted)
    }

    fun isVoiceCallActive(): Boolean = voiceCallJob?.isActive == true

    /**
     * 发起与云端 Muse 的纯粹官方原生双向实时语音通话（零自造开场白、完整音频诊断遥测）。
     *
     * @param onReady 通话媒体通道已就绪，可立即开口对话
     * @param onTranscript 实时字幕回调（role = "assistant"，text = 当前最新回复内容）
     * @param onEnded 通话结束回调（携带结束原因或错误提示）
     */
    fun startVoiceCall(
        onSessionConnected: () -> Unit = {},
        onReady: () -> Unit = {},
        onTranscript: (role: String, text: String) -> Unit = { _, _ -> },
        onAudioLevel: (level: Float, speaking: Boolean) -> Unit = { _, _ -> },
        onEnded: (reason: String) -> Unit = {},
    ): Result<Unit> {
        val pairing = store.loadPairing()
            ?: return Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对，无法发起官方语音通话"))

        stopVoiceCall("replaced")
        val generation = voiceCallGeneration.incrementAndGet()
        micMuted.set(false)
        _uiState.value = _uiState.value.copy(isVoiceCallActive = true)

        voiceCallJob = scope.launch {
            var endReason = "ended"
            val transcriptBuilder = StringBuilder()
            var lastLevelEmitMs = 0L
            var lastLevelLogMs = 0L
            var lastSpeakingState = false
            val audioChunkCount = AtomicInteger(0)
            try {
                val targetVmId = _uiState.value.connectedVmId ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                Log.i(TAG, "[VoiceCall] starting official voice call, vmId=$targetVmId")
                onTranscript("assistant", "正在建立 Muse 官方加密语音通道...")

                endReason = store.withCallSession(targetVmId) { link ->
                    // 等 Noise XX 握手完成后再切入通话音频模式，彻底避免 5 秒握手空窗被 Android 自动踢回 MODE_NORMAL
                    onSessionConnected()
                    // 使用官方 SDK 原生音频引擎 + 轻量诊断包装器，精确观测下行 PCM 帧数与上行 MicStats
                    AndroidMic24kCapture(
                        audioSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    ).use { mic ->
                        AndroidPcm24kTrack(
                            queueFrames = 32,
                            usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        ).use { speaker ->
                            val diagSink = DiagnosticVoicePcmSink(speaker, TAG)
                            // 官方通话上行：24k 帧先降采样给本地声纹门控，验证通过的 16k 音频再升采样回 24k。
                            // 门控未启用时保持原始 24k 帧直通；静音期间只发静音帧，绝不把原始人声送给云端。
                            val gatedMic = VoiceprintGatedMicSource(mic) { micMuted.get() }
                            val voiceGate = OnDeviceVoiceprintEngine.getInstance(appContext)
                                .createCallVoiceGate { gated16k -> gatedMic.acceptGatedPcm(gated16k) }
                            gatedMic.attachGate(voiceGate)
                            Log.i(TAG, "[VoiceCall] voiceprint gate=${if (voiceGate != null) "active" else "passthrough"}")
                            val powerManager = appContext.getSystemService(PowerManager::class.java)
                            @Suppress("DEPRECATION")
                            val wakeLock = powerManager?.newWakeLock(
                                PowerManager.PARTIAL_WAKE_LOCK,
                                "Nexus:MuseVoiceCall",
                            )
                            wakeLock?.acquire(10 * 60 * 1000L + 30_000L)
                            val call = RealtimeVoiceCall(
                                session = link,
                                deviceId = link.device.nodeId,
                                threadId = null,
                                screen = false,
                                halfDuplex = false,
                                idleTimeoutSec = 120.0,
                                overallTimeoutSec = 600.0,
                                overallGraceSec = 30.0,
                                collectMicStats = true,
                                timezone = TimeZone.getDefault().id,
                                onEvent = { ev ->
                                    when (ev) {
                                        is VoiceCallEvent.Ready -> {
                                            Log.i(TAG, "[VoiceCall] READY")
                                            onReady()
                                            onTranscript("assistant", "已接通 Muse 官方语音，可以直接开口说话")
                                        }
                                        is VoiceCallEvent.ResponseStarted -> {
                                            Log.i(TAG, "[VoiceCall] ResponseStarted id=${ev.responseId}")
                                            transcriptBuilder.clear()
                                        }
                                        is VoiceCallEvent.AudioChunk -> {
                                            val n = audioChunkCount.incrementAndGet()
                                            if (n == 1 || n % 50 == 0) {
                                                Log.i(TAG, "[VoiceCall] AudioChunk #$n responseId=${ev.responseId} pcmBytes=${ev.pcm.size} offset=${ev.offset}")
                                            }
                                        }
                                        is VoiceCallEvent.TranscriptDelta -> {
                                            if (transcriptBuilder.isEmpty()) {
                                                Log.i(TAG, "[VoiceCall] first TranscriptDelta id=${ev.responseId} text=${ev.text.take(40)}")
                                            }
                                            transcriptBuilder.append(ev.text)
                                            onTranscript("assistant", transcriptBuilder.toString())
                                        }
                                        is VoiceCallEvent.TranscriptDone -> {
                                            val full = ev.text.ifBlank { transcriptBuilder.toString() }
                                            Log.i(TAG, "[VoiceCall] TranscriptDone len=${full.length} text=${full.take(60)}")
                                            if (full.isNotBlank()) {
                                                onTranscript("assistant", full)
                                            }
                                            transcriptBuilder.clear()
                                        }
                                        is VoiceCallEvent.ResponseDone -> {
                                            Log.i(TAG, "[VoiceCall] ResponseDone id=${ev.responseId} status=${ev.status}")
                                        }
                                        is VoiceCallEvent.InputSuppressed -> {
                                            Log.w(TAG, "[VoiceCall] InputSuppressed")
                                        }
                                        is VoiceCallEvent.PlaybackFlushed -> {
                                            Log.i(TAG, "[VoiceCall] PlaybackFlushed ids=${ev.responseIds}")
                                        }
                                        is VoiceCallEvent.WorkingChanged -> {
                                            Log.d(TAG, "[VoiceCall] WorkingChanged working=${ev.working}")
                                        }
                                        is VoiceCallEvent.AudioLevel -> {
                                            val (rms, speaking) = ev
                                            val now = System.currentTimeMillis()
                                            if (now - lastLevelLogMs >= 2_500L) {
                                                lastLevelLogMs = now
                                                Log.d(TAG, "[VoiceCall] AudioLevel micRms=$rms speaking=$speaking sinkFrames=${diagSink.totalFrames.get()} chunks=${audioChunkCount.get()}")
                                            }
                                            if (speaking != lastSpeakingState || now - lastLevelEmitMs >= 85L) {
                                                lastLevelEmitMs = now
                                                lastSpeakingState = speaking
                                                val normalized = (rms / 4200f).coerceIn(0f, 1f)
                                                onAudioLevel(normalized, speaking)
                                            }
                                        }
                                    }
                                },
                            )
                            if (generation != voiceCallGeneration.get()) {
                                runCatching { call.requestHangup("replaced") }
                                throw CancellationException("voice call superseded")
                            }
                            activeCall = call
                            try {
                                call.run(gatedMic, diagSink).also { r ->
                                    val stats = call.micStats
                                    Log.i(
                                        TAG,
                                        "[VoiceCall] finished reason=$r chunks=${audioChunkCount.get()} " +
                                            "sinkFrames=${diagSink.totalFrames.get()} audibleFrames=${diagSink.audibleFrames.get()} " +
                                            "droppedBytes=${speaker.droppedBytes} advisoryErr=${call.advisoryErrorCount} " +
                                            "micSent=${String.format("%.2f", stats?.sentSeconds ?: 0.0)}s micMuted=${String.format("%.2f", stats?.mutedSeconds ?: 0.0)}s " +
                                            "micGated=${String.format("%.2f", stats?.gatedSeconds ?: 0.0)}s belowThresh=${stats?.belowThresholdFrames ?: 0L}"
                                    )
                                }
                            } finally {
                                if (generation == voiceCallGeneration.get()) activeCall = null
                                runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
                                runCatching { voiceGate?.close() }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                endReason = "user_hangup"
                Log.i(TAG, "[VoiceCall] cancelled by user")
                throw ce
            } catch (err: Throwable) {
                endReason = "通话异常(${err.javaClass.simpleName})：${err.message ?: "未知错误"}"
                Log.e(TAG, "[VoiceCall] failed: $endReason", err)
                onTranscript("assistant", endReason)
            } finally {
                if (generation == voiceCallGeneration.get()) {
                    activeCall = null
                    Log.i(TAG, "[VoiceCall] ended, reason=$endReason")
                    _uiState.value = _uiState.value.copy(
                        isVoiceCallActive = false,
                        lastCallNote = "上次官方通话结束原因：$endReason",
                    )
                    onEnded(endReason)
                } else {
                    Log.i(TAG, "[VoiceCall] stale session ended, reason=$endReason")
                }
            }
        }
        return Result.success(Unit)
    }

    /**
     * 发起与云端 Muse 的官方 H.264 实时视频通话（SRTP 双向语音 + 下行 H.264 实时形象流）。
     * 同样接入端侧声纹门控与独立会话连接，通话中可随时通过主通道 `sendImage` 拍照发图。
     */
    fun startVideoCall(
        onSessionConnected: () -> Unit = {},
        onConnected: (transport: String) -> Unit = {},
        onVideoFrame: (width: Int, height: Int) -> Unit = { _, _ -> },
        onStatusNote: (text: String) -> Unit = {},
        onAudioLevel: (level: Float, speaking: Boolean) -> Unit = { _, _ -> },
        onEnded: (reason: String) -> Unit = {},
    ): Result<Unit> {
        val pairing = store.loadPairing()
            ?: return Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对，无法发起官方视频通话"))

        stopVoiceCall("replaced")
        val generation = voiceCallGeneration.incrementAndGet()
        micMuted.set(false)
        _uiState.value = _uiState.value.copy(isVoiceCallActive = true)

        voiceCallJob = scope.launch {
            var endReason = "ended"
            var lastLevelEmitMs = 0L
            var lastSpeakingState = false
            try {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                Log.i(TAG, "[VideoCall] starting official realtime video call, vmId=$targetVmId")
                onStatusNote("正在建立 Muse 官方实时视频通道...")

                endReason = store.withCallSession(targetVmId) { link ->
                    onSessionConnected()
                    val videoSink = MuseVideoCallBridge.prepareDecoderForCall()
                    AndroidMic24kCapture(
                        audioSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    ).use { mic ->
                        AndroidPcm24kTrack(
                            queueFrames = 32,
                            usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        ).use { speaker ->
                            val diagSink = DiagnosticVoicePcmSink(speaker, "$TAG-Video")
                            val gatedMic = VoiceprintGatedMicSource(mic) { micMuted.get() }
                            val voiceGate = OnDeviceVoiceprintEngine.getInstance(appContext)
                                .createCallVoiceGate { gated16k -> gatedMic.acceptGatedPcm(gated16k) }
                            gatedMic.attachGate(voiceGate)

                            val powerManager = appContext.getSystemService(PowerManager::class.java)
                            @Suppress("DEPRECATION")
                            val wakeLock = powerManager?.newWakeLock(
                                PowerManager.PARTIAL_WAKE_LOCK,
                                "Nexus:MuseVideoCall",
                            )
                            wakeLock?.acquire(10 * 60 * 1000L + 30_000L)

                            val call = RealtimeVideoCall(
                                session = link,
                                deviceId = link.device.nodeId,
                                videoSink = videoSink,
                                threadId = null,
                                halfDuplex = false,
                                idleTimeoutSec = 120.0,
                                overallTimeoutSec = 600.0,
                                overallGraceSec = 30.0,
                                onEvent = { ev ->
                                    when (ev) {
                                        is VideoCallEvent.Connected -> {
                                            Log.i(TAG, "[VideoCall] Connected transport=${ev.transport}")
                                            onConnected(ev.transport)
                                        }
                                        is VideoCallEvent.VideoFrame -> {
                                            onVideoFrame(ev.width, ev.height)
                                        }
                                        is VideoCallEvent.AudioLevel -> {
                                            val now = System.currentTimeMillis()
                                            if (ev.speaking != lastSpeakingState || now - lastLevelEmitMs >= 85L) {
                                                lastLevelEmitMs = now
                                                lastSpeakingState = ev.speaking
                                                val normalized = (ev.micRms / 4200f).coerceIn(0f, 1f)
                                                onAudioLevel(normalized, ev.speaking)
                                            }
                                        }
                                    }
                                },
                            )
                            if (generation != voiceCallGeneration.get()) {
                                runCatching { call.requestHangup("replaced") }
                                throw CancellationException("video call superseded")
                            }
                            activeCall = call
                            MuseVideoCallBridge.bindKeyframeRequester {
                                runCatching { call.requestKeyframe() }
                            }
                            try {
                                call.run(gatedMic, diagSink).also { r ->
                                    val summary = runCatching { call.summary() }.getOrNull()
                                    Log.i(
                                        TAG,
                                        "[VideoCall] finished reason=$r frames=${summary?.frames ?: call.videoFrames} " +
                                            "size=${summary?.size} fps=${summary?.fps} transport=${summary?.transport} " +
                                            "droppedVideo=${summary?.videoDropped} droppedAudio=${call.playbackDropped}",
                                    )
                                }
                            } finally {
                                MuseVideoCallBridge.bindKeyframeRequester(null)
                                if (generation == voiceCallGeneration.get()) activeCall = null
                                runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
                                runCatching { voiceGate?.close() }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                endReason = "user_hangup"
                Log.i(TAG, "[VideoCall] cancelled by user")
                throw ce
            } catch (err: Throwable) {
                endReason = "视频通话异常(${err.javaClass.simpleName})：${err.message ?: "未知错误"}"
                Log.e(TAG, "[VideoCall] failed: $endReason", err)
                onStatusNote(endReason)
            } finally {
                if (generation == voiceCallGeneration.get()) {
                    activeCall = null
                    Log.i(TAG, "[VideoCall] ended, reason=$endReason")
                    _uiState.value = _uiState.value.copy(
                        isVoiceCallActive = false,
                        lastCallNote = "上次官方视频通话结束原因：$endReason",
                    )
                    onEnded(endReason)
                } else {
                    Log.i(TAG, "[VideoCall] stale video session ended, reason=$endReason")
                }
            }
        }
        return Result.success(Unit)
    }

    /** 主动挂断当前进行中的官方原生语音或视频通话。 */
    fun stopVoiceCall(reason: String = "user_hangup") {
        voiceCallGeneration.incrementAndGet()
        runCatching { activeCall?.requestHangup(reason) }
        activeCall = null
        voiceCallJob?.cancel()
        voiceCallJob = null
        _uiState.value = _uiState.value.copy(isVoiceCallActive = false)
    }

    /**
     * 离线发送消息前的按需唤醒与就绪等待：
     * 若主通道未在线，自动触发一次按需云端唤醒；确认进入苏醒态后等待云端开机并自动复连主通道，
     * 醒来立刻放行发送；若已实锤网络故障、凭据失效或限流冷却，则立即抛出清晰原因，不白等。
     */
    private suspend fun prepareLinkForOfflineSend(): LinkSession? {
        activeReusableLink()?.let { return it }
        ensureLinkRunning()
        val wakeState = vmWakeController.requestWake(WakeTrigger.OFFLINE_SEND)
        if (wakeState.phase == WakePhase.WAKING && isInWaitingBackoff) {
            triggerGentleWakeReconnect("offline_send_wake_accepted")
        }
        when (val waitResult = vmWakeController.awaitReadyIfWaking()) {
            is MuseVmWakeController.WakeWaitOutcome.Online -> return activeReusableLink()
            is MuseVmWakeController.WakeWaitOutcome.Failed -> throw IllegalStateException(waitResult.reason)
            is MuseVmWakeController.WakeWaitOutcome.TimedOut -> return activeReusableLink()
        }
    }

    /**
     * 通过官方 Noise XX 加密通道非阻塞发送文字消息（复用于常驻 `activeChatLink`），
     * 回复由 `/chat/subscribe` 常驻流实时推送，彻底支持连续多条发送、云端合并阅读。
     */
    suspend fun sendTextChatNonBlocking(messageText: String): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmed = messageText.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("消息内容不能为空"))
        }
        // 仅普通用户文字消息走这里；是否附带手机状态由独立开关和逐项授权共同决定。
        val outgoingText = DeviceStatusPermissions.prefixForTextMessage(appContext, trimmed)
        val pairing = store.loadPairing()
            ?: return@withContext Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对，请先在「设置 → 连接与配对」完成配对"))

        ensureChatSubscriptionRunning()
        runCatching {
            val existing = prepareLinkForOfflineSend()
            val receipt = if (existing != null) {
                existing.sendChat(outgoingText)
            } else {
                val freshPairing = store.loadPairing() ?: pairing
                val targetVmId = _uiState.value.connectedVmId
                    ?: lastKnownVmId
                    ?: resolveVmId(freshPairing.accessToken, freshPairing.apiUrlV2, freshPairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.sendChat(outgoingText)
                }
            }
            publishTurnState(turnTracker.onReceiptAccepted(receipt))
            Unit
        }
    }

    /**
     * 通过官方 Noise XX 加密通道非阻塞发送 WAV 语音消息，回复由 `/chat/subscribe` 实时流式推送。
     */
    suspend fun sendVoiceChatNonBlocking(wavBytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        if (wavBytes.size <= 44) {
            return@withContext Result.failure(IllegalArgumentException("录音时间过短"))
        }
        val pairing = store.loadPairing()
            ?: return@withContext Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对"))

        ensureChatSubscriptionRunning()
        runCatching {
            val existing = prepareLinkForOfflineSend()
            val receipt = if (existing != null) {
                existing.sendVoice(wavBytes = wavBytes, voice = true)
            } else {
                val freshPairing = store.loadPairing() ?: pairing
                val targetVmId = _uiState.value.connectedVmId
                    ?: lastKnownVmId
                    ?: resolveVmId(freshPairing.accessToken, freshPairing.apiUrlV2, freshPairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.sendVoice(wavBytes = wavBytes, voice = true)
                }
            }
            publishTurnState(turnTracker.onReceiptAccepted(receipt))
            Unit
        }
    }

    /**
     * 通过官方通道发送图片附件。仅接受官方 SDK 支持的四种静态/动图 MIME，单张上限 2 MiB；
     * 这里先做本地校验，避免把超限数据编码成庞大的 Base64 请求后才在云端失败。
     */
    suspend fun sendImageChatNonBlocking(
        imageBytes: ByteArray,
        mimeType: String,
        fileName: String,
        caption: String = "",
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val allowed = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
        if (mimeType.lowercase() !in allowed) {
            return@withContext Result.failure(IllegalArgumentException("仅支持 JPG、PNG、GIF、WebP 图片"))
        }
        if (imageBytes.isEmpty() || imageBytes.size > 2 * 1024 * 1024) {
            return@withContext Result.failure(IllegalArgumentException("图片需小于 2 MB，请压缩或裁剪后重试"))
        }
        val pairing = store.loadPairing()
            ?: return@withContext Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对"))

        ensureLinkRunning()
        ensureChatSubscriptionRunning()
        runCatching {
            val existing = prepareLinkForOfflineSend()
            val receipt = if (existing != null) {
                existing.sendImage(imageBytes, mimeType, null, caption, fileName, false)
            } else {
                val freshPairing = store.loadPairing() ?: pairing
                val targetVmId = _uiState.value.connectedVmId
                    ?: lastKnownVmId
                    ?: resolveVmId(freshPairing.accessToken, freshPairing.apiUrlV2, freshPairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.sendImage(imageBytes, mimeType, null, caption, fileName, false)
                }
            }
            publishTurnState(turnTracker.onReceiptAccepted(receipt))
            Unit
        }
    }

    /**
     * 调用官方 `streamTts(messageId)` 为指定云端消息拉取官方原声 MP3 音频并缓存到 [targetFile]。
     * 注意：Muse 官方协议该接口参数为云端回复的 `messageId`（非原始文本）。
     */
    suspend fun synthesizeReplySpeech(
        cloudMessageId: String,
        targetFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        val msgId = cloudMessageId.trim()
        if (msgId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("该消息缺少云端消息 ID，暂不支持官方原声朗读"))
        }
        val pairing = store.loadPairing()
            ?: return@withContext Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对"))

        runCatching {
            targetFile.parentFile?.mkdirs()
            val out = java.io.ByteArrayOutputStream()
            val existing = activeReusableLink()
            if (existing != null) {
                existing.streamTts(msgId) { chunk ->
                    if (chunk.isNotEmpty()) out.write(chunk)
                }
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.streamTts(msgId) { chunk ->
                        if (chunk.isNotEmpty()) out.write(chunk)
                    }
                }
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) {
                throw IllegalStateException("云端未返回原声语音流")
            }
            targetFile.writeBytes(bytes)
            targetFile
        }
    }

    /**
     * 将白名单通知或快递取件码通过 Muse 官方加密通道异步串行转发给云端 Muse。
     * 所有敏感验证码在进入本方法前已由 PrivacyRedactor 拦截。
     */
    fun forwardNotificationToMuse(
        messageText: String,
        onResult: (ok: Boolean, errorReason: String?) -> Unit = { _, _ -> },
    ) {
        // 调用方是系统通知回调链：连配对读取、拉起连接与订阅都不能在其线程同步执行。
        scope.launch {
            notifForwardMutex.withLock {
                val pairing = store.loadPairing()
                if (pairing == null) {
                    onResult(false, "尚未完成 Muse 官方配对")
                    return@withLock
                }
                ensureLinkRunning()
                ensureChatSubscriptionRunning()
                runCatching {
                    val existing = activeReusableLink()
                    val receipt = if (existing != null) {
                        existing.sendChat(messageText)
                    } else {
                        val targetVmId = _uiState.value.connectedVmId
                            ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                        store.withCallSession(targetVmId) { link ->
                            link.sendChat(messageText)
                        }
                    }
                    publishTurnState(turnTracker.onReceiptAccepted(receipt))
                    // 通知转发与拦截明细已统一归口至「设置 → 通知转发 → 转发记录」，不再往「动态」页重复刷屏。
                    Log.i(TAG, "Notification submitted to Muse channel len=${messageText.length}")
                    true
                }.onSuccess {
                    onResult(true, null)
                }.onFailure { err ->
                    val detail = err.message?.trim().orEmpty().ifBlank { err.javaClass.simpleName }.take(64)
                    Log.w(TAG, "Failed to forward notification to Muse: $detail")
                    onResult(false, "云端发送失败：$detail")
                }
            }
        }
    }

    private suspend fun resolveVmId(accessToken: String, apiUrlV2: String, preferredVmId: String?): String =
        withContext(Dispatchers.IO) {
            val (vms, status) = MuseApi.fetchVmsWithStatus(accessToken, ServerHosts.apiRoot(apiUrlV2))
            if (status != 200) {
                throw IllegalStateException("查询云端 Muse VM 失败（HTTP $status），请检查网络或代理")
            }
            val selected = MuseApi.selectVm(vms, preferredVmId)
                ?: throw IllegalStateException("当前账号下未找到可用的云端 Muse 容器")
            MuseApi.vmSessionId(selected)
        }

    private fun handleServiceEvent(event: ServiceEvent) {
        Log.i(TAG, "[ServiceEvent] $event")
        var shouldTriggerPostRegisterSync = false
        var shouldNotifyRegistered = false
        var shouldTriggerAutoWake = false
        var waitingDelayToAccelerate: Long? = null
        val current = _uiState.value
        _uiState.value = when (event) {
            is ServiceEvent.Unpaired -> {
                lastDisconnectReason = null
                lastKnownVmId = null
                vmWakeController.reset()
                capabilitySyncJob?.cancel()
                capabilitySyncJob = null
                pendingCapabilitySync = false
                activeLinkFingerprint = null
                current.copy(
                    isPaired = false,
                    connectedVmId = null,
                    linkStatus = "未配对",
                    toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE,
                )
            }
            is ServiceEvent.SdkTokenChanged -> current.copy(
                linkStatus = "SDK Token 已变更，请重新配对",
                toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE,
            )
            is ServiceEvent.TokenRefused -> {
                lastDisconnectReason = "配对凭据被云端拒绝（可能需要重新蓝牙配对）"
                current.copy(
                    connectedVmId = null,
                    linkStatus = "配对凭据已失效，请重新蓝牙配对",
                    toolSyncStatus = MuseToolSyncStatus.IDLE_OFFLINE,
                )
            }
            is ServiceEvent.Connecting -> {
                isInWaitingBackoff = false
                if (event.vmId.isNotBlank()) {
                    lastKnownVmId = event.vmId
                }
                // 握手阶段尚未注册成功，不提前写入 connectedVmId，避免顶栏与重连按钮闪跳误判在线。
                val wakeStatus = resolveActiveWakeLinkStatus()
                current.copy(
                    connectedVmId = null,
                    linkStatus = wakeStatus ?: "正在连接云端 Muse 实例...",
                )
            }
            is ServiceEvent.Registered -> {
                isInWaitingBackoff = false
                lastDisconnectReason = null
                lastKnownVmId = event.vmId
                shouldNotifyRegistered = true
                DynamicIslandController.updateOnlineStatus(true)
                ensureChatSubscriptionRunning(forceRestart = true)
                gadgetService?.session?.let { activeLink ->
                    val ownerKey = MuseAvatarRepository.buildOwnerKey(
                        nodeId = store.loadPairing()?.nodeId.orEmpty(),
                        vmId = event.vmId,
                    )
                    MuseAvatarRepository.syncFromSession(appContext, activeLink, ownerKey)
                }
                val safeName = event.museName?.ifBlank { "Muse" } ?: "Muse"
                val latestFingerprint = currentCapabilityFingerprint()
                val isSynced = activeLinkFingerprint == latestFingerprint && !pendingCapabilitySync
                if (!isSynced) {
                    shouldTriggerPostRegisterSync = true
                }
                current.copy(
                    connectedVmId = event.vmId,
                    museName = safeName,
                    linkStatus = "已直连云端 $safeName（官方加密通道在线）",
                    toolSyncStatus = if (isSynced) MuseToolSyncStatus.SYNCED else current.toolSyncStatus,
                    lastToolSyncTimeLabel = if (isSynced) formatSyncClock() else current.lastToolSyncTimeLabel,
                    wakePhase = WakePhase.IDLE,
                    wakeStatusMessage = "",
                    wakeChipLabel = null,
                    wakeCooldownSeconds = 0,
                    wakeVmSuspended = false,
                    wakeDiagnosticTrace = "",
                )
            }
            is ServiceEvent.Disconnected -> {
                isInWaitingBackoff = false
                vmWakeController.onServiceDisconnected()
                DynamicIslandController.updateOnlineStatus(false)
                val friendly = describeLinkOutcome(event.outcome)
                lastDisconnectReason = friendly
                if (event.outcome == jp.nuits.muse.protocol.LinkOutcome.UNREACHABLE) {
                    shouldTriggerAutoWake = true
                }
                val nextSyncStatus = if (pendingCapabilitySync || capabilitySyncJob?.isActive == true) {
                    current.toolSyncStatus
                } else {
                    MuseToolSyncStatus.IDLE_OFFLINE
                }
                val wakeStatus = resolveActiveWakeLinkStatus()
                current.copy(
                    connectedVmId = null,
                    linkStatus = wakeStatus ?: "官方通道已断开（$friendly），自动重连中...",
                    toolSyncStatus = nextSyncStatus,
                )
            }
            is ServiceEvent.CommandsOmitted -> current.copy(
                linkStatus = "在线（部分指令未注册：${event.names.joinToString()}）",
            )
            is ServiceEvent.Waiting -> {
                isInWaitingBackoff = true
                waitingDelayToAccelerate = event.delayMs
                val reasonSuffix = lastDisconnectReason?.let { " · $it" }.orEmpty()
                val nextSyncStatus = if (pendingCapabilitySync || capabilitySyncJob?.isActive == true) {
                    current.toolSyncStatus
                } else {
                    MuseToolSyncStatus.IDLE_OFFLINE
                }
                val wakeStatus = resolveActiveWakeLinkStatus()
                current.copy(
                    connectedVmId = null,
                    linkStatus = wakeStatus ?: "官方通道等待重连（${event.delayMs / 1000}s）$reasonSuffix",
                    toolSyncStatus = nextSyncStatus,
                )
            }
        }
        // 在 _uiState 更新完成后再广播给唤醒控制器，彻底消除 StateFlow 写覆盖与离线发送唤醒竞态。
        if (shouldNotifyRegistered) {
            vmWakeController.onServiceRegistered()
        }
        if (shouldTriggerAutoWake) {
            scope.launch {
                vmWakeController.requestWake(WakeTrigger.AUTO_UNREACHABLE)
            }
        }
        waitingDelayToAccelerate?.let { delayMs ->
            vmWakeController.onServiceWaiting(delayMs)
        }
        if (shouldTriggerPostRegisterSync) {
            handleCapabilityChange(immediate = false, forceResync = false)
        }
    }

    private fun describeLinkOutcome(outcome: jp.nuits.muse.protocol.LinkOutcome): String = when (outcome) {
        jp.nuits.muse.protocol.LinkOutcome.UNREACHABLE -> "云端不可达或代理节点异常"
        jp.nuits.muse.protocol.LinkOutcome.AUTH_REJECTED -> "认证被拒，请检查凭据或重新配对"
        jp.nuits.muse.protocol.LinkOutcome.FORBIDDEN -> "无访问权限，请检查账号或重新配对"
        jp.nuits.muse.protocol.LinkOutcome.UNPAIRED -> "云端已解除此设备配对"
        jp.nuits.muse.protocol.LinkOutcome.CLOSED -> "连接被远端关闭"
        jp.nuits.muse.protocol.LinkOutcome.STOPPED -> "连接已停止"
    }

    /**
     * 工具执行层二次硬拦截：
     * 哪怕处于防抖同步窗口期、通话延迟同步期，或云端缓存旧指令强行调用，仍第一时间拦截并留痕。
     */
    private suspend fun executeGuardedTool(toolId: String, block: suspend () -> JSONObject): JSONObject {
        if (toolId !in effectiveAuthorizedTools()) {
            val displayName = MuseToolCatalog.tools.firstOrNull { it.id == toolId }?.name ?: toolId
            Log.w(TAG, "[ToolGate] rejected disabled tool=$toolId")
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已拦截未授权工具：$displayName",
                detail = "$toolId 当前处于关闭状态，已拒绝云端调用",
                accentHex = 0xFFFBBF24L,
            )
            return MuseToolPermissionPolicy.buildDisabledPayload(toolId)
        }
        return block()
    }

    /** 向云端 Muse 注册当前已授权的 Nexus 原生设备指令（Commands & device.skills）。 */
    private fun buildDeviceCommands(link: LinkSession): List<Command> {
        val enabledToolIds = effectiveAuthorizedTools()
        fun sdkDescription(toolId: String): String {
            val base = MuseToolCatalog.tools.first { it.id == toolId }.sdkDescription
            if (toolId != "nexus.status") return base
            val allowed = DeviceStatusPermissions.allowed.value
            return if (allowed.isEmpty()) {
                "$base Currently the user has not authorized any status field; the tool returns not_authorized with 未获得任何设备状态授权."
            } else {
                "$base Currently authorized fields only: ${allowed.joinToString(", ") { it.key }}. Never claim values for other fields."
            }
        }
        val ringCmd = Command(
            name = "nexus.ring",
            description = sdkDescription("nexus.ring"),
            optional = mapOf(
                "caller_name" to Parameter(JsonType.STRING, "Caller display name"),
                "mode" to Parameter(JsonType.STRING, "Call mode: normal or alarm_wakeup"),
                "greeting_text" to Parameter(JsonType.STRING, "Reason or greeting displayed on incoming screen"),
            ),
        ) { args ->
            executeGuardedTool("nexus.ring") {
                val fallbackName = _uiState.value.museName?.ifBlank { "Muse" } ?: "Muse"
                val caller = args.optString("caller_name", fallbackName).ifBlank { fallbackName }
                val mode = args.optString("mode", "normal").ifBlank { "normal" }
                val greeting = args.optString("greeting_text", "")
                incomingRingHandler?.invoke(caller, mode, greeting)
                JSONObject().put("status", "ringing")
            }
        }

        val sendVoiceCmd = Command(
            name = "nexus.send_voice",
            description = sdkDescription("nexus.send_voice"),
            optional = mapOf(
                "text" to Parameter(JsonType.STRING, "Transcript for the audio already supplied in audio_base64"),
                "audio_base64" to Parameter(JsonType.STRING, "Base64 MP3/WAV/M4A audio bytes explicitly supplied by the caller"),
            ),
        ) { args ->
            executeGuardedTool("nexus.send_voice") {
                val text = args.optString("text", "").trim()
                val b64 = args.optString("audio_base64", "").trim()
                val bytes = if (b64.isNotBlank()) {
                    runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                } else {
                    null
                }
                if (bytes == null || bytes.isEmpty()) {
                    // 关键约束：没有现成音频时绝不预标记下一条文本，也不猜测云端消息 ID 去请求 streamTts。
                    // 官方原生语音会自带音频附件；缺失音频应让 Muse 如实告知，而不是制造幽灵语音气泡。
                    JSONObject()
                        .put("status", "error")
                        .put("error", "audio_required")
                        .put("message", "No audio data was supplied. This tool does not convert text to speech, does not fetch audio by message_id, and must not be used to pre-mark a future reply. For a spoken reply, use Muse's native voice mode directly; Nexus renders official audio attachments automatically.")
                } else {
                    val id = "mv_${System.currentTimeMillis()}"
                    val file = File(File(appContext.cacheDir, "tts"), "$id.mp3").apply {
                        parentFile?.mkdirs()
                        writeBytes(bytes)
                    }
                    val dur = ChatVoicePlayer.readAudioDurationSec(file)
                    RingChatAndFeedStore.appendMessage(
                        ChatUiMessage(
                            id = id,
                            role = ChatRole.ASSISTANT,
                            text = text.ifBlank { "语音消息" },
                            voiceDurationSec = dur,
                            ttsAudioPath = file.absolutePath,
                            isVoiceMessage = true,
                        )
                    )
                    JSONObject().put("status", "voice_bubble_delivered").put("duration_sec", dur)
                }
            }
        }

        val statusCmd = Command(
            name = "nexus.status",
            description = sdkDescription("nexus.status"),
        ) {
            executeGuardedTool("nexus.status") {
                butlerSkills.readDeviceStatus()
            }
        }

        val alertCmd = Command(
            name = "nexus.alert",
            description = sdkDescription("nexus.alert"),
            required = mapOf(
                "title" to Parameter(JsonType.STRING, "Short alert title"),
                "message" to Parameter(JsonType.STRING, "Alert message text"),
            ),
            optional = mapOf(
                "accent" to Parameter(JsonType.STRING, "Color accent: sky, emerald, amber, or rose"),
                "duration_sec" to Parameter(JsonType.INTEGER, "Display duration in seconds (3..15)"),
            ),
        ) { args ->
            executeGuardedTool("nexus.alert") {
                butlerSkills.showDynamicAlert(
                    title = args.optString("title", "Muse 提醒"),
                    message = args.optString("message", ""),
                    accent = args.optString("accent", "sky"),
                    durationSec = args.optInt("duration_sec", 6),
                )
            }
        }

        val setAlarmCmd = Command(
            name = "nexus.set_alarm",
            description = sdkDescription("nexus.set_alarm"),
            required = mapOf(
                "hour" to Parameter(JsonType.INTEGER, "Hour in 24h format (0..23)"),
                "minute" to Parameter(JsonType.INTEGER, "Minute (0..59)"),
            ),
            optional = mapOf(
                "message" to Parameter(JsonType.STRING, "Alarm label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_alarm") {
                butlerSkills.setSystemAlarm(
                    hour = args.optInt("hour", -1),
                    minute = args.optInt("minute", -1),
                    message = args.optString("message", "Muse 提醒闹钟"),
                )
            }
        }

        val openAppCmd = Command(
            name = "nexus.open_app",
            description = sdkDescription("nexus.open_app"),
            required = mapOf(
                "app" to Parameter(JsonType.STRING, "App name (e.g. 微信, 网易云音乐) or Android package name"),
            ),
        ) { args ->
            executeGuardedTool("nexus.open_app") {
                butlerSkills.openInstalledApp(args.optString("app", ""))
            }
        }

        val clipboardCmd = Command(
            name = "nexus.set_clipboard",
            description = sdkDescription("nexus.set_clipboard"),
            required = mapOf(
                "text" to Parameter(JsonType.STRING, "Text to copy into clipboard"),
            ),
            optional = mapOf(
                "label" to Parameter(JsonType.STRING, "Clipboard label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_clipboard") {
                butlerSkills.setClipboardText(
                    text = args.optString("text", ""),
                    label = args.optString("label", "Nexus"),
                )
            }
        }

        val sendFileCmd = Command(
            name = "nexus.send_file",
            description = sdkDescription("nexus.send_file"),
            required = mapOf(
                "file_name" to Parameter(JsonType.STRING, "Filename with extension"),
            ),
            optional = mapOf(
                "url" to Parameter(JsonType.STRING, "Direct HTTPS download URL"),
                "content_base64" to Parameter(JsonType.STRING, "Inline Base64 content for small files/images"),
                "mime_type" to Parameter(JsonType.STRING, "MIME type such as image/png or application/pdf"),
                "size_bytes" to Parameter(JsonType.INTEGER, "File size in bytes"),
                "caption" to Parameter(JsonType.STRING, "Short note displayed on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.send_file") {
                val seq = fileTransferSeq.incrementAndGet()
                val transferId = "mft_${System.currentTimeMillis()}_$seq"
                val req = IncomingFileRequest(
                    transferId = transferId,
                    fileName = args.optString("file_name", "").trim(),
                    mimeType = args.optString("mime_type", "application/octet-stream").ifBlank { "application/octet-stream" },
                    sizeBytes = args.optLong("size_bytes", 0L).coerceAtLeast(0L),
                    url = args.optString("url", "").trim().ifBlank { null },
                    contentBase64 = args.optString("content_base64", "").trim().ifBlank { null },
                    caption = args.optString("caption", "").trim().ifBlank { null },
                )
                val outcome = incomingFileHandler?.invoke(req) ?: "service_not_ready"
                JSONObject()
                    .put("status", outcome)
                    .put("transfer_id", transferId)
                    .put("file_name", req.fileName)
            }
        }

        val soundPlayCmd = MuseSoundPlayerBridge.buildCommand(appContext, link)

        val vibrateCmd = Command(
            name = "nexus.vibrate",
            description = sdkDescription("nexus.vibrate"),
            optional = mapOf(
                "pattern" to Parameter(JsonType.STRING, "Vibration pattern: tap, double, urgent, or find_phone"),
                "message" to Parameter(JsonType.STRING, "Optional short note displayed on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.vibrate") {
                butlerSkills.vibratePhone(
                    pattern = args.optString("pattern", "double"),
                    message = args.optString("message", ""),
                )
            }
        }

        val setTimerCmd = Command(
            name = "nexus.set_timer",
            description = sdkDescription("nexus.set_timer"),
            required = mapOf(
                "seconds" to Parameter(JsonType.INTEGER, "Countdown duration in seconds (1..86400)"),
            ),
            optional = mapOf(
                "message" to Parameter(JsonType.STRING, "Timer label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_timer") {
                butlerSkills.setSystemTimer(
                    seconds = args.optInt("seconds", -1),
                    message = args.optString("message", "Muse 倒计时"),
                )
            }
        }

        val flashlightCmd = Command(
            name = "nexus.flashlight",
            description = sdkDescription("nexus.flashlight"),
            required = mapOf(
                "action" to Parameter(JsonType.STRING, "Flashlight action: on, off, toggle, or blink"),
            ),
        ) { args ->
            executeGuardedTool("nexus.flashlight") {
                butlerSkills.controlFlashlight(args.optString("action", ""))
            }
        }

        val mediaControlCmd = Command(
            name = "nexus.media_control",
            description = sdkDescription("nexus.media_control"),
            required = mapOf(
                "action" to Parameter(JsonType.STRING, "Media control action: play_pause, play, pause, next, or previous"),
            ),
        ) { args ->
            executeGuardedTool("nexus.media_control") {
                butlerSkills.controlMediaPlayback(args.optString("action", ""))
            }
        }

        val setVolumeCmd = Command(
            name = "nexus.set_volume",
            description = sdkDescription("nexus.set_volume"),
            optional = mapOf(
                "level_percent" to Parameter(JsonType.INTEGER, "Target media volume percent (0..100)"),
                "delta_percent" to Parameter(JsonType.INTEGER, "Relative volume change percent (-100..100)"),
                "mute" to Parameter(JsonType.BOOLEAN, "True to mute media volume, false to restore audible level"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_volume") {
                val level = if (args.has("level_percent") && !args.isNull("level_percent")) args.optInt("level_percent") else null
                val delta = if (args.has("delta_percent") && !args.isNull("delta_percent")) args.optInt("delta_percent") else null
                val mute = if (args.has("mute") && !args.isNull("mute")) args.optBoolean("mute") else null
                butlerSkills.adjustMediaVolume(levelPercent = level, deltaPercent = delta, mute = mute)
            }
        }

        val createEventCmd = Command(
            name = "nexus.create_event",
            description = sdkDescription("nexus.create_event"),
            required = mapOf(
                "title" to Parameter(JsonType.STRING, "Calendar event title"),
                "start_time" to Parameter(JsonType.STRING, "Start time in YYYY-MM-DD HH:mm or ISO-8601 format"),
            ),
            optional = mapOf(
                "duration_minutes" to Parameter(JsonType.INTEGER, "Duration in minutes (5..1440, default 60)"),
                "location" to Parameter(JsonType.STRING, "Optional event location"),
                "description" to Parameter(JsonType.STRING, "Optional event notes"),
            ),
        ) { args ->
            executeGuardedTool("nexus.create_event") {
                val dur = if (args.has("duration_minutes") && !args.isNull("duration_minutes")) {
                    args.optInt("duration_minutes")
                } else {
                    null
                }
                butlerSkills.createCalendarEventDraft(
                    title = args.optString("title", ""),
                    startTime = args.optString("start_time", ""),
                    durationMinutes = dur,
                    location = args.optString("location", ""),
                    description = args.optString("description", ""),
                )
            }
        }

        val openUrlCmd = Command(
            name = "nexus.open_url",
            description = sdkDescription("nexus.open_url"),
            required = mapOf(
                "url" to Parameter(JsonType.STRING, "Validated public https:// URL"),
            ),
            optional = mapOf(
                "title" to Parameter(JsonType.STRING, "Optional short label shown on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.open_url") {
                butlerSkills.openSafeHttpsUrl(
                    url = args.optString("url", ""),
                    title = args.optString("title", ""),
                )
            }
        }

        val navigateCmd = Command(
            name = "nexus.navigate",
            description = sdkDescription("nexus.navigate"),
            optional = mapOf(
                "destination" to Parameter(JsonType.STRING, "Destination name or address"),
                "latitude" to Parameter(JsonType.NUMBER, "Target latitude (-90..90)"),
                "longitude" to Parameter(JsonType.NUMBER, "Target longitude (-180..180)"),
            ),
        ) { args ->
            executeGuardedTool("nexus.navigate") {
                val lat = if (args.has("latitude") && !args.isNull("latitude")) args.optDouble("latitude", Double.NaN).takeIf { it.isFinite() } else null
                val lng = if (args.has("longitude") && !args.isNull("longitude")) args.optDouble("longitude", Double.NaN).takeIf { it.isFinite() } else null
                butlerSkills.openMapNavigation(
                    destination = args.optString("destination", ""),
                    latitude = lat,
                    longitude = lng,
                )
            }
        }

        val allCommands = listOf(
            ringCmd,
            sendVoiceCmd,
            statusCmd,
            alertCmd,
            setAlarmCmd,
            openAppCmd,
            clipboardCmd,
            sendFileCmd,
            soundPlayCmd,
            vibrateCmd,
            setTimerCmd,
            flashlightCmd,
            mediaControlCmd,
            setVolumeCmd,
            createEventCmd,
            openUrlCmd,
            navigateCmd,
        ) + dev.ringagent.app.control.PhoneControlCommandBuilder.buildCommands(
            appContext = appContext,
            sdkDescription = ::sdkDescription,
            executeGuardedTool = ::executeGuardedTool,
        )
        val filtered = allCommands.filter { it.name in enabledToolIds }
        Log.i(TAG, "[ToolSync] registering ${filtered.size}/${allCommands.size} commands: ${filtered.joinToString { it.name }}")
        return filtered
    }

    private fun buildInitialState(): MuseSdkUiState {
        val identity = store.loadOrCreateIdentity()
        val token = store.loadSdkToken()
        val pairing = store.loadPairing()
        return MuseSdkUiState(
            hasSdkToken = !token.isNullOrBlank(),
            sdkTokenHint = if (token.isNullOrBlank()) "" else GadgetStateStore.sdkTokenHint(token),
            isPaired = pairing != null,
            bleName = identity.bleName,
            pairedNodeId = pairing?.nodeId.orEmpty(),
            pairingStatus = if (pairing != null) "已配对（节点：${pairing.nodeId}）" else "尚未完成蓝牙配对",
            linkStatus = if (pairing != null) "已配对，等待连接" else "未配对",
        )
    }

    companion object {
        private const val TAG = "MuseGadget"
        private const val MAX_INBOUND_IMAGE_BYTES = 32L * 1024L * 1024L
        private const val MAX_INBOUND_AUDIO_BYTES = 64L * 1024L * 1024L
        private const val MAX_RECEIPT_ID_LENGTH = 512
        private val fileTransferSeq = java.util.concurrent.atomic.AtomicLong(0L)

        @Volatile
        private var instance: MuseGadgetController? = null

        fun getInstance(context: Context): MuseGadgetController {
            return instance ?: synchronized(this) {
                instance ?: MuseGadgetController(context).also { instance = it }
            }
        }
    }
}

/** 图片流超过本机接收上限时主动中止，避免把异常大文件完整写入磁盘。 */
private class InboundImageTooLargeException : java.io.IOException()
private class InboundAudioTooLargeException : java.io.IOException()
