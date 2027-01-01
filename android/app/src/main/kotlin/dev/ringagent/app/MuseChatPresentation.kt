package dev.ringagent.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 官方消息里的可交互选项。只展示纯文本选项；选项内容保持服务端原文，提交时原样回传。
 * pendingSelection 与 sendError 仅用于本机即时反馈，不写回官方状态。
 */
data class ChatOptionWidget(
    val id: String,
    val options: List<String>,
    val title: String? = null,
    val selectedText: String? = null,
    val stateVersion: Int = 0,
    val pendingSelection: String? = null,
    val sendError: String? = null,
    val retryable: Boolean = false,
)

/**
 * 官方 generated image / 展示图片。remotePath 是云端工作区路径，必须经官方加密通道下载；
 * localPath 是本机缓存副本，仅在本机保存。
 */
data class ChatInboundImage(
    val id: String,
    val remotePath: String,
    val mimeType: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val byteLength: Long = 0L,
    val label: String? = null,
    val localPath: String? = null,
    val error: String? = null,
)

/**
 * 官方消息资源里生成的音频（语音讲解、朗读等）。文件只经官方加密通道下载到应用私有目录，
 * 不把资源路径当作公网 URL，也不在本地自行合成替代音频。
 */
data class ChatInboundAudio(
    val id: String,
    val remotePath: String,
    val mimeType: String? = null,
    val byteLength: Long = 0L,
    val durationMs: Long = 0L,
    val label: String? = null,
    val localPath: String? = null,
    val error: String? = null,
)

/**
 * 解析 Muse 官方聊天展示事件（message.assistant / delta.presentation）并维护本地序列化。
 * 本文件不依赖 Android 框架，便于在 JVM 单元测试里覆盖真实网关返回的结构变体。
 */
object MuseChatPresentation {
    private val widgetMarker = Regex("""\[\[hatch_widget:([^\]]+)\]\]""")
    private val safeRemotePath = Regex("""^workspace/[A-Za-z0-9_./-]+$""")
    private val userImageMarker = Regex("""\[image:image/[A-Za-z0-9.+-]+\s+(?:sandbox://)?([^\]\s]+)]""")
    private val supportedAudioMimes = setOf(
        "audio/mpeg", "audio/mp3", "audio/wav", "audio/x-wav", "audio/wave",
        "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/aac", "audio/ogg",
        "audio/opus", "audio/flac", "audio/x-flac", "audio/webm",
    )
    private val audioExtensions = setOf("mp3", "wav", "m4a", "aac", "ogg", "opus", "flac", "webm")

    /** 去掉官方内部占位符，留下供气泡正文显示的 Markdown。 */
    fun stripWidgetMarkers(raw: String): String {
        if (!raw.contains("[[hatch_widget:")) return raw.trim()
        val withoutMarkers = widgetMarker.replace(raw, "")
        return withoutMarkers
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    fun assistantText(row: JSONObject): String {
        val payload = row.optJSONObject("payload")
        val raw = row.optString("display_text", "")
            .ifBlank { payload?.optString("display_text", "").orEmpty() }
            .ifBlank { payload?.optString("content", "").orEmpty() }
        return stripWidgetMarkers(raw)
    }

    /**
     * 取官方用户消息的可展示正文。用户附图在官方文本里以 `[image:类型 工作区路径]` 占位，
     * 只清理确实能对应该消息图片附件的标记；普通文字里手写的相似内容保持原样。
     */
    fun userText(row: JSONObject): String {
        val payload = row.optJSONObject("payload") ?: row
        val raw = row.optString("display_text", "")
            .ifBlank { payload.optString("display_text", "").orEmpty() }
            .ifBlank { row.optString("content", "") }
            .ifBlank { payload.optString("content", "").orEmpty() }
        val remotePaths = parseUserImages(row).mapTo(HashSet()) { it.remotePath }
        if (raw.isBlank() || remotePaths.isEmpty()) return raw.trim()
        return userImageMarker.replace(raw) { match ->
            val path = match.groupValues[1].removePrefix("sandbox://")
            if (path in remotePaths) "" else match.value
        }
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    /**
     * 解析官方用户消息携带的图片附件。附件清单是首选来源，部分网关变体只在 parts 里
     * 返回 file_ref；两者都沿用与助手图片相同的路径与 MIME 白名单，并生成稳定的本地 ID。
     */
    fun parseUserImages(row: JSONObject): List<ChatInboundImage> {
        val payload = row.optJSONObject("payload") ?: row
        val metadata = asObject(row.opt("metadata")) ?: asObject(payload.opt("metadata")) ?: JSONObject()
        val attachments = parseArray(metadata.opt("attachments"))
        val result = ArrayList<ChatInboundImage>()
        if (attachments != null) {
            for (i in 0 until attachments.length()) {
                val item = asObject(attachments.opt(i)) ?: continue
                appendUserImage(item, result)
            }
        }
        if (result.isEmpty()) {
            val parts = parseArray(metadata.opt("parts"))
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = asObject(parts.opt(i)) ?: continue
                    if (part.optString("type") == "file_ref") appendUserImage(part, result)
                }
            }
        }
        return result
    }

