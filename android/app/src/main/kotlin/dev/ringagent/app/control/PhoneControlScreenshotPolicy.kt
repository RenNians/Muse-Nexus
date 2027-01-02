// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.json.JSONArray
import kotlin.math.roundToInt

/**
 * 受控截屏的语义分区预设（支持在 96 KiB 官方工具返回上限内快速放大局部细节）。
 *
 * 各相邻分区刻意保留 4%–8% 重叠带，避免刚好落在半屏交界处的按钮或文字被腰斩。
 */
enum class ScreenshotRegionPreset(
    val wireValue: String,
    val leftNorm: Double,
    val topNorm: Double,
    val rightNorm: Double,
    val bottomNorm: Double,
    val displayLabel: String,
) {
    FULL("full", 0.0, 0.0, 1.0, 1.0, "全屏"),
    TOP("top", 0.0, 0.0, 1.0, 0.38, "顶部区"),
    MIDDLE("middle", 0.0, 0.30, 1.0, 0.72, "中部区"),
    BOTTOM("bottom", 0.0, 0.62, 1.0, 1.0, "底部区"),
    TOP_HALF("top_half", 0.0, 0.0, 1.0, 0.54, "上半屏"),
    BOTTOM_HALF("bottom_half", 0.0, 0.46, 1.0, 1.0, "下半屏");

    companion object {
        fun fromWire(raw: String?): ScreenshotRegionPreset? {
            val key = raw?.trim()?.lowercase()?.replace('-', '_') ?: return null
            if (key.isEmpty()) return null
            return entries.firstOrNull { it.wireValue == key }
        }

        val supportedWireValues: String = entries.joinToString("/") { it.wireValue }
    }
}

/** 截屏清晰度与体积档位（均严格控制在官方 SDK `CommandDispatcher` 96 KiB JSON 上限以内）。 */
data class ScreenshotQualityProfile(
    val maxWidth: Int,
    val fallbackWidth: Int,
    val maxJpegBytes: Int,
    val qualityLadder: IntArray,
    val fallbackQuality: Int,
    val compactMode: Boolean,
    val tierName: String,
)

/** 分区与自定义裁剪框解析结果。 */
sealed interface ScreenshotRegionResolution {
    data class Resolved(
        val cropBounds: UiNodeBounds?,
        val regionPreset: ScreenshotRegionPreset?,
    ) : ScreenshotRegionResolution

    data class Invalid(
        val errorCode: String,
        val message: String,
    ) : ScreenshotRegionResolution
}

/**
 * 纯 Kotlin 受控截屏清晰度、语义分区裁剪与坐标网格决策策略（零 Android 依赖，便于 JVM 单测全覆盖）。
 *
 * 协议硬边界（已核对 Muse Gadget SDK `core-v0.5.1` `CommandDispatcher`）：
 * - 单次工具返回完整 JSON（含 4 字节长度头）硬上限为 `98,304` 字节（96 KiB）；
 * - 扣除 JSON 包装字段（~1.5 KiB）与 Base64 4/3 膨胀系数后，图片二进制安全上限为 `68 KiB`（69,632 B）。
 */
object PhoneControlScreenshotPolicy {

    const val MIN_CROP_SIDE_PX = 32
    const val SPARSE_UI_ELEMENT_THRESHOLD = 8
    const val MAX_SAFE_TOOL_JPEG_BYTES = 68 * 1024

    /** 高清顶格档：面向无障碍稀疏/空树页面、局部放大区域或显式 `compact=false` 请求。 */
    val MAX_CLARITY_PROFILE = ScreenshotQualityProfile(
        maxWidth = 720,
        fallbackWidth = 540,
        maxJpegBytes = MAX_SAFE_TOOL_JPEG_BYTES,
        qualityLadder = intArrayOf(84, 76, 68, 58, 48, 38),
        fallbackQuality = 44,
        compactMode = false,
        tierName = "hd_max",
    )

    /** 均衡清晰档：控件树充足且未指定压缩档时默认使用，兼顾小字清晰度与传输速度。 */
    val BALANCED_PROFILE = ScreenshotQualityProfile(
        maxWidth = 600,
        fallbackWidth = 460,
        maxJpegBytes = 56 * 1024,
        qualityLadder = intArrayOf(76, 66, 56, 46, 36),
        fallbackQuality = 38,
        compactMode = false,
        tierName = "balanced",
    )

