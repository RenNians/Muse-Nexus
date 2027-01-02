// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** 受控截图压缩与可选 SoM（Set-of-Mark）标号叠加结果。 */
data class EncodedControlScreenshot(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val originalWidth: Int,
    val originalHeight: Int,
    val somApplied: Boolean,
    val markedElementCount: Int,
    val cropped: Boolean = false,
    val cropBounds: UiNodeBounds? = null,
    val compactMode: Boolean = true,
)

/**
 * 受控截屏压缩与 SoM（Set-of-Mark）视觉编号叠画器。
 *
 * 工程边界：
 * - 官方 Muse Gadget SDK 单帧控制消息上限为 `131,072` 字节（128 KiB）；
 * - 默认轻量快速档（`compact = true`）控制在宽 <= 440px、JPEG <= 36 KiB，显著加快传图与云端看图速度；
 *   需要细小文字清晰度时可传 `compact = false` 切回高清档（宽 <= 540px、JPEG <= 64 KiB）；
 * - 支持可选局部裁剪 `crop`（像素或 0..1 归一化坐标），裁剪后自动把 SoM 标号框精确重映射到局部画面内；
 * - 叠加 SoM 编号框时自动跳过所有密码/敏感脱敏节点，避免视觉标注泄露敏感输入区域位置。
 */
object PhoneControlSomRenderer {

    private const val COMPACT_OUTPUT_WIDTH = 440
    private const val COMPACT_FALLBACK_WIDTH = 320
    private const val COMPACT_MAX_JPEG_BYTES = 36 * 1024

    private const val HD_OUTPUT_WIDTH = 540
    private const val HD_FALLBACK_WIDTH = 360
    private const val HD_MAX_JPEG_BYTES = 64 * 1024

    private const val MIN_CROP_SIDE_PX = 32
    private val compactQualityLadder = intArrayOf(58, 48, 38, 30, 24)
    private val hdQualityLadder = intArrayOf(68, 56, 44, 34, 26)

    /**
     * 纯 Kotlin 局部裁剪区域解析（零 Android 依赖，供 JVM 单测直接覆盖）：
     * - 支持 `"left,top,right,bottom"` 字符串或 4 元素 `JSONArray`；
     * - 四项均落在 `0.0..1.0` 且满足 `right > left && bottom > top` 时按归一化比例换算为像素，否则按原始屏幕像素解析；
     * - 自动钳制到屏幕范围内，并要求裁剪后宽高均 >= 32px，避免无意义极小区域。
     */
    fun resolveCropRect(
        rawCrop: Any?,
        screenWidth: Int,
        screenHeight: Int,
    ): UiNodeBounds? {
        if (screenWidth < MIN_CROP_SIDE_PX || screenHeight < MIN_CROP_SIDE_PX) return null
        val nums: List<Double> = when (rawCrop) {
            is JSONArray -> {
                if (rawCrop.length() != 4) return null
                List(4) { idx -> rawCrop.optDouble(idx, Double.NaN) }
            }
            is String -> {
                val cleaned = rawCrop.trim().removePrefix("[").removeSuffix("]")
                if (cleaned.isEmpty()) return null
                val parts = cleaned.split(Regex("""[\s,;]+""")).filter { it.isNotEmpty() }
                if (parts.size != 4) return null
                parts.map { it.toDoubleOrNull() ?: Double.NaN }
            }
            else -> return null
        }
        if (nums.any { !it.isFinite() }) return null
        val (l0, t0, r0, b0) = nums
        if (r0 <= l0 || b0 <= t0) return null

        val normalized = l0 in 0.0..1.0 && t0 in 0.0..1.0 && r0 in 0.0..1.0 && b0 in 0.0..1.0
        val left = (if (normalized) l0 * screenWidth else l0).roundToInt().coerceIn(0, screenWidth - 1)
        val top = (if (normalized) t0 * screenHeight else t0).roundToInt().coerceIn(0, screenHeight - 1)
        val right = (if (normalized) r0 * screenWidth else r0).roundToInt().coerceIn(left + 1, screenWidth)
        val bottom = (if (normalized) b0 * screenHeight else b0).roundToInt().coerceIn(top + 1, screenHeight)
        if (right - left < MIN_CROP_SIDE_PX || bottom - top < MIN_CROP_SIDE_PX) return null
        return UiNodeBounds(left = left, top = top, right = right, bottom = bottom)
    }

