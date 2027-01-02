package dev.ringagent.app

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * 入站文件传输生命周期状态。
 *
 * 聊天气泡作为唯一总账本持久化这些状态，灵动岛与动态页只订阅同一份状态快照。
 */
enum class InboundFileStatus {
    /** 正在通过 HTTP HEAD 探测远端文件大小，界面按“等待确认 · 确认大小中”呈现。 */
    CHECKING_SIZE,

    /** 已收到文件且未触发自动下载，等待用户确认下载或取消。 */
    AWAITING_CONFIRMATION,

    /** 正在流式下载并写入临时文件。 */
    DOWNLOADING,

    /** 已原子转正到系统可见目录，可随时打开。 */
    COMPLETED,

    /** 下载中断或失败，保留气泡与来源，允许用户手动重试。 */
    FAILED,

    /** 用户主动取消，保留气泡与来源，允许随时重新下载。 */
    CANCELLED,

    /** 本地副本或临时载荷已被用户清理，聊天气泡本身永久保留。 */
    CLEANED,
}

/** 聊天时间线中单个入站文件的持久化实体。 */
data class ChatInboundFile(
    val transferId: String,
    val batchId: String = transferId,
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    /** 已知字节数；为 null 或 <= 0 表示大小未知，界面绝不伪造为 0 B。 */
    val sizeBytes: Long? = null,
    val bytesDownloaded: Long = 0L,
    val status: InboundFileStatus = InboundFileStatus.AWAITING_CONFIRMATION,
    /** 等待确认原因（如超限/非 Wi-Fi）或失败原因摘要。 */
    val statusDetail: String? = null,
    /** Muse 随文件附带的简短说明，展示在气泡内，不覆盖保存位置。 */
    val caption: String? = null,
    /** 远端下载链接（敏感来源，仅保留在 App 私有账本，不写进公开日志）。 */
    val sourceUrl: String? = null,
    /** 官方 Muse 加密工作区相对路径（delta.presentation kind=file），走 Noise XX /fs/raw/ 流式下载。 */
    val remoteWorkspacePath: String? = null,
    /** Base64 内联体解码落盘的私有暂存路径，避免塞入 SharedPreferences XML。 */
    val inlineTempPath: String? = null,
    /** 下载完成后真实可读的系统 content:// URI 或受控文件路径。 */
    val savedUri: String? = null,
    /** 面向用户的真实保存目录名称（如“下载/Nexus”或“相册/Pictures/Nexus”）。 */
    val savedLocationLabel: String? = null,
    /** 下载尝试代次，用于隔离取消/重试后的过期回调。 */
    val attempt: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    /** 是否有可用来源支持“下载 / 重试 / 重新下载”。 */
    val hasDownloadSource: Boolean
        get() = !sourceUrl.isNullOrBlank() ||
            !remoteWorkspacePath.isNullOrBlank() ||
            !inlineTempPath.isNullOrBlank()

    /** 0f..1f 已知下载进度；未知总大小时返回 null。 */
    val progressFraction: Float?
        get() {
            val total = sizeBytes?.takeIf { it > 0L } ?: return null
            return (bytesDownloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}

/**
 * 入站文件的纯逻辑规则：文件名净化、安全来源校验、自动策略评估、类型/大小格式化、状态机转换与 JSON 持久化。
 */
object InboundFilePolicy {

    private val privateHostPatterns = listOf(
        Regex("""^localhost$""", RegexOption.IGNORE_CASE),
        Regex("""^127\.\d+\.\d+\.\d+$"""),
        Regex("""^10\.\d+\.\d+\.\d+$"""),
        Regex("""^192\.168\.\d+\.\d+$"""),
        Regex("""^169\.254\.\d+\.\d+$"""),
        Regex("""^172\.(1[6-9]|2\d|3[0-1])\.\d+\.\d+$"""),
        Regex("""^0\.0\.0\.0$"""),
        Regex("""^\[?::1]?$"""),
        Regex("""^\[?fe80:.*]?$""", RegexOption.IGNORE_CASE),
        Regex("""^\[?fc[0-9a-f]{2}:.*]?$""", RegexOption.IGNORE_CASE),
        Regex("""^\[?fd[0-9a-f]{2}:.*]?$""", RegexOption.IGNORE_CASE),
    )

    private val archiveExtensions = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz")

    /** 清理危险控制字符与路径穿越片段，确保文件名安全可辨识。 */
    fun sanitizeFileName(raw: String, fallbackTsMs: Long = System.currentTimeMillis()): String {
        val cleaned = raw.trim()
            .replace('\\', '_')
            .replace('/', '_')
            .replace("..", "_")
            .filter { it.code >= 32 && it.code != 127 }
            .trim()
        return cleaned.ifBlank { "nexus_$fallbackTsMs.bin" }.take(120)
    }

    /**
     * 校验远端下载链接是否安全：
     * 仅放行标准 https（排除 file/content/javascript 及本机回环、内网私网地址，防止 SSRF 与危险跳转）。
     */
    fun isSafeDownloadUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "https") return false
        val host = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) return false
        if (privateHostPatterns.any { it.matches(host) }) return false
        if (host.endsWith(".local") || host.endsWith(".internal")) return false
        return true
    }

    /**
     * 沿用用户已确认的自动下载设置评估是否放行自动下载。
     * 返回 null 表示允许自动下载；返回中文原因表示需停留等待用户手动确认。
     */
    fun evaluateAutoDownloadBlockReason(
        sizeBytes: Long?,
        settings: FileTransferSettings,
        isOnWifi: Boolean,
    ): String? {
        if (settings.autoDownloadMaxMb <= 0) {
            return "已设为全部手动确认"
        }
        if (settings.wifiOnly && !isOnWifi) {
            return "当前非 Wi-Fi 网络，需手动确认"
        }
        if (sizeBytes == null || sizeBytes <= 0L) {
            return "文件大小未知，需手动确认"
        }
        val limitBytes = settings.autoDownloadMaxMb * 1024L * 1024L
        if (sizeBytes > limitBytes) {
            return "超过 ${settings.autoDownloadMaxMb} MB 自动上限"
        }
        return null
    }

    /** 提取小写扩展名（不含点）。 */
    fun extensionOf(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot >= fileName.lastIndex) return ""
        return fileName.substring(dot + 1).lowercase(Locale.ROOT).take(12)
    }

    /** 判断文件是否为图片（用于决定是否按设置存入系统相册）。 */
    fun isImageFile(fileName: String, mimeType: String): Boolean {
        if (mimeType.startsWith("image/", ignoreCase = true)) return true
        return extensionOf(fileName) in setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp")
    }

    /** 判断文件是否为压缩包（按用户要求默认直接调用系统应用选择器打开）。 */
    fun isArchiveFile(fileName: String, mimeType: String): Boolean {
        val ext = extensionOf(fileName)
        if (ext in archiveExtensions) return true
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        return lowerMime in setOf(
            "application/zip",
            "application/x-zip-compressed",
            "application/x-rar-compressed",
            "application/vnd.rar",
            "application/x-7z-compressed",
            "application/gzip",
            "application/x-tar",
        )
    }

    /** 推断更准确的 MIME 类型，避免系统应用选择器因通用 octet-stream 匹配不到已安装软件。 */
    fun resolveOpenMimeType(fileName: String, mimeType: String): String {
        val clean = mimeType.trim().lowercase(Locale.ROOT)
        if (clean.isNotEmpty() && clean != "application/octet-stream" && clean != "*/*") {
            return clean
        }
        return when (extensionOf(fileName)) {
            "pdf" -> "application/pdf"
            "md", "markdown" -> "text/markdown"
            "txt", "log", "json", "xml", "yaml", "yml", "csv" -> "text/plain"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            else -> "*/*"
        }
    }

    /** 返回面向用户的人类可读文件类型标签，未知时诚实显示“未知类型”。 */
    fun displayTypeLabel(fileName: String, mimeType: String): String {
        val ext = extensionOf(fileName)
        return when (ext) {
            "pdf" -> "PDF 文档"
            "md", "markdown" -> "Markdown 文档"
            "doc", "docx" -> "Word 文档"
            "xls", "xlsx" -> "Excel 表格"
            "csv" -> "CSV 表格"
            "ppt", "pptx" -> "演示文稿"
            "txt", "log" -> "文本文件"
            "json", "xml", "yaml", "yml" -> "${ext.uppercase(Locale.ROOT)} 文件"
            "zip", "rar", "7z", "tar", "gz", "tgz" -> "${ext.uppercase(Locale.ROOT)} 压缩包"
            "png", "jpg", "jpeg", "webp", "gif", "heic" -> "${ext.uppercase(Locale.ROOT)} 图片"
            "mp3", "wav", "m4a", "ogg", "flac" -> "${ext.uppercase(Locale.ROOT)} 音频"
            "mp4", "mov", "mkv", "webm" -> "${ext.uppercase(Locale.ROOT)} 视频"
            "apk" -> "APK 安装包"
            else -> {
                val lowerMime = mimeType.trim().lowercase(Locale.ROOT)
                when {
                    lowerMime == "application/pdf" -> "PDF 文档"
                    lowerMime.startsWith("image/") -> "图片文件"
                    lowerMime.startsWith("audio/") -> "音频文件"
                    lowerMime.startsWith("video/") -> "视频文件"
                    lowerMime.startsWith("text/") -> "文本文件"
                    ext.isNotEmpty() -> "${ext.uppercase(Locale.ROOT)} 文件"
                    lowerMime.isNotEmpty() && lowerMime != "application/octet-stream" -> lowerMime
                    else -> "未知类型"
                }
            }
        }
    }

    /** 格式化字节大小为 B / KB / MB / GB；未知或正在探测时不伪造 0。 */
    fun formatSizeLabel(sizeBytes: Long?, checking: Boolean = false): String {
        if (sizeBytes == null || sizeBytes <= 0L) {
            return if (checking) "正在确认大小" else "大小未知"
        }
        if (sizeBytes < 1024L) return "$sizeBytes B"
        val kb = sizeBytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    /** 状态机：启动或重试一次下载（递增 attempt，保证幂等与回调隔离）。 */
    fun markStartingDownload(current: ChatInboundFile, nowMs: Long = System.currentTimeMillis()): ChatInboundFile? {
        if (current.status == InboundFileStatus.DOWNLOADING) return null
        if (!current.hasDownloadSource) return null
        return current.copy(
            status = InboundFileStatus.DOWNLOADING,
            bytesDownloaded = 0L,
            statusDetail = "正在连接并下载...",
            attempt = current.attempt + 1,
            updatedAtMs = nowMs,
        )
    }

    /** 状态机：进度推进（忽略过期 attempt 或非下载态回调）。 */
    fun markProgress(
        current: ChatInboundFile,
        attempt: Int,
        bytesDownloaded: Long,
        totalSizeBytes: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ChatInboundFile? {
        if (current.status != InboundFileStatus.DOWNLOADING || current.attempt != attempt) return null
        val resolvedTotal = totalSizeBytes?.takeIf { it > 0L } ?: current.sizeBytes
        return current.copy(
            sizeBytes = resolvedTotal,
            bytesDownloaded = bytesDownloaded.coerceAtLeast(0L),
            statusDetail = null,
            updatedAtMs = nowMs,
        )
    }

    /** 状态机：下载成功并记录真实保存位置与 URI；清理内联暂存引用，保留气泡。 */
    fun markCompleted(
        current: ChatInboundFile,
        attempt: Int,
        savedUri: String,
        savedLocationLabel: String,
        finalSizeBytes: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ChatInboundFile? {
        if (current.status != InboundFileStatus.DOWNLOADING || current.attempt != attempt) return null
        val resolvedSize = finalSizeBytes?.takeIf { it > 0L } ?: current.sizeBytes ?: current.bytesDownloaded.takeIf { it > 0L }
        return current.copy(
            status = InboundFileStatus.COMPLETED,
            sizeBytes = resolvedSize,
            bytesDownloaded = resolvedSize ?: current.bytesDownloaded,
            savedUri = savedUri,
            savedLocationLabel = savedLocationLabel,
            statusDetail = null,
            inlineTempPath = null,
            updatedAtMs = nowMs,
        )
    }

    /** 状态机：下载失败，保留来源与元数据以便用户点击重试。 */
    fun markFailed(
        current: ChatInboundFile,
        attempt: Int,
        reason: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ChatInboundFile? {
        if (current.attempt != attempt) return null
        if (current.status == InboundFileStatus.CANCELLED || current.status == InboundFileStatus.COMPLETED) return null
        return current.copy(
            status = InboundFileStatus.FAILED,
            statusDetail = reason.ifBlank { "网络或存储异常，可点击重试" },
            updatedAtMs = nowMs,
        )
    }

    /** 状态机：用户取消等待或下载中任务；保留来源以便随时重新下载，不删气泡。 */
    fun markCancelled(current: ChatInboundFile, nowMs: Long = System.currentTimeMillis()): ChatInboundFile {
        if (current.status == InboundFileStatus.COMPLETED || current.status == InboundFileStatus.CLEANED) {
            return current
        }
        return current.copy(
            status = InboundFileStatus.CANCELLED,
            bytesDownloaded = 0L,
            statusDetail = "已取消，可重新下载",
            attempt = current.attempt + 1,
            updatedAtMs = nowMs,
        )
    }

    /** 状态机：显式清理已保存副本或暂存载荷；气泡保留并进入 CLEANED 事实态。 */
    fun markCleaned(current: ChatInboundFile, nowMs: Long = System.currentTimeMillis()): ChatInboundFile {
        return current.copy(
            status = InboundFileStatus.CLEANED,
            bytesDownloaded = 0L,
            savedUri = null,
            inlineTempPath = null,
            statusDetail = if (!current.sourceUrl.isNullOrBlank() || !current.remoteWorkspacePath.isNullOrBlank()) {
                "本地文件已清理，可重新下载"
            } else {
                "本地文件已清理"
            },
            updatedAtMs = nowMs,
        )
    }

    /**
     * 进程重启恢复：绝不留下卡死的“下载中/确认大小中”，明确转为可重试或待确认状态。
     */
    fun recoverAfterProcessRestart(current: ChatInboundFile, nowMs: Long = System.currentTimeMillis()): ChatInboundFile {
        return when (current.status) {
            InboundFileStatus.DOWNLOADING -> current.copy(
                status = InboundFileStatus.FAILED,
                statusDetail = "上次下载被中断，点击重试",
                updatedAtMs = nowMs,
            )
            InboundFileStatus.CHECKING_SIZE -> current.copy(
                status = InboundFileStatus.AWAITING_CONFIRMATION,
                statusDetail = "上次未能确认大小，请手动确认下载",
                updatedAtMs = nowMs,
            )
            else -> current
        }
    }

    fun encode(file: ChatInboundFile): JSONObject = JSONObject().apply {
        put("tid", file.transferId)
        put("bid", file.batchId)
        put("name", file.fileName)
        put("mime", file.mimeType)
        if (file.sizeBytes != null && file.sizeBytes > 0L) put("size", file.sizeBytes)
        put("dl", file.bytesDownloaded)
        put("status", file.status.name)
        if (!file.statusDetail.isNullOrBlank()) put("detail", file.statusDetail)
        if (!file.caption.isNullOrBlank()) put("caption", file.caption)
        if (!file.sourceUrl.isNullOrBlank()) put("url", file.sourceUrl)
        if (!file.remoteWorkspacePath.isNullOrBlank()) put("wpath", file.remoteWorkspacePath)
        if (!file.inlineTempPath.isNullOrBlank()) put("tmp", file.inlineTempPath)
        if (!file.savedUri.isNullOrBlank()) put("uri", file.savedUri)
        if (!file.savedLocationLabel.isNullOrBlank()) put("loc", file.savedLocationLabel)
        put("att", file.attempt)
        put("upd", file.updatedAtMs)
    }

    fun decode(obj: JSONObject?): ChatInboundFile? {
        if (obj == null) return null
        val tid = obj.optString("tid", "").trim()
        val name = obj.optString("name", "").trim()
        if (tid.isEmpty() || name.isEmpty()) return null
        val status = runCatching {
            InboundFileStatus.valueOf(obj.optString("status", InboundFileStatus.AWAITING_CONFIRMATION.name))
        }.getOrDefault(InboundFileStatus.AWAITING_CONFIRMATION)
        val rawSize = obj.optLong("size", 0L)
        return ChatInboundFile(
            transferId = tid,
            batchId = obj.optString("bid", tid).ifBlank { tid },
            fileName = name,
            mimeType = obj.optString("mime", "application/octet-stream").ifBlank { "application/octet-stream" },
            sizeBytes = rawSize.takeIf { it > 0L },
            bytesDownloaded = obj.optLong("dl", 0L).coerceAtLeast(0L),
            status = status,
            statusDetail = obj.optString("detail", "").ifBlank { null },
            caption = obj.optString("caption", "").ifBlank { null },
            sourceUrl = obj.optString("url", "").ifBlank { null },
            remoteWorkspacePath = obj.optString("wpath", "").ifBlank { null },
            inlineTempPath = obj.optString("tmp", "").ifBlank { null },
            savedUri = obj.optString("uri", "").ifBlank { null },
            savedLocationLabel = obj.optString("loc", "").ifBlank { null },
            attempt = obj.optInt("att", 0).coerceAtLeast(0),
            updatedAtMs = obj.optLong("upd", System.currentTimeMillis()),
        )
    }
}
