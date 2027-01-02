// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 覆盖 `sherpa-onnx` 自定义中文唤醒词编译器的边界场景，
 * 重点防止带空格、特殊元字符或词表外音素触发原生层 `exit(-1)` 进程崩溃。
 */
class WakeWordKeywordCompilerTest {

    private val sampleTokensTxt = """
        <blk> 0
        <sos/eos> 1
        <unk> 2
        n 10
        ǐ 11
        h 12
        ǎo 13
        zh 14
        ù 15
        sh 16
        ǒu 17
        x 18
        iǎo 19
        b 20
        àn 21
        l 22
        ǚ 23
        m 24
        iù 25
        s 26
        ī 27
        óu 28
    """.trimIndent()

    private val sampleHanziTsv = """
        你	n ǐ
        好	h ǎo
        助	zh ù
        手	sh ǒu
        小	x iǎo
        伴	b àn
        侣	l ǚ
        谬	m iù
        缪	m óu
        斯	s ī
        坏	NOT_IN_TOKENS x
    """.trimIndent()

    @Test
    fun spacesInsideChinesePhraseAreCollapsedInLabelSoSherpaNeverExits() {
        val validTokens = WakeWordKeywordCompiler.parseValidTokens(sampleTokensTxt)
        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(sampleHanziTsv)

        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = "你好 助手，嘿　小伴侣\t",
            hanziToTokens = hanziMap,
            validTokens = validTokens,
        )

        assertEquals(2, compiled.lines.size)
        assertEquals("n ǐ h ǎo zh ù sh ǒu @你好助手", compiled.lines[0])
        assertEquals("x iǎo b àn l ǚ @嘿小伴侣", compiled.lines[1])
        assertEquals(listOf("你好助手", "嘿小伴侣"), compiled.acceptedLabels)
        assertTrue(compiled.lines.all { WakeWordKeywordCompiler.isSafeSherpaKeywordLine(it, validTokens) })
    }

    @Test
    fun reservedSherpaMetaCharactersAreStrippedFromDisplayLabel() {
        val validTokens = WakeWordKeywordCompiler.parseValidTokens(sampleTokensTxt)
        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(sampleHanziTsv)

        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = "@你好:2.0#0.3 助手",
            hanziToTokens = hanziMap,
            validTokens = validTokens,
        )

        assertEquals(1, compiled.lines.size)
        assertEquals("n ǐ h ǎo zh ù sh ǒu @你好2.00.3助手", compiled.lines[0])
        assertTrue(WakeWordKeywordCompiler.isSafeSherpaKeywordLine(compiled.lines[0], validTokens))
    }

    @Test
    fun outOfVocabularyPhonemesAreRejectedBeforeNativeInit() {
        val validTokens = WakeWordKeywordCompiler.parseValidTokens(sampleTokensTxt)
        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(sampleHanziTsv)

        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = "坏坏, 你坏",
            hanziToTokens = hanziMap,
            validTokens = validTokens,
        )

        assertTrue(compiled.isEmpty)
        assertEquals(listOf("坏坏", "你坏"), compiled.skippedPhrases)
    }

    @Test
    fun lineValidatorRejectsSpacedDisplayLabelsAndSpecialTokens() {
        val validTokens = WakeWordKeywordCompiler.parseValidTokens(sampleTokensTxt)

        assertFalse(
            WakeWordKeywordCompiler.isSafeSherpaKeywordLine(
                "n ǐ h ǎo zh ù sh ǒu @你好 助手",
                validTokens,
            ),
        )
        assertFalse(
            WakeWordKeywordCompiler.isSafeSherpaKeywordLine(
                "<unk> n ǐ @你好",
                validTokens,
            ),
        )
        assertFalse(
            WakeWordKeywordCompiler.isSafeSherpaKeywordLine(
                "@仅标签无音素",
                validTokens,
            ),
        )
        assertFalse(
            WakeWordKeywordCompiler.isSafeSherpaKeywordLine(
                "n @单音素",
                validTokens,
            ),
        )
        assertTrue(
            WakeWordKeywordCompiler.isSafeSherpaKeywordLine(
                "n ǐ h ǎo @你好",
                validTokens,
            ),
        )
        val singleHanzi = WakeWordKeywordCompiler.compile(
            rawPhrases = "你",
            hanziToTokens = WakeWordKeywordCompiler.parseHanziTokenMap(sampleHanziTsv),
            validTokens = validTokens,
        )
        assertTrue(singleHanzi.isEmpty)
        assertEquals(listOf("你"), singleHanzi.skippedPhrases)
    }

    @Test
    fun shippedHanziPhonemeMapCompilesDefaultPhraseCleanly() {
        val repoRoot = System.getProperty("nexus.repoRoot")?.let(::File)
            ?: File(".").canonicalFile
        val hanziFile = File(repoRoot, "android/app/src/main/assets/kws_zh/hanzi_tokens.tsv")
        if (!hanziFile.isFile) return

        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(hanziFile.readText(Charsets.UTF_8))
        val allMappedTokens = hanziMap.values.flatten().toSet()
        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = "${OfflineWakeWordController.DEFAULT_CUSTOM_PHRASE}, 你好 助手",
            hanziToTokens = hanziMap,
            validTokens = allMappedTokens,
        )

        assertEquals(2, compiled.lines.size)
        assertEquals(OfflineWakeWordController.DEFAULT_CUSTOM_PHRASE, compiled.acceptedLabels[0])
        assertEquals("你好助手", compiled.acceptedLabels[1])
        assertTrue(compiled.lines.all { !it.substringAfterLast('@').any(Char::isWhitespace) })
    }

    @Test
    fun knownBrandEnglishWordsExpandToFullSyllablesWhileShortOrUnknownEnglishAreRejected() {
        val validTokens = WakeWordKeywordCompiler.parseValidTokens(sampleTokensTxt)
        val hanziMap = WakeWordKeywordCompiler.parseHanziTokenMap(sampleHanziTsv)

        // 「你好Muse」必须完整展开为 4 音节（n ǐ h ǎo m iù s ī），绝不能静默截断成 2 字「你好」。
        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = "你好Muse, 你好缪斯, 你好, 你好Unknown",
            hanziToTokens = hanziMap,
            validTokens = validTokens,
        )

        assertEquals(2, compiled.lines.size)
        assertEquals("n ǐ h ǎo m iù s ī @你好Muse", compiled.lines[0])
        assertEquals("n ǐ h ǎo m iù s ī @你好缪斯", compiled.lines[1])
        assertEquals(listOf("你好Muse", "你好缪斯"), compiled.acceptedLabels)
        assertEquals(listOf("你好", "你好Unknown"), compiled.skippedPhrases)
        assertTrue(compiled.lines.all { WakeWordKeywordCompiler.isSafeSherpaKeywordLine(it, validTokens) })
    }

    @Test
    fun pcm16RmsGateDistinguishesSilenceFromSpeech() {
        val silence = ShortArray(320) { 0 }
        val speech = ShortArray(320) { idx -> if (idx % 2 == 0) 2000 else -2000 }
        assertEquals(0f, OfflineWakeWordController.computePcm16Rms(silence, silence.size), 0.0001f)
        assertTrue(OfflineWakeWordController.computePcm16Rms(speech, speech.size) > 0.05f)
    }
}
