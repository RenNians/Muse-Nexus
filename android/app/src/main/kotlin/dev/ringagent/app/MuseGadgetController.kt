package dev.ringagent.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import jp.nuits.muse.audio.AndroidMic24kCapture
import jp.nuits.muse.audio.AndroidPcm24kTrack
import jp.nuits.muse.ble.AndroidBlePairingServer
import jp.nuits.muse.protocol.ChatMessage
import jp.nuits.muse.protocol.ChatReply
import jp.nuits.muse.protocol.Command
import jp.nuits.muse.protocol.DeviceDescription
import jp.nuits.muse.protocol.GadgetService
import jp.nuits.muse.protocol.GadgetStateStore
import jp.nuits.muse.protocol.JsonType
import jp.nuits.muse.protocol.LinkSession
import jp.nuits.muse.protocol.LiveReplies
import jp.nuits.muse.protocol.MuseApi
import jp.nuits.muse.protocol.Parameter
import jp.nuits.muse.protocol.RealtimeVoiceCall
import jp.nuits.muse.protocol.ServerHosts
import jp.nuits.muse.protocol.ServiceEvent
import jp.nuits.muse.protocol.VoiceCallEvent
import jp.nuits.muse.protocol.VoicePcmSink
import jp.nuits.muse.protocol.VoicePcmSource
import jp.nuits.muse.protocol.sendChat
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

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
private class MuteableVoicePcmSource(
    private val delegate: VoicePcmSource,
    private val isMutedProvider: () -> Boolean,
) : VoicePcmSource {
    override suspend fun nextFrame(): ByteArray? {
        val frame = delegate.nextFrame() ?: return null
        return if (isMutedProvider()) ByteArray(frame.size) else frame
    }

    override val realtime: Boolean get() = delegate.realtime
    override val wakePreRollBytes: Int? get() = delegate.wakePreRollBytes
    override fun backlogBytes(): Int? = delegate.backlogBytes()
    override val inputLatencyMs: Long get() = delegate.inputLatencyMs
    override val autoGainScale: Double get() = delegate.autoGainScale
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
 * 3. 维护常驻 `GadgetService`（Noise XX 加密通道），向云端 Muse 注册灵响原生设备指令；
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

    private var pairingServer: AndroidBlePairingServer? = null
    private var gadgetService: GadgetService? = null
    private var gadgetServiceJob: Job? = null
    private var chatSubJob: Job? = null

    @Volatile
    private var activeChatLink: LinkSession? = null

    @Volatile
    private var activeVoiceCall: RealtimeVoiceCall? = null
    private var voiceCallJob: Job? = null
    private val micMuted = AtomicBoolean(false)

    @Volatile
    private var incomingRingHandler: ((callerName: String, mode: String, greeting: String) -> Unit)? = null

    @Volatile
    private var incomingFileHandler: ((IncomingFileRequest) -> String)? = null

    @Volatile
    private var incomingCloudReplyHandler: ((reply: ChatReply, completed: Boolean) -> Unit)? = null

    @Volatile
    private var pendingVoiceNoteFlagUntilMs: Long = 0L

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
            displayName = "RingAgent Phone",
            version = "0.6.0",
            modelId = "ringagent-android",
            modelName = "${Build.MANUFACTURER} ${Build.MODEL}".take(64).replace("\"", ""),
            guide = "RingAgent is the user's personal Android phone butler. " +
                "Skills: ringagent.ring (full-screen incoming call), ringagent.send_voice (send a voice message bubble in chat), " +
                "ringagent.send_file (Dynamic Island file/image transfer), " +
                "ringagent.status (battery/network/lock state), ringagent.alert (Dynamic Island popup), " +
                "ringagent.set_alarm (system alarm), ringagent.open_app (launch app), ringagent.set_clipboard (copy text).",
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
                            _cloudTyping.value = false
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
        val eventName = ev.optString("event", "")
        val payload = ev.optJSONObject("payload")
        if (eventName.contains("status") || eventName.contains("activity")) {
            val code = payload?.optString("status", "").orEmpty()
                .ifBlank { payload?.optString("activity", "").orEmpty() }
                .ifBlank { payload?.optString("state", "").orEmpty() }
            if (code in setOf("working", "responding", "thinking", "researching", "planning", "processing", "generating", "executing")) {
                _cloudTyping.value = true
            } else if (code in setOf("idle", "online", "completed", "failed", "cancelled", "canceled")) {
                _cloudTyping.value = false
            }
        }

        val reply = live.feed(ev) ?: return
        val content = reply.text.ifBlank { reply.streamed }.trim()
        if (content.isBlank()) return

        if (!reply.done) {
            _cloudTyping.value = true
            RingChatAndFeedStore.upsertCloudAssistantMessage(
                cloudMessageId = reply.messageId,
                text = content,
                streaming = true,
            )
        } else {
            _cloudTyping.value = false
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
            )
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

    /** 停止官方常驻长连接与实时聊天订阅。 */
    fun stopLink() {
        chatSubJob?.cancel()
        chatSubJob = null
        activeChatLink = null
        _cloudTyping.value = false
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
                            val wrappedMic = MuteableVoicePcmSource(mic) { micMuted.get() }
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
                            activeVoiceCall = call
                            try {
                                call.run(wrappedMic, diagSink).also { r ->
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
                                activeVoiceCall = null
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
                activeVoiceCall = null
                Log.i(TAG, "[VoiceCall] ended, reason=$endReason")
                _uiState.value = _uiState.value.copy(
                    isVoiceCallActive = false,
                    lastCallNote = "上次官方通话结束原因：$endReason",
                )
                onEnded(endReason)
            }
        }
        return Result.success(Unit)
    }

    /** 主动挂断当前进行中的官方原生语音通话。 */
    fun stopVoiceCall(reason: String = "user_hangup") {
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
        val pairing = store.loadPairing()
            ?: return@withContext Result.failure(IllegalStateException("尚未完成 Muse 官方蓝牙配对，请先在「设置 → 连接与配对」完成配对"))

        ensureChatSubscriptionRunning()
        runCatching {
            val existing = activeChatLink
            if (existing != null && existing.isReadyAndOpen) {
                existing.sendChat(trimmed)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.sendChat(trimmed)
                }
            }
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
            if (existing != null && existing.isReadyAndOpen) {
                existing.sendVoice(wavBytes = wavBytes, voice = true)
            } else {
                val targetVmId = _uiState.value.connectedVmId
                    ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                store.withCallSession(targetVmId) { link ->
                    link.sendVoice(wavBytes = wavBytes, voice = true)
                }
            }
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
    fun forwardNotificationToMuse(messageText: String) {
        val pairing = store.loadPairing() ?: return
        scope.launch {
            runCatching {
                val existing = activeChatLink
                if (existing != null && existing.isReadyAndOpen) {
                    existing.sendChat(messageText)
                } else {
                    val targetVmId = _uiState.value.connectedVmId
                        ?: resolveVmId(pairing.accessToken, pairing.apiUrlV2, pairing.preferredVmId)
                    store.withCallSession(targetVmId) { link ->
                        link.sendChat(messageText)
                    }
                }
                RingChatAndFeedStore.recordFeed(
                    category = FeedCategory.NOTIF,
                    title = "已转发白名单通知给 Muse",
                    detail = messageText.take(100),
                )
                Log.i(TAG, "Forwarded notification to Muse len=${messageText.length}")
            }.onFailure { err ->
                Log.w(TAG, "Failed to forward notification to Muse: ${err.message}")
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

    /** 向云端 Muse 注册灵响原生设备指令（Commands & device.skills）。 */
    private fun buildDeviceCommands(): List<Command> {
        val ringCmd = Command(
            name = "ringagent.ring",
            description = "Ring the user's Android phone with a full-screen incoming call screen.",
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
            name = "ringagent.send_voice",
            description = "Deliver a voice message bubble in RingAgent chat. Pass audio_base64/audio_url if available, or call this right before your spoken text reply so RingAgent renders your reply as a playable official-voice bubble.",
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
            name = "ringagent.status",
            description = "Read phone battery, charging, network type, screen/lock state, and notification filter counters.",
        ) {
            butlerSkills.readDeviceStatus()
        }

        val alertCmd = Command(
            name = "ringagent.alert",
            description = "Show a brief notification card on the phone's top Dynamic Island.",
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
            name = "ringagent.set_alarm",
            description = "Schedule a real Android system alarm on the user's phone.",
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
            name = "ringagent.open_app",
            description = "Launch an installed Android app by Chinese/English name or package name.",
            required = mapOf(
                "app" to Parameter(JsonType.STRING, "App name (e.g. 微信, 网易云音乐) or Android package name"),
            ),
        ) { args ->
            butlerSkills.openInstalledApp(args.optString("app", ""))
        }

        val clipboardCmd = Command(
            name = "ringagent.set_clipboard",
            description = "Copy text into the user's Android clipboard and show a Dynamic Island toast.",
            required = mapOf(
                "text" to Parameter(JsonType.STRING, "Text to copy into clipboard"),
            ),
            optional = mapOf(
                "label" to Parameter(JsonType.STRING, "Clipboard label"),
            ),
        ) { args ->
            butlerSkills.setClipboardText(
                text = args.optString("text", ""),
                label = args.optString("label", "RingAgent"),
            )
        }

        val sendFileCmd = Command(
            name = "ringagent.send_file",
            description = "Send a file or image to the user's phone Dynamic Island. Small files within cap auto-download; large files prompt confirmation.",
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

        @Volatile
        private var instance: MuseGadgetController? = null

        fun getInstance(context: Context): MuseGadgetController {
            return instance ?: synchronized(this) {
                instance ?: MuseGadgetController(context).also { instance = it }
            }
        }
    }
}
