package dev.ringagent.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** 通过官方图片通道发送前，在本机规整好的图片数据。 */
data class PreparedOutgoingImage(
    val bytes: ByteArray,
    val mime: String,
    val wasCompressed: Boolean,
    val wasAnimated: Boolean,
)

/**
 * 官方图片通道只接受 JPG/PNG/GIF/WebP，且原始字节数不得超过 2 MiB。
 *
 * 这里把过大的静态图片在本机按需缩放、重编码到限额以内；原图已经合规时原样发送，
 * 不改动画质，也不丢动图。超限动图只能发送首帧静态图，由调用方明确告知用户。
 */
object ChatImagePreparer {
    const val OFFICIAL_MAX_BYTES = 2 * 1024 * 1024
    const val LARGE_FILE_WARN_BYTES = 100L * 1024 * 1024

    private const val MAX_EDGE_PX = 2048
    private val SUPPORTED_MIME = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
    private val QUALITIES = intArrayOf(88, 80, 72, 64, 56, 48, 40)
    private val SCALES = floatArrayOf(1f, 0.82f, 0.67f, 0.55f, 0.45f, 0.36f, 0.29f)

    fun normalizeMime(mime: String?): String? {
        val clean = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (clean) {
            "image/jpg" -> "image/jpeg"
            in SUPPORTED_MIME -> clean
            else -> null
        }
    }

    fun extensionFor(mime: String): String = when (normalizeMime(mime)) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        else -> error("官方图片通道不支持该格式")
    }

    fun prepare(input: ByteArray, originalMime: String?): PreparedOutgoingImage {
        require(input.isNotEmpty()) { "无法读取所选图片" }
        val mime = normalizeMime(originalMime)
            ?: throw IllegalArgumentException("仅支持 JPG、PNG、GIF、WebP 图片")
        val animated = mime == "image/gif" || mime == "image/webp"
        if (input.size <= OFFICIAL_MAX_BYTES) {
            return PreparedOutgoingImage(input, mime, wasCompressed = false, wasAnimated = animated)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(input, 0, input.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("这张图片无法解码，请换一张或先在相册中导出为 JPG 后重试")
        }

        // 先按 2 的幂降采样解码，避免高像素照片直接展开成上百 MB 的位图导致内存峰值。
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX * 2)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = runCatching { BitmapFactory.decodeByteArray(input, 0, input.size, decodeOptions) }
            .getOrNull()
            ?: throw IllegalArgumentException("图片解码失败，可能需要更多内存；请先在相册中缩小后再试")

        var oriented = applyExifOrientation(decoded, input, mime)
        if (oriented !== decoded) decoded.recycle()
        val longest = max(oriented.width, oriented.height)
        if (longest > MAX_EDGE_PX) {
            val scaled = scaleBitmap(oriented, MAX_EDGE_PX.toFloat() / longest)
            if (scaled !== oriented) {
                oriented.recycle()
                oriented = scaled
            }
        }

        val format = if (oriented.hasAlpha()) Bitmap.CompressFormat.WEBP else Bitmap.CompressFormat.JPEG
        val outputMime = if (format == Bitmap.CompressFormat.WEBP) "image/webp" else "image/jpeg"
        try {
            for (scale in SCALES) {
                val candidate = if (scale == 1f) oriented else scaleBitmap(oriented, scale)
                try {
                    for (quality in QUALITIES) {
                        val out = ByteArrayOutputStream()
                        @Suppress("DEPRECATION")
                        if (!candidate.compress(format, quality, out)) continue
                        if (out.size() in 1..OFFICIAL_MAX_BYTES) {
                            return PreparedOutgoingImage(
                                bytes = out.toByteArray(),
                                mime = outputMime,
                                wasCompressed = true,
                                wasAnimated = animated,
                            )
                        }
                    }
                } finally {
                    if (candidate !== oriented) candidate.recycle()
                }
            }
        } finally {
            oriented.recycle()
        }
        throw IllegalArgumentException("图片体积过大，自动压缩后仍超过官方 2 MB 上限；请先裁剪后再试")
    }

    /** 计算 BitmapFactory 使用的 2 的幂采样倍率。 */
    internal fun sampleSizeFor(width: Int, height: Int, targetMaxEdge: Int): Int {
        var sample = 1
        while (max(width, height) / sample > targetMaxEdge) sample *= 2
        return sample
    }

    private fun scaleBitmap(source: Bitmap, scale: Float): Bitmap {
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        if (width == source.width && height == source.height) return source
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    /** JPEG 相机原图常靠 EXIF 标记方向；重编码后会丢失该标记，所以先把像素转正。 */
    private fun applyExifOrientation(source: Bitmap, input: ByteArray, mime: String): Bitmap {
        if (mime != "image/jpeg") return source
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(input)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return source
        }
        return runCatching {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        }.getOrDefault(source)
    }
}
