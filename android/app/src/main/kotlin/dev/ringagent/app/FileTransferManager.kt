package dev.ringagent.app

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import dev.ringagent.app.island.IslandFileEntry
import dev.ringagent.app.island.IslandFileStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 入站文件/图片自动下载安全策略配置（防大文件榨干内存与流量）。
 */
data class FileTransferSettings(
    val autoDownloadMaxMb: Int = 10,
    val wifiOnly: Boolean = true,
    val saveImagesToGallery: Boolean = true,
)

/**
 * 统一封装由云端 Muse 通过官方通道（nexus.send_file）下发的文件推送请求。
 */
data class IncomingFileRequest(
    val transferId: String,
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val url: String? = null,
    val contentBase64: String? = null,
    val caption: String? = null,
    val batchId: String = transferId,
)

/** 文件写入系统存储后的真实回执，包含可读 content:// URI 与面向用户的保存位置名称。 */
data class SavedFileResult(
    val contentUri: String,
    val locationLabel: String,
    val writtenBytes: Long,
)

/**
 * 入站文件传输统一管理器（进程级单例，以聊天气泡为唯一总账本）。
 *
 * 核心约束：
 * 1. 自动下载严格沿用「单文件体积上限（默认 <= 10 MB）」与「仅 Wi-Fi」开关；
 * 2. 所有入站文件先写入聊天时间线作为独立持久气泡，取消/失败/重启永不删除气泡；
 * 3. 限制并发下载队列（最多 3 个同时传输），同一 transferId 重复点击幂等；
 * 4. 校验 HTTPS 安全来源并拦截危险内网重定向，流式 32 KB 分块原子写入系统存储；
 * 5. 保存真实 content:// URI 与用户可读目录名，支持任意类型快捷打开（压缩包默认拉起系统选择器）。
 */
class FileTransferManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("ringagent_p0_prefs", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSemaphore = Semaphore(permits = MAX_CONCURRENT_DOWNLOADS)
    private val activeDownloads = ConcurrentHashMap<String, Job>()
    private val activeConnections = ConcurrentHashMap<String, HttpURLConnection>()

    /** 由 MuseGadgetController 注入的官方 Noise XX 工作区文件流式读取器（GET /fs/raw/<path>）。 */
    @Volatile
    private var workspaceFileFetcher: (suspend (
        remotePath: String,
        maxBytes: Long,
        output: OutputStream,
        onChunk: (receivedBytes: Long) -> Unit,
    ) -> Long)? = null

    fun setWorkspaceFileFetcher(
        fetcher: (suspend (
            remotePath: String,
            maxBytes: Long,
            output: OutputStream,
            onChunk: (receivedBytes: Long) -> Unit,
        ) -> Long)?,
    ) {
        workspaceFileFetcher = fetcher
    }

    /**
     * 当实时聊天流收到官方 delta.presentation(kind=file) 气泡后，按与 nexus.send_file 相同的自动策略决定立即下载或等待确认。
     */
    fun onLiveOfficialChatFileArrived(transferId: String) {
        val file = RingChatAndFeedStore.findInboundFile(transferId) ?: return
        if (file.status != InboundFileStatus.AWAITING_CONFIRMATION) return
        val settings = loadSettings()
        val blockReason = InboundFilePolicy.evaluateAutoDownloadBlockReason(file.sizeBytes, settings, isOnWifi())
        if (blockReason == null) {
            startDownloadTask(
                transferId = transferId,
                hardCapBytes = settings.autoDownloadMaxMb * 1024L * 1024L,
            )
        } else {
            val waiting = RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
                cur.copy(statusDetail = blockReason, updatedAtMs = System.currentTimeMillis())
            } ?: return
            publishWaitingPrompt(waiting)
        }
    }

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
     * 接收一个入站文件请求：立即落为聊天里的独立文件气泡，再按策略自动下载或等待用户确认。
     * 返回初始决策状态字符串，便于直接回报给云端 Muse。
     */
    fun handleIncomingOffer(raw: IncomingFileRequest): String {
        val now = System.currentTimeMillis()
        val safeName = InboundFilePolicy.sanitizeFileName(raw.fileName, now)
        val cleanUrl = raw.url?.trim()?.takeIf { InboundFilePolicy.isSafeDownloadUrl(it) }
        val cleanB64 = raw.contentBase64?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanUrl == null && cleanB64 == null) {
            Log.w(TAG, "Rejected file offer ${raw.transferId}: invalid or unsafe source")
            return "rejected_invalid_source"
        }

        // 内联 Base64 先解码落到私有暂存目录，不把大字符串塞进 SharedPreferences XML。
        var inlineTempPath: String? = null
        var decodedInlineSize: Long? = null
        if (cleanB64 != null) {
            val staged = stageBase64ToTempFile(raw.transferId, cleanB64)
            if (staged == null) {
                Log.w(TAG, "Rejected file offer ${raw.transferId}: invalid base64 payload")
                return "rejected_invalid_source"
            }
            inlineTempPath = staged.first.absolutePath
            decodedInlineSize = staged.second
        }

        val knownSize = decodedInlineSize ?: raw.sizeBytes.takeIf { it > 0L }
        val settings = loadSettings()
        val cleanCaption = raw.caption?.trim()?.takeIf { it.isNotEmpty() }

        // URL 且未知大小时：先立刻生成“等待确认 · 确认大小中”聊天气泡，再异步 HEAD 探测决定分流。
        if (inlineTempPath == null && knownSize == null && cleanUrl != null) {
            val initial = ChatInboundFile(
                transferId = raw.transferId,
                batchId = raw.batchId,
                fileName = safeName,
                mimeType = raw.mimeType,
                sizeBytes = null,
                status = InboundFileStatus.CHECKING_SIZE,
                statusDetail = "正在确认文件大小...",
                caption = cleanCaption,
                sourceUrl = cleanUrl,
                updatedAtMs = now,
            )
            RingChatAndFeedStore.upsertInboundFileMessage(initial, createdAtMs = now, persist = true)
            scope.launch {
                val probedSize = probeContentLength(cleanUrl).takeIf { it > 0L }
                val latest = RingChatAndFeedStore.findInboundFile(raw.transferId) ?: return@launch
                if (latest.status != InboundFileStatus.CHECKING_SIZE) return@launch
                val blockReason = InboundFilePolicy.evaluateAutoDownloadBlockReason(probedSize, settings, isOnWifi())
                if (blockReason == null) {
                    val ready = RingChatAndFeedStore.updateInboundFile(raw.transferId, persist = true) { cur ->
                        cur.copy(sizeBytes = probedSize, statusDetail = null)
                    } ?: return@launch
                    startDownloadTask(
                        transferId = ready.transferId,
                        hardCapBytes = settings.autoDownloadMaxMb * 1024L * 1024L,
                    )
                } else {
                    val waiting = RingChatAndFeedStore.updateInboundFile(raw.transferId, persist = true) { cur ->
                        cur.copy(
                            sizeBytes = probedSize,
                            status = InboundFileStatus.AWAITING_CONFIRMATION,
                            statusDetail = blockReason,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } ?: return@launch
                    publishWaitingPrompt(waiting)
                }
            }
            return "checking_size"
        }

        val blockReason = InboundFilePolicy.evaluateAutoDownloadBlockReason(knownSize, settings, isOnWifi())
        val initial = ChatInboundFile(
            transferId = raw.transferId,
            batchId = raw.batchId,
            fileName = safeName,
            mimeType = raw.mimeType,
            sizeBytes = knownSize,
            status = InboundFileStatus.AWAITING_CONFIRMATION,
            statusDetail = blockReason,
            caption = cleanCaption,
            sourceUrl = cleanUrl,
            inlineTempPath = inlineTempPath,
            updatedAtMs = now,
        )
        RingChatAndFeedStore.upsertInboundFileMessage(initial, createdAtMs = now, persist = true)

        return if (blockReason == null) {
            startDownloadTask(
                transferId = raw.transferId,
                hardCapBytes = settings.autoDownloadMaxMb * 1024L * 1024L,
            )
            "auto_downloading"
        } else {
            publishWaitingPrompt(initial)
            "awaiting_user_confirmation"
        }
    }

    /**
     * 聊天页或灵动岛点击「下载 / 重试 / 重新下载」的统一入口。
     * 同一任务正在下载时自动幂等忽略，防止重复发起并发请求。
     */
    fun confirmDownload(transferId: String) {
        startDownloadTask(transferId = transferId, hardCapBytes = null)
    }

    /**
     * 聊天页或灵动岛点击「取消」的统一入口：
     * 中断在途下载、清理未完成半成品，将聊天气泡置为「已取消」并保留重下来源，绝不删气泡。
     */
    fun rejectTransfer(transferId: String) {
        val updated = RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
            InboundFilePolicy.markCancelled(cur)
        }
        activeDownloads.remove(transferId)?.cancel()
        activeConnections.remove(transferId)?.let { conn ->
            runCatching { conn.disconnect() }
        }
        if (updated != null) {
            DynamicIslandController.upsertFileTransfer(
                IslandFileEntry(
                    transferId = updated.transferId,
                    fileName = updated.fileName,
                    sizeLabel = InboundFilePolicy.formatSizeLabel(updated.sizeBytes),
                    mimeType = updated.mimeType,
                    status = IslandFileStatus.CANCELLED,
                    statusDetail = "已取消，可在对话中重新下载",
                ),
            )
        } else {
            DynamicIslandController.removeFileTransfer(transferId)
        }
    }

    /**
     * 显式清理某个入站文件的本地载荷/副本引用；聊天气泡本身永久保留并标为「已清理」。
     */
    fun cleanDownloadedContent(transferId: String) {
        val current = RingChatAndFeedStore.findInboundFile(transferId) ?: return
        if (current.status == InboundFileStatus.DOWNLOADING) {
            rejectTransfer(transferId)
        }
        current.inlineTempPath?.let { path -> runCatching { File(path).delete() } }
        RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
            InboundFilePolicy.markCleaned(cur)
        }
        DynamicIslandController.removeFileTransfer(transferId)
    }

    /**
     * 使用系统快捷方式打开已保存的文件（压缩包或指定 forceChooser 时总是弹出系统应用选择器）。
     * 返回可读错误原因，绝不因外部删除文件或缺少处理应用而崩溃。
     */
    fun openSavedFile(
        context: Context,
        transferId: String,
        forceChooser: Boolean = false,
    ): Result<Unit> {
        val file = RingChatAndFeedStore.findInboundFile(transferId)
            ?: return Result.failure(IllegalStateException("未找到该文件记录"))
        if (file.status != InboundFileStatus.COMPLETED || file.savedUri.isNullOrBlank()) {
            return Result.failure(IllegalStateException("文件尚未下载完成或本地副本已清理"))
        }
        val uri = resolveReadableUri(context, file.savedUri)
            ?: return Result.failure(IllegalStateException("本地文件位置已失效，请重新下载"))

        // 预先验证 URI 是否仍可读，避免文件被用户在系统文件管理器删掉后静默失败。
        val readable = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
        if (!readable) {
            return Result.failure(IllegalStateException("本地文件已被移动或删除，可点击重新下载"))
        }

        val mime = InboundFilePolicy.resolveOpenMimeType(file.fileName, file.mimeType)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val useChooser = forceChooser || InboundFilePolicy.isArchiveFile(file.fileName, file.mimeType)
        val launchIntent = if (useChooser) {
            Intent.createChooser(viewIntent, "选择应用打开 ${file.fileName}").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        } else {
            viewIntent
        }

        return try {
            context.startActivity(launchIntent)
            Result.success(Unit)
        } catch (_: ActivityNotFoundException) {
            // 精确 MIME 找不到处理程序时，自动降级为通配选择器再尝试一次，给用户兜底选择。
            if (!useChooser && mime != "*/*") {
                val fallback = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(fallback, "选择应用打开 ${file.fileName}").apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(chooser) }
                    .recoverCatching { throw IllegalStateException("手机上暂未安装可打开此类文件的应用") }
            } else {
                Result.failure(IllegalStateException("手机上暂未安装可打开此类文件的应用"))
            }
        } catch (err: Throwable) {
            Result.failure(IllegalStateException("无法打开文件：${err.message ?: "系统拒绝打开"}"))
        }
    }

    private fun startDownloadTask(transferId: String, hardCapBytes: Long?) {
        val started = RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
            InboundFilePolicy.markStartingDownload(cur)
        } ?: return

        val attempt = started.attempt
        val job = scope.launch {
            downloadSemaphore.withPermit {
                executeDownload(started, attempt = attempt, hardCapBytes = hardCapBytes)
            }
        }
        activeDownloads[transferId] = job
        job.invokeOnCompletion {
            activeDownloads.remove(transferId, job)
        }
    }

    private suspend fun executeDownload(
        snapshot: ChatInboundFile,
        attempt: Int,
        hardCapBytes: Long?,
    ) {
        val transferId = snapshot.transferId
        if (!isAttemptStillActive(transferId, attempt)) return

        DynamicIslandController.upsertFileTransfer(
            IslandFileEntry(
                transferId = transferId,
                fileName = snapshot.fileName,
                sizeLabel = InboundFilePolicy.formatSizeLabel(snapshot.sizeBytes),
                mimeType = snapshot.mimeType,
                status = IslandFileStatus.DOWNLOADING,
                progress = 0f,
                statusDetail = "正在接收保存...",
                requiresConfirmation = false,
            ),
        )

        try {
            ensureAttemptActive(transferId, attempt)
            val effectiveCap = hardCapBytes ?: manualDownloadHardCapBytes(snapshot.sizeBytes ?: 0L)
            val saved = if (!snapshot.inlineTempPath.isNullOrBlank()) {
                val stagedFile = File(snapshot.inlineTempPath)
                if (!stagedFile.isFile) {
                    throw IllegalStateException("暂存文件内容已失效，请让 Muse 重新发送")
                }
                val totalSize = stagedFile.length()
                if (totalSize > effectiveCap) throw sizeCapExceeded(effectiveCap)
                FileInputStream(stagedFile).use { input ->
                    writeToStorage(snapshot.fileName, snapshot.mimeType) { out ->
                        copyStreamWithCap(input, out, effectiveCap, transferId, attempt, totalSize) { received, total ->
                            reportProgress(transferId, attempt, received, total)
                        }
                    }
                }
            } else if (!snapshot.remoteWorkspacePath.isNullOrBlank()) {
                val fetcher = workspaceFileFetcher
                    ?: throw IllegalStateException("官方加密通道尚未就绪，请稍后重试")
                val totalHint = snapshot.sizeBytes ?: 0L
                if (totalHint > effectiveCap) throw sizeCapExceeded(effectiveCap)
                var lastReportAt = 0L
                writeToStorageSuspend(snapshot.fileName, snapshot.mimeType) { out ->
                    fetcher(snapshot.remoteWorkspacePath, effectiveCap, out) { received ->
                        ensureAttemptActive(transferId, attempt)
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= PROGRESS_INTERVAL_MS || (totalHint > 0L && received >= totalHint)) {
                            lastReportAt = now
                            reportProgress(transferId, attempt, received, totalHint)
                        }
                    }
                }
            } else {
                val url = snapshot.sourceUrl?.takeIf { InboundFilePolicy.isSafeDownloadUrl(it) }
                    ?: throw IllegalArgumentException("下载地址无效或不符合安全要求")
                val conn = openSafeHttpConnection(url, method = "GET")
                activeConnections[transferId] = conn
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException(describeHttpFailure(code))
                    }
                    val totalHint = listOf(snapshot.sizeBytes ?: 0L, conn.contentLengthLong)
                        .filter { it > 0L }
                        .maxOrNull() ?: 0L
                    if (totalHint > effectiveCap) throw sizeCapExceeded(effectiveCap)
                    conn.inputStream.use { input ->
                        writeToStorage(snapshot.fileName, snapshot.mimeType) { out ->
                            copyStreamWithCap(input, out, effectiveCap, transferId, attempt, totalHint) { received, total ->
                                reportProgress(transferId, attempt, received, total)
                            }
                        }
                    }
                } finally {
                    activeConnections.remove(transferId, conn)
                    conn.disconnect()
                }
            }

            ensureAttemptActive(transferId, attempt)
            // 下载成功后清理私有暂存载荷，气泡本身保留并写入真实保存路径与 URI。
            snapshot.inlineTempPath?.let { path -> runCatching { File(path).delete() } }

            val completed = RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
                InboundFilePolicy.markCompleted(
                    current = cur,
                    attempt = attempt,
                    savedUri = saved.contentUri,
                    savedLocationLabel = saved.locationLabel,
                    finalSizeBytes = saved.writtenBytes,
                )
            } ?: return

            Log.i(TAG, "Saved inbound file tid=$transferId bytes=${saved.writtenBytes} loc=${saved.locationLabel}")
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.FILE,
                title = "已保存文件：${completed.fileName}",
                detail = "${InboundFilePolicy.formatSizeLabel(completed.sizeBytes)} · 已保存到 ${saved.locationLabel}",
            )
            // 更新统一文件中心终态：前台展示轻量胶囊，后台自动展开 3 秒展示保存路径与直接打开入口。
            DynamicIslandController.upsertFileTransfer(
                IslandFileEntry(
                    transferId = transferId,
                    fileName = completed.fileName,
                    sizeLabel = InboundFilePolicy.formatSizeLabel(completed.sizeBytes),
                    mimeType = completed.mimeType,
                    status = IslandFileStatus.COMPLETED,
                    progress = 1f,
                    statusDetail = "已保存到 ${saved.locationLabel}",
                    savedLocationLabel = saved.locationLabel,
                    requiresConfirmation = false,
                ),
            )
        } catch (err: Throwable) {
            if (err is CancellationException || err is TransferCancelledException || !isAttemptStillActive(transferId, attempt)) {
                Log.i(TAG, "File transfer cancelled/superseded: $transferId")
                return
            }
            val friendlyReason = describeTransferError(err)
            Log.e(TAG, "File transfer failed tid=$transferId: ${err.javaClass.simpleName}")
            RingChatAndFeedStore.updateInboundFile(transferId, persist = true) { cur ->
                InboundFilePolicy.markFailed(cur, attempt = attempt, reason = friendlyReason)
            }
            DynamicIslandController.upsertFileTransfer(
                IslandFileEntry(
                    transferId = transferId,
                    fileName = snapshot.fileName,
                    sizeLabel = InboundFilePolicy.formatSizeLabel(snapshot.sizeBytes),
                    mimeType = snapshot.mimeType,
                    status = IslandFileStatus.FAILED,
                    statusDetail = friendlyReason,
                    requiresConfirmation = false,
                ),
            )
        }
    }

    private fun publishWaitingPrompt(file: ChatInboundFile) {
        DynamicIslandController.upsertFileTransfer(
            IslandFileEntry(
                transferId = file.transferId,
                fileName = file.fileName,
                sizeLabel = InboundFilePolicy.formatSizeLabel(file.sizeBytes),
                mimeType = file.mimeType,
                status = IslandFileStatus.AWAITING_CONFIRMATION,
                statusDetail = file.statusDetail ?: "等待手动确认下载",
                requiresConfirmation = true,
            ),
        )
    }

    private fun copyStreamWithCap(
        input: InputStream,
        output: OutputStream,
        capBytes: Long,
        transferId: String,
        attempt: Int,
        totalHint: Long,
        onProgress: (received: Long, totalHint: Long) -> Unit,
    ): Long {
        val buf = ByteArray(32 * 1024)
        var total = 0L
        var lastReportAt = 0L
        while (true) {
            ensureAttemptActive(transferId, attempt)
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
        return total
    }

    private fun reportProgress(transferId: String, attempt: Int, received: Long, totalHint: Long) {
        val updated = RingChatAndFeedStore.updateInboundFile(transferId, persist = false) { cur ->
            InboundFilePolicy.markProgress(
                current = cur,
                attempt = attempt,
                bytesDownloaded = received,
                totalSizeBytes = totalHint.takeIf { it > 0L },
            )
        } ?: return

        val fraction = updated.progressFraction
        val status = if (fraction != null && updated.sizeBytes != null) {
            val percent = (fraction * 100).toInt().coerceIn(0, 100)
            "正在接收 $percent% · ${InboundFilePolicy.formatSizeLabel(received)} / ${InboundFilePolicy.formatSizeLabel(updated.sizeBytes)}"
        } else {
            "已接收 ${InboundFilePolicy.formatSizeLabel(received)} · 总大小未知"
        }
        DynamicIslandController.updateFileProgress(transferId, fraction, status)
    }

    private fun isAttemptStillActive(transferId: String, attempt: Int): Boolean {
        val cur = RingChatAndFeedStore.findInboundFile(transferId) ?: return false
        return cur.status == InboundFileStatus.DOWNLOADING && cur.attempt == attempt
    }

    private fun ensureAttemptActive(transferId: String, attempt: Int) {
        if (!isAttemptStillActive(transferId, attempt)) throw TransferCancelledException()
    }

    private fun manualDownloadHardCapBytes(declaredSize: Long): Long {
        val stat = StatFs(appContext.filesDir.absolutePath)
        val spaceBudget = (stat.availableBytes - MIN_FREE_SPACE_RESERVE_BYTES).coerceAtLeast(0L)
        val cap = minOf(MANUAL_DOWNLOAD_HARD_CAP_BYTES, spaceBudget)
        if (cap <= 0L) {
            throw IllegalStateException(
                "手机剩余空间不足（需至少保留 ${InboundFilePolicy.formatSizeLabel(MIN_FREE_SPACE_RESERVE_BYTES)}），无法接收文件",
            )
        }
        if (declaredSize > cap) throw sizeCapExceeded(cap)
        return cap
    }

    private fun sizeCapExceeded(capBytes: Long): IllegalStateException =
        IllegalStateException("文件超过安全下载上限 ${InboundFilePolicy.formatSizeLabel(capBytes)}，已中止")

    private class TransferCancelledException : Exception()

    private fun stageBase64ToTempFile(transferId: String, base64: String): Pair<File, Long>? {
        return runCatching {
            val decoded = Base64.decode(base64, Base64.DEFAULT)
            val dir = File(appContext.noBackupFilesDir, "file_transfer_staging").apply { mkdirs() }
            val outFile = File(dir, "$transferId.bin")
            FileOutputStream(outFile).use { it.write(decoded) }
            outFile to decoded.size.toLong()
        }.getOrNull()
    }

    /**
     * 手动跟踪 HTTPS 重定向（最多 5 跳），每一跳都校验目标域非私网且为 HTTPS，防止开放重定向到本机/内网。
     */
    private fun openSafeHttpConnection(initialUrl: String, method: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) { hop ->
            if (!InboundFilePolicy.isSafeDownloadUrl(currentUrl)) {
                throw IllegalArgumentException("下载地址不符合安全策略")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = if (method == "HEAD") 5_000 else 10_000
                readTimeout = if (method == "HEAD") 5_000 else 20_000
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isEmpty() || hop >= MAX_REDIRECTS) {
                    throw IllegalStateException("下载链接重定向异常")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("下载链接重定向次数过多")
    }

    private suspend fun writeToStorageSuspend(
        fileName: String,
        mimeType: String,
        writer: suspend (OutputStream) -> Long,
    ): SavedFileResult {
        val settings = loadSettings()
        val isImage = InboundFilePolicy.isImageFile(fileName, mimeType)
        val resolvedMime = InboundFilePolicy.resolveOpenMimeType(fileName, mimeType).let {
            if (it == "*/*") "application/octet-stream" else it
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val (collection, relativePath, label) = if (isImage && settings.saveImagesToGallery) {
                Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Nexus", "相册/Pictures/Nexus")
            } else {
                Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Nexus", "下载/Nexus")
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建系统媒体文件条目")
            try {
                val written = resolver.openOutputStream(uri)?.use { out -> writer(out) }
                    ?: throw IllegalStateException("无法打开系统写入流")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return SavedFileResult(
                    contentUri = uri.toString(),
                    locationLabel = label,
                    writtenBytes = written,
                )
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val dir = File(
                appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir,
                "Nexus",
            ).apply { mkdirs() }
            val outFile = allocateNonCollidingFile(dir, fileName)
            val partFile = File(dir, "${outFile.name}.part")
            try {
                val written = FileOutputStream(partFile).use { out -> writer(out) }
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                val contentUri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    outFile,
                )
                return SavedFileResult(
                    contentUri = contentUri.toString(),
                    locationLabel = "下载/Nexus",
                    writtenBytes = written,
                )
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                throw t
            }
        }
    }

    private fun writeToStorage(
        fileName: String,
        mimeType: String,
        writer: (OutputStream) -> Long,
    ): SavedFileResult {
        val settings = loadSettings()
        val isImage = InboundFilePolicy.isImageFile(fileName, mimeType)
        val resolvedMime = InboundFilePolicy.resolveOpenMimeType(fileName, mimeType).let {
            if (it == "*/*") "application/octet-stream" else it
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val (collection, relativePath, label) = if (isImage && settings.saveImagesToGallery) {
                Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Nexus", "相册/Pictures/Nexus")
            } else {
                Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Nexus", "下载/Nexus")
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建系统媒体文件条目")
            try {
                val written = resolver.openOutputStream(uri)?.use(writer)
                    ?: throw IllegalStateException("无法打开系统写入流")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return SavedFileResult(
                    contentUri = uri.toString(),
                    locationLabel = label,
                    writtenBytes = written,
                )
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val dir = File(
                appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir,
                "Nexus",
            ).apply { mkdirs() }
            val outFile = allocateNonCollidingFile(dir, fileName)
            val partFile = File(dir, "${outFile.name}.part")
            try {
                val written = FileOutputStream(partFile).use(writer)
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                val contentUri = FileProvider.getUriForFile(
                    appContext,
                    "${appContext.packageName}.fileprovider",
                    outFile,
                )
                return SavedFileResult(
                    contentUri = contentUri.toString(),
                    locationLabel = "下载/Nexus",
                    writtenBytes = written,
                )
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                throw t
            }
        }
    }

    private fun allocateNonCollidingFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var seq = 1
        while (candidate.exists() && seq < 1000) {
            candidate = File(dir, "$stem ($seq)$ext")
            seq++
        }
        return candidate
    }

    private fun resolveReadableUri(context: Context, rawUri: String): Uri? {
        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return null
        return when (parsed.scheme?.lowercase()) {
            "content" -> parsed
            "file", null -> {
                val path = parsed.path ?: rawUri
                val file = File(path)
                if (!file.isFile) null
                else runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull()
            }
            else -> null
        }
    }

    private fun probeContentLength(url: String): Long {
        return runCatching {
            val conn = openSafeHttpConnection(url, method = "HEAD")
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

    private fun describeHttpFailure(code: Int): String = when (code) {
        401, 403 -> "文件链接授权已过期或无访问权限（HTTP $code）"
        404, 410 -> "远端文件已失效或不存在（HTTP $code）"
        in 500..599 -> "远端文件服务暂时异常（HTTP $code），请稍后重试"
        else -> "下载失败（HTTP $code）"
    }

    private fun describeTransferError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            err is java.net.SocketTimeoutException -> "下载超时，请检查网络后重试"
            err is java.net.UnknownHostException -> "当前网络不可用，请联网后重试"
            msg.isNotBlank() -> msg
            else -> "网络或存储异常，请点击重试"
        }
    }

    companion object {
        private const val TAG = "FileTransfer"
        private const val MAX_CONCURRENT_DOWNLOADS = 3
        private const val MAX_REDIRECTS = 5
        private const val PROGRESS_INTERVAL_MS = 180L
        private const val MANUAL_DOWNLOAD_HARD_CAP_BYTES = 2L * 1024L * 1024L * 1024L
        private const val MIN_FREE_SPACE_RESERVE_BYTES = 256L * 1024L * 1024L
        const val PREF_AUTO_MAX_MB = "file_auto_download_max_mb"
        const val PREF_WIFI_ONLY = "file_auto_download_wifi_only"
        const val PREF_SAVE_IMAGES_GALLERY = "file_save_images_gallery"

        @Volatile
        private var instance: FileTransferManager? = null

        fun getInstance(context: Context): FileTransferManager {
            return instance ?: synchronized(this) {
                instance ?: FileTransferManager(context).also { instance = it }
            }
        }
    }
}
