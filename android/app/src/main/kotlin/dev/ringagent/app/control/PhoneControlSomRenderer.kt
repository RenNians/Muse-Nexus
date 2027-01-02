// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/** 受控截图压缩与可选 SoM（Set-of-Mark）/ 坐标标尺网格叠加结果。 */
data class EncodedControlScreenshot(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val originalWidth: Int,
    val originalHeight: Int,
    val somApplied: Boolean,
    val markedElementCount: Int,
    val gridApplied: Boolean = false,
    val cropped: Boolean = false,
    val cropBounds: UiNodeBounds? = null,
    val regionWire: String? = null,
    val compactMode: Boolean = false,
    val qualityTier: String = PhoneControlScreenshotPolicy.MAX_CLARITY_PROFILE.tierName,
)

/**
 * 受控截屏压缩、SoM 视觉编号框与归一化坐标网格叠画器。
 *
 * 工程边界：
 * - 官方 Muse Gadget SDK `CommandDispatcher` 单次工具返回上限为 `98,304` 字节（96 KiB），
 *   工具通道图片体积严格由 [PhoneControlScreenshotPolicy] 控制在 `<= 68 KiB` 安全线内；
 * - 无障碍不友好（控件树空或稀疏）或局部裁剪放大时自动拉满清晰度档位（宽 <= 720px、<= 68 KiB），
 *   并在未画出任何 SoM 框时自动叠画归一化 `0.1..0.9` 坐标标尺网格，便于云端直接报坐标点击或局部放大；
 * - 同时提供面向用户主动「高清递图」通道的 [renderHighResForChat]，支持最高 1080px / <= 900 KiB 高清 JPEG。
 */
object PhoneControlSomRenderer {

    private const val CHAT_HD_MAX_WIDTH = 1080
    private const val CHAT_HD_MAX_BYTES = 900 * 1024
    private val chatHdQualityLadder = intArrayOf(88, 82, 74, 66, 56)

    /** 兼容旧调用与既有单测入口，委托至纯 Kotlin 策略模块。 */
    fun resolveCropRect(
        rawCrop: Any?,
        screenWidth: Int,
        screenHeight: Int,
    ): UiNodeBounds? = PhoneControlScreenshotPolicy.resolveCropRect(rawCrop, screenWidth, screenHeight)

    fun renderAndCompress(
        rawPngBytes: ByteArray,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        explicitGridOverlay: Boolean? = null,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
        cropRect: UiNodeBounds? = null,
        regionPreset: ScreenshotRegionPreset? = null,
        explicitCompact: Boolean? = null,
    ): Result<EncodedControlScreenshot> {
        val decoded = BitmapFactory.decodeByteArray(rawPngBytes, 0, rawPngBytes.size)
            ?: return Result.failure(IllegalStateException("截图解码失败"))
        return renderAndCompressBitmap(
            source = decoded,
            elements = elements,
            drawSomOverlay = drawSomOverlay,
            explicitGridOverlay = explicitGridOverlay,
            sourceScreenWidth = sourceScreenWidth,
            sourceScreenHeight = sourceScreenHeight,
            cropRect = cropRect,
            regionPreset = regionPreset,
            explicitCompact = explicitCompact,
        )
    }

    /**
     * 直接消费软件 [Bitmap]（无障碍截屏零 PNG 中转快通路），执行可选局部裁剪、自适应高清缩放、
     * SoM 编号叠加、空树坐标网格叠加与 JPEG 压缩；无论成功失败均负责回收 [source]。
     */
    fun renderAndCompressBitmap(
        source: Bitmap,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        explicitGridOverlay: Boolean? = null,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
        cropRect: UiNodeBounds? = null,
        regionPreset: ScreenshotRegionPreset? = null,
        explicitCompact: Boolean? = null,
    ): Result<EncodedControlScreenshot> {
        val profile = PhoneControlScreenshotPolicy.resolveQualityProfile(
            explicitCompact = explicitCompact,
            availableElementCount = elements.size,
            cropped = cropRect != null,
        )
        return renderInternal(
            source = source,
            elements = elements,
            drawSomOverlay = drawSomOverlay,
            explicitGridOverlay = explicitGridOverlay,
            sourceScreenWidth = sourceScreenWidth,
            sourceScreenHeight = sourceScreenHeight,
            cropRect = cropRect,
            regionPreset = regionPreset,
            profile = profile,
        )
    }

