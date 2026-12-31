package dev.ringagent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 聊天消息发送方角色。
 */
enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

/**
 * 对话流中的消息实体（包含普通聊天消息与通话/文件事件卡片）。
 */
data class ChatUiMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val streaming: Boolean = false,
    val badge: String? = null,
)

/**
 * 「动态」页面事件分类。
 */
enum class FeedCategory(val label: String) {
    CALL("通话"),
    FILE("文件"),
    NOTIF("通知"),
    SKILL("技能"),
}

/**
 * 「动态」页面真实活动记录条目。
 */
data class ActivityFeedItem(
    val id: String,
    val category: FeedCategory,
    val title: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val accentHex: Long = 0xFF38BDF8L,
)

/**
 * 对话气泡流与动态时间线本地持久化仓库。
 *
 * 保持极简轻量：仅保存最近 120 条对话与 80 条动态，App 重启后聊天上下文和管家记录依然完整可见。
 */
object RingChatAndFeedStore {

    private const val PREFS_NAME = "ringagent_chat_feed_prefs"
    private const val KEY_CHAT_JSON = "chat_messages_v1"
    private const val KEY_FEED_JSON = "activity_feed_v1"
    private const val MAX_CHAT_ITEMS = 120
    private const val MAX_FEED_ITEMS = 80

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
                    id = "welcome_1",
                    role = ChatRole.ASSISTANT,
                    text = "念安，灵响已经准备好啦。下面直接发消息会通过官方加密通道直达云端念念，点右上角电话图标可以随时和我实时语音通话。",
                    badge = "云端直连",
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

    fun updateMessage(id: String, text: String, streaming: Boolean, badge: String? = null) {
        val next = _messages.value.map { item ->
            if (item.id == id) {
                item.copy(
                    text = text,
                    streaming = streaming,
                    badge = badge ?: item.badge,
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

    fun clearChat() {
        val reset = listOf(
            ChatUiMessage(
                id = "cleared_${System.currentTimeMillis()}",
                role = ChatRole.SYSTEM,
                text = "已清空本地对话显示（云端念念完整记忆不受影响）",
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
            FeedCategory.CALL -> 0xFF34D399L
            FeedCategory.FILE -> 0xFF38BDF8L
            FeedCategory.NOTIF -> 0xFFFBBF24L
            FeedCategory.SKILL -> 0xFF818CF8L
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
                    add(
                        ChatUiMessage(
                            id = obj.optString("id", "m_$i"),
                            role = role,
                            text = obj.optString("text", ""),
                            timestampMs = obj.optLong("ts", System.currentTimeMillis()),
                            streaming = false,
                            badge = obj.optString("badge", "").ifBlank { null },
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
                            accentHex = obj.optLong("accent", 0xFF38BDF8L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
