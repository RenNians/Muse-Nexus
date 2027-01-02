package dev.ringagent.app

/**
 * 对话语音的展示与错误归类。
 *
 * 官方回复自带的音频附件已经是可播放原声，必须优先使用；旧的按云端消息 ID
 * 临时拉取 streamTts 只作为手动回退，不能由文本回复自动触发。
 */
object MuseVoicePolicy {
    private val refusedTts = Regex("""TTS request refused:\s*HTTP\s+\d+""", RegexOption.IGNORE_CASE)

    fun usesOfficialAudio(message: ChatUiMessage): Boolean = message.inboundAudios.isNotEmpty()

    fun shouldUseLegacyTtsBubble(message: ChatUiMessage): Boolean =
        message.isVoiceMessage && !usesOfficialAudio(message)

    fun canOfferLegacyTtsMenu(message: ChatUiMessage): Boolean {
        if (message.role != ChatRole.ASSISTANT || message.streaming) return false
        if (usesOfficialAudio(message)) return false
        return !message.cloudMessageId.isNullOrBlank() || !message.ttsAudioPath.isNullOrBlank()
    }

    /** 把服务端协议错误留在日志之外，界面只解释可操作的结果，不直接展示英文异常。 */
    fun friendlySynthesisError(error: Throwable?): String {
        val raw = error?.message.orEmpty()
        return if (refusedTts.containsMatchIn(raw) || raw.contains("云端未返回原声语音流")) {
            "这条消息没有可用的官方原声，已保留文字内容"
        } else {
            "官方原声暂时不可用，请稍后重试"
        }
    }
}
