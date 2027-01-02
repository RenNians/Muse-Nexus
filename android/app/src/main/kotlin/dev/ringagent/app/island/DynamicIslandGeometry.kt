// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

/**
 * 屏幕前摄挖孔/刘海水平对齐类型，覆盖居中挖孔、偏左/偏右挖孔与无挖孔机型。
 */
enum class CutoutAlignment {
    CENTER,
    LEFT,
    RIGHT,
    NONE,
}

/**
 * 与 Android Framework 解耦的屏幕与挖孔几何度量（单位：dp）。
 */
data class DisplayCutoutMetrics(
    val screenWidthDp: Float,
    val screenHeightDp: Float,
    val statusBarHeightDp: Float,
    val cutoutCenterXFraction: Float? = null,
    val cutoutWidthDp: Float = 0f,
    val cutoutTopDp: Float = 0f,
    val cutoutBottomDp: Float = 0f,
    val isLandscape: Boolean = false,
) {
    val cutoutHeightDp: Float
        get() = (cutoutBottomDp - cutoutTopDp).coerceAtLeast(0f)
}

/**
 * 经过几何计算后的灵动岛窗口布局方案。
 */
data class IslandWindowPlacement(
    val cutoutAlignment: CutoutAlignment,
    /** 是否启用紧凑态左右双翼分列布局（仅在居中挖孔且真正盖在挖孔上时启用）。 */
    val useCutoutSplitWings: Boolean,
    /** 中央为前摄挖孔预留的避让宽度（dp），不启用双翼时为 0。 */
    val centerCutoutGapDp: Float,
    /** 收拢态用户缩放倍率（0.75..1.25），联动紧凑胶囊宽高。 */
    val compactScale: Float,
    /** 悬浮窗顶部 Y 锚点（dp，相对屏幕顶部）。 */
    val anchorTopDp: Float,
    /** 紧凑胶囊高度（dp），默认贴合系统原生胶囊尺寸并随缩放平滑调节。 */
    val compactPillHeightDp: Float,
    /** 展开卡片目标宽度（dp），自适应窄屏、常规屏与折叠屏。 */
    val expandedCardWidthDp: Float,
    /** 展开卡片严格高度上限（dp），遵循 ≤ 屏幕高度 40% 规格约束。 */
    val maxExpandedHeightDp: Float,
    /** 紧凑态画布窗口尺寸（dp，留足阴影与弹性缓冲）。 */
    val compactWindowWidthDp: Float,
    val compactWindowHeightDp: Float,
    /** 展开态画布窗口尺寸（dp，固定画布避免动画期触发 relayoutWindow）。 */
    val expandedWindowWidthDp: Float,
    val expandedWindowHeightDp: Float,
)

/**
 * 跨机型灵动岛几何布局计算器（纯 Kotlin，零硬编码单机像素坐标）。
 *
 * 设计要点：
 * 1. 自动识别居中/左/右/无挖孔与横竖屏，适配市面上所有主流直屏、曲屏与折叠屏；
 * 2. 在无障碍盖层模式（盖过状态栏）下，将紧凑胶囊垂直对齐挖孔中心并包住镜头；
 * 3. 在标准悬浮窗降级模式下，自动下移至系统状态栏下方安全区，彻底避免上半截被状态栏遮挡点不动；
 * 4. 严格将展开态高度约束在屏幕高度的 40% 以内，避免遮挡下半屏主要内容。
 */
object DynamicIslandGeometry {

    const val DEFAULT_COMPACT_HEIGHT_DP = 27f
    const val MIN_COMPACT_SCALE = 0.75f
    const val MAX_COMPACT_SCALE = 1.25f
    const val MAX_SCREEN_HEIGHT_RATIO = 0.40f
    const val MIN_EXPANDED_HEIGHT_DP = 176f
    const val MAX_EXPANDED_HEIGHT_ABS_DP = 380f
    const val LANDSCAPE_MIN_EXPANDED_HEIGHT_DP = 148f
    const val LANDSCAPE_MAX_EXPANDED_HEIGHT_DP = 240f
    private const val CENTER_FRACTION_MIN = 0.38f
    private const val CENTER_FRACTION_MAX = 0.62f

    fun resolveCutoutAlignment(metrics: DisplayCutoutMetrics): CutoutAlignment {
        val frac = metrics.cutoutCenterXFraction ?: return CutoutAlignment.NONE
        if (metrics.cutoutWidthDp <= 1f || metrics.cutoutBottomDp <= 1f) {
            return CutoutAlignment.NONE
        }
        return when {
            frac in CENTER_FRACTION_MIN..CENTER_FRACTION_MAX -> CutoutAlignment.CENTER
            frac < CENTER_FRACTION_MIN -> CutoutAlignment.LEFT
            else -> CutoutAlignment.RIGHT
        }
    }