    private fun appendUserImage(item: JSONObject, result: MutableList<ChatInboundImage>) {
        val mime = item.optString("mime_type", "").ifBlank { item.optString("mime", "") }
        if (!mime.startsWith("image/", ignoreCase = true)) return
        val path = item.optString("path", "").removePrefix("sandbox://")
        if (!safeRemotePath.matches(path) || path.contains("..") || path.contains("//")) return
        val id = "file:$path"
        if (result.any { it.id == id }) return
        result += ChatInboundImage(
            id = id,
            remotePath = path,
            mimeType = mime,
            width = item.optInt("width", 0).coerceAtLeast(0),
            height = item.optInt("height", 0).coerceAtLeast(0),
            byteLength = item.optLong("bytes_len", item.optLong("byte_len", item.optLong("size_bytes", 0L)))
                .coerceAtLeast(0L),
            label = item.optString("caption", "").ifBlank { item.optString("label", "") }
                .takeIf { it.isNotBlank() },
        )
    }

    fun isPublicAssistant(row: JSONObject): Boolean {
        val role = row.optString("role").ifBlank { row.optJSONObject("payload")?.optString("role").orEmpty() }
        if (role.isNotBlank() && role != "assistant") return false
        val visibility = row.optString("visibility").ifBlank {
            row.optJSONObject("payload")?.optString("visibility").orEmpty()
        }
        return visibility.isBlank() || visibility == "public"
    }

    fun eventTimestampMs(row: JSONObject, payload: JSONObject? = row.optJSONObject("payload")): Long {
        val candidates = listOf(
            payload?.optLong("display_text_updated_at_ms", 0L) ?: 0L,
            row.optLong("display_text_updated_at_ms", 0L),
            row.optLong("occurred_at_ms", 0L),
            payload?.optLong("occurred_at_ms", 0L) ?: 0L,
        )
        return candidates.firstOrNull { it > 0L } ?: System.currentTimeMillis()
    }

    fun parseOptionWidgets(row: JSONObject): List<ChatOptionWidget> {
        val payload = row.optJSONObject("payload") ?: row
        val array = row.optJSONArray("widgets")
            ?: payload.optJSONArray("widgets")
            ?: parseArray(payload.opt("widgets"))
            ?: return emptyList()
        val result = ArrayList<ChatOptionWidget>()
        for (i in 0 until array.length()) {
            val widget = asObject(array.opt(i)) ?: continue
            if (widget.optString("kind") != "option") continue
            val id = widget.optString("widget_id").ifBlank { widget.optString("id") }.trim()
            if (id.isBlank()) continue
            val data = asObject(widget.opt("data")) ?: JSONObject()
            // 携带 actions 的复杂选项不是纯文本快捷回答，不能伪装成可提交的普通按钮。
            val actions = parseArray(data.opt("actions")) ?: parseArray(widget.opt("actions"))
            if (actions != null && actions.length() > 0) continue
            val optionArray = parseArray(data.opt("options")) ?: parseArray(widget.opt("options")) ?: continue
            val options = ArrayList<String>()
            var valid = optionArray.length() in 1..8
            for (j in 0 until optionArray.length()) {
                val label = optionArray.opt(j) as? String ?: ""
                if (label.isBlank() || label in options || label.length > 512) {
                    valid = false
                    break
                }
                options += label
            }
            if (!valid || options.isEmpty()) continue
            val state = asObject(widget.opt("state")) ?: JSONObject()
            val stateData = asObject(state.opt("data")) ?: JSONObject()
            val selected = stateData.optString("selectedText", "").takeIf { it.isNotBlank() && it in options }
                ?: state.optString("selectedText", "").takeIf { it.isNotBlank() && it in options }
            val title = widget.optString("title", "").ifBlank { data.optString("title", "") }
                .ifBlank { widget.optString("display_text", "") }.takeIf { it.isNotBlank() }
            result += ChatOptionWidget(
                id = id,
                options = options,
                title = title,
                selectedText = selected,
                stateVersion = state.optInt("version", widget.optInt("version", 0)).coerceAtLeast(0),
            )
        }
        return result
    }

