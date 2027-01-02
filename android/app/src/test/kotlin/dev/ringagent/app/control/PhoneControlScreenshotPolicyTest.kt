// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlScreenshotPolicyTest {

    @Test
    fun sparseUiAlwaysEscalatesToMaxClarityWithinSdkLimit() {
        val sparseCompactHint = PhoneControlScreenshotPolicy.resolveQualityProfile(
            explicitCompact = true,
            availableElementCount = 2,
            cropped = false,
        )
        assertEquals(PhoneControlScreenshotPolicy.MAX_CLARITY_PROFILE, sparseCompactHint)
        assertTrue(sparseCompactHint.maxJpegBytes <= PhoneControlScreenshotPolicy.MAX_SAFE_TOOL_JPEG_BYTES)
        assertEquals(720, sparseCompactHint.maxWidth)

        // Base64 膨胀 4/3 倍后加上 JSON 元数据必须严格低于官方 SDK 96 KiB（98,304 B）红线
        val base64Bytes = ((sparseCompactHint.maxJpegBytes + 2) / 3) * 4
        assertTrue(base64Bytes + 2048 < 98_304)
    }

    @Test
    fun denseUiHonorsExplicitCompactAndDefaultsToBalanced() {
        val defaultDense = PhoneControlScreenshotPolicy.resolveQualityProfile(
            explicitCompact = null,
            availableElementCount = 25,
            cropped = false,
        )
        assertEquals(PhoneControlScreenshotPolicy.BALANCED_PROFILE, defaultDense)

        val compactDense = PhoneControlScreenshotPolicy.resolveQualityProfile(
            explicitCompact = true,
            availableElementCount = 25,
            cropped = false,
        )
        assertEquals(PhoneControlScreenshotPolicy.COMPACT_PROFILE, compactDense)
        assertTrue(compactDense.compactMode)

        val croppedDense = PhoneControlScreenshotPolicy.resolveQualityProfile(
            explicitCompact = true,
            availableElementCount = 25,
            cropped = true,
        )
        assertEquals(PhoneControlScreenshotPolicy.MAX_CLARITY_PROFILE, croppedDense)
    }

    @Test
    fun semanticRegionPresetsResolveWithSafeOverlap() {
        val topRes = PhoneControlScreenshotPolicy.resolveRegionOrCrop("top", null, 1080, 2400)
        assertTrue(topRes is ScreenshotRegionResolution.Resolved)
        val topBounds = (topRes as ScreenshotRegionResolution.Resolved).cropBounds!!
        assertEquals(0, topBounds.top)
        assertTrue(topBounds.bottom > 850)

        val midRes = PhoneControlScreenshotPolicy.resolveRegionOrCrop("middle", null, 1080, 2400)
        val midBounds = (midRes as ScreenshotRegionResolution.Resolved).cropBounds!!
        assertTrue("top 与 middle 应保留重叠带避免切半按钮", topBounds.bottom > midBounds.top)

        val botRes = PhoneControlScreenshotPolicy.resolveRegionOrCrop("bottom", null, 1080, 2400)
        val botBounds = (botRes as ScreenshotRegionResolution.Resolved).cropBounds!!
        assertTrue("middle 与 bottom 应保留重叠带", midBounds.bottom > botBounds.top)
        assertEquals(2400, botBounds.bottom)

        val fullRes = PhoneControlScreenshotPolicy.resolveRegionOrCrop("full", null, 1080, 2400)
        assertNull((fullRes as ScreenshotRegionResolution.Resolved).cropBounds)

        val invalidRes = PhoneControlScreenshotPolicy.resolveRegionOrCrop("unknown_zone", null, 1080, 2400)
        assertTrue(invalidRes is ScreenshotRegionResolution.Invalid)
    }

    @Test
    fun explicitCropTakesPriorityOverRegionAndGridAutoEnablesWhenSomEmpty() {
        val resolved = PhoneControlScreenshotPolicy.resolveRegionOrCrop("bottom", "0.1,0.2,0.9,0.5", 1000, 2000)
        assertTrue(resolved is ScreenshotRegionResolution.Resolved)
        val r = resolved as ScreenshotRegionResolution.Resolved
        assertNotNull(r.cropBounds)
        assertEquals(100, r.cropBounds!!.left)
        assertEquals(400, r.cropBounds!!.top)
        assertEquals(900, r.cropBounds!!.right)
        assertEquals(1000, r.cropBounds!!.bottom)

        assertTrue(PhoneControlScreenshotPolicy.shouldDrawCoordinateGrid(null, markedSomCount = 0))
        assertFalse(PhoneControlScreenshotPolicy.shouldDrawCoordinateGrid(null, markedSomCount = 5))
        assertTrue(PhoneControlScreenshotPolicy.shouldDrawCoordinateGrid(true, markedSomCount = 12))
        assertFalse(PhoneControlScreenshotPolicy.shouldDrawCoordinateGrid(false, markedSomCount = 0))
    }
}