    fun computePlacement(
        metrics: DisplayCutoutMetrics,
        usingAccessibilityOverlay: Boolean,
        userOffsetDp: Float,
        compactScale: Float = 1.0f,
    ): IslandWindowPlacement {
        val safeW = metrics.screenWidthDp.coerceAtLeast(320f)
        val safeH = metrics.screenHeightDp.coerceAtLeast(300f)
        val safeStatusBar = metrics.statusBarHeightDp.coerceIn(20f, 72f)
        val safeScale = compactScale.coerceIn(MIN_COMPACT_SCALE, MAX_COMPACT_SCALE)
        val alignment = resolveCutoutAlignment(metrics)

        // 仅当真正覆盖在状态栏挖孔之上、竖屏且摄像头居中时，启用中间避让双翼排版。
        val useSplitWings = usingAccessibilityOverlay &&
            !metrics.isLandscape &&
            alignment == CutoutAlignment.CENTER

        // 挖孔避让间隙贴近真实硬件镜头宽度，保持紧凑秀气。
        val cutoutGapDp = if (useSplitWings) {
            (metrics.cutoutWidthDp + 4f).coerceIn(22f, 38f)
        } else {
            0f
        }

        // 收拢态胶囊高度：默认 27dp 贴近原生系统灵动岛尺寸，并随用户缩放比例平滑调节。
        val compactPillHeightDp = (DEFAULT_COMPACT_HEIGHT_DP * safeScale).coerceIn(21f, 36f)

        // 锚点计算：
        // - 无障碍盖层模式：竖屏时垂直居中于状态栏（居中挖孔自然包住镜头，左/右挖孔居中避开侧边镜头）；
        //   横屏时贴合状态栏顶部安全区，减少对横屏视频/游戏画面上沿的侵入；
        // - 标准悬浮窗降级模式：Android 12+ 禁止普通悬浮窗盖在状态栏上方，因此强制保护底线在状态栏下方 +6dp，
        //   避免用户负向微调把胶囊推入状态栏触摸拦截区导致点不动。
        val anchorTopDp = if (usingAccessibilityOverlay) {
            val effectiveBarHeight = if (!metrics.isLandscape && alignment == CutoutAlignment.CENTER) {
                maxOf(safeStatusBar, metrics.cutoutBottomDp)
            } else {
                safeStatusBar
            }
            val baseTopDp = if (metrics.isLandscape) {
                6f
            } else {
                ((effectiveBarHeight - compactPillHeightDp) * 0.5f).coerceAtLeast(2f)
            }
            (baseTopDp + userOffsetDp).coerceIn(0f, safeH * 0.22f)
        } else {
            val minSafeTopDp = if (metrics.isLandscape) 8f else safeStatusBar + 6f
            (minSafeTopDp + userOffsetDp.coerceAtLeast(0f)).coerceIn(minSafeTopDp, safeH * 0.25f)
        }

        // 展开宽度自适应窄屏（360dp）、常规屏与折叠屏/平板（上限 400dp，避免大屏被拉成超长横条）。
        val maxExpandedWidth = if (safeW >= 600f) 400f else 376f
        val expandedCardWidthDp = (safeW - 24f).coerceIn(288f, maxExpandedWidth)

        // 竖屏严格遵守“展开高度最高占屏 40%”；横屏屏幕较矮，独立限制避免遮挡视频/游戏主画面。
        val maxExpandedHeightDp = if (metrics.isLandscape) {
            (safeH * 0.48f).coerceIn(LANDSCAPE_MIN_EXPANDED_HEIGHT_DP, LANDSCAPE_MAX_EXPANDED_HEIGHT_DP)
        } else {
            (safeH * MAX_SCREEN_HEIGHT_RATIO).coerceIn(MIN_EXPANDED_HEIGHT_DP, MAX_EXPANDED_HEIGHT_ABS_DP)
        }

        val baseCompactWinW = if (useSplitWings) 198f else 172f
        val compactWindowWidthDp = (baseCompactWinW * safeScale).coerceIn(136f, safeW - 16f)
        val compactWindowHeightDp = compactPillHeightDp + 16f
        val expandedWindowWidthDp = (expandedCardWidthDp + 24f).coerceAtMost(safeW)
        val expandedWindowHeightDp = if (metrics.isLandscape) {
            (maxExpandedHeightDp + 24f).coerceAtMost(safeH * 0.60f)
        } else {
            (maxExpandedHeightDp + 28f).coerceAtMost(safeH * 0.46f)
        }

        return IslandWindowPlacement(
            cutoutAlignment = alignment,
            useCutoutSplitWings = useSplitWings,
            centerCutoutGapDp = cutoutGapDp,
            compactScale = safeScale,
            anchorTopDp = anchorTopDp,
            compactPillHeightDp = compactPillHeightDp,
            expandedCardWidthDp = expandedCardWidthDp,
            maxExpandedHeightDp = maxExpandedHeightDp,
            compactWindowWidthDp = compactWindowWidthDp,
            compactWindowHeightDp = compactWindowHeightDp,
            expandedWindowWidthDp = expandedWindowWidthDp,
            expandedWindowHeightDp = expandedWindowHeightDp,
        )
    }
}
