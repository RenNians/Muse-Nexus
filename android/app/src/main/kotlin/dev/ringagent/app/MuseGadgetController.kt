package dev.ringagent.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaRecorder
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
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
    private var activeChatLink: LinkSession? = null

    @Volatile
    private var activeVoiceCall: RealtimeVoiceCall? = null
    private var voiceCallJob: Job? = null
    private val voiceCallGeneration = AtomicLong(0)
    private val micMuted = AtomicBoolean(false)

    @Volatile
    private var incomingRingHandler: ((callerName: String, mode: String, greeting: String) -> Unit)? = null

    @Volatile
    private var incomingFileHandler: ((IncomingFileRequest) -> String)? = null

    @Volatile
    private var incomingCloudReplyHandler: ((reply: ChatReply, completed: Boolean) -> Unit)? = null

    @Volatile
    private var pendingVoiceNoteFlagUntilMs: Long = 0L

    /** 本次实时连接已触发过历史补齐的会话 ID，避免每条推送都重复拉取。 */
    @Volatile
    private var historySyncSessionId: String? = null

    /** 以 "云消息ID::图片ID" 为键去重，避免历史补齐与实时推送同时下载同一张图。 */
    private val inboundImageJobs = ConcurrentHashMap<String, Job>()
    private val inboundAudioJobs = ConcurrentHashMap<String, Job>()
    private val widgetSelectionJobs = ConcurrentHashMap<String, Job>()

    /** 同步维护旧布尔流与新的生成阶段快照，两个入口读到的始终是同一事实。 */
    private fun publishTurnState(state: MuseTurnState = turnTracker.state): MuseTurnState {
        turnExpiryJob?.cancel()
        turnExpiryJob = null
        _cloudTurnState.value = state
        _cloudTyping.value = state.active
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
     */
    fun ensureLinkRunning() {
        val pairing = store.loadPairing()
        if (pairing == null) {
            _uiState.value = _uiState.value.copy(isPaired = false, linkStatus = "未配对（请先完成一次蓝牙配对）")
            return
        }
        if (gadgetService?.isRunning == true && gadgetServiceJob?.isActive == true) {
            return
        }

        stopLink()
        val device = DeviceDescription(
            nodeId = pairing.nodeId,
            displayName = "Nexus Phone",
            version = "0.6.0",
            modelId = "ringagent-android",
            modelName = "${Build.MANUFACTURER} ${Build.MODEL}".take(64).replace("\"", ""),
            guide = "Nexus is the user's personal Android phone butler. " +
                "Skills: nexus.ring (full-screen incoming call), nexus.send_voice (send a voice message bubble in chat), " +
                "nexus.send_file (Dynamic Island file/image transfer), " +
                "nexus.status (battery/network/lock state), nexus.alert (Dynamic Island popup), " +
                "nexus.set_alarm (system alarm), nexus.open_app (launch app), nexus.set_clipboard (copy text).",
        )

        val service = GadgetService(
            store = store,
            device = device,
            commands = { buildDeviceCommands() },
            reportCrashes = false,
            onEvent = { event -> handleServiceEvent(event) },
        )
        gadgetService = service
        _uiState.value = _uiState.value.copy(
            isPaired = true,
            pairedNodeId = pairing.nodeId,
            linkStatus = "正在连接云端 Muse 官方加密通道...",
        )
        gadgetServiceJob = scope.launch {
            runCatching { service.run() }
                .onFailure { err ->
                    if (err !is CancellationException) {
                        _uiState.value = _uiState.value.copy(
                            linkStatus = "官方通道异常：${err.message ?: err.javaClass.simpleName}",
                        )
                    }
                }
        }
        ensureChatSubscriptionRunning()
    }

    /**
     * 启动并保持常驻 `/chat/subscribe` 实时聊天推送流。
     * 一条加密通道同时复用为非阻塞连发消息入口与云端流式回复监听，支持连续多条发送、合并阅读与网页端消息实时同步。
     */
    fun ensureChatSubscriptionRunning() {
        val pairing = store.loadPairing() ?: return
        if (chatSubJob?.isActive == true) return
        chatSubJob = scope.launch {
            var backoffMs = 1_500L
            while (isActive) {
                val curPairing = store.loadPairing() ?: break
                try {
                    val targetVmId = _uiState.value.connectedVmId
                        ?: resolveVmId(curPairing.accessToken, curPairing.apiUrlV2, curPairing.preferredVmId)
                    Log.i(TAG, "[ChatSub] opening persistent /chat/subscribe vmId=$targetVmId")
                    store.withCallSession(targetVmId) { link ->
                        activeChatLink = link
                        backoffMs = 1_500L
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
            }
            return
        }

        val reply = live.feed(ev) ?: return
        val content = MuseChatPresentation.stripWidgetMarkers(reply.text.ifBlank { reply.streamed })
        val widgets = MuseChatPresentation.parseOptionWidgets(ev)
        val audios = MuseChatPresentation.parseAudios(ev)
        if (content.isBlank()) {
            if (reply.done && (widgets.isNotEmpty() || audios.isNotEmpty())) {
                RingChatAndFeedStore.upsertCloudAssistantMessage(
                    cloudMessageId = reply.messageId,
                    text = "",
                    streaming = false,
                    widgets = widgets.takeIf { it.isNotEmpty() },
                    inboundAudios = audios.takeIf { it.isNotEmpty() },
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
            )
            if (audios.isNotEmpty()) scheduleMissingInboundAudios(reply.messageId, audios)
        } else {
            val firstCompletion = completedIds.add(reply.messageId)
            if (completedIds.size > 200) {
                completedIds.iterator().let { it.next(); it.remove() }
            }
            val shouldMakeVoiceBubble = firstCompletion && System.currentTimeMillis() <= pendingVoiceNoteFlagUntilMs
            if (shouldMakeVoiceBubble) {
                pendingVoiceNoteFlagUntilMs = 0L
            }
            val saved = RingChatAndFeedStore.upsertCloudAssistantMessage(
                cloudMessageId = reply.messageId,
                text = content,
                streaming = false,
                isVoiceMessage = shouldMakeVoiceBubble,
                widgets = widgets.takeIf { it.isNotEmpty() },
                inboundAudios = audios.takeIf { it.isNotEmpty() },
            )
            if (audios.isNotEmpty()) {
                val stored = RingChatAndFeedStore.findMessageByCloudId(reply.messageId)
                scheduleMissingInboundAudios(reply.messageId, stored?.inboundAudios ?: audios)
            }
            if (firstCompletion) {
                if (shouldMakeVoiceBubble) {
                    scope.launch {
                        val outFile = File(File(appContext.cacheDir, "tts"), "${saved.id}.mp3")
                        synthesizeReplySpeech(reply.messageId, outFile).onSuccess { file ->
                            val dur = ChatVoicePlayer.readAudioDurationSec(file)
                            RingChatAndFeedStore.attachTtsAudio(saved.id, file.absolutePath, dur, asVoiceBubble = true)
                        }
                    }
                }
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
        val link = activeChatLink ?: return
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
        var imported = 0
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!isPublicChatRow(row)) continue
            val eventName = row.optString("event_name", "").ifBlank { row.optString("event", "") }
            val payload = row.optJSONObject("payload")
            val timestamp = MuseChatPresentation.eventTimestampMs(row, payload)
            when (eventName) {
                "message.user" -> {
                    val role = row.optString("role").ifBlank { payload?.optString("role").orEmpty() }
                    if (role != "user") continue
                    if (handleUserMessage(row, payload, timestamp)) imported++
                }
                "message.assistant" -> {
                    if (!MuseChatPresentation.isPublicAssistant(row)) continue
                    val state = payload?.optString("status", "").orEmpty()
                    if (state.isNotBlank() && state != "completed") continue
                    val id = row.optString("message_id", "").ifBlank { payload?.optString("message_id", "").orEmpty() }
                    if (id.isBlank()) continue
                    val text = MuseChatPresentation.assistantText(row)
                    val widgets = MuseChatPresentation.parseOptionWidgets(row)
                    val audios = MuseChatPresentation.parseAudios(row)
                    if (text.isBlank() && widgets.isEmpty() && audios.isEmpty()) continue
                    RingChatAndFeedStore.upsertCloudAssistantMessage(
                        cloudMessageId = id,
                        text = text,
                        streaming = false,
                        widgets = widgets.takeIf { it.isNotEmpty() },
                        inboundAudios = audios.takeIf { it.isNotEmpty() },
                        timestampMs = timestamp,
                    )
                    if (audios.isNotEmpty()) {
                        val stored = RingChatAndFeedStore.findMessageByCloudId(id)
                        scheduleMissingInboundAudios(id, stored?.inboundAudios ?: audios)
                    }
                    imported++
                }
                "delta.presentation" -> {
                    val changed = when (payload?.optString("kind", "").orEmpty().lowercase()) {
                        "image" -> handleImagePresentation(row, payload)
                        "audio", "voice", "voice_note" -> handleAudioPresentation(row, payload)
                        else -> false
                    }
                    if (changed) imported++
                }
                "widget.state_updated" -> {
                    MuseChatPresentation.parseWidgetStateUpdate(row)?.let { update ->
                        RingChatAndFeedStore.applyRemoteWidgetState(update.widgetId, update.selectedText, update.version)
                    }
                }
            }
        }
        Log.i(TAG, "[ChatSync] canonical history merged rows=${rows.length()} changed=$imported")
    }

    /**
     * 合并官方用户消息正文与图片附件。实时回显命中的是本机乐观图片时继续显示本地副本，
     * 其余官方图片交给与助手图片相同的加密下载管线；下载结果由商店按消息 ID 回填。
     */
    private fun handleUserMessage(
        row: JSONObject,
        payload: JSONObject?,
        timestampMs: Long = MuseChatPresentation.eventTimestampMs(row, payload),
    ): Boolean {
        val id = row.optString("message_id", "").ifBlank { payload?.optString("message_id", "").orEmpty() }
        if (id.isBlank()) return false
        val text = MuseChatPresentation.userText(row)
        val images = MuseChatPresentation.parseUserImages(row)
        if (text.isBlank() && images.isEmpty()) return false
        val changed = RingChatAndFeedStore.importCloudUserMessage(id, text, timestampMs, images)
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
        val cloudId = row.optString("message_id", "").ifBlank {
            payload.optString("message_id", "")
        }.ifBlank { row.optString("id", "") }
        if (cloudId.isBlank()) return false
        val label = MuseChatPresentation.assistantText(row).ifBlank {
            images.firstOrNull()?.label.orEmpty()
        }.ifBlank { "图片" }
        RingChatAndFeedStore.upsertCloudAssistantMessage(
            cloudMessageId = cloudId,
            text = label,
            streaming = false,
            inboundImages = images,
            timestampMs = MuseChatPresentation.eventTimestampMs(row, payload),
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
        val cloudId = row.optString("message_id", "").ifBlank {
            payload?.optString("message_id", "").orEmpty()
        }.ifBlank { payload?.optString("host_message_id", "").orEmpty() }
            .ifBlank { row.optString("id", "") }
            .ifBlank { payload?.optString("id", "").orEmpty() }
        if (cloudId.isBlank()) return false
        val label = MuseChatPresentation.assistantText(row).ifBlank {
            audios.firstOrNull()?.label.orEmpty()
        }.ifBlank { "语音" }
        RingChatAndFeedStore.upsertCloudAssistantMessage(
            cloudMessageId = cloudId,
            text = label,
            streaming = false,
            inboundAudios = audios,
            timestampMs = MuseChatPresentation.eventTimestampMs(row, payload),
        )
        val stored = RingChatAndFeedStore.findMessageByCloudId(cloudId)
        scheduleMissingInboundAudios(cloudId, stored?.inboundAudios ?: audios)
        return true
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
        val link = activeChatLink ?: return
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
        val link = activeChatLink ?: return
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
            val existing = activeChatLink?.takeIf { it.isReadyAndOpen }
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
                val existing = activeChatLink?.takeIf { it.isReadyAndOpen }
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
    fun stopLink() {
        chatSubJob?.cancel()
        chatSubJob = null
        activeChatLink = null
        resetTurnState()
        gadgetService?.stop()
        gadgetService = null
        gadgetServiceJob?.cancel()
        gadgetServiceJob = null
        _uiState.value = _uiState.value.copy(
            connectedVmId = null,
            linkStatus = if (store.loadPairing() != null) "已断开" else "未配对",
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
                            activeVoiceCall = call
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
                                if (generation == voiceCallGeneration.get()) activeVoiceCall = null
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
                    activeVoiceCall = null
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

    /** 主动挂断当前进行中的官方原生语音通话。 */
    fun stopVoiceCall(reason: String = "user_hangup") {
        voiceCallGeneration.incrementAndGet()
        runCatching { activeVoiceCall?.requestHangup(reason) }
        activeVoiceCall = null
        voiceCallJob?.cancel()
        voiceCallJob = null
        _uiState.value = _uiState.value.copy(isVoiceCallActive = false)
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
            val existing = activeChatLink
            val receipt = if (existing != null && existing.isReadyAndOpen) {
                existing.sendChat(outgoingText)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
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
            val existing = activeChatLink
            val receipt = if (existing != null && existing.isReadyAndOpen) {
                existing.sendVoice(wavBytes = wavBytes, voice = true)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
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
            val existing = activeChatLink
            val receipt = if (existing != null && existing.isReadyAndOpen) {
                existing.sendImage(imageBytes, mimeType, null, caption, fileName, false)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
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
            val existing = activeChatLink
            if (existing != null && existing.isReadyAndOpen) {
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
     * 将白名单通知或快递取件码通过 Muse 官方加密通道异步转发给云端 Muse。
     * 所有敏感验证码在进入本方法前已由 PrivacyRedactor 拦截。
     */
    fun forwardNotificationToMuse(messageText: String, onResult: (Boolean) -> Unit = {}) {
        // 调用方是系统通知回调链：连配对读取、拉起连接与订阅都不能在其线程同步执行。
        scope.launch {
            val pairing = store.loadPairing()
            if (pairing == null) {
                onResult(false)
                return@launch
            }
            ensureLinkRunning()
            ensureChatSubscriptionRunning()
            runCatching {
                val existing = activeChatLink
                val receipt = if (existing != null && existing.isReadyAndOpen) {
                    existing.sendChat(messageText)
                } else {
                    val targetVmId = _uiState.value.connectedVmId
                        ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                    store.withCallSession(targetVmId) { link ->
                        link.sendChat(messageText)
                    }
                }
                publishTurnState(turnTracker.onReceiptAccepted(receipt))
                RingChatAndFeedStore.recordFeed(
                    category = FeedCategory.NOTIF,
                    title = "已提交通知给 Muse 通道",
                    detail = messageText.take(100),
                )
                Log.i(TAG, "Notification submitted to Muse channel len=${messageText.length}")
                true
            }.onSuccess {
                onResult(true)
            }.onFailure { err ->
                Log.w(TAG, "Failed to forward notification to Muse: ${err.message}")
                onResult(false)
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
        val current = _uiState.value
        _uiState.value = when (event) {
            is ServiceEvent.Unpaired -> current.copy(
                isPaired = false,
                connectedVmId = null,
                linkStatus = "未配对",
            )
            is ServiceEvent.SdkTokenChanged -> current.copy(
                linkStatus = "SDK Token 已变更，请重新配对",
            )
            is ServiceEvent.TokenRefused -> current.copy(
                linkStatus = "配对凭据已失效，请重新蓝牙配对",
            )
            is ServiceEvent.Connecting -> current.copy(
                connectedVmId = event.vmId,
                linkStatus = "正在连接云端 Muse 实例...",
            )
            is ServiceEvent.Registered -> {
                DynamicIslandController.updateOnlineStatus(true)
                ensureChatSubscriptionRunning()
                val safeName = event.museName?.ifBlank { "Muse" } ?: "Muse"
                current.copy(
                    connectedVmId = event.vmId,
                    museName = safeName,
                    linkStatus = "已直连云端 $safeName（官方加密通道在线）",
                )
            }
            is ServiceEvent.Disconnected -> {
                DynamicIslandController.updateOnlineStatus(false)
                current.copy(
                    linkStatus = "官方通道已断开（${event.outcome}），自动重连中...",
                )
            }
            is ServiceEvent.CommandsOmitted -> current.copy(
                linkStatus = "在线（部分指令未注册：${event.names.joinToString()}）",
            )
            is ServiceEvent.Waiting -> current.copy(
                linkStatus = "官方通道等待重连（${event.delayMs / 1000}s）...",
            )
        }
    }

    /** 向云端 Muse 注册 Nexus 原生设备指令（Commands & device.skills）。 */
    private fun buildDeviceCommands(): List<Command> {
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
            val fallbackName = _uiState.value.museName?.ifBlank { "Muse" } ?: "Muse"
            val caller = args.optString("caller_name", fallbackName).ifBlank { fallbackName }
            val mode = args.optString("mode", "normal").ifBlank { "normal" }
            val greeting = args.optString("greeting_text", "")
            incomingRingHandler?.invoke(caller, mode, greeting)
            JSONObject().put("status", "ringing")
        }

        val sendVoiceCmd = Command(
            name = "nexus.send_voice",
            description = sdkDescription("nexus.send_voice"),
            optional = mapOf(
                "text" to Parameter(JsonType.STRING, "Spoken transcript text for the voice bubble"),
                "audio_base64" to Parameter(JsonType.STRING, "Optional inline Base64 MP3/WAV/M4A audio bytes"),
                "message_id" to Parameter(JsonType.STRING, "Optional cloud message ID to fetch official voice audio"),
            ),
        ) { args ->
            val text = args.optString("text", "").trim()
            val b64 = args.optString("audio_base64", "").trim()
            val msgId = args.optString("message_id", "").trim()
            when {
                b64.isNotBlank() -> {
                    val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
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
                msgId.isNotBlank() -> {
                    val saved = RingChatAndFeedStore.upsertCloudAssistantMessage(
                        cloudMessageId = msgId,
                        text = text.ifBlank { "语音消息" },
                        streaming = false,
                        isVoiceMessage = true,
                    )
                    scope.launch {
                        val file = File(File(appContext.cacheDir, "tts"), "${saved.id}.mp3")
                        synthesizeReplySpeech(msgId, file).onSuccess { f ->
                            val dur = ChatVoicePlayer.readAudioDurationSec(f)
                            RingChatAndFeedStore.attachTtsAudio(saved.id, f.absolutePath, dur, asVoiceBubble = true)
                        }
                    }
                    JSONObject().put("status", "voice_bubble_queued")
                }
                else -> {
                    // 标记接下来的云端文本回复自动渲染为官方原声语音气泡
                    pendingVoiceNoteFlagUntilMs = System.currentTimeMillis() + 30_000L
                    JSONObject().put("status", "next_reply_marked_as_voice_bubble")
                }
            }
        }

        val statusCmd = Command(
            name = "nexus.status",
            description = sdkDescription("nexus.status"),
        ) {
            butlerSkills.readDeviceStatus()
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
            butlerSkills.showDynamicAlert(
                title = args.optString("title", "Muse 提醒"),
                message = args.optString("message", ""),
                accent = args.optString("accent", "sky"),
                durationSec = args.optInt("duration_sec", 6),
            )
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
            butlerSkills.setSystemAlarm(
                hour = args.optInt("hour", -1),
                minute = args.optInt("minute", -1),
                message = args.optString("message", "Muse 提醒闹钟"),
            )
        }

        val openAppCmd = Command(
            name = "nexus.open_app",
            description = sdkDescription("nexus.open_app"),
            required = mapOf(
                "app" to Parameter(JsonType.STRING, "App name (e.g. 微信, 网易云音乐) or Android package name"),
            ),
        ) { args ->
            butlerSkills.openInstalledApp(args.optString("app", ""))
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
            butlerSkills.setClipboardText(
                text = args.optString("text", ""),
                label = args.optString("label", "Nexus"),
            )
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
            val transferId = "mft_${System.currentTimeMillis()}"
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

        return listOf(ringCmd, sendVoiceCmd, statusCmd, alertCmd, setAlarmCmd, openAppCmd, clipboardCmd, sendFileCmd)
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
