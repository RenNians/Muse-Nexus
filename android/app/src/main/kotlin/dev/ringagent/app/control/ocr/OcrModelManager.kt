// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** 端侧离线 OCR 模型安装与下载进度状态。 */
sealed interface OcrModelUiState {
    data object NotInstalled : OcrModelUiState

    data class Downloading(
        val fileIndex: Int,
        val totalFiles: Int,
        val currentFileName: String,
        val sourceLabel: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
    ) : OcrModelUiState {
        val progress: Float
            get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class Verifying(val fileName: String) : OcrModelUiState

    data class Ready(val totalBytes: Long) : OcrModelUiState

    data class Error(val message: String) : OcrModelUiState
}

/**
 * 端侧离线 PP-OCRv5 Mobile 模型按需下载、SHA-256 强制校验与存储管理器。
 *
 * - 安装包不预置模型权重，用户按需一键下载至应用私有目录 `files/ocr_models/ppocrv5_mobile_v310/`；
 * - 支持多镜像源自动回退（ModelScope 官方稳定源优先，异常时自动切 HuggingFace 镜像）；
 * - 采用 `.tmp` 临时文件边下边算 SHA-256，校验字节数与哈希全通过后原子重命名落盘。
 */
object OcrModelManager {

    private const val TAG = "NexusOcrModelMgr"
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<OcrModelUiState>(OcrModelUiState.NotInstalled)
    val state: StateFlow<OcrModelUiState> = _state.asStateFlow()

    @Volatile
    private var downloadJob: Job? = null

    fun modelDirectory(context: Context): File =
        File(context.applicationContext.filesDir, "ocr_models/${OcrModelManifest.MODEL_FAMILY_ID}")

    fun detModelFile(context: Context): File =
        File(modelDirectory(context), OcrModelManifest.detModel.fileName)

    fun recModelFile(context: Context): File =
        File(modelDirectory(context), OcrModelManifest.recModel.fileName)

    /** 快速判断双模型是否完整就绪（零网络、零大文件 IO，适合高频热路径查询）。 */
    fun isModelReady(context: Context): Boolean {
        val det = detModelFile(context)
        val rec = recModelFile(context)
        return det.isFile &&
            det.length() == OcrModelManifest.detModel.expectedBytes &&
            rec.isFile &&
            rec.length() == OcrModelManifest.recModel.expectedBytes
    }

    /** 刷新本地模型安装状态并同步至 UI 状态流（下载中不覆盖进度状态）。 */
    fun refreshStatus(context: Context): Boolean {
        if (downloadJob?.isActive == true) return false
        val ready = isModelReady(context)
        _state.value = if (ready) {
            OcrModelUiState.Ready(OcrModelManifest.totalExpectedBytes)
        } else {
            OcrModelUiState.NotInstalled
        }
        return ready
    }

    /** 启动或复用按需模型下载任务（多镜像自动回退 + SHA-256 严格校验）。 */
    fun startDownload(context: Context) {
        val appCtx = context.applicationContext
        if (downloadJob?.isActive == true) return
        if (isModelReady(appCtx)) {
            _state.value = OcrModelUiState.Ready(OcrModelManifest.totalExpectedBytes)
            return
        }

        downloadJob = scope.launch {
            val dir = modelDirectory(appCtx)
            if (!dir.exists() && !dir.mkdirs()) {
                _state.value = OcrModelUiState.Error("无法创建离线 OCR 模型目录，请检查存储空间。")
                return@launch
            }
            val artifacts = OcrModelManifest.allArtifacts
            val totalExpected = OcrModelManifest.totalExpectedBytes
            var completedBaseBytes = 0L

            try {
                for ((index, artifact) in artifacts.withIndex()) {
                    val destFile = File(dir, artifact.fileName)
                    if (destFile.isFile && destFile.length() == artifact.expectedBytes) {
                        _state.value = OcrModelUiState.Verifying(artifact.displayName)
                        if (verifyExistingFileSha256(destFile, artifact.sha256Hex)) {
                            completedBaseBytes += artifact.expectedBytes
                            continue
                        } else {
                            destFile.delete()
                        }
                    }

                    var lastError: String? = null
                    var downloaded = false
                    for (mirrorUrl in artifact.mirrorUrls) {
                        if (!isActive) throw CancellationException("用户已取消模型下载")
                        if (!OcrModelManifest.isTrustedModelUrl(mirrorUrl)) continue
                        val mirrorLabel = OcrModelManifest.mirrorDisplayLabel(mirrorUrl)
                        val tmpFile = File(dir, "${artifact.fileName}.tmp")
                        if (tmpFile.exists()) tmpFile.delete()
                        try {
                            downloadAndVerifySingle(
                                url = mirrorUrl,
                                artifact = artifact,
                                tmpFile = tmpFile,
                                destFile = destFile,
                                fileIndex = index + 1,
                                totalFiles = artifacts.size,
                                mirrorLabel = mirrorLabel,
                                completedBaseBytes = completedBaseBytes,
                                totalExpectedBytes = totalExpected,
                            )
                            downloaded = true
                            break
                        } catch (ce: CancellationException) {
                            tmpFile.delete()
                            throw ce
                        } catch (err: Throwable) {
                            tmpFile.delete()
                            lastError = "$mirrorLabel：${err.message ?: err.javaClass.simpleName}"
                            Log.w(TAG, "OCR model mirror failed (${artifact.fileName}): $lastError")
                        }
                    }
                    if (!downloaded) {
                        _state.value = OcrModelUiState.Error(
                            "下载「${artifact.displayName}」失败，请检查网络或代理后重试（${lastError.orEmpty()}）。",
                        )
                        return@launch
                    }
                    completedBaseBytes += artifact.expectedBytes
                }

                _state.value = OcrModelUiState.Ready(OcrModelManifest.totalExpectedBytes)
            } catch (_: CancellationException) {
                _state.value = if (isModelReady(appCtx)) {
                    OcrModelUiState.Ready(OcrModelManifest.totalExpectedBytes)
                } else {
                    OcrModelUiState.NotInstalled
                }
            } catch (err: Throwable) {
                Log.e(TAG, "Unexpected OCR model download error", err)
                _state.value = OcrModelUiState.Error("离线模型下载异常：${err.message ?: "未知错误"}")
            } finally {
                downloadJob = null
            }
        }
    }

