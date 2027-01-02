// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicIslandGeometryTest {

    @Test
    fun portraitCenterCutoutEnablesSplitWingsOnlyInAccessibilityMode() {
        val metrics = DisplayCutoutMetrics(
            screenWidthDp = 412f,
            screenHeightDp = 915f,
            statusBarHeightDp = 36f,
            cutoutCenterXFraction = 0.50f,
            cutoutWidthDp = 24f,
            cutoutTopDp = 6f,
            cutoutBottomDp = 34f,
            isLandscape = false,
        )

        val a11yPlacement = DynamicIslandGeometry.computePlacement(
            metrics = metrics,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
        )
        assertEquals(CutoutAlignment.CENTER, a11yPlacement.cutoutAlignment)
        assertTrue(a11yPlacement.useCutoutSplitWings)
        assertTrue(a11yPlacement.centerCutoutGapDp in 22f..38f)
        assertTrue(a11yPlacement.anchorTopDp < metrics.statusBarHeightDp)

        val stdPlacement = DynamicIslandGeometry.computePlacement(
            metrics = metrics,
            usingAccessibilityOverlay = false,
            userOffsetDp = -10f,
        )
        assertFalse(stdPlacement.useCutoutSplitWings)
        assertEquals(0f, stdPlacement.centerCutoutGapDp, 0.01f)
        assertTrue("标准悬浮窗不得压入状态栏触摸拦截区", stdPlacement.anchorTopDp >= metrics.statusBarHeightDp + 6f)
    }

    @Test
    fun leftAndRightPunchHoleCutoutsDisableCenterSplitWings() {
        val leftPunch = DisplayCutoutMetrics(
            screenWidthDp = 393f,
            screenHeightDp = 851f,
            statusBarHeightDp = 34f,
            cutoutCenterXFraction = 0.12f,
            cutoutWidthDp = 22f,
            cutoutTopDp = 6f,
            cutoutBottomDp = 30f,
            isLandscape = false,
        )
        val leftPlacement = DynamicIslandGeometry.computePlacement(leftPunch, usingAccessibilityOverlay = true, userOffsetDp = 0f)
        assertEquals(CutoutAlignment.LEFT, leftPlacement.cutoutAlignment)
        assertFalse(leftPlacement.useCutoutSplitWings)

        val rightPunch = leftPunch.copy(cutoutCenterXFraction = 0.88f)
        val rightPlacement = DynamicIslandGeometry.computePlacement(rightPunch, usingAccessibilityOverlay = true, userOffsetDp = 0f)
        assertEquals(CutoutAlignment.RIGHT, rightPlacement.cutoutAlignment)
        assertFalse(rightPlacement.useCutoutSplitWings)
    }

    @Test
    fun landscapePhoneConstrainsExpandedHeightAndDisablesSplitWings() {
        val landscape = DisplayCutoutMetrics(
            screenWidthDp = 844f,
            screenHeightDp = 390f,
            statusBarHeightDp = 24f,
            cutoutCenterXFraction = 0.50f,
            cutoutWidthDp = 24f,
            cutoutTopDp = 0f,
            cutoutBottomDp = 24f,
            isLandscape = true,
        )
        val placement = DynamicIslandGeometry.computePlacement(
            metrics = landscape,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
        )
        assertFalse("横屏下不得启用竖屏居中双翼", placement.useCutoutSplitWings)
        assertTrue(
            "横屏展开高度必须受控，不得挤占超过半屏视觉主区: ${placement.maxExpandedHeightDp}",
            placement.maxExpandedHeightDp <= 240f && placement.maxExpandedHeightDp <= landscape.screenHeightDp * 0.50f,
        )
        assertTrue(placement.expandedWindowHeightDp <= landscape.screenHeightDp * 0.60f)
    }

    @Test
    fun unfoldedFoldableCapsCardWidthElegantlyAndNarrowScreenFitsInsideBounds() {
        val unfolded = DisplayCutoutMetrics(
            screenWidthDp = 760f,
            screenHeightDp = 820f,
            statusBarHeightDp = 30f,
            cutoutCenterXFraction = null,
            isLandscape = false,
        )
        val foldablePlacement = DynamicIslandGeometry.computePlacement(unfolded, usingAccessibilityOverlay = true, userOffsetDp = 0f)
        assertEquals(CutoutAlignment.NONE, foldablePlacement.cutoutAlignment)
        assertTrue("折叠屏展开后卡片宽度应受限于 400dp 以内", foldablePlacement.expandedCardWidthDp <= 400f)
        assertTrue(foldablePlacement.maxExpandedHeightDp <= unfolded.screenHeightDp * 0.40f + 0.1f)

        val narrow = DisplayCutoutMetrics(
            screenWidthDp = 360f,
            screenHeightDp = 740f,
            statusBarHeightDp = 28f,
            cutoutCenterXFraction = 0.50f,
            cutoutWidthDp = 20f,
            cutoutTopDp = 4f,
            cutoutBottomDp = 26f,
            isLandscape = false,
        )
        val narrowPlacement = DynamicIslandGeometry.computePlacement(narrow, usingAccessibilityOverlay = true, userOffsetDp = 0f)
        assertTrue("360dp 窄屏下展开窗口不得超出屏幕宽度", narrowPlacement.expandedWindowWidthDp <= narrow.screenWidthDp)
        assertTrue(narrowPlacement.compactWindowWidthDp <= narrow.screenWidthDp - 16f)
    }
}
