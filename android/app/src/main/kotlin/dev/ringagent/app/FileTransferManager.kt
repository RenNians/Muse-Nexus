package dev.ringagent.app

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 灵动岛文件/图片自动下载安全策略配置（防大文件榨干内存与流量）。
 */
data class FileTransferSettings(
    val autoDownloadMaxMb: Int = 10,
    val wifiOnly: Boolean = true,
    val saveImagesToGallery: Boolean = true,
)

/**
 * 统一封装来自 Muse 官方指令或 LA VPS MCP 的文件/图片推送请求。
 */
data class IncomingFileRequest(
    val transferId: String,
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val url: String? = null,
    val contentBase64: String? = null,
    val caption: String? = null,
)

/**
 * 灵动岛文件与图片传输管理器。
 *
 * 安全红线：
 * 1. 自动下载严格检查「单文件体积上限（默认 <= 10 MB）」与「仅 Wi-Fi」开关；
 * 2. 超限、大小未知或蜂窝网络下绝不静默下载，直接弹出顶部灵动岛卡片由用户点击「确认下载」；
 * 3. 流式 32 KB 分块写入系统 MediaStore（图片入相册 / 其他入 Download/RingAgent），不占大内存。
 */
class FileTransferManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("ringagent_p0_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingOffers = ConcurrentHashMap<String, IncomingFileRequest>()

    fun loadSettings(): FileTransferSettings = FileTransferSettings(
        autoDownloadMaxMb = prefs.getInt(PREF_AUTO_MAX_MB, 10).coerceIn(0, 200),
        wifiOnly = prefs.getBoolean(PREF_WIFI_ONLY, true),
        saveImagesToGallery = prefs.getBoolean(PREF_SAVE_IMAGES_GALLERY, true),
    )

    fun saveSettings(settings: FileTransferSettings) {
        prefs.edit()
            .putInt(PREF_AUTO_MAX_MB, settings.autoDownloadMaxMb.coerceIn(0, 200))
            .putBoolean(PREF_WIFI_ONLY, settings.wifiOnly)
            .putBoolean(PREF_SAVE_IMAGES_GALLERY, settings.saveImagesToGallery)
            .apply()
    }

    /**
     * 接收一个文件传输请求，决定自动静默保存还是弹出灵动岛手动确认卡片。
     * 返回初始决策状态字符串，便于直接回报给云端 Muse。
     */
    fun handleIncomingOffer(raw: IncomingFileRequest): String {
        val safeName = sanitizeFileName(raw.fileName)
        val cleanUrl = raw.url?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        val cleanB64 = raw.contentBase64?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUrl == null && cleanB64 == null) {
            return "rejected_invalid_source"
        }

        val req = raw.copy(fileName = safeName, url = cleanUrl, contentBase64 = cleanB64)
        val settings = loadSettings()
        val limitBytes = settings.autoDownloadMaxMb * 1024L * 1024L

        // 若有 Base64 内联体，直接估算字节数；若是 URL 且未提供大小，异步先用 HEAD 探测大小
        if (cleanB64 == null && req.sizeBytes <= 0L && cleanUrl != null) {
            scope.launch {
                val probedSize = probeContentLength(cleanUrl)
                evaluateAndDispatch(req.copy(sizeBytes = probedSize), settings, limitBytes)
            }
            return "checking_size"
        }

        val effectiveSize = if (req.sizeBytes > 0L) {
            req.sizeBytes
        } else {
            ((cleanB64?.length ?: 0) * 3L) / 4L
        }
        val finalReq = req.copy(sizeBytes = effectiveSize)
        val decision = checkAutoDownloadDecision(finalReq, settings, limitBytes)
        scope.launch {
            evaluateAndDispatch(finalReq, settings, limitBytes)
        }
        return if (decision == null) "auto_downloading" else "awaiting_user_confirmation"
    }

    /** 用户在顶部灵动岛点击「确认下载」后启动流式下载。 */
    fun confirmDownload(transferId: String) {
        val req = pendingOffers.remove(transferId) ?: run {
            DynamicIslandController.dismissTransient()
            return
        }
        scope.launch {
            executeDownload(req, hardCapBytes = null)
        }
    }

    /** 用户在顶部灵动岛点击「取消」后丢弃待下载请求。 */
    fun rejectTransfer(transferId: String) {
        pendingOffers.remove(transferId)
        DynamicIslandController.dismissTransient()
    }

    private suspend fun evaluateAndDispatch(
        req: IncomingFileRequest,
        settings: FileTransferSettings,
        limitBytes: Long,
    ) {
        val blockReason = checkAutoDownloadDecision(req, settings, limitBytes)
        if (blockReason == null) {
            executeDownload(req, hardCapBytes = limitBytes)
        } else {
            pendingOffers[req.transferId] = req
            DynamicIslandController.showFilePrompt(
                DynamicIslandState.FilePrompt(
                    transferId = req.transferId,
                    fileName = req.fileName,
                    sizeLabel = formatByteSize(req.sizeBytes),
                    statusText = blockReason,
                    requiresConfirmation = true,
                )
            )
        }
    }

    /** 返回 null 表示允许自动下载；返回中文原因表示必须拦截并弹灵动岛确认。 */
    private fun checkAutoDownloadDecision(
        req: IncomingFileRequest,
        settings: FileTransferSettings,
        limitBytes: Long,
    ): String? {
        if (settings.autoDownloadMaxMb <= 0) {
            return "已设为手动确认模式"
        }
        if (settings.wifiOnly && !isOnWifi()) {
            return "非 Wi-Fi 网络，点击确认下载"
        }
        if (req.sizeBytes <= 0L) {
            return "文件大小未知，需手动确认"
        }
        if (req.sizeBytes > limitBytes) {
            return "超过 ${settings.autoDownloadMaxMb} MB 自动限额"
        }
        return null
    }

    private fun executeDownload(req: IncomingFileRequest, hardCapBytes: Long?) {
        DynamicIslandController.showFilePrompt(
            DynamicIslandState.FilePrompt(
                transferId = req.transferId,
                fileName = req.fileName,
                sizeLabel = formatByteSize(req.sizeBytes),
                statusText = "正在接收保存...",
                requiresConfirmation = false,
            )
        )

        runCatching {
            val savedTarget = if (req.contentBase64 != null) {
                val decoded = Base64.decode(req.contentBase64, Base64.DEFAULT)
                if (hardCapBytes != null && decoded.size.toLong() > hardCapBytes) {
                    throw IllegalStateException("实际体积超出自动下载上限")
                }
                writeToStorage(req.fileName, req.mimeType) { out -> out.write(decoded) }
            } else {
                val url = req.url ?: throw IllegalArgumentException("缺少下载地址")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("下载失败（HTTP $code）")
                    }
                    conn.inputStream.use { input ->
                        writeToStorage(req.fileName, req.mimeType) { out ->
                            copyStreamWithCap(input, out, hardCapBytes)
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }

            Log.i(TAG, "Saved file ${req.fileName} -> $savedTarget")
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.FILE,
                title = "已保存文件：${req.fileName}",
                detail = "${formatByteSize(req.sizeBytes)} · 已存入 $savedTarget",
            )
            DynamicIslandController.showAlert(
                title = "已保存：${req.fileName}",
                message = req.caption?.takeIf { it.isNotBlank() } ?: "已存入 $savedTarget",
                accentHex = 0xFF34D399L,
                durationMs = 5_500L,
            )
        }.onFailure { err ->
            Log.e(TAG, "File transfer failed: ${err.message}", err)
            DynamicIslandController.showAlert(
                title = "接收失败：${req.fileName}",
                message = err.message ?: "网络或存储异常",
                accentHex = 0xFFFB7185L,
                durationMs = 5_000L,
            )
        }
    }

    private fun copyStreamWithCap(input: InputStream, output: OutputStream, capBytes: Long?) {
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (capBytes != null && total > capBytes) {
                throw IllegalStateException("流式下载中途超过自动上限，已中止")
            }
            output.write(buf, 0, n)
        }
        output.flush()
    }

    private fun writeToStorage(
        fileName: String,
        mimeType: String,
        writer: (OutputStream) -> Unit,
    ): String {
        val settings = loadSettings()
        val isImage = mimeType.startsWith("image/", ignoreCase = true) ||
            fileName.endsWith(".png", true) ||
            fileName.endsWith(".jpg", true) ||
            fileName.endsWith(".jpeg", true) ||
            fileName.endsWith(".webp", true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val (collection, relativePath, label) = if (isImage && settings.saveImagesToGallery) {
                Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/RingAgent", "系统相册 / RingAgent")
            } else {
                Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/RingAgent", "下载目录 / RingAgent")
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建系统媒体文件条目")
            try {
                resolver.openOutputStream(uri)?.use(writer)
                    ?: throw IllegalStateException("无法打开写入流")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return label
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val dir = File(
                appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir,
                "RingAgent",
            ).apply { mkdirs() }
            val outFile = File(dir, fileName)
            FileOutputStream(outFile).use(writer)
            return outFile.absolutePath
        }
    }

    private fun probeContentLength(url: String): Long {
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = true
            }
            try {
                conn.contentLengthLong.coerceAtLeast(0L)
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(0L)
    }

    private fun isOnWifi(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim()
            .replace('\\', '_')
            .replace('/', '_')
            .replace("..", "_")
            .filter { it.code >= 32 }
        return cleaned.ifBlank { "ringagent_${System.currentTimeMillis()}.bin" }.take(120)
    }

    private fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "大小未知"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format("%.2f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }

    companion object {
        private const val TAG = "FileTransfer"
        const val PREF_AUTO_MAX_MB = "file_auto_download_max_mb"
        const val PREF_WIFI_ONLY = "file_auto_download_wifi_only"
        const val PREF_SAVE_IMAGES_GALLERY = "file_save_images_gallery"
    }
}