    /**
     * 专供用户主动触发灵动岛「高清递图」走官方 2 MiB 聊天图片通道使用：
     * 不受 96 KiB 工具单帧限制，输出最高 1080px 宽的清晰 JPEG，并自动叠加 SoM 框或归一化坐标网格。
     */
    fun renderHighResForChat(
        source: Bitmap,
        elements: List<UiNodeElement> = emptyList(),
        drawSomOverlay: Boolean = true,
        explicitGridOverlay: Boolean? = null,
        sourceScreenWidth: Int = 0,
        sourceScreenHeight: Int = 0,
    ): Result<EncodedControlScreenshot> {
        val chatProfile = ScreenshotQualityProfile(
            maxWidth = CHAT_HD_MAX_WIDTH,
            fallbackWidth = 860,
            maxJpegBytes = CHAT_HD_MAX_BYTES,
            qualityLadder = chatHdQualityLadder,
            fallbackQuality = 52,
            compactMode = false,
            tierName = "chat_hd",
        )
        return renderInternal(
            source = source,
            elements = elements,
            drawSomOverlay = drawSomOverlay,
            explicitGridOverlay = explicitGridOverlay,
            sourceScreenWidth = sourceScreenWidth,
            sourceScreenHeight = sourceScreenHeight,
            cropRect = null,
            regionPreset = null,
            profile = chatProfile,
        )
    }

    private fun renderInternal(
        source: Bitmap,
        elements: List<UiNodeElement>,
        drawSomOverlay: Boolean,
        explicitGridOverlay: Boolean?,
        sourceScreenWidth: Int,
        sourceScreenHeight: Int,
        cropRect: UiNodeBounds?,
        regionPreset: ScreenshotRegionPreset?,
        profile: ScreenshotQualityProfile,
    ): Result<EncodedControlScreenshot> {
        val origW = source.width.coerceAtLeast(1)
        val origH = source.height.coerceAtLeast(1)
        val refW = if (sourceScreenWidth > 0) sourceScreenWidth else origW
        val refH = if (sourceScreenHeight > 0) sourceScreenHeight else origH

        val effectiveCropScreen: UiNodeBounds? = cropRect?.takeIf {
            it.left < refW &&
                it.top < refH &&
                it.width >= PhoneControlScreenshotPolicy.MIN_CROP_SIDE_PX &&
                it.height >= PhoneControlScreenshotPolicy.MIN_CROP_SIDE_PX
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

        val preW = bitmapToScale.width.coerceAtLeast(1)
        val preH = bitmapToScale.height.coerceAtLeast(1)
        val scale = if (preW > profile.maxWidth) profile.maxWidth.toFloat() / preW.toFloat() else 1f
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
            val regionLeft = effectiveCropScreen?.left ?: 0
            val regionTop = effectiveCropScreen?.top ?: 0
            val regionW = (effectiveCropScreen?.width ?: refW).coerceAtLeast(1).toFloat()
            val regionH = (effectiveCropScreen?.height ?: refH).coerceAtLeast(1).toFloat()
            val sx = targetW.toFloat() / regionW
            val sy = targetH.toFloat() / regionH

            var markedCount = 0
            if (drawSomOverlay && elements.isNotEmpty()) {
                markedCount = drawSomBoxes(working, elements, sx, sy, offsetX = regionLeft, offsetY = regionTop)
            }

            val drawGrid = PhoneControlScreenshotPolicy.shouldDrawCoordinateGrid(
                explicitGridOverlay = explicitGridOverlay,
                markedSomCount = markedCount,
            )
            if (drawGrid) {
                drawCoordinateGrid(
                    bitmap = working,
                    refW = refW,
                    refH = refH,
                    regionLeft = regionLeft,
                    regionTop = regionTop,
                    scaleX = sx,
                    scaleY = sy,
                )
            }

            var bestBytes: ByteArray? = null
            for (q in profile.qualityLadder) {
                val out = ByteArrayOutputStream()
                working.compress(Bitmap.CompressFormat.JPEG, q, out)
                val candidate = out.toByteArray()
                bestBytes = candidate
                if (candidate.size <= profile.maxJpegBytes) break
            }
            var finalW = targetW
            var finalH = targetH
            var finalBytes = bestBytes ?: return Result.failure(IllegalStateException("截图 JPEG 压缩失败"))

            // 极端高熵画面若仍超出体积上限，平滑降一档宽度确保绝不触发官方 96 KiB 工具拦截。
            if (finalBytes.size > profile.maxJpegBytes && targetW > profile.fallbackWidth) {
                val fScale = profile.fallbackWidth.toFloat() / targetW.toFloat()
                finalW = profile.fallbackWidth
                finalH = (targetH * fScale).roundToInt().coerceAtLeast(1)
                val smaller = Bitmap.createScaledBitmap(working, finalW, finalH, true)
                try {
                    val out = ByteArrayOutputStream()
                    smaller.compress(Bitmap.CompressFormat.JPEG, profile.fallbackQuality, out)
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
                    gridApplied = drawGrid,
                    cropped = effectiveCropScreen != null,
                    cropBounds = effectiveCropScreen,
                    regionWire = regionPreset?.wireValue,
                    compactMode = profile.compactMode,
                    qualityTier = profile.tierName,
                ),
            )
        } finally {
            working.recycle()
        }
    }

