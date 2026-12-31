package dev.ringagent.network

import dev.ringagent.protocol.AudioChunkPayload
import dev.ringagent.protocol.AuthHelloPayload
import dev.ringagent.protocol.CallActionPayload
import dev.ringagent.protocol.Envelope
import dev.ringagent.protocol.EventTypes
import dev.ringagent.protocol.RingProtocol
import dev.ringagent.protocol.WakeupTriggerPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import kotlin.math.min

/** 长连接状态枚举，用于界面展示与重连控制。 */
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED_AUTHED,
    RECONNECTING,
}

/** 连接配置参数。 */
data class SocketConfig(
    val serverWsUrl: String,
    val deviceId: String,
    val deviceToken: String,
    val deviceName: String = "OnePlus Ace 3",
    val heartbeatIntervalMs: Long = 25_000L,
)

/**
 * 灵响 WebSocket 长连接客户端。
 *
 * 负责自动握手鉴权（auth.hello）、定时心跳保活（sys.ping）、断线指数退避重连，
 * 并将收到的所有合法信封事件通过 SharedFlow 广播给上层业务模块。
 */
class RingAgentSocketClient(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val okHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _incomingEvents = MutableSharedFlow<Envelope>(extraBufferCapacity = 64)
    val incomingEvents: SharedFlow<Envelope> = _incomingEvents.asSharedFlow()

    @Volatile
    private var currentConfig: SocketConfig? = null

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var manualDisconnect: Boolean = false

    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt: Int = 0

    /** 启动连接并在断线时自动重连。 */
    fun connect(config: SocketConfig) {
        manualDisconnect = false
        currentConfig = config
        reconnectAttempt = 0
        reconnectJob?.cancel()
        openSocket(config)
    }

    /** 主动断开连接，停止自动重连与心跳。 */
    fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        activeSocket?.close(1000, "Client disconnected")
        activeSocket = null
        _state.value = ConnectionState.DISCONNECTED
    }

    /** 发送任意已封装好的 v1 信封消息。 */
    fun sendEnvelope(envelope: Envelope): Boolean {
        val text = RingProtocol.json.encodeToString(envelope)
        return activeSocket?.send(text) ?: false
    }

    fun sendCallAccept(callId: String): Boolean =
        sendEnvelope(RingProtocol.buildEnvelope(EventTypes.CALL_ACCEPT, CallActionPayload(callId)))

    fun sendCallReject(callId: String, reason: String = "user_rejected"): Boolean =
        sendEnvelope(RingProtocol.buildEnvelope(EventTypes.CALL_REJECT, CallActionPayload(callId, reason)))

    fun sendCallEnd(callId: String, reason: String = "user_hangup"): Boolean =
        sendEnvelope(RingProtocol.buildEnvelope(EventTypes.CALL_END, CallActionPayload(callId, reason)))

    fun sendAudioUplink(callId: String, seq: Int, dataB64: String): Boolean =
        sendEnvelope(
            RingProtocol.buildEnvelope(
                EventTypes.AUDIO_UPLINK,
                AudioChunkPayload(
                    callId = callId,
                    seq = seq,
                    encoding = "pcm_s16le",
                    sampleRate = 16000,
                    channels = 1,
                    dataB64 = dataB64,
                ),
            )
        )

    fun sendWakeupTrigger(source: String = "shortcut", keyword: String? = null): Boolean =
        sendEnvelope(
            RingProtocol.buildEnvelope(
                EventTypes.WAKEUP_TRIGGER,
                WakeupTriggerPayload(source = source, keyword = keyword, wantCall = true),
            )
        )

    private fun openSocket(config: SocketConfig) {
        activeSocket?.cancel()
        _state.value = if (reconnectAttempt == 0) ConnectionState.CONNECTING else ConnectionState.RECONNECTING

        val request = Request.Builder().url(config.serverWsUrl).build()
        activeSocket = okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    // 连接建立后立即发出 auth.hello 握手
                    val hello = RingProtocol.buildEnvelope(
                        EventTypes.AUTH_HELLO,
                        AuthHelloPayload(
                            deviceId = config.deviceId,
                            token = config.deviceToken,
                            deviceName = config.deviceName,
                        ),
                    )
                    webSocket.send(RingProtocol.json.encodeToString(hello))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val env = runCatching {
                        RingProtocol.json.decodeFromString<Envelope>(text)
                    }.getOrNull() ?: return

                    if (env.type == EventTypes.AUTH_OK) {
                        reconnectAttempt = 0
                        _state.value = ConnectionState.CONNECTED_AUTHED
                        startHeartbeat(config.heartbeatIntervalMs)
                    } else if (env.type == EventTypes.AUTH_ERROR) {
                        // 令牌错误属于配置问题，停止盲目重连避免刷爆服务端日志
                        manualDisconnect = true
                        _state.value = ConnectionState.DISCONNECTED
                    }

                    scope.launch { _incomingEvents.emit(env) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleConnectionLost()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleConnectionLost()
                }
            },
        )
    }

    private fun startHeartbeat(intervalMs: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(intervalMs)
                val ping = Envelope(
                    v = RingProtocol.VERSION,
                    id = "ping_${System.currentTimeMillis()}",
                    ts = System.currentTimeMillis(),
                    type = EventTypes.SYS_PING,
                    payload = JsonObject(emptyMap()),
                )
                sendEnvelope(ping)
            }
        }
    }

    private fun handleConnectionLost() {
        heartbeatJob?.cancel()
        activeSocket = null
        if (manualDisconnect) {
            _state.value = ConnectionState.DISCONNECTED
            return
        }
        val config = currentConfig ?: return
        _state.value = ConnectionState.RECONNECTING
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            // 指数退避重连：2s -> 4s -> 8s -> 最大 30s，避免弱网耗电
            val delaySec = min(30L, 2L shl min(reconnectAttempt, 4))
            reconnectAttempt += 1
            delay(delaySec * 1000L)
            if (!manualDisconnect) {
                openSocket(config)
            }
        }
    }
}
