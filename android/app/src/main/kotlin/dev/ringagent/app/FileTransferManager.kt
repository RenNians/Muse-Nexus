package dev.ringagent.app

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
 * 统一封装由云端 Muse 通过官方通道下发的文件/图片推送请求。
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
 * 3. 流式 32 KB 分块写入系统 MediaStore（图片入相册 / 其他入 Download/Nexus），不占大内存。
 */
class FileTransferManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("ringagent_p0_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingOffers = ConcurrentHashMap<String, IncomingFileRequest>()
    private val activeDownloads = ConcurrentHashMap<String, Job>()
    private val activeConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private val cancelledTransfers = ConcurrentHashMap.newKeySet<String>()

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
        cancelledTransfers.remove(transferId)
        val job = scope.launch {
            executeDownload(req, hardCapBytes = null)
        }
        activeDownloads[transferId] = job
        job.invokeOnCompletion {
            activeDownloads.remove(transferId, job)
            cancelledTransfers.remove(transferId)
        }
    }

    /** 取消待确认请求或中断正在进行的下载；已写入一半的 MediaStore 条目由写入方负责清理。 */
    fun rejectTransfer(transferId: String) {
        pendingOffers.remove(transferId)
        cancelledTransfers += transferId
        activeDownloads.remove(transferId)?.cancel()
        activeConnections.remove(transferId)?.let { conn ->
            runCatching { conn.disconnect() }
        }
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
                progress = 0f,
            )
        )

        try {
            ensureNotCancelled(req.transferId)
            // 手动确认不再等于“无上限”：始终受 2 GiB 绝对值与手机剩余空间双重约束。
            val effectiveCap = hardCapBytes ?: manualDownloadHardCapBytes(req.sizeBytes)
            val savedTarget = if (req.contentBase64 != null) {
                val estimatedBytes = (req.contentBase64.length * 3L) / 4L
                if (estimatedBytes > effectiveCap) throw sizeCapExceeded(effectiveCap)
                val decoded = Base64.decode(req.contentBase64, Base64.DEFAULT)
                if (decoded.size.toLong() > effectiveCap) {
                    throw sizeCapExceeded(effectiveCap)
                }
                ensureNotCancelled(req.transferId)
                reportProgress(req.transferId, 0.5f, "正在写入 ${formatByteSize(decoded.size.toLong())}...")
                writeToStorage(req.fileName, req.mimeType) { out -> out.write(decoded) }
            } else {
                val url = req.url ?: throw IllegalArgumentException("缺少下载地址")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                }
                activeConnections[req.transferId] = conn
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("下载失败（HTTP $code）")
                    }
                    val totalHint = listOf(req.sizeBytes, conn.contentLengthLong).filter { it > 0L }.maxOrNull() ?: 0L
                    if (totalHint > effectiveCap) throw sizeCapExceeded(effectiveCap)
                    conn.inputStream.use { input ->
                        writeToStorage(req.fileName, req.mimeType) { out ->
                            copyStreamWithCap(input, out, effectiveCap, req.transferId, totalHint) { received, total ->
                                val fraction = if (total > 0L) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                                val status = if (total > 0L) {
                                    val percent = (fraction!! * 100).toInt().coerceIn(0, 100)
                                    "正在接收 $percent% · ${formatByteSize(received)} / ${formatByteSize(total)}"
                                } else {
                                    "已接收 ${formatByteSize(received)} · 总大小未知"
                                }
                                reportProgress(req.transferId, fraction, status)
                            }
                        }
                    }
                } finally {
                    activeConnections.remove(req.transferId, conn)
                    conn.disconnect()
                }
            }

            ensureNotCancelled(req.transferId)
            reportProgress(req.transferId, 1f, "写入完成，正在保存...")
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
        } catch (err: Throwable) {
            if (err is CancellationException || err is TransferCancelledException) {
                Log.i(TAG, "File transfer cancelled by user: ${req.transferId}")
                DynamicIslandController.dismissTransient()
                return
            }
            Log.e(TAG, "File transfer failed: ${err.message}", err)
            DynamicIslandController.showAlert(
                title = "接收失败：${req.fileName}",
                message = err.message ?: "网络或存储异常",
                accentHex = 0xFFFB7185L,
                durationMs = 5_000L,
            )
        }
    }

    private fun copyStreamWithCap(
        input: InputStream,
        output: OutputStream,
        capBytes: Long,
        transferId: String,
        totalHint: Long,
        onProgress: (received: Long, totalHint: Long) -> Unit,
    ) {
        val buf = ByteArray(32 * 1024)
        var total = 0L
        var lastReportAt = 0L
        while (true) {
            ensureNotCancelled(transferId)
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > capBytes) {
                throw sizeCapExceeded(capBytes)
            }
            output.write(buf, 0, n)
            val now = System.currentTimeMillis()
            if (now - lastReportAt >= PROGRESS_INTERVAL_MS) {
                lastReportAt = now
                onProgress(total, totalHint)
            }
        }
        output.flush()
        onProgress(total, totalHint)
    }

    private fun reportProgress(transferId: String, progress: Float?, statusText: String) {
        DynamicIslandController.updateFileProgress(transferId, progress, statusText)
    }

    private fun ensureNotCancelled(transferId: String) {
        if (transferId in cancelledTransfers) throw TransferCancelledException()
    }

    private fun manualDownloadHardCapBytes(declaredSize: Long): Long {
        val stat = StatFs(appContext.filesDir.absolutePath)
        val spaceBudget = (stat.availableBytes - MIN_FREE_SPACE_RESERVE_BYTES).coerceAtLeast(0L)
        val cap = minOf(MANUAL_DOWNLOAD_HARD_CAP_BYTES, spaceBudget)
        if (cap <= 0L) {
            throw IllegalStateException("手机剩余空间不足（需至少保留 ${formatByteSize(MIN_FREE_SPACE_RESERVE_BYTES)}），无法接收文件")
        }
        if (declaredSize > cap) throw sizeCapExceeded(cap)
        return cap
    }

    private fun sizeCapExceeded(capBytes: Long): IllegalStateException =
        IllegalStateException("文件超过安全下载上限 ${formatByteSize(capBytes)}，已中止")

    private class TransferCancelledException : Exception()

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
                Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Nexus", "系统相册 / Nexus")
            } else {
                Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Nexus", "下载目录 / Nexus")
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
                "Nexus",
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
        return cleaned.ifBlank { "nexus_${System.currentTimeMillis()}.bin" }.take(120)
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
        private const val PROGRESS_INTERVAL_MS = 120L
        private const val MANUAL_DOWNLOAD_HARD_CAP_BYTES = 2L * 1024L * 1024L * 1024L
        private const val MIN_FREE_SPACE_RESERVE_BYTES = 256L * 1024L * 1024L
        const val PREF_AUTO_MAX_MB = "file_auto_download_max_mb"
        const val PREF_WIFI_ONLY = "file_auto_download_wifi_only"
        const val PREF_SAVE_IMAGES_GALLERY = "file_save_images_gallery"
    }
}