    /**
     * 在画面上叠画柔和的全局归一化坐标标尺网格（0.1..0.9）。
     * 即使处于局部裁剪模式，刻度标签仍严格标示整屏真实归一化坐标，方便云端直接传给 `nexus.ui_tap(x, y)`。
     */
    private fun drawCoordinateGrid(
        bitmap: Bitmap,
        refW: Int,
        refH: Int,
        regionLeft: Int,
        regionTop: Int,
        scaleX: Float,
        scaleY: Float,
    ) {
        val canvas = Canvas(bitmap)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(115, 56, 189, 248)
            strokeWidth = 1.4f
            pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
        }
        val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(188, 15, 23, 42)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 224, 242, 254)
            textSize = (bitmap.width / 46f).coerceIn(12f, 18f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val padH = 4f
        val pillH = textPaint.textSize + 6f

        for (step in 1..9) {
            val norm = step / 10.0f
            val label = String.format(Locale.US, "%.1f", norm)
            val textW = textPaint.measureText(label)

            // 垂直线（X 轴归一化刻度）
            val xPx = (norm * refW - regionLeft) * scaleX
            if (xPx > 8f && xPx < bitmap.width - 8f) {
                canvas.drawLine(xPx, 0f, xPx, bitmap.height.toFloat(), linePaint)
                if (step % 2 == 0 || bitmap.width >= 600) {
                    val left = (xPx - (textW + padH * 2) / 2f).coerceIn(2f, (bitmap.width - textW - padH * 2 - 2f).coerceAtLeast(2f))
                    canvas.drawRoundRect(RectF(left, 3f, left + textW + padH * 2, 3f + pillH), 4f, 4f, pillBgPaint)
                    canvas.drawText(label, left + padH, 3f + textPaint.textSize + 1f, textPaint)
                }
            }

            // 水平线（Y 轴归一化刻度）
            val yPx = (norm * refH - regionTop) * scaleY
            if (yPx > 8f && yPx < bitmap.height - 8f) {
                canvas.drawLine(0f, yPx, bitmap.width.toFloat(), yPx, linePaint)
                val top = (yPx - pillH / 2f).coerceIn(2f, (bitmap.height - pillH - 2f).coerceAtLeast(2f))
                canvas.drawRoundRect(RectF(3f, top, 3f + textW + padH * 2, top + pillH), 4f, 4f, pillBgPaint)
                canvas.drawText(label, 3f + padH, top + textPaint.textSize + 1f, textPaint)
            }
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
            textSize = (bitmap.width / 38f).coerceIn(14f, 20f)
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
            val pillH = badgeTextPaint.textSize + 6f
            val pillLeft = l.coerceAtMost((bitmap.width - pillW - 1f).coerceAtLeast(1f))
            val pillTop = (t - 2f).coerceIn(1f, (bitmap.height - pillH - 1f).coerceAtLeast(1f))
            canvas.drawRoundRect(
                RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH),
                5f,
                5f,
                badgeBgPaint,
            )
            canvas.drawText(label, pillLeft + 5f, pillTop + badgeTextPaint.textSize + 1f, badgeTextPaint)
            count++
        }
        return count
    }
}
