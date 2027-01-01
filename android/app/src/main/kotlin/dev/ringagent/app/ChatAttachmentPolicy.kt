package dev.ringagent.app

/** 待发送图片在本机的准备阶段。 */
enum class PendingChatImageState {
    PREPARING,
    READY,
    FAILED,
}

/** 已选中但尚未发送的图片；只保存本机预览所需信息，不进入聊天记录或云端队列。 */
data class PendingChatImage(
    val id: String,
    val state: PendingChatImageState,
    val localPath: String? = null,
    val mime: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val wasCompressed: Boolean = false,
    val wasAnimated: Boolean = false,
    val error: String? = null,
)

/** 输入框附件与首张图片配文的纯逻辑规则，便于单元测试覆盖。 */
object ChatAttachmentPolicy {
    /** 一次最多保留九张待发送图片；仍可追加发送，与新一批一起发送。 */
    const val MAX_PENDING_IMAGES = 9

    /** 有正在压缩/读取的图片时暂缓发送，避免用户以为会带上它却只发出了文字。 */
    fun canSend(text: String, images: List<PendingChatImage>): Boolean {
        if (images.any { it.state == PendingChatImageState.PREPARING }) return false
        return text.isNotBlank() || images.any { it.state == PendingChatImageState.READY }
    }

    /** 保持输入栏从左到右的选择顺序，只取已经准备完成、可随本次点击发出的图片。 */
    fun readyImageIds(images: List<PendingChatImage>): List<String> =
        images.filter { it.state == PendingChatImageState.READY }.map { it.id }

    /**
     * 官方图片消息允许附带一段文字。本机旧版本给纯图片的占位正文是“[图片]”，
     * 重试时不能把它当成用户配文发给云端。
     */
    fun imageCaptionFor(text: String): String {
        val trimmed = text.trim()
        return if (trimmed == "[图片]") "" else trimmed
    }

    /**
     * 把系统相册或文件读取异常转成用户能理解的提示。
     * 某些相册条目可能只是云端占位或刚被移走，ContentResolver 会抛出带英文原文的 FileNotFoundException；
     * 业务校验已经写好的中文原因原样保留，其余未知异常不把底层堆栈信息暴露到输入栏。
     */
    fun describePickFailure(error: Throwable): String {
        val raw = error.message.orEmpty().trim()
        val lower = raw.lowercase()
        return when {
            error is java.io.FileNotFoundException ||
                error is java.nio.file.NoSuchFileException ||
                "enoent" in lower ||
                "no such file" in lower ->
                "系统相册未能提供这张图片，可能已被移动或仍在云端，请重新选择"
            error is SecurityException ||
                "eacces" in lower ||
                "permission denied" in lower ->
                "没有读取这张图片的权限，请重新选择"
            raw.any { it in '\u4e00'..'\u9fff' } -> raw
            else -> "读取图片失败，请重新选择"
        }
    }
}
