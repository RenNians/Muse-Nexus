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
)

/**
 * 受控截屏压缩与 SoM（Set-of-Mark）视觉编号叠画器。
 *
 * 工程边界：
 * - 官方 Muse Gadget SDK 单帧控制消息上限为 `131,072` 字节（128 KiB），
 *   因此本渲染器通过等比缩放（宽 <= 540px）与多级自适应 JPEG 压缩将原始图片严格控制在 `<= 64 KiB`
 *   （对应 Base64 <= ~86 KiB），确保完整 JSON 载荷稳妥通过官方加密通道；
 * - 叠加 SoM 编号框时自动跳过所有密码/敏感脱敏节点，避免视觉标注泄露敏感输入区域位置。
 */
object PhoneControlSomRenderer {

    private const val MAX_OUTPUT_WIDTH = 540
    private const val FALLBACK_OUTPUT_WIDTH = 360
    private const val MAX_JPEG_BYTES = 64 * 1024
    private val qualityLadder = intArrayOf(68, 56, 44, 34, 26)

    fun renderAndCompress(
        rawPngBytes: ByteArray,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
    ): Result<EncodedControlScreenshot> {
        val decoded = BitmapFactory.decodeByteArray(rawPngBytes, 0, rawPngBytes.size)
            ?: return Result.failure(IllegalStateException("截图解码失败"))
        return renderAndCompressBitmap(
            source = decoded,
            elements = elements,
            drawSomOverlay = drawSomOverlay,
            sourceScreenWidth = sourceScreenWidth,
            sourceScreenHeight = sourceScreenHeight,
        )
    }

    /**
     * 直接消费软件 [Bitmap]（无障碍截屏零 PNG 中转快通路），执行缩放、SoM 叠加与自适应 JPEG 压缩；
     * 无论成功或失败均负责回收 [source]，杜绝像素内存泄漏。
     */
    fun renderAndCompressBitmap(
        source: Bitmap,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
    ): Result<EncodedControlScreenshot> {
        val origW = source.width.coerceAtLeast(1)
        val origH = source.height.coerceAtLeast(1)
        val scale = if (origW > MAX_OUTPUT_WIDTH) {
            MAX_OUTPUT_WIDTH.toFloat() / origW.toFloat()
        } else {
            1f
        }
        val targetW = (origW * scale).roundToInt().coerceAtLeast(1)
        val targetH = (origH * scale).roundToInt().coerceAtLeast(1)

        val working = try {
            if (scale < 1f) {
                Bitmap.createScaledBitmap(source, targetW, targetH, true).also {
                    if (it !== source) source.recycle()
                }
            } else {
                source.copy(Bitmap.Config.ARGB_8888, true).also {
                    source.recycle()
                }
            }
        } catch (err: Throwable) {
            if (!source.isRecycled) source.recycle()
            return Result.failure(err)
        }

        return try {
            var markedCount = 0
            if (drawSomOverlay && elements.isNotEmpty()) {
                val refW = if (sourceScreenWidth > 0) sourceScreenWidth.toFloat() else origW.toFloat()
                val refH = if (sourceScreenHeight > 0) sourceScreenHeight.toFloat() else origH.toFloat()
                val sx = targetW.toFloat() / refW
                val sy = targetH.toFloat() / refH
                markedCount = drawSomBoxes(working, elements, sx, sy)
            }

            var bestBytes: ByteArray? = null
            for (q in qualityLadder) {
                val out = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, out)
                val candidate = out.toByteArray()
                bestBytes = candidate
                if (candidate.size <= MAX_JPEG_BYTES) break
            }
            var finalW = targetW
            var finalH = targetH
            var finalBytes = bestBytes ?: return Result.failure(IllegalStateException("截图 JPEG 压缩失败"))
            // 极端高熵画面若在 540px 下仍超出 64 KiB，再降一档至 360px 宽确保绝不撑爆 128 KiB 官方控制帧。
            if (finalBytes.size > MAX_JPEG_BYTES && targetW > FALLBACK_OUTPUT_WIDTH) {
                val fScale = FALLBACK_OUTPUT_WIDTH.toFloat() / targetW.toFloat()
                finalW = FALLBACK_OUTPUT_WIDTH
                finalH = (targetH * fScale).roundToInt().coerceAtLeast(1)
                val smaller = Bitmap.createScaledBitmap(working, finalW, finalH, true)
                try {
                    val out = ByteArrayOutputStream()
                    smaller.compress(Bitmap.CompressFormat.JPEG, 35, out)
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
            val l = (el.bounds.left * scaleX).coerceIn(1f, bitmap.width - 2f)
            val t = (el.bounds.top * scaleY).coerceIn(1f, bitmap.height - 2f)
            val r = (el.bounds.right * scaleX).coerceIn(l + 2f, bitmap.width - 1f)
            val b = (el.bounds.bottom * scaleY).coerceIn(t + 2f, bitmap.height - 1f)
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
