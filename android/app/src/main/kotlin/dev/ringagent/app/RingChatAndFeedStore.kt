package dev.ringagent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 聊天消息角色。 */
enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

/** 对话流中的消息实体（支持文本、Markdown、引用回复、云端消息 ID 与原生语音消息气泡）。 */
data class ChatUiMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val streaming: Boolean = false,
    val badge: String? = null,
    val voiceDurationSec: Int? = null,
    val ttsAudioPath: String? = null,
    val cloudMessageId: String? = null,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToPreview: String? = null,
    val isVoiceMessage: Boolean = false,
)

/** 「动态」事件分类。 */
enum class FeedCategory(val label: String) {
    CALL("通话"),
    FILE("文件"),
    NOTIF("通知"),
    SKILL("技能"),
}

/** 「动态」真实活动记录条目。 */
data class ActivityFeedItem(
    val id: String,
    val category: FeedCategory,
    val title: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val accentHex: Long = 0xFF007AFFL,
)

/**
 * 对话消息与动态时间线本地持久化仓库。
 * 支持单条/多选批量删除动态，全部文案保持官方开源中性规范。
 */
object RingChatAndFeedStore {

    private const val PREFS_NAME = "ringagent_chat_feed_prefs"
    private const val KEY_CHAT_JSON = "chat_messages_v1"
    private const val KEY_FEED_JSON = "activity_feed_v1"
    private const val MAX_CHAT_ITEMS = 120
    private const val MAX_FEED_ITEMS = 100

    private val _messages = MutableStateFlow<List<ChatUiMessage>>(emptyList())
    val messages: StateFlow<List<ChatUiMessage>> = _messages.asStateFlow()