    fun renderAndCompress(
        rawPngBytes: ByteArray,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
        cropRect: UiNodeBounds? = null,
        compact: Boolean = true,
    ): Result<EncodedControlScreenshot> {
        val decoded = BitmapFactory.decodeByteArray(rawPngBytes, 0, rawPngBytes.size)
            ?: return Result.failure(IllegalStateException("截图解码失败"))
        return renderAndCompressBitmap(
            source = decoded,
            elements = elements,
            drawSomOverlay = drawSomOverlay,
            sourceScreenWidth = sourceScreenWidth,
            sourceScreenHeight = sourceScreenHeight,
            cropRect = cropRect,
            compact = compact,
        )
    }

    /**
     * 直接消费软件 [Bitmap]（无障碍截屏零 PNG 中转快通路），执行可选局部裁剪、缩放、SoM 叠加与自适应 JPEG 压缩；
     * 无论成功或失败均负责回收 [source]，杜绝像素内存泄漏。
     */
    fun renderAndCompressBitmap(
        source: Bitmap,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
        cropRect: UiNodeBounds? = null,
        compact: Boolean = true,
    ): Result<EncodedControlScreenshot> {
        val origW = source.width.coerceAtLeast(1)
        val origH = source.height.coerceAtLeast(1)
        val refW = if (sourceScreenWidth > 0) sourceScreenWidth else origW
        val refH = if (sourceScreenHeight > 0) sourceScreenHeight else origH

        // 如指定逻辑屏幕裁剪框，先按真实位图分辨率等比换算并安全裁出局部区域。
        val effectiveCropScreen: UiNodeBounds? = cropRect?.takeIf {
            it.left < refW && it.top < refH && it.width >= MIN_CROP_SIDE_PX && it.height >= MIN_CROP_SIDE_PX
        }
        val bitmapToScale: Bitmap = if (effectiveCropScreen != null) {
            val bx1 = ((effectiveCropScreen.left.toFloat() / refW.toFloat()) * origW).roundToInt().coerceIn(0, origW - 1)
            val by1 = ((effectiveCropScreen.top.toFloat() / refH.toFloat()) * origH).roundToInt().coerceIn(0, origH - 1)
            val bx2 = ((effectiveCropScreen.right.toFloat() / refW.toFloat()) * origW).roundToInt().coerceIn(bx1 + 1, origW)
            val by2 = ((effectiveCropScreen.bottom.toFloat() / refH.toFloat()) * origH).roundToInt().coerceIn(by1 + 1, origH)
            try {
                Bitmap.createBitmap(source, bx1, by1, (bx2 - bx1).coerceAtLeast(1), (by2 - by1).coerceAtLeast(1)).also {
                    if (it !== source) source.recycle()
                }
            } catch (err: Throwable) {
                if (!source.isRecycled) source.recycle()
                return Result.failure(err)
            }
        } else {
            source
        }

        val maxOutW = if (compact) COMPACT_OUTPUT_WIDTH else HD_OUTPUT_WIDTH
        val fallbackOutW = if (compact) COMPACT_FALLBACK_WIDTH else HD_FALLBACK_WIDTH
        val maxJpegBytes = if (compact) COMPACT_MAX_JPEG_BYTES else HD_MAX_JPEG_BYTES
        val qualityLadder = if (compact) compactQualityLadder else hdQualityLadder

        val preW = bitmapToScale.width.coerceAtLeast(1)
        val preH = bitmapToScale.height.coerceAtLeast(1)
        val scale = if (preW > maxOutW) maxOutW.toFloat() / preW.toFloat() else 1f
        val targetW = (preW * scale).roundToInt().coerceAtLeast(1)
        val targetH = (preH * scale).roundToInt().coerceAtLeast(1)

        val working = try {
            if (scale < 1f) {
                Bitmap.createScaledBitmap(bitmapToScale, targetW, targetH, true).also {
                    if (it !== bitmapToScale) bitmapToScale.recycle()
                }
            } else {
                bitmapToScale.copy(Bitmap.Config.ARGB_8888, true).also {
                    bitmapToScale.recycle()
                }
            }
        } catch (err: Throwable) {
            if (!bitmapToScale.isRecycled) bitmapToScale.recycle()
            return Result.failure(err)
        }

        return try {
            var markedCount = 0
            if (drawSomOverlay && elements.isNotEmpty()) {
                val regionLeft = effectiveCropScreen?.left ?: 0
                val regionTop = effectiveCropScreen?.top ?: 0
                val regionW = (effectiveCropScreen?.width ?: refW).coerceAtLeast(1).toFloat()
                val regionH = (effectiveCropScreen?.height ?: refH).coerceAtLeast(1).toFloat()
                val sx = targetW.toFloat() / regionW
                val sy = targetH.toFloat() / regionH
                markedCount = drawSomBoxes(working, elements, sx, sy, offsetX = regionLeft, offsetY = regionTop)
            }

            var bestBytes: ByteArray? = null
            for (q in qualityLadder) {
                val out = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, out)
                val candidate = out.toByteArray()
                bestBytes = candidate
                if (candidate.size <= maxJpegBytes) break
            }
            var finalW = targetW
            var finalH = targetH
            var finalBytes = bestBytes ?: return Result.failure(IllegalStateException("截图 JPEG 压缩失败"))
            // 极端高熵画面若仍超体积预算，再降一档宽度确保快速传输且绝不撑爆 128 KiB 官方控制帧。
            if (finalBytes.size > maxJpegBytes && targetW > fallbackOutW) {
                val fScale = fallbackOutW.toFloat() / targetW.toFloat()
                finalW = fallbackOutW
                finalH = (targetH * fScale).roundToInt().coerceAtLeast(1)
                val smaller = Bitmap.createScaledBitmap(working, finalW, finalH, true)
                try {
                    val out = ByteArrayOutputStream()
                    smaller.compress(Bitmap.CompressFormat.JPEG, if (compact) 30 else 35, out)
                    finalBytes = out.toByteArray()
                } finally {
                    if (smaller !== working) smaller.recycle()
                }
            }
            Result.success(
                EncodedControlScreenshot(
                    jpegBytes = finalBytes,
                    width = finalW,
                    height = finalH,
                    originalWidth = origW,
                    originalHeight = origH,
                    somApplied = drawSomOverlay && markedCount > 0,
                    markedElementCount = markedCount,
                    cropped = effectiveCropScreen != null,
                    cropBounds = effectiveCropScreen,
                    compactMode = compact,
                ),
            )
        } finally {
            working.recycle()
        }
    }

    private fun drawSomBoxes(
        bitmap: Bitmap,
        elements: List<UiNodeElement>,
        scaleX: Float,
        scaleY: Float,
        offsetX: Int = 0,
        offsetY: Int = 0,
    ): Int {
        val canvas = Canvas(bitmap)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(215, 56, 189, 248) // 清晰亮青边框
            strokeWidth = 2.2f
        }
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(228, 15, 23, 42)
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        var count = 0
        for (el in elements) {
            // 严禁对密码/敏感控件绘制标号框，且优先标注可交互控件避免画面杂乱。
            if (el.password || el.sensitiveMasked) continue
            if (!el.clickable && !el.editable && !el.scrollable) continue
            val rawL = (el.bounds.left - offsetX) * scaleX
            val rawT = (el.bounds.top - offsetY) * scaleY
            val rawR = (el.bounds.right - offsetX) * scaleX
            val rawB = (el.bounds.bottom - offsetY) * scaleY
            // 局部裁剪时跳过完全落在裁剪区外的控件，避免标号挤在画面边缘。
            if (rawR <= 0f || rawB <= 0f || rawL >= bitmap.width || rawT >= bitmap.height) continue
            val l = rawL.coerceIn(1f, bitmap.width - 2f)
            val t = rawT.coerceIn(1f, bitmap.height - 2f)
            val r = rawR.coerceIn(l + 2f, bitmap.width - 1f)
            val b = rawB.coerceIn(t + 2f, bitmap.height - 1f)
            if (r - l < 8f || b - t < 8f) continue

            canvas.drawRoundRect(RectF(l, t, r, b), 6f, 6f, boxPaint)

            val label = el.ref.toString()
            val textW = badgeTextPaint.measureText(label)
            val pillW = textW + 10f
            val pillH = 20f
            val pillLeft = l.coerceAtMost((bitmap.width - pillW - 1f).coerceAtLeast(1f))
            val pillTop = (t - 2f).coerceIn(1f, (bitmap.height - pillH - 1f).coerceAtLeast(1f))
            canvas.drawRoundRect(
                RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH),
                5f,
                5f,
                badgeBgPaint,
            )
            canvas.drawText(label, pillLeft + 5f, pillTop + 15f, badgeTextPaint)
            count++
        }
        return count
    }
}
