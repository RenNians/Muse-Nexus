// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 聊天图片保存到系统相册后的结果。 */
data class SavedGalleryImage(
    val fileName: String,
    val locationLabel: String,
    val contentUri: String?,
)

/**
 * 聊天图片相册保存器。
 *
 * 复用与入站文件一致的 `Pictures/Nexus` 目录规范：
 * Android 10+ 通过 MediaStore 原子写入（IS_PENDING 机制），Android 9 回落到应用外部图片目录并触发媒体扫描；
 * 同名文件自动追加编号，不覆盖用户已有图片。
 */
object ChatImageSaver {

    const val GALLERY_LOCATION_LABEL = "相册/Pictures/Nexus"
    private const val GALLERY_RELATIVE_PATH = "Pictures/Nexus"

    /** 根据魔数优先、扩展名与声明 MIME 兜底识别图片格式。 */
    fun detectMimeType(
        bytes: ByteArray,
        sourcePath: String? = null,
        suggestedMime: String? = null,
    ): String {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        if (bytes.size >= 6 &&
            bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
        ) {
            return "image/gif"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) {
            return "image/webp"
        }

        val normalizedSuggested = ChatImagePreparer.normalizeMime(suggestedMime)
        if (normalizedSuggested != null) return normalizedSuggested

        return when (sourcePath?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
    }

    /** 根据 MIME 返回规范后缀名。 */
    fun extensionForMime(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        else -> "jpg"
    }

    /** 生成清晰、安全、不携带私人痕迹的导出图片文件名。 */
    fun buildGalleryFileName(
        mime: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMs))
        return "nexus_${stamp}.${extensionForMime(mime)}"
    }

    /** 为 Android 9 传统文件目录分配不冲突的目标文件。 */
    fun allocateNonCollidingFile(dir: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() && fileName.contains('.') }
        var candidate = File(dir, fileName)
        var index = 1
        while (candidate.exists()) {
            val numbered = if (ext != null) "${base}_$index.$ext" else "${base}_$index"
            candidate = File(dir, numbered)
            index++
        }
        return candidate
    }

    /** 将本机聊天图片副本保存到系统相册（须在 IO 线程调用）。 */
    fun saveToGallery(
        context: Context,
        sourcePath: String,
        suggestedMime: String? = null,
    ): Result<SavedGalleryImage> = runCatching {
        val sourceFile = File(sourcePath)
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            throw IllegalStateException("本机图片文件已不可用")
        }
        val bytes = sourceFile.readBytes()
        val mime = detectMimeType(bytes, sourcePath, suggestedMime)
        val fileName = buildGalleryFileName(mime)
        val appContext = context.applicationContext

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, GALLERY_RELATIVE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建相册图片条目")
            try {
                resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                    ?: throw IllegalStateException("无法写入相册输出流")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                SavedGalleryImage(
                    fileName = fileName,
                    locationLabel = GALLERY_LOCATION_LABEL,
                    contentUri = uri.toString(),
                )
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: appContext.filesDir
            val dir = File(baseDir, "Nexus").apply { mkdirs() }
            val outFile = allocateNonCollidingFile(dir, fileName)
            val partFile = File(dir, "${outFile.name}.part")
            try {
                FileOutputStream(partFile).use { it.write(bytes) }
                if (!partFile.renameTo(outFile)) {
                    partFile.copyTo(outFile, overwrite = true)
                    partFile.delete()
                }
                MediaScannerConnection.scanFile(appContext, arrayOf(outFile.absolutePath), arrayOf(mime), null)
                SavedGalleryImage(
                    fileName = outFile.name,
                    locationLabel = GALLERY_LOCATION_LABEL,
                    contentUri = null,
                )
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                throw t
            }
        }
    }
}
