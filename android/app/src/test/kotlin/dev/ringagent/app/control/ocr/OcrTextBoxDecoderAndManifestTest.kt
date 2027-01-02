// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTextBoxDecoderAndManifestTest {

    @Test
    fun vocabFollowsRapidOcrConventionWithLeadingBlankAndTrailingSpace() {
        val vocab = OcrTextBoxDecoder.buildRapidOcrVocab("你\n好\r\n世\n界\n")
        assertEquals("blank", vocab[0])
        assertEquals("你", vocab[1])
        assertEquals("好", vocab[2])
        assertEquals("世", vocab[3])
        assertEquals("界", vocab[4])
        assertEquals(" ", vocab.last())
    }

    @Test
    fun ctcDecodeCollapsesDuplicatesSkipsBlanksAndSupportsLogits() {
        val vocab = listOf("blank", "微", "信", " ")
        // 5 time steps: [微, 微, blank, 信, 信] -> "微信"
        val probs = floatArrayOf(
            0.05f, 0.90f, 0.03f, 0.02f,
            0.05f, 0.88f, 0.05f, 0.02f,
            0.95f, 0.02f, 0.02f, 0.01f,
            0.04f, 0.03f, 0.92f, 0.01f,
            0.05f, 0.04f, 0.90f, 0.01f,
        )
        val (text, conf) = OcrTextBoxDecoder.decodeCtcLine(probs, timeSteps = 5, vocabSize = 4, vocab = vocab)
        assertEquals("微信", text)
        assertTrue(conf in 0.89f..0.93f)

        // Raw logits fallback
        val logits = floatArrayOf(
            -2.0f, 5.0f, -1.0f, -3.0f,
            -2.0f, -1.0f, 6.0f, -3.0f,
        )
        val (logitText, logitConf) = OcrTextBoxDecoder.decodeCtcLine(logits, timeSteps = 2, vocabSize = 4, vocab = vocab)
        assertEquals("微信", logitText)
        assertTrue(logitConf > 0.95f)
    }

    @Test
    fun probMapBfsExtractsAndSortsTextBoxesInReadingOrder() {
        val mapW = 40
        val mapH = 40
        val map = FloatArray(mapW * mapH)

        // 顶部一行右框与左框 + 底部一行框
        fun fillRect(x1: Int, y1: Int, x2: Int, y2: Int, v: Float) {
            for (y in y1..y2) {
                for (x in x1..x2) {
                    map[y * mapW + x] = v
                }
            }
        }
        fillRect(22, 4, 34, 8, 0.88f) // 第一行靠右
        fillRect(3, 5, 14, 9, 0.91f)  // 第一行靠左
        fillRect(6, 26, 28, 31, 0.85f) // 第二行
        // 噪点（仅 2 个像素，应被过滤）
        map[18 * mapW + 18] = 0.95f
        map[18 * mapW + 19] = 0.95f

        val boxes = OcrTextBoxDecoder.extractTextBoxesFromProbMap(
            probMap = map,
            mapW = mapW,
            mapH = mapH,
            origW = 800,
            origH = 800,
        )
        assertEquals(3, boxes.size)
        // 验证先第一行左、再第一行右、最后第二行
        assertTrue(boxes[0].left < boxes[1].left)
        assertTrue(boxes[1].top < boxes[2].top)
    }

    @Test
    fun detAndRecDimensionsStayAlignedToValidBounds() {
        val (dw, dh) = OcrTextBoxDecoder.computeDetInputSize(1080, 2400, maxSideLen = 1152)
        assertEquals(0, dw % 32)
        assertEquals(0, dh % 32)
        assertTrue(dh <= 1152)

        val rw = OcrTextBoxDecoder.computeRecInputWidth(cropW = 240, cropH = 40)
        assertTrue(rw in 280..300)
        assertEquals(960, OcrTextBoxDecoder.computeRecInputWidth(cropW = 5000, cropH = 20))
    }

    @Test
    fun manifestEnforcesTrustedHttpsHostsAndExactSha256() {
        assertEquals(2, OcrModelManifest.allArtifacts.size)
        OcrModelManifest.allArtifacts.forEach { artifact ->
            assertTrue(artifact.expectedBytes > 0L)
            assertEquals(64, artifact.sha256Hex.length)
            assertTrue(artifact.mirrorUrls.isNotEmpty())
            artifact.mirrorUrls.forEach { url ->
                assertTrue("镜像链接必须为受信任 HTTPS 源：$url", OcrModelManifest.isTrustedModelUrl(url))
            }
        }
        assertFalse(OcrModelManifest.isTrustedModelUrl("http://www.modelscope.cn/a.onnx"))
        assertFalse(OcrModelManifest.isTrustedModelUrl("https://127.0.0.1/a.onnx"))
        assertFalse(OcrModelManifest.isTrustedModelUrl("https://evil.example.com/a.onnx"))

        assertTrue(OcrModelManifest.matchesSha256(OcrModelManifest.detModel.sha256Hex.uppercase(), OcrModelManifest.detModel.sha256Hex))
        assertFalse(OcrModelManifest.matchesSha256("deadbeef", OcrModelManifest.detModel.sha256Hex))
    }
}
