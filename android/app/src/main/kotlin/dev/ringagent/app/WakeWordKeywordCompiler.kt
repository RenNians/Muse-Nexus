// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

/**
 * 自定义中文离线唤醒词编译结果。
 *
 * @property lines 已通过 `tokens.txt` 白名单与语法断言的安全 `keywords.txt` 行列表。
 * @property acceptedLabels 成功生效的唤醒词展示名（与 [lines] 一一对应）。
 * @property skippedPhrases 因不含足够有效汉字或音素不在词表而被安全跳过的输入项。
 */
data class CompiledKwsKeywords(
    val lines: List<String>,
    val acceptedLabels: List<String>,
    val skippedPhrases: List<String>,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    fun toKeywordsFileContent(): String =
        if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"
}

/**
 * `sherpa-onnx` 自定义中文唤醒词纯 Kotlin 编译器与安全校验器（零 Android 依赖）。
 *
 * 根因防护说明：
 * `sherpa-onnx` 原生层按空白符解析 `keywords.txt`，一旦出现不在 `tokens.txt` 中的 token
 * （例如 `@展示名` 中夹带空格导致后半段被误判为音素，或映射音素与词表不一致），
 * 底层会直接调用 `exit(-1)` 终止整个进程且无法被 JVM `try/catch` 捕获。
 * 因此在写入 `keywords.txt` 前必须完成严格清洗、词表白名单校验与成行语法断言。
 */
object WakeWordKeywordCompiler {

    private const val MAX_PHRASES = 8
    // 3.3M 轻量中文 KWS 模型对 2 字短词（如「你好」）极易受环境底噪误触，最低要求 3 个有效音节。
    private const val MIN_HANZI_SYLLABLES = 3
    private val SPECIAL_MODEL_TOKENS = setOf("<blk>", "<sos/eos>", "<unk>", "<eps>")
    private val PHRASE_DELIMITERS = charArrayOf('\n', '\r', ',', '，', ';', '；', '/', '|')
    private val WHITESPACE_REGEX = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200F\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
    private val RESERVED_LABEL_CHARS = setOf('@', ':', '#', '/', '\\', '|')
    private val ASCII_WORD_REGEX = Regex("[A-Za-z]+")

    /**
     * 常见品牌/唤醒英文词到中文近音汉字的受控映射（仅用于中文 KWS 音素展开，保留用户原展示名）：
     * - `muse` 映射为「谬斯」（`m iù s ī`），还原英文 /mjuːs/ 真实读音；
     * - 未列入映射表的其他英文单词绝不静默丢弃（防止「你好Abc」退化成 2 字「你好」疯狂误触发）。
     */
    private val KNOWN_ENGLISH_PHONETIC_WORDS = mapOf(
        "muse" to "谬斯",
        "nexus" to "奈克瑟斯",
        "hey" to "嘿",
        "hi" to "嗨",
    )