    /** 取消正在进行的下载任务并清理残留临时文件。 */
    fun cancelDownload(context: Context) {
        downloadJob?.cancel()
        downloadJob = null
        val dir = modelDirectory(context)
        dir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
        refreshStatus(context)
    }

    /** 删除本机已下载的离线 OCR 模型并立即释放推理会话内存。 */
    fun deleteModels(context: Context) {
        downloadJob?.cancel()
        downloadJob = null
        RapidOcrOnnxEngine.release()
        val dir = modelDirectory(context)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        _state.value = OcrModelUiState.NotInstalled
    }

    private suspend fun downloadAndVerifySingle(
        url: String,
        artifact: OcrModelArtifact,
        tmpFile: File,
        destFile: File,
        fileIndex: Int,
        totalFiles: Int,
        mirrorLabel: String,
        completedBaseBytes: Long,
        totalExpectedBytes: Long,
    ) {
        val conn = openHttpsWithSafeRedirects(url)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var fileBytes = 0L
            var lastEmitMs = 0L
            val buffer = ByteArray(32 * 1024)

            _state.value = OcrModelUiState.Downloading(
                fileIndex = fileIndex,
                totalFiles = totalFiles,
                currentFileName = artifact.displayName,
                sourceLabel = mirrorLabel,
                bytesDownloaded = completedBaseBytes,
                totalBytes = totalExpectedBytes,
            )

            conn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    while (true) {
                        if (!coroutineContext.isActive) {
                            throw CancellationException("用户已取消模型下载")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        fileBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 160L) {
                            lastEmitMs = now
                            _state.value = OcrModelUiState.Downloading(
                                fileIndex = fileIndex,
                                totalFiles = totalFiles,
                                currentFileName = artifact.displayName,
                                sourceLabel = mirrorLabel,
                                bytesDownloaded = (completedBaseBytes + fileBytes).coerceAtMost(totalExpectedBytes),
                                totalBytes = totalExpectedBytes,
                            )
                        }
                    }
                    output.fd.sync()
                }
            }

            _state.value = OcrModelUiState.Verifying(artifact.displayName)
            if (fileBytes != artifact.expectedBytes) {
                throw IllegalStateException("文件体积校验不匹配（实收 $fileBytes B，预期 ${artifact.expectedBytes} B）")
            }
            val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
            if (!OcrModelManifest.matchesSha256(actualHex, artifact.sha256Hex)) {
                throw IllegalStateException("SHA-256 安全校验失败")
            }

            if (destFile.exists() && !destFile.delete()) {
                throw IllegalStateException("无法覆盖旧模型文件")
            }
            if (!tmpFile.renameTo(destFile)) {
                throw IllegalStateException("无法原子落盘模型文件")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttpsWithSafeRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) {
            val parsed = URL(currentUrl)
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                throw SecurityException("拒绝非 HTTPS 下载链接")
            }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NexusAndroid/1.0")
            }
            val status = conn.responseCode
            if (status in 300..399) {
                val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (loc.isEmpty()) throw IllegalStateException("重定向缺少目标地址")
                currentUrl = URL(parsed, loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("下载重定向次数过多")
    }

    private fun verifyExistingFileSha256(file: File, expectedHex: String): Boolean = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        OcrModelManifest.matchesSha256(actual, expectedHex)
    }.getOrDefault(false)
}
