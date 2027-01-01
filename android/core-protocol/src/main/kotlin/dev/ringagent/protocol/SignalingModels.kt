package dev.ringagent.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.util.UUID

/**
 * 与仓库根目录 protocol/v1 目录下各 Schema 文件一一对应的强类型信令协议模型。
 */
object RingProtocol {
    const val VERSION: String = "1.0"

    /** 统一 JSON 编解码器：开启默认值输出并容忍未来新增字段，保证向前兼容。 */
    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** 构造一条标准 v1 信封消息。 */
    inline fun <reified T> buildEnvelope(type: String, payload: T): Envelope {
        val payloadObj: JsonObject = json.encodeToJsonElement(payload).jsonObject
        return Envelope(
            v = VERSION,
            id = "msg_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            ts = System.currentTimeMillis(),
            type = type,
            payload = payloadObj,
        )
    }
}

/** 全部信令事件类型常量。 */
object EventTypes {
    const val AUTH_HELLO = "auth.hello"
    const val AUTH_OK = "auth.ok"
    const val AUTH_ERROR = "auth.error"
    const val SYS_PING = "sys.ping"
    const val SYS_PONG = "sys.pong"
    const val SYS_ERROR = "sys.error"
    const val CALL_INVITE = "call.invite"
    const val CALL_ACCEPT = "call.accept"
    const val CALL_REJECT = "call.reject"
    const val CALL_END = "call.end"
    const val AUDIO_CHUNK = "audio.chunk"
    const val AUDIO_DONE = "audio.done"
    const val AUDIO_UPLINK = "audio.uplink"
    const val AUDIO_INTERRUPT = "audio.interrupt"
    const val CALL_TRANSCRIPT = "call.transcript"
    const val WAKEUP_TRIGGER = "wakeup.trigger"
    const val FILE_OFFER = "file.offer"
}

/** WebSocket 双向通信统一消息信封。 */
@Serializable
data class Envelope(
    val v: String = RingProtocol.VERSION,
    val id: String,
    val ts: Long,
    val type: String,
    val payload: JsonObject = JsonObject(emptyMap()),
)

/** 设备连入服务端时的握手与能力声明负载。 */
@Serializable
data class AuthHelloPayload(
    @SerialName("device_id") val deviceId: String,
    val token: String,
    @SerialName("device_name") val deviceName: String = "Android Device",
    val platform: String = "android",
    val capabilities: List<String> = listOf("call_ui", "ws_audio", "shortcut_wakeup"),
)

/** 服务端下发的主动来电邀请负载。 */
@Serializable
data class CallInvitePayload(
    @SerialName("call_id") val callId: String,
    @SerialName("caller_name") val callerName: String,
    @SerialName("caller_avatar") val callerAvatar: String? = null,
    val mode: String = "normal",
    @SerialName("greeting_text") val greetingText: String? = null,
    @SerialName("timeout_sec") val timeoutSec: Int = 45,
)

/** 接听、拒接、挂断等通话操作负载。 */
@Serializable
data class CallActionPayload(
    @SerialName("call_id") val callId: String,
    val reason: String? = null,
)

/** P0 阶段通过 WebSocket 接收的音频分片。 */
@Serializable
data class AudioChunkPayload(
    @SerialName("call_id") val callId: String,
    val seq: Int,
    val encoding: String = "pcm_s16le",
    @SerialName("sample_rate") val sampleRate: Int = 16000,
    val channels: Int = 1,
    @SerialName("data_b64") val dataB64: String,
)

/** 音频播报结束通知。 */
@Serializable
data class AudioDonePayload(
    @SerialName("call_id") val callId: String,
    @SerialName("total_chunks") val totalChunks: Int,
)

/** 用户插话打断时服务端下发的立即停播指令。 */
@Serializable
data class AudioInterruptPayload(
    @SerialName("call_id") val callId: String,
    val reason: String? = "user_barge_in",
)

/** 通话实时字幕事件。 */
@Serializable
data class CallTranscriptPayload(
    @SerialName("call_id") val callId: String,
    val role: String,
    val text: String,
    @SerialName("is_final") val isFinal: Boolean = true,
)

/** 快捷键或本地 KWS 关键词门卫触发的反向唤醒事件。 */
@Serializable
data class WakeupTriggerPayload(
    val source: String,
    val keyword: String? = null,
    @SerialName("want_call") val wantCall: Boolean = true,
)

/** 服务端下发到手机灵动岛的文件/图片传输邀请。 */
@Serializable
data class FileOfferPayload(
    @SerialName("transfer_id") val transferId: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("mime_type") val mimeType: String = "application/octet-stream",
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
    val url: String? = null,
    @SerialName("content_b64") val contentB64: String? = null,
    val caption: String? = null,
    @SerialName("sender_name") val senderName: String = "Muse",
)
