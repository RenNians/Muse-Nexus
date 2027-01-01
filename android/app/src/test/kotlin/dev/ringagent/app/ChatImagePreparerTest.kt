package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatImagePreparerTest {
    @Test
    fun normalizesOnlyOfficialImageMimeTypes() {
        assertEquals("image/jpeg", ChatImagePreparer.normalizeMime("image/jpg"))
        assertEquals("image/webp", ChatImagePreparer.normalizeMime("IMAGE/WEBP; charset=binary"))
        assertEquals("image/png", ChatImagePreparer.normalizeMime("image/png"))
        assertNull(ChatImagePreparer.normalizeMime("image/heic"))
        assertNull(ChatImagePreparer.normalizeMime("application/pdf"))
    }

    @Test
    fun picksExtensionFromPreparedMime() {
        assertEquals("jpg", ChatImagePreparer.extensionFor("image/jpeg"))
        assertEquals("webp", ChatImagePreparer.extensionFor("image/webp"))
    }

    @Test
    fun downsamplesHighResolutionBeforeDecode() {
        assertEquals(1, ChatImagePreparer.sampleSizeFor(2048, 1536, 4096))
        assertEquals(2, ChatImagePreparer.sampleSizeFor(5000, 3000, 4096))
        assertEquals(4, ChatImagePreparer.sampleSizeFor(12000, 9000, 4096))
    }
}