    /** 轻量快速档：仅在模型显式传入 `compact=true` 且控件树充足时使用，底线高于旧版避免文字糊成马赛克。 */
    val COMPACT_PROFILE = ScreenshotQualityProfile(
        maxWidth = 540,
        fallbackWidth = 420,
        maxJpegBytes = 46 * 1024,
        qualityLadder = intArrayOf(68, 58, 48, 38, 30),
        fallbackQuality = 34,
        compactMode = true,
        tierName = "compact",
    )

    /**
     * 自适应选择截图清晰度档位：
     * - 控件树为空或极稀疏（无障碍不友好页面）时，无条件自动拉满至 [MAX_CLARITY_PROFILE]；
     * - 局部裁剪（`crop` / `region`）或显式 `compact=false` 时同样拉满至 [MAX_CLARITY_PROFILE]；
     * - 控件树充足且显式 `compact=true` 时走 [COMPACT_PROFILE]，未指定时默认 [BALANCED_PROFILE]。
     */
    fun resolveQualityProfile(
        explicitCompact: Boolean?,
        availableElementCount: Int,
        cropped: Boolean,
    ): ScreenshotQualityProfile {
        val sparseUi = availableElementCount < SPARSE_UI_ELEMENT_THRESHOLD
        return when {
            explicitCompact == false -> MAX_CLARITY_PROFILE
            sparseUi || cropped -> MAX_CLARITY_PROFILE
            explicitCompact == true -> COMPACT_PROFILE
            else -> BALANCED_PROFILE
        }
    }

    /**
     * 判断是否在截图上叠画归一化坐标标尺网格：
     * - 调用方显式传入 `grid_overlay` 时严格尊重；
     * - 未指定时，只要画面上未能画出任何 SoM 编号框（`markedSomCount == 0`），自动叠加网格给模型提供精准坐标锚点。
     */
    fun shouldDrawCoordinateGrid(
        explicitGridOverlay: Boolean?,
        markedSomCount: Int,
    ): Boolean = explicitGridOverlay ?: (markedSomCount == 0)

    /**
     * 统一解析 `crop`（精确坐标优先）或 `region`（语义预设分区）。
     */
    fun resolveRegionOrCrop(
        rawRegion: String?,
        rawCrop: Any?,
        screenWidth: Int,
        screenHeight: Int,
    ): ScreenshotRegionResolution {
        val hasCrop = rawCrop != null && !(rawCrop is String && rawCrop.isBlank())
        if (hasCrop) {
            val rect = resolveCropRect(rawCrop, screenWidth, screenHeight)
                ?: return ScreenshotRegionResolution.Invalid(
                    errorCode = "invalid_crop",
                    message = "crop 参数格式无效，请传入 \"left,top,right,bottom\" 或 4 元素数组（支持 0..1 归一化比例或像素，裁剪区域宽高需 >= ${MIN_CROP_SIDE_PX}px）。",
                )
            return ScreenshotRegionResolution.Resolved(cropBounds = rect, regionPreset = null)
        }

        val cleanRegion = rawRegion?.trim().orEmpty()
        if (cleanRegion.isEmpty()) {
            return ScreenshotRegionResolution.Resolved(cropBounds = null, regionPreset = null)
        }

        val preset = ScreenshotRegionPreset.fromWire(cleanRegion)
            ?: return ScreenshotRegionResolution.Invalid(
                errorCode = "invalid_region",
                message = "不支持的 region 分区参数「$cleanRegion」，可选值：${ScreenshotRegionPreset.supportedWireValues}。",
            )
        if (preset == ScreenshotRegionPreset.FULL) {
            return ScreenshotRegionResolution.Resolved(cropBounds = null, regionPreset = ScreenshotRegionPreset.FULL)
        }
        val rect = resolveCropRect(
            rawCrop = "${preset.leftNorm},${preset.topNorm},${preset.rightNorm},${preset.bottomNorm}",
            screenWidth = screenWidth,
            screenHeight = screenHeight,
        ) ?: return ScreenshotRegionResolution.Invalid(
            errorCode = "invalid_region",
            message = "当前屏幕尺寸过小，无法按分区「${preset.wireValue}」裁剪。",
        )
        return ScreenshotRegionResolution.Resolved(cropBounds = rect, regionPreset = preset)
    }

    /**
     * 纯 Kotlin 局部裁剪区域解析：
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
}