    /** 解析图片展示事件；只接受工作区内的图片路径，拒绝路径穿越与未知协议。 */
    fun parseImages(row: JSONObject): List<ChatInboundImage> {
        val payload = row.optJSONObject("payload") ?: row
        if (payload.optString("kind") != "image") return emptyList()
        val widgetId = payload.optString("id", "").ifBlank { payload.optString("widget_id", "") }.trim()
        val data = asObject(payload.opt("data")) ?: JSONObject()
        val images = parseArray(data.opt("images"))
            ?: parseArray(payload.opt("images"))
            ?: return emptyList()
        val fallbackPath = payload.optString("image_path", "").removePrefix("sandbox://")
        val result = ArrayList<ChatInboundImage>()
        for (i in 0 until images.length()) {
            val item = asObject(images.opt(i)) ?: continue
            if (item.optBoolean("missing", false)) continue
            val path = item.optString("path", "").removePrefix("sandbox://")
                .ifBlank { if (images.length() == 1) fallbackPath else "" }
            if (!safeRemotePath.matches(path) || path.contains("..") || path.contains("//")) continue
            val mime = item.optString("mime", "").ifBlank { item.optString("mime_type", "") }
                .takeIf { it.startsWith("image/") }
            val label = item.optString("label", "").takeIf { it.isNotBlank() }
            result += ChatInboundImage(
                id = if (images.length() == 1) widgetId.ifBlank { path } else "${widgetId.ifBlank { path }}#$i",
                remotePath = path,
                mimeType = mime,
                width = item.optInt("width", 0).coerceAtLeast(0),
                height = item.optInt("height", 0).coerceAtLeast(0),
                byteLength = item.optLong("byte_len", item.optLong("size_bytes", 0L)).coerceAtLeast(0L),
                label = label,
            )
        }
        return result
    }

    /**
     * 解析助手消息携带的官方生成音频。历史消息与实时帧都可能在顶层 resources、payload.resources
     * 或 delta.presentation 的 data.audio / data.audios 中给出；只接受工作区音频文件。
     */
    fun parseAudios(row: JSONObject): List<ChatInboundAudio> {
        val payload = row.optJSONObject("payload") ?: row
        val result = ArrayList<ChatInboundAudio>()
        appendAudioContainer(row.opt("resources"), result, allowBareAudio = false)
        appendAudioContainer(payload.opt("resources"), result, allowBareAudio = false)
        appendAudioContainer(payload.opt("audio"), result, allowBareAudio = true)
        appendAudioContainer(payload.opt("audios"), result, allowBareAudio = false)
        val data = asObject(payload.opt("data"))
        if (data != null) {
            appendAudioContainer(data.opt("audio"), result, allowBareAudio = true)
            appendAudioContainer(data.opt("audios"), result, allowBareAudio = false)
            // 展示事件的 kind 明确标为 audio/voice 时，data 本身也可能是单个音频描述。
            val kind = payload.optString("kind", "").lowercase()
            if (kind == "audio" || kind == "voice" || kind == "voice_note" || kind == "generated_audio") {
                appendAudioContainer(data, result, allowBareAudio = true)
            }
        }
        return result
    }

    private fun appendAudioContainer(value: Any?, result: MutableList<ChatInboundAudio>, allowBareAudio: Boolean) {
        when (value) {
            null -> Unit
            is JSONArray -> for (i in 0 until value.length()) {
                when (val item = value.opt(i)) {
                    is JSONObject -> appendAudioItem(item, result, allowBareAudio)
                    is String -> parseArray(item)?.let { appendAudioContainer(it, result, allowBareAudio) }
                }
            }
            is JSONObject -> appendAudioItem(value, result, allowBareAudio)
            is String -> parseArray(value)?.let { appendAudioContainer(it, result, allowBareAudio) }
                ?: asObject(value)?.let { appendAudioItem(it, result, allowBareAudio) }
                ?: if (allowBareAudio) {
                    // 兼容 data.audio 直接给工作区路径字符串的网关变体；仍走同一套路径与类型校验。
                    appendAudioItem(JSONObject().put("path", value), result, allowBareAudio = true)
                } else {
                    Unit
                }
        }
    }