    /**
     * 解析 `tokens.txt` 中的合法模型音素集合（每行形如 `<token> <id>`）。
     */
    fun parseValidTokens(tokensContent: String): Set<String> {
        val result = HashSet<String>(1024)
        tokensContent.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach
            val firstSpace = trimmed.indexOfFirst { it.isWhitespace() }
            val token = if (firstSpace > 0) trimmed.substring(0, firstSpace) else trimmed
            if (token.isNotEmpty() && token !in SPECIAL_MODEL_TOKENS) {
                result.add(token)
            }
        }
        return result
    }

    /**
     * 解析 `hanzi_tokens.tsv` 汉字到音素序列的映射表（每行形如 `<汉字>\t<token1 token2>`）。
     */
    fun parseHanziTokenMap(tsvContent: String): Map<Char, List<String>> {
        val result = HashMap<Char, List<String>>(22_000)
        tsvContent.lineSequence().forEach { rawLine ->
            val tab = rawLine.indexOf('\t')
            if (tab != 1 || rawLine.length <= 2) return@forEach
            val tokens = rawLine.substring(2)
                .trim()
                .split(WHITESPACE_REGEX)
                .filter { it.isNotEmpty() }
            if (tokens.isNotEmpty()) {
                result[rawLine[0]] = tokens
            }
        }
        return result
    }

    /**
     * 将用户输入的短语清洗为单个不含空白、不含 sherpa-onnx 语法保留符的安全展示标签。
     */
    fun sanitizeDisplayLabel(phrase: String, fallbackHanzi: String = ""): String {
        val cleaned = buildString(phrase.length) {
            for (ch in phrase) {
                if (ch.isWhitespace() || Character.isISOControl(ch)) continue
                if (ch == '\u00A0' || ch == '\u3000' || ch in '\u200B'..'\u200F' || ch == '\uFEFF') continue
                if (ch in RESERVED_LABEL_CHARS) continue
                append(ch)
            }
        }
        if (cleaned.isNotEmpty()) return cleaned
        return buildString(fallbackHanzi.length) {
            for (ch in fallbackHanzi) {
                if (!ch.isWhitespace() && !Character.isISOControl(ch) && ch !in RESERVED_LABEL_CHARS) {
                    append(ch)
                }
            }
        }
    }

    /**
     * 将原始用户输入编译为 100% 符合 `tokens.txt` 词表与 sherpa-onnx 语法的唤醒词清单。
     */
    fun compile(
        rawPhrases: String,
        hanziToTokens: Map<Char, List<String>>,
        validTokens: Set<String>,
    ): CompiledKwsKeywords {
        if (hanziToTokens.isEmpty() || validTokens.isEmpty()) {
            return CompiledKwsKeywords(
                lines = emptyList(),
                acceptedLabels = emptyList(),
                skippedPhrases = splitRawPhrases(rawPhrases),
            )
        }

        val rawItems = splitRawPhrases(rawPhrases)
        val lines = mutableListOf<String>()
        val acceptedLabels = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val seenLines = HashSet<String>()

        for (phrase in rawItems) {
            val phoneticSource = expandPhoneticSource(phrase, hanziToTokens)
            if (phoneticSource == null) {
                // 含未支持英文单词：绝不静默截断成前几个汉字，直接跳过防止退化成短词误触。
                skipped.add(phrase)
                continue
            }

            val matchedTokens = mutableListOf<String>()
            val matchedHanzi = StringBuilder()
            var syllableCount = 0

            for (ch in phoneticSource) {
                val mapped = hanziToTokens[ch] ?: continue
                if (mapped.all { token -> token in validTokens && !startsWithReservedPrefix(token) }) {
                    matchedTokens.addAll(mapped)
                    matchedHanzi.append(ch)
                    syllableCount += 1
                }
            }

            val safeLabel = sanitizeDisplayLabel(phrase, fallbackHanzi = matchedHanzi.toString())
            if (syllableCount < MIN_HANZI_SYLLABLES || safeLabel.isEmpty()) {
                skipped.add(phrase)
                continue
            }

            val candidateLine = "${matchedTokens.joinToString(" ")} @$safeLabel"
            if (!isSafeSherpaKeywordLine(candidateLine, validTokens)) {
                skipped.add(phrase)
                continue
            }
            if (seenLines.add(candidateLine)) {
                lines.add(candidateLine)
                acceptedLabels.add(safeLabel)
            }
        }

        return CompiledKwsKeywords(
            lines = lines,
            acceptedLabels = acceptedLabels,
            skippedPhrases = skipped,
        )
    }

    /**
     * 最终防线：逐项校验即将写入 `keywords.txt` 的单行文本，确保绝不会触发原生层 `exit(-1)`。
     */
    fun isSafeSherpaKeywordLine(line: String, validTokens: Set<String>): Boolean {
        if (line.isBlank()) return false
        if (line.any { it == '\n' || it == '\r' || it == '\t' || it == '\u3000' || it == '\u00A0' }) {
            return false
        }
        val parts = line.split(' ')
        if (parts.size < MIN_HANZI_SYLLABLES + 1) return false
        if (parts.any { it.isEmpty() }) return false

        val labelPart = parts.last()
        if (!labelPart.startsWith("@") || labelPart.length < 2) return false
        if (labelPart.substring(1).any { it.isWhitespace() || it in RESERVED_LABEL_CHARS }) {
            return false
        }

        val tokenParts = parts.dropLast(1)
        if (tokenParts.size < MIN_HANZI_SYLLABLES) return false
        return tokenParts.all { token ->
            token in validTokens && !startsWithReservedPrefix(token)
        }
    }

    private fun splitRawPhrases(rawPhrases: String): List<String> =
        rawPhrases
            .split(*PHRASE_DELIMITERS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_PHRASES)

    private fun startsWithReservedPrefix(token: String): Boolean =
        token.startsWith("@") || token.startsWith(":") || token.startsWith("#")

    /**
     * 将短语中的常见受控英文词（如 `Muse` / `Nexus`）展开为近音汉字序列；
     * 若展开后仍残留未支持的英文字母，返回 `null` 由上层安全跳过，杜绝把「你好Foo」静默缩水成「你好」。
     */
    private fun expandPhoneticSource(
        phrase: String,
        hanziToTokens: Map<Char, List<String>>,
    ): String? {
        var hasUnsupportedAscii = false
        val asciiExpanded = ASCII_WORD_REGEX.replace(phrase) { match ->
            val mapped = KNOWN_ENGLISH_PHONETIC_WORDS[match.value.lowercase()]
            if (mapped == null) {
                hasUnsupportedAscii = true
                match.value
            } else {
                mapped
            }
        }
        if (hasUnsupportedAscii) return null
        // 内置汉字音素表中「缪」读音为姓氏 m óu；遇「缪斯」且词表含「谬」(m iù) 时自动校正为真实读音 m iù s ī。
        return if ('谬' in hanziToTokens && asciiExpanded.contains("缪斯")) {
            asciiExpanded.replace("缪斯", "谬斯")
        } else {
            asciiExpanded
        }
    }
}
