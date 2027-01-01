package dev.ringagent.app

import java.io.IOException

/** 本机外发消息的纯逻辑：组织实际发送文本、把底层异常翻译为用户看得懂的原因。 */
object ChatDeliveryPolicy {
    fun wireTextFor(message: ChatUiMessage): String {
        val preview = message.replyToPreview?.replace('\n', ' ')?.take(90)
        val sender = message.replyToSender ?: "消息"
        return if (message.replyToId != null && !preview.isNullOrBlank()) {
            "[引用回复 $sender：「$preview」]\n${message.text}"
        } else {
            message.text
        }
    }

    fun describeFailure(error: Throwable?, fallback: String = "发送失败"): String {
        val raw = error?.message?.trim().orEmpty()
        val lower = raw.lowercase()
        return when {
            raw.isBlank() -> when (error) {
                is IOException -> "网络不可用"
                else -> fallback
            }
            "尚未完成" in raw || "配对" in raw || "token" in lower -> raw.take(80)
            "不支持" in raw || "仅支持" in raw -> raw.take(80)
            "2 mib" in lower || "2 mb" in lower || "attachment must" in lower -> "图片超过官方通道 2 MB 上限"
            "unsupported image" in lower -> "官方通道不支持这种图片格式"
            "timeout" in lower || "timed out" in lower -> "连接超时，云端是否收到未知"
            "unable to resolve host" in lower || "unknownhost" in lower || "no address" in lower -> "网络不可用，找不到云端地址"
            "failed to connect" in lower || "connection refused" in lower || "connectexception" in lower -> "无法连接云端"
            "network is unreachable" in lower || "no route to host" in lower -> "当前网络不可用"
            "socket closed" in lower || "connection reset" in lower || "broken pipe" in lower || "closed" in lower -> "连接中断"
            "ssl" in lower || "handshake" in lower || "certificate" in lower -> "加密连接失败"
            else -> raw.lineSequence().firstOrNull()?.trim()?.take(64) ?: fallback
        }
    }
}
