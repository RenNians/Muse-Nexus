// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import dev.ringagent.app.ui.ChatImageViewerMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ChatImageSaverAndViewerTest {

    @Test
    fun detectsMimeFromMagicBytesBeforeExtensionFallback() {
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpgMagic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val gifMagic = "GIF89a".toByteArray()
        val webpMagic = "RIFF1234WEBP".toByteArray()

        assertEquals("image/png", ChatImageSaver.detectMimeType(pngMagic, sourcePath = "wrong.jpg"))
        assertEquals("image/jpeg", ChatImageSaver.detectMimeType(jpgMagic, sourcePath = "wrong.png"))
        assertEquals("image/gif", ChatImageSaver.detectMimeType(gifMagic))
        assertEquals("image/webp", ChatImageSaver.detectMimeType(webpMagic))
        assertEquals("image/png", ChatImageSaver.detectMimeType(byteArrayOf(1, 2), suggestedMime = "image/png"))
        assertEquals("image/webp", ChatImageSaver.detectMimeType(byteArrayOf(1, 2), sourcePath = "photo.webp"))
        assertEquals("image/jpeg", ChatImageSaver.detectMimeType(byteArrayOf(1, 2), sourcePath = "unknown.bin"))
    }

    @Test
    fun buildGalleryFileNameIsNeutralAndAllocateAvoidsOverwrite() {
        val name = ChatImageSaver.buildGalleryFileName("image/png", timestampMs = 1_735_800_000_000L)
        assertTrue(name.startsWith("nexus_"))
        assertTrue(name.endsWith(".png"))

        val tempDir = Files.createTempDirectory("nexus_img_saver_test").toFile()
        try {
            val first = ChatImageSaver.allocateNonCollidingFile(tempDir, "nexus_sample.png")
            assertEquals("nexus_sample.png", first.name)
            first.writeText("v1")

            val second = ChatImageSaver.allocateNonCollidingFile(tempDir, "nexus_sample.png")
            assertEquals("nexus_sample_1.png", second.name)
            second.writeText("v2")

            val third = ChatImageSaver.allocateNonCollidingFile(tempDir, "nexus_sample.png")
            assertEquals("nexus_sample_2.png", third.name)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun viewerMathClampsScaleDoubleTapAndPanBounds() {
        assertEquals(ChatImageViewerMath.MIN_SCALE, ChatImageViewerMath.clampScale(0.2f), 0.001f)
        assertEquals(ChatImageViewerMath.MAX_SCALE, ChatImageViewerMath.clampScale(9.5f), 0.001f)
        assertEquals(2.2f, ChatImageViewerMath.clampScale(2.2f), 0.001f)

        assertEquals(ChatImageViewerMath.DOUBLE_TAP_ZOOM_SCALE, ChatImageViewerMath.nextDoubleTapScale(1f), 0.001f)
        assertEquals(ChatImageViewerMath.MIN_SCALE, ChatImageViewerMath.nextDoubleTapScale(2.5f), 0.001f)

        // 未放大时偏移强制归零；2x 放大在 1000x2000 视口内最大偏移为 ±500, ±1000。
        assertEquals(0f to 0f, ChatImageViewerMath.clampOffset(120f, -80f, 1f, 1000f, 2000f))
        assertEquals(500f to -1000f, ChatImageViewerMath.clampOffset(999f, -1500f, 2f, 1000f, 2000f))
        assertEquals(250f to -300f, ChatImageViewerMath.clampOffset(250f, -300f, 2f, 1000f, 2000f))
    }
}