    private fun appendAudioItem(item: JSONObject, result: MutableList<ChatInboundAudio>, allowBareAudio: Boolean) {
        if (item.optBoolean("missing", false)) return
        val type = listOf("type", "kind", "resource_type", "media_type")
            .map { item.optString(it, "").lowercase() }
            .firstOrNull { it.isNotBlank() }
        val rawMime = listOf("mime", "mime_type", "content_type")
            .map { item.optString(it, "").lowercase().substringBefore(';').trim() }
            .firstOrNull { it.isNotBlank() }
        val audioEvidence = rawMime?.startsWith("audio/") == true ||
            type in setOf("audio", "voice", "voice_note", "generated_audio", "audio_resource")
        if (!audioEvidence && !allowBareAudio) return

        val rawPath = listOf("path", "remote_path", "file_path", "uri", "sandbox_path")
            .map { item.optString(it, "").trim() }
            .firstOrNull { it.isNotBlank() }
            ?.removePrefix("sandbox://")
            ?: return
        if (!safeRemotePath.matches(rawPath) || rawPath.contains("..") || rawPath.contains("//")) return

        val extension = rawPath.substringAfterLast('.', "").lowercase()
        val mime = if (rawMime != null) {
            // 明确声明了非音频 MIME（例如 text/html）时不能仅凭扩展名伪装成可播放音频。
            rawMime.takeIf { it in supportedAudioMimes }
        } else {
            if (extension in audioExtensions) audioMimeForExtension(extension) else null
        } ?: return
        val inferredTypeAudio = allowBareAudio ||
            type in setOf("audio", "voice", "voice_note", "generated_audio", "audio_resource")
        if (!inferredTypeAudio && rawMime == null) return

        val bytes = firstPositiveLong(item, "byte_len", "bytes_len", "size_bytes", "size", "bytes")
        val durationMs = parseDurationMs(item)
        val explicitId = listOf("id", "resource_id", "widget_id")
            .map { item.optString(it, "").trim() }
            .firstOrNull { it.isNotBlank() && it.length <= 160 }
        val id = explicitId?.let { "audio:$it" } ?: "audio:$rawPath"
        if (result.any { it.id == id || it.remotePath == rawPath }) return
        val label = listOf("label", "caption", "title", "name")
            .map { item.optString(it, "").trim() }
            .firstOrNull { it.isNotBlank() && it.length <= 160 }
        result += ChatInboundAudio(
            id = id,
            remotePath = rawPath,
            mimeType = mime,
            byteLength = bytes.coerceAtLeast(0L),
            durationMs = durationMs,
            label = label,
        )
    }