    private val _feed = MutableStateFlow<List<ActivityFeedItem>>(emptyList())
    val feed: StateFlow<List<ActivityFeedItem>> = _feed.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loadedChat = parseMessages(prefs.getString(KEY_CHAT_JSON, null))
        if (loadedChat.isEmpty()) {
            _messages.value = listOf(
                ChatUiMessage(
                    id = "welcome_v2",
                    role = ChatRole.SYSTEM,
                    text = "端到端加密通道已就绪，消息直连云端 Muse 实例",
                )
            )
        } else {
            _messages.value = loadedChat
        }
        _feed.value = parseFeed(prefs.getString(KEY_FEED_JSON, null))
    }

    fun appendMessage(message: ChatUiMessage) {
        val next = (_messages.value + message).takeLast(MAX_CHAT_ITEMS)
        _messages.value = next
        saveMessages(next)
    }

    fun updateMessage(
        id: String,
        text: String,
        streaming: Boolean,
        badge: String? = null,
        ttsAudioPath: String? = null,
        cloudMessageId: String? = null,
        voiceDurationSec: Int? = null,
        isVoiceMessage: Boolean? = null,
    ) {
        val next = _messages.value.map { item ->
            if (item.id == id) {
                item.copy(
                    text = text,
                    streaming = streaming,
                    badge = badge ?: item.badge,
                    ttsAudioPath = ttsAudioPath ?: item.ttsAudioPath,
                    cloudMessageId = cloudMessageId ?: item.cloudMessageId,
                    voiceDurationSec = voiceDurationSec ?: item.voiceDurationSec,
                    isVoiceMessage = isVoiceMessage ?: item.isVoiceMessage,
                )
            } else {
                item
            }
        }
        _messages.value = next
        if (!streaming) {
            saveMessages(next)
        }
    }

    /**
     * 按云端 `cloudMessageId` 流式插入或更新助手消息（由 `/chat/subscribe` 常驻订阅驱动，
     * 自动去重并支持多条连发后的合并回复与云端主动消息推送）。
     */
    @Synchronized
    fun upsertCloudAssistantMessage(
        cloudMessageId: String,
        text: String,
        streaming: Boolean,
        isVoiceMessage: Boolean = false,
        voiceDurationSec: Int? = null,
        ttsAudioPath: String? = null,
    ): ChatUiMessage {
        val current = _messages.value
        val existingIdx = current.indexOfLast { it.cloudMessageId == cloudMessageId }
        val updatedMsg: ChatUiMessage
        val next = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            updatedMsg = prev.copy(
                text = text,
                streaming = streaming,
                isVoiceMessage = isVoiceMessage || prev.isVoiceMessage,
                voiceDurationSec = voiceDurationSec ?: prev.voiceDurationSec,
                ttsAudioPath = ttsAudioPath ?: prev.ttsAudioPath,
            )
            current.toMutableList().apply { set(existingIdx, updatedMsg) }
        } else {
            updatedMsg = ChatUiMessage(
                id = "cloud_$cloudMessageId",
                role = ChatRole.ASSISTANT,
                text = text,
                timestampMs = System.currentTimeMillis(),
                streaming = streaming,
                cloudMessageId = cloudMessageId,
                isVoiceMessage = isVoiceMessage,
                voiceDurationSec = voiceDurationSec,
                ttsAudioPath = ttsAudioPath,
            )
            (current + updatedMsg).takeLast(MAX_CHAT_ITEMS)
        }
        _messages.value = next
        if (!streaming) {
            saveMessages(next)
        }
        return updatedMsg
    }

    fun attachTtsAudio(id: String, audioPath: String, durationSec: Int? = null, asVoiceBubble: Boolean = false) {
        val next = _messages.value.map { item ->
            if (item.id == id) {
                item.copy(
                    ttsAudioPath = audioPath,
                    voiceDurationSec = durationSec ?: item.voiceDurationSec,
                    isVoiceMessage = asVoiceBubble || item.isVoiceMessage,
                )
            } else {
                item
            }
        }
        _messages.value = next
        saveMessages(next)
    }

    fun clearChat() {
        val reset = listOf(
            ChatUiMessage(
                id = "cleared_${System.currentTimeMillis()}",
                role = ChatRole.SYSTEM,
                text = "已清空本机对话记录，云端会话记忆不受影响",
            )
        )
        _messages.value = reset
        saveMessages(reset)
    }

    fun recordFeed(
        category: FeedCategory,
        title: String,
        detail: String,
        accentHex: Long = when (category) {
            FeedCategory.CALL -> 0xFF34C759L
            FeedCategory.FILE -> 0xFF007AFFL
            FeedCategory.NOTIF -> 0xFFFF9500L
            FeedCategory.SKILL -> 0xFF5E5CE6L
        },
    ) {
        val entry = ActivityFeedItem(
            id = "feed_${System.currentTimeMillis()}_${(100..999).random()}",
            category = category,
            title = title,
            detail = detail,
            accentHex = accentHex,
        )
        val next = (listOf(entry) + _feed.value).take(MAX_FEED_ITEMS)
        _feed.value = next
        saveFeed(next)
    }

    /** 批量删除选中的动态记录（支持单删、多选、全选与反选删除）。 */
    fun deleteFeedItems(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = _feed.value.filterNot { it.id in ids }
        _feed.value = next
        saveFeed(next)
    }

    fun clearFeed() {
        _feed.value = emptyList()
        saveFeed(emptyList())
    }

    private fun saveMessages(items: List<ChatUiMessage>) {
        val ctx = appContext ?: return
        val arr = JSONArray()
        items.filter { !it.streaming }.takeLast(MAX_CHAT_ITEMS).forEach { msg ->
            arr.put(
                JSONObject()
                    .put("id", msg.id)
                    .put("role", msg.role.name)
                    .put("text", msg.text)
                    .put("ts", msg.timestampMs)
                    .put("badge", msg.badge ?: "")
                    .put("vsec", msg.voiceDurationSec ?: 0)
                    .put("tts", msg.ttsAudioPath ?: "")
                    .put("cid", msg.cloudMessageId ?: "")
                    .put("rid", msg.replyToId ?: "")
                    .put("rsender", msg.replyToSender ?: "")
                    .put("rprev", msg.replyToPreview ?: "")
                    .put("isv", msg.isVoiceMessage)
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHAT_JSON, arr.toString())
            .apply()
    }

    private fun saveFeed(items: List<ActivityFeedItem>) {
        val ctx = appContext ?: return
        val arr = JSONArray()
        items.take(MAX_FEED_ITEMS).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("cat", item.category.name)
                    .put("title", item.title)
                    .put("detail", item.detail)
                    .put("ts", item.timestampMs)
                    .put("accent", item.accentHex)
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FEED_JSON, arr.toString())
            .apply()
    }

    private fun parseMessages(raw: String?): List<ChatUiMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val role = runCatching { ChatRole.valueOf(obj.optString("role", "ASSISTANT")) }
                        .getOrDefault(ChatRole.ASSISTANT)
                    val vsec = obj.optInt("vsec", 0).takeIf { it > 0 }
                    val ttsPath = obj.optString("tts", "").ifBlank { null }
                    val cid = obj.optString("cid", "").ifBlank { null }
                    val rid = obj.optString("rid", "").ifBlank { null }
                    val rsender = obj.optString("rsender", "").ifBlank { null }
                    val rprev = obj.optString("rprev", "").ifBlank { null }
                    val isv = obj.optBoolean("isv", false)
                    add(
                        ChatUiMessage(
                            id = obj.optString("id", "m_$i"),
                            role = role,
                            text = obj.optString("text", ""),
                            timestampMs = obj.optLong("ts", System.currentTimeMillis()),
                            streaming = false,
                            badge = obj.optString("badge", "").ifBlank { null },
                            voiceDurationSec = vsec,
                            ttsAudioPath = ttsPath,
                            cloudMessageId = cid,
                            replyToId = rid,
                            replyToSender = rsender,
                            replyToPreview = rprev,
                            isVoiceMessage = isv,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseFeed(raw: String?): List<ActivityFeedItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val cat = runCatching { FeedCategory.valueOf(obj.optString("cat", "SKILL")) }
                        .getOrDefault(FeedCategory.SKILL)
                    add(
                        ActivityFeedItem(
                            id = obj.optString("id", "f_$i"),
                            category = cat,
                            title = obj.optString("title", ""),
                            detail = obj.optString("detail", ""),
                            timestampMs = obj.optLong("ts", System.currentTimeMillis()),
                            accentHex = obj.optLong("accent", 0xFF007AFFL),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
