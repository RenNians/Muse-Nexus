// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseAvatarPolicyTest {

    @Test
    fun parsesAllSixVideoVariantsAndBothLightDarkThemes() {
        val json = """
            {
              "ok": true,
              "result": {
                "updated_ms": 1798770459241,
                "avatar": {
                  "image": {
                    "light": "/api/gadget/identity/avatar?variant=base&media=image&appearance=light",
                    "dark": "/api/gadget/identity/avatar?variant=base&media=image&appearance=dark"
                  },
                  "still_renditions": {
                    "sizes": [64, 256, 512, 1024],
                    "formats": ["webp", "png"]
                  },
                  "video_variants": {
                    "idle": {
                      "light": "/api/gadget/identity/avatar?variant=idle&media=video&appearance=light",
                      "dark": "/api/gadget/identity/avatar?variant=idle&media=video&appearance=dark"
                    },
                    "waking": {
                      "light": "/api/gadget/identity/avatar?variant=waking&media=video&appearance=light"
                    },
                    "working": {
                      "dark": "/api/gadget/identity/avatar?variant=working&media=video&appearance=dark"
                    },
                    "making_something": {
                      "light": "/api/gadget/identity/avatar?variant=making_something&media=video&appearance=light"
                    },
                    "waiting_for_subagents": {
                      "dark": "/api/gadget/identity/avatar?variant=waiting_for_subagents&media=video&appearance=dark"
                    },
                    "milestone_level_up": {
                      "light": "/api/gadget/identity/avatar?variant=milestone_level_up&media=video&appearance=light",
                      "dark": "/api/gadget/identity/avatar?variant=milestone_level_up&media=video&appearance=dark"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = MuseAvatarPolicy.parseIdentityManifest(json, targetStillEdge = 512)
        assertNotNull(parsed)
        parsed!!
        assertEquals("1798770459241", parsed.revision)
        assertEquals(
            "/api/gadget/identity/avatar?variant=base&media=image&appearance=light&size=512&format=webp",
            parsed.stillUrls[MuseAvatarTone.LIGHT],
        )
        assertEquals(
            "/api/gadget/identity/avatar?variant=base&media=image&appearance=dark&size=512&format=webp",
            parsed.stillUrls[MuseAvatarTone.DARK],
        )
        assertEquals(6, parsed.totalClipVariantCount)
        assertEquals(
            "/api/gadget/identity/avatar?variant=making_something&media=video&appearance=light",
            parsed.clipUrls[MuseAvatarClipKind.MAKING_SOMETHING]?.get(MuseAvatarTone.LIGHT),
        )
        assertEquals(
            "/api/gadget/identity/avatar?variant=waiting_for_subagents&media=video&appearance=dark",
            parsed.clipUrls[MuseAvatarClipKind.WAITING_FOR_SUBAGENTS]?.get(MuseAvatarTone.DARK),
        )
    }

    @Test
    fun rejectsUnsafeExternalAvatarUrlsAndInvalidManifests() {
        assertFalse(MuseAvatarPolicy.isValidAvatarUrl("https://evil.invalid/avatar.webp"))
        assertFalse(MuseAvatarPolicy.isValidAvatarUrl("/api/gadget/identity/avatar?x=1#frag"))
        assertTrue(MuseAvatarPolicy.isValidAvatarUrl("/api/gadget/identity/avatar?variant=idle"))

        val untrusted = """
            {
              "ok": true,
              "result": {
                "updated_ms": 123,
                "avatar": {
                  "image": { "light": "https://evil.invalid/a.png" },
                  "video_variants": { "idle": { "light": "http://127.0.0.1/x.mp4" } }
                }
              }
            }
        """.trimIndent()
        val parsed = MuseAvatarPolicy.parseIdentityManifest(untrusted)
        assertNotNull(parsed)
        assertTrue(parsed!!.stillUrls.isEmpty())
        assertTrue(parsed.clipUrls.isEmpty())

        assertNull(MuseAvatarPolicy.parseIdentityManifest("""{"ok":false,"result":{}}"""))
    }

    @Test
    fun resolvesLiveActivityToClipKindAndFallsBackGracefullyAcrossThemeAndFamily() {
        assertEquals(
            MuseAvatarClipKind.MAKING_SOMETHING,
            MuseAvatarPolicy.resolveDesiredClipKind("generating", "正在生成方案", isTurnActive = true),
        )
        assertEquals(
            MuseAvatarClipKind.WAITING_FOR_SUBAGENTS,
            MuseAvatarPolicy.resolveDesiredClipKind("waiting_for_subagents", null, isTurnActive = true),
        )
        assertEquals(
            MuseAvatarClipKind.WORKING,
            MuseAvatarPolicy.resolveDesiredClipKind("researching", null, isTurnActive = true),
        )
        assertEquals(
            MuseAvatarClipKind.WAKING,
            MuseAvatarPolicy.resolveDesiredClipKind("idle", null, isTurnActive = false, isWaking = true),
        )
        assertEquals(
            MuseAvatarClipKind.IDLE,
            MuseAvatarPolicy.resolveDesiredClipKind("idle", null, isTurnActive = false),
        )

        val clips = mapOf(
            MuseAvatarClipKind.IDLE to mapOf(MuseAvatarTone.LIGHT to "/tmp/idle_light.mp4"),
            MuseAvatarClipKind.WORKING to mapOf(MuseAvatarTone.LIGHT to "/tmp/work_light.mp4"),
        )
        // 请求暗黑版 making_something，本地缺失时沿行为家族降级至 working，再跨底色回退 light
        assertEquals(
            "/tmp/work_light.mp4",
            MuseAvatarPolicy.selectBestClipPath(clips, MuseAvatarClipKind.MAKING_SOMETHING, preferDark = true),
        )
        assertEquals(
            "/tmp/idle_light.mp4",
            MuseAvatarPolicy.selectBestClipPath(clips, MuseAvatarClipKind.WAKING, preferDark = false),
        )
    }

    @Test
    fun portraitCropFocusesUpperBodyForStandingFullBodyAvatarAndPreservesCloseUps() {
        // 典型 512x512 站立全身立绘（人物高 497、宽 232、居中）
        val standing = MuseAvatarPolicy.computePortraitCrop(
            imageWidth = 512,
            imageHeight = 512,
            subjectLeft = 142,
            subjectTop = 8,
            subjectRight = 374,
            subjectBottom = 505,
        )
        assertEquals(standing.width, standing.height)
        assertTrue("全身立绘应默认呈现完整上半身（头肩胸），实际边长=${standing.width}", standing.width in 280..360)
        assertTrue("裁切顶部应紧贴人物头顶附近，实际 top=${standing.top}", standing.top in 0..20)
        val centerX = standing.left + standing.width / 2
        assertTrue("水平应基本居中于主体中心(258)，实际=$centerX", centerX in 240..276)

        // 用户缩放倍率：拉远到 0.60x 可展露全身，推近到 1.60x 可聚焦头肩特写且不越界
        val baseNorm = MuseAvatarPolicy.toNormalizedCrop(512, 512, standing)
        val zoomedOut = MuseAvatarPolicy.applyUserZoom(baseNorm, zoomMultiplier = 0.60f)
        val zoomedIn = MuseAvatarPolicy.applyUserZoom(baseNorm, zoomMultiplier = 1.60f)
        assertTrue(zoomedOut.isValid)
        assertTrue(zoomedIn.isValid)
        assertTrue("拉远视角裁切区域应变大", zoomedOut.width > baseNorm.width)
        assertTrue("推近视角裁切区域应变小", zoomedIn.width < baseNorm.width)

        // 已经是填满画布的半身特写头像，应保持整图不裁掉面部
        val closeUp = MuseAvatarPolicy.computePortraitCrop(
            imageWidth = 512,
            imageHeight = 512,
            subjectLeft = 20,
            subjectTop = 10,
            subjectRight = 492,
            subjectBottom = 502,
        )
        assertEquals(512, closeUp.width)
        assertEquals(512, closeUp.height)
        assertEquals(0, closeUp.left)
        assertEquals(0, closeUp.top)
    }
}