    private fun audioMimeForExtension(extension: String): String? = when (extension) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        "flac" -> "audio/flac"
        "webm" -> "audio/webm"
        else -> null
    }

    private fun firstPositiveLong(obj: JSONObject, vararg keys: String): Long {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.optDouble(key, 0.0)
            if (value.isFinite() && value > 0.0 && value <= Long.MAX_VALUE.toDouble()) return value.toLong()
        }
        return 0L
    }

    private fun parseDurationMs(item: JSONObject): Long {
        val direct = firstPositiveLong(item, "duration_ms", "durationMs")
        if (direct > 0L) return direct
        val seconds = item.optDouble("duration_sec", item.optDouble("duration", 0.0))
        if (seconds.isFinite() && seconds > 0.0 && seconds <= 86_400.0) return (seconds * 1000.0).toLong()
        return 0L
    }

    data class WidgetStateUpdate(
        val widgetId: String,
        val selectedText: String?,
        val version: Int,
    )

    /** widget.state_updated 通常只带 widget_id 与 state；兼容 state 为 JSON 字符串的网关变体。 */
    fun parseWidgetStateUpdate(row: JSONObject): WidgetStateUpdate? {
        val payload = row.optJSONObject("payload") ?: row
        val id = payload.optString("widget_id", "").ifBlank {
            if (payload.optString("kind") == "option") payload.optString("id") else ""
        }.trim()
        if (id.isBlank()) return null
        val state = asObject(payload.opt("state"))
            ?: asObject(asObject(payload.opt("data"))?.opt("state"))
        val stateData = state?.let { asObject(it.opt("data")) }
        val selected = stateData?.optString("selectedText", "")?.takeIf { it.isNotBlank() }
            ?: state?.optString("selectedText", "")?.takeIf { it.isNotBlank() }
        val version = state?.optInt("version", 0) ?: payload.optInt("version", 0)
        return WidgetStateUpdate(id, selected, version.coerceAtLeast(0))
    }

    // ------------------------- 本地持久化编解码 -------------------------

    fun encodeWidgets(widgets: List<ChatOptionWidget>): JSONArray {
        val arr = JSONArray()
        widgets.forEach { w ->
            arr.put(
                JSONObject()
                    .put("id", w.id)
                    .put("title", w.title ?: "")
                    .put("options", JSONArray(w.options))
                    .put("sel", w.selectedText ?: "")
                    .put("ver", w.stateVersion)
                    .put("pending", w.pendingSelection ?: "")
                    .put("err", w.sendError ?: "")
                    .put("retry", w.retryable)
            )
        }
        return arr
    }

    fun decodeWidgets(raw: String?): List<ChatOptionWidget> {
        val arr = runCatching { JSONArray(raw ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val optionsArr = o.optJSONArray("options") ?: continue
                val options = buildList {
                    for (j in 0 until optionsArr.length()) {
                        val label = optionsArr.optString(j, "")
                        if (label.isNotBlank()) add(label)
                    }
                }
                if (id.isBlank() || options.isEmpty()) continue
                add(
                    ChatOptionWidget(
                        id = id,
                        options = options,
                        title = o.optString("title", "").ifBlank { null },
                        selectedText = o.optString("sel", "").ifBlank { null },
                        stateVersion = o.optInt("ver", 0),
                        pendingSelection = o.optString("pending", "").ifBlank { null },
                        sendError = o.optString("err", "").ifBlank { null },
                        retryable = o.optBoolean("retry", false),
                    )
                )
            }
        }
    }

    fun encodeInboundImages(images: List<ChatInboundImage>): JSONArray {
        val arr = JSONArray()
        images.forEach { img ->
            arr.put(
                JSONObject()
                    .put("id", img.id)
                    .put("remote", img.remotePath)
                    .put("mime", img.mimeType ?: "")
                    .put("w", img.width)
                    .put("h", img.height)
                    .put("bytes", img.byteLength)
                    .put("label", img.label ?: "")
                    .put("local", img.localPath ?: "")
                    .put("err", img.error ?: "")
            )
        }
        return arr
    }

    fun decodeInboundImages(raw: String?): List<ChatInboundImage> {
        val arr = runCatching { JSONArray(raw ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val remote = o.optString("remote", "")
                if (id.isBlank() || remote.isBlank()) continue
                add(
                    ChatInboundImage(
                        id = id,
                        remotePath = remote,
                        mimeType = o.optString("mime", "").ifBlank { null },
                        width = o.optInt("w", 0),
                        height = o.optInt("h", 0),
                        byteLength = o.optLong("bytes", 0L),
                        label = o.optString("label", "").ifBlank { null },
                        localPath = o.optString("local", "").ifBlank { null },
                        error = o.optString("err", "").ifBlank { null },
                    )
                )
            }
        }
    }

    fun encodeInboundAudios(audios: List<ChatInboundAudio>): JSONArray {
        val arr = JSONArray()
        audios.forEach { audio ->
            arr.put(
                JSONObject()
                    .put("id", audio.id)
                    .put("remote", audio.remotePath)
                    .put("mime", audio.mimeType ?: "")
                    .put("bytes", audio.byteLength)
                    .put("dur", audio.durationMs)
                    .put("label", audio.label ?: "")
                    .put("local", audio.localPath ?: "")
                    .put("err", audio.error ?: "")
            )
        }
        return arr
    }

    fun decodeInboundAudios(raw: String?): List<ChatInboundAudio> {
        val arr = runCatching { JSONArray(raw ?: return emptyList()) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val remote = o.optString("remote", "")
                if (id.isBlank() || remote.isBlank()) continue
                add(
                    ChatInboundAudio(
                        id = id,
                        remotePath = remote,
                        mimeType = o.optString("mime", "").ifBlank { null },
                        byteLength = o.optLong("bytes", 0L).coerceAtLeast(0L),
                        durationMs = o.optLong("dur", 0L).coerceAtLeast(0L),
                        label = o.optString("label", "").ifBlank { null },
                        localPath = o.optString("local", "").ifBlank { null },
                        error = o.optString("err", "").ifBlank { null },
                    )
                )
            }
        }
    }

    private fun asObject(value: Any?): JSONObject? = when (value) {
        is JSONObject -> value
        is String -> runCatching { JSONObject(value) }.getOrNull()
        else -> null
    }

    private fun parseArray(value: Any?): JSONArray? = when (value) {
        is JSONArray -> value
        is String -> runCatching { JSONArray(value) }.getOrNull()
        else -> null
    }
}
