package dev.ringagent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
    /** 本机已发出的图片副本路径，仅用于本机气泡预览，不参与云端下载。 */
    val localImagePath: String? = null,
    /** 本机语音消息的 WAV 副本路径，用于失败后原样重试。 */
    val localVoicePath: String? = null,
    /** 本机图片的 MIME 类型，重试时无需再次读取系统选择器。 */
    val localMimeType: String? = null,
    /** 本机外发消息状态：sending / sent / failed；云端消息与历史旧消息为 null。 */
    val deliveryStatus: String? = null,
    /** 面向用户的外发失败原因，仅 failed 时存在。 */
    val deliveryError: String? = null,
    /** 云端助手消息附带的官方选项组件；由 message.assistant.widgets 解析而来。 */
    val widgets: List<ChatOptionWidget> = emptyList(),
    /** 官方用户附件或助手展示图片；下载副本保存在本机私有目录。 */
    val inboundImages: List<ChatInboundImage> = emptyList(),
    /** 官方助手消息附带的生成音频；与旧版 TTS 气泡相互独立，可一条消息带多段。 */
    val inboundAudios: List<ChatInboundAudio> = emptyList(),
    /** 通过 nexus.send_file 入站的单个持久文件卡片；聊天气泡是唯一总账本。 */
    val inboundFile: ChatInboundFile? = null,
)

/** 本机外发消息的可靠状态常量。 */
object ChatDeliveryStatus {
    const val SENDING = "sending"
    const val SENT = "sent"
    const val FAILED = "failed"
}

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
    private const val KEY_DRAFT_TEXT = "chat_draft_text_v1"
    private const val KEY_DRAFT_REPLY_ID = "chat_draft_reply_id_v1"
    private const val MAX_CHAT_ITEMS = 120
    private const val MAX_FEED_ITEMS = 100

    private val _messages = MutableStateFlow<List<ChatUiMessage>>(emptyList())
    val messages: StateFlow<List<ChatUiMessage>> = _messages.asStateFlow()

    private val _feed = MutableStateFlow<List<ActivityFeedItem>>(emptyList())
    val feed: StateFlow<List<ActivityFeedItem>> = _feed.asStateFlow()

    private val _draft = MutableStateFlow(ChatDraft())
    val draft: StateFlow<ChatDraft> = _draft.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Synchronized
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
        // 先自愈合并历史上因 `assistant-msg-` 前缀不一致落盘的重复助手气泡，再做中断恢复。
        val deduped = ChatHistoryMerger.deduplicateByCanonicalCloudId(_messages.value)
        // 上次进程退出时仍在“发送中”的消息结果未知，不能伪装成已送达；重启后明确标为未发送，由用户决定是否重试。
        val recovered = deduped.map { msg ->
            // 进程在选项提交途中退出时无法确认云端是否已收到；与官方固件一致，不自动重发。
            val widgets = msg.widgets.map { w ->
                if (w.pendingSelection != null && w.selectedText == null) {
                    w.copy(
                        pendingSelection = null,
                        sendError = "上次发送被中断，结果未知，请先查看对话确认",
                        retryable = false,
                    )
                } else w
            }
            var updated = if (widgets != msg.widgets) msg.copy(widgets = widgets) else msg
            val recoveredFile = updated.inboundFile?.let { InboundFilePolicy.recoverAfterProcessRestart(it) }
            if (recoveredFile != updated.inboundFile) {
                updated = updated.copy(inboundFile = recoveredFile)
            }
            if (updated.deliveryStatus == ChatDeliveryStatus.SENDING) {
                updated = updated.copy(
                    deliveryStatus = ChatDeliveryStatus.FAILED,
                    deliveryError = "上次发送被中断",
                )
            }
            updated
        }
        if (recovered != _messages.value) {
            _messages.value = recovered
            saveMessages(recovered)
        }
        _feed.value = parseFeed(prefs.getString(KEY_FEED_JSON, null))
        _draft.value = ChatDraftPolicy.normalize(
            text = prefs.getString(KEY_DRAFT_TEXT, "").orEmpty(),
            replyToId = prefs.getString(KEY_DRAFT_REPLY_ID, null),
        )
    }

    /**
     * 保存尚未发送的文字与引用目标。只写两个短字段，调用方负责输入防抖；
     * 草稿绝不进入云端消息队列，也不会自动发送。
     */
    @Synchronized
    fun saveDraft(text: String, replyToId: String?) {
        val next = ChatDraftPolicy.normalize(text, replyToId)
        if (next == _draft.value) return
        _draft.value = next
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DRAFT_TEXT, next.text)
            .putString(KEY_DRAFT_REPLY_ID, next.replyToId)
            .apply()
    }

    @Synchronized
    fun clearDraft() {
        saveDraft("", null)
    }

    @Synchronized
    fun appendMessage(message: ChatUiMessage) {
        val next = ChatHistoryMerger.appendLocal(_messages.value, message, MAX_CHAT_ITEMS)
        _messages.value = next
        saveMessages(next)
    }

    @Synchronized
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
                    cloudMessageId = cloudMessageId?.let { ChatHistoryMerger.canonicalCloudMessageId(it) ?: it }
                        ?: item.cloudMessageId,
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
     * 自动去重并按权威时间落位，支持多条连发后的合并回复与云端主动消息推送）。
     */
    @Synchronized
    fun upsertCloudAssistantMessage(
        cloudMessageId: String,
        text: String,
        streaming: Boolean,
        isVoiceMessage: Boolean = false,
        voiceDurationSec: Int? = null,
        ttsAudioPath: String? = null,
        widgets: List<ChatOptionWidget>? = null,
        inboundImages: List<ChatInboundImage>? = null,
        inboundAudios: List<ChatInboundAudio>? = null,
        inboundFile: ChatInboundFile? = null,
        timestampMs: Long? = null,
        isPresentationSupplement: Boolean = false,
        isLive: Boolean = true,
    ): ChatUiMessage {
        val (next, updatedMsg) = ChatHistoryMerger.upsertCloudAssistant(
            current = _messages.value,
            cloudMessageId = cloudMessageId,
            text = text,
            streaming = streaming,
            isVoiceMessage = isVoiceMessage,
            voiceDurationSec = voiceDurationSec,
            ttsAudioPath = ttsAudioPath,
            widgets = widgets,
            inboundImages = inboundImages,
            inboundAudios = inboundAudios,
            inboundFile = inboundFile,
            timestampMs = timestampMs,
            isPresentationSupplement = isPresentationSupplement,
            isLive = isLive,
            maxItems = MAX_CHAT_ITEMS,
        )
        _messages.value = next
        if (!streaming) {
            saveMessages(next)
        }
        return updatedMsg
    }

    private fun indexByCloudId(messages: List<ChatUiMessage>, cloudMessageId: String): Int {
        val target = ChatHistoryMerger.canonicalCloudMessageId(cloudMessageId) ?: return -1
        return messages.indexOfLast { ChatHistoryMerger.canonicalCloudMessageId(it.cloudMessageId) == target }
    }

    @Synchronized
    fun findMessageByCloudId(cloudMessageId: String): ChatUiMessage? {
        val current = _messages.value
        val idx = indexByCloudId(current, cloudMessageId)
        return if (idx >= 0) current[idx] else null
    }

    /** 按 transferId 从聊天气泡总账本中查询最新入站文件状态。 */
    @Synchronized
    fun findInboundFile(transferId: String): ChatInboundFile? =
        _messages.value.lastOrNull { it.inboundFile?.transferId == transferId }?.inboundFile

    /**
     * 插入或原地更新单条入站文件聊天气泡（固定 id = file_<transferId>，永不重复建条或删气泡）。
     * 高频下载进度可传 persist = false 节流落盘；状态转换与终态务必 persist = true。
     */
    @Synchronized
    fun upsertInboundFileMessage(
        file: ChatInboundFile,
        createdAtMs: Long = file.updatedAtMs,
        persist: Boolean = true,
    ): ChatUiMessage {
        val current = _messages.value
        val msgId = "file_${file.transferId}"
        val existingIdx = current.indexOfLast { it.id == msgId || it.inboundFile?.transferId == file.transferId }
        val updatedMsg: ChatUiMessage
        val next = if (existingIdx >= 0) {
            val prev = current[existingIdx]
            updatedMsg = prev.copy(
                text = file.caption?.trim().orEmpty(),
                inboundFile = file,
            )
            current.toMutableList().apply { set(existingIdx, updatedMsg) }
        } else {
            updatedMsg = ChatUiMessage(
                id = msgId,
                role = ChatRole.ASSISTANT,
                text = file.caption?.trim().orEmpty(),
                timestampMs = createdAtMs,
                streaming = false,
                inboundFile = file,
            )
            ChatHistoryMerger.appendLocal(current, updatedMsg, MAX_CHAT_ITEMS)
        }
        _messages.value = next
        if (persist) {
            saveMessages(next)
        }
        return updatedMsg
    }

    /** 在同步锁保护下原子更新某条入站文件气泡的状态机，返回更新后的文件快照。 */
    @Synchronized
    fun updateInboundFile(
        transferId: String,
        persist: Boolean = true,
        transform: (ChatInboundFile) -> ChatInboundFile?,
    ): ChatInboundFile? {
        val current = _messages.value
        val idx = current.indexOfLast { it.inboundFile?.transferId == transferId }
        if (idx < 0) return null
        val prevMsg = current[idx]
        val prevFile = prevMsg.inboundFile ?: return null
        val nextFile = transform(prevFile) ?: return null
        val nextMsg = prevMsg.copy(inboundFile = nextFile)
        val next = current.toMutableList().apply { set(idx, nextMsg) }
        _messages.value = next
        if (persist) {
            saveMessages(next)
        }
        return nextFile
    }

    /**
     * 合并官方历史或实时回显里的用户消息：优先认领本机乐观发送且尚无云端 ID 的同文/图片/语音消息，
     * 未认领到时按时间戳插入正确位置，避免老消息错位追加到列表底部。
     */
    @Synchronized
    fun importCloudUserMessage(
        cloudMessageId: String,
        text: String,
        timestampMs: Long?,
        inboundImages: List<ChatInboundImage> = emptyList(),
        isLive: Boolean = true,
    ): Boolean {
        val (next, changed) = ChatHistoryMerger.importCloudUser(
            current = _messages.value,
            cloudMessageId = cloudMessageId,
            text = text,
            timestampMs = timestampMs,
            inboundImages = inboundImages,
            isLive = isLive,
            maxItems = MAX_CHAT_ITEMS,
        )
        if (!changed) return false
        _messages.value = next
        saveMessages(next)
        return true
    }

    /**
     * 将官方 `/chat/history` 拉回的整批权威历史原子合并进本机存储并单次落盘。
     * 既按服务端权威顺位理顺消息顺序，又完整保留本地缓存媒体与未发送草稿。
     */
    @Synchronized
    fun mergeCanonicalHistory(
        entries: List<CanonicalHistoryEntry>,
        widgetUpdates: List<MuseChatPresentation.WidgetStateUpdate> = emptyList(),
    ): List<ChatUiMessage> {
        val next = ChatHistoryMerger.mergeCanonicalHistory(
            current = _messages.value,
            rawEntries = entries,
            widgetUpdates = widgetUpdates,
            maxItems = MAX_CHAT_ITEMS,
        )
        if (next != _messages.value) {
            _messages.value = next
            saveMessages(next)
        }
        return next
    }

    /** 标记某个选项正在提交；同一时刻同一题只允许一个在途选择，避免连点重复回答。 */
    @Synchronized
    fun beginWidgetSelection(cloudMessageId: String, widgetId: String, label: String): Boolean {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return false
        val msg = current[msgIdx]
        val wIdx = msg.widgets.indexOfFirst { it.id == widgetId }
        if (wIdx < 0) return false
        val target = msg.widgets[wIdx]
        if (label !in target.options) return false
        if (target.selectedText != null || target.pendingSelection != null) return false
        if (target.sendError != null && !target.retryable) return false
        val widgets = msg.widgets.toMutableList().apply {
            set(wIdx, target.copy(pendingSelection = label, sendError = null, retryable = false))
        }
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(widgets = widgets)) }
        _messages.value = next
        saveMessages(next)
        return true
    }

    /**
     * 结束本机选项提交。成功时立即锁定按钮，不等待官方的跨端状态保存（该接口可能返回 403）；
     * 失败时只有确认请求未被受理才允许重试，超时等结果未知的情况保持锁定并给出说明。
     */
    @Synchronized
    fun finishWidgetSelection(
        cloudMessageId: String,
        widgetId: String,
        selectedText: String? = null,
        error: String? = null,
        retryable: Boolean = false,
    ) {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return
        val msg = current[msgIdx]
        val wIdx = msg.widgets.indexOfFirst { it.id == widgetId }
        if (wIdx < 0) return
        val target = msg.widgets[wIdx]
        val updated = if (selectedText != null) {
            target.copy(
                selectedText = selectedText,
                pendingSelection = null,
                sendError = null,
                retryable = false,
            )
        } else {
            target.copy(
                pendingSelection = null,
                sendError = error ?: "发送失败",
                retryable = retryable,
            )
        }
        val widgets = msg.widgets.toMutableList().apply { set(wIdx, updated) }
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(widgets = widgets)) }
        _messages.value = next
        saveMessages(next)
    }

    /** 合并官方推送的 widget.state_updated；仅接受版本不低于本机记录的官方状态。 */
    @Synchronized
    fun applyRemoteWidgetState(widgetId: String, selectedText: String?, version: Int): Boolean {
        if (selectedText.isNullOrBlank()) return false
        val current = _messages.value
        var changed = false
        val next = current.map { msg ->
            if (msg.widgets.none { it.id == widgetId && version >= it.stateVersion && selectedText in it.options }) {
                msg
            } else {
                val widgets = msg.widgets.map { w ->
                    if (w.id == widgetId && version >= w.stateVersion && selectedText in w.options) {
                        changed = true
                        w.copy(
                            selectedText = selectedText,
                            stateVersion = maxOf(w.stateVersion, version),
                            pendingSelection = null,
                            sendError = null,
                            retryable = false,
                        )
                    } else w
                }
                msg.copy(widgets = widgets)
            }
        }
        if (changed) {
            _messages.value = next
            saveMessages(next)
        }
        return changed
    }

    /** 保存官方图片下载结果；只更新占位消息里对应图片项，不触碰其他本地内容。 */
    @Synchronized
    fun attachInboundImage(cloudMessageId: String, imageId: String, localPath: String? = null, error: String? = null) {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return
        val msg = current[msgIdx]
        var changed = false
        val images = msg.inboundImages.map { img ->
            if (img.id != imageId) img
            else {
                changed = true
                if (localPath != null) img.copy(localPath = localPath, error = null)
                else img.copy(error = error ?: "图片暂时无法加载")
            }
        }
        if (!changed) return
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(inboundImages = images)) }
        _messages.value = next
        saveMessages(next)
    }

    /** 仅清除对应图片的错误态，保留其他图片与消息内容不变，用于用户手动重试。 */
    @Synchronized
    fun clearInboundImageError(cloudMessageId: String, imageId: String) {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return
        val msg = current[msgIdx]
        var changed = false
        val images = msg.inboundImages.map { img ->
            if (img.id == imageId && img.localPath == null && img.error != null) {
                changed = true
                img.copy(error = null)
            } else img
        }
        if (!changed) return
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(inboundImages = images)) }
        _messages.value = next
        saveMessages(next)
    }

    /** 保存官方生成音频的下载结果；只更新对应条目，不打断其他音频或聊天状态。 */
    @Synchronized
    fun attachInboundAudio(cloudMessageId: String, audioId: String, localPath: String? = null, error: String? = null) {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return
        val msg = current[msgIdx]
        var changed = false
        val audios = msg.inboundAudios.map { audio ->
            if (audio.id != audioId) audio
            else {
                changed = true
                if (localPath != null) audio.copy(localPath = localPath, error = null)
                else audio.copy(error = error ?: "语音暂时无法加载")
            }
        }
        if (!changed) return
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(inboundAudios = audios)) }
        _messages.value = next
        saveMessages(next)
    }

    /** 清除对应生成音频的错误态与失效缓存路径，用于用户点击重试。 */
    @Synchronized
    fun clearInboundAudioError(cloudMessageId: String, audioId: String) {
        val current = _messages.value
        val msgIdx = indexByCloudId(current, cloudMessageId)
        if (msgIdx < 0) return
        val msg = current[msgIdx]
        var changed = false
        val audios = msg.inboundAudios.map { audio ->
            if (audio.id == audioId && (audio.localPath != null || audio.error != null)) {
                changed = true
                audio.copy(localPath = null, error = null)
            } else audio
        }
        if (!changed) return
        val next = current.toMutableList().apply { set(msgIdx, msg.copy(inboundAudios = audios)) }
        _messages.value = next
        saveMessages(next)
    }

    /**
     * 云端完成帧没有携带正文时，仅结束已有流式气泡，不新建空气泡。
     * 返回 null 表示此前从未收到过这条消息的任何可见片段。
     */
    @Synchronized
    fun finalizeCloudAssistantMessage(cloudMessageId: String): ChatUiMessage? {
        val current = _messages.value
        val idx = indexByCloudId(current, cloudMessageId)
        if (idx < 0) return null
        val prev = current[idx]
        if (!prev.streaming) return prev
        val finished = prev.copy(streaming = false)
        val next = current.toMutableList().apply { set(idx, finished) }
        _messages.value = next
        saveMessages(next)
        return finished
    }

    @Synchronized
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

    /**
     * 更新本机外发消息的投递状态。
     * [onlyFromFailed] 为 true 时仅允许 failed → sending，用于阻止连点重发造成重复提交。
     */
    @Synchronized
    fun setDeliveryStatus(
        id: String,
        status: String,
        error: String? = null,
        onlyFromFailed: Boolean = false,
    ): Boolean {
        val current = _messages.value
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val prev = current[idx]
        if (onlyFromFailed && prev.deliveryStatus != ChatDeliveryStatus.FAILED) return false
        val updated = prev.copy(
            deliveryStatus = status,
            deliveryError = if (status == ChatDeliveryStatus.FAILED) error else null,
        )
        val next = current.toMutableList().apply { set(idx, updated) }
        _messages.value = next
        saveMessages(next)
        return true
    }

    /**
     * 原地编辑发送失败的用户消息并切回 sending 状态。
     * 仅允许 failed 状态转换，保留原消息 ID、引用关系与本机图片副本，杜绝重复气泡或并发双发。
     */
    @Synchronized
    fun editAndPrepareResend(id: String, newText: String): ChatUiMessage? {
        val current = _messages.value
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val updated = ChatDeliveryPolicy.prepareEditedResend(current[idx], newText) ?: return null
        val next = current.toMutableList().apply { set(idx, updated) }
        _messages.value = next
        saveMessages(next)
        return updated
    }

    @Synchronized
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

    @Synchronized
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
    @Synchronized
    fun deleteFeedItems(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = _feed.value.filterNot { it.id in ids }
        _feed.value = next
        saveFeed(next)
    }

    @Synchronized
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
                    .put("img", msg.localImagePath ?: "")
                    .put("voice", msg.localVoicePath ?: "")
                    .put("mime", msg.localMimeType ?: "")
                    .put("delivery", msg.deliveryStatus ?: "")
                    .put("deliveryError", msg.deliveryError ?: "")
                    .apply {
                        if (msg.widgets.isNotEmpty()) put("widgets", MuseChatPresentation.encodeWidgets(msg.widgets))
                        if (msg.inboundImages.isNotEmpty()) {
                            put("inboundImages", MuseChatPresentation.encodeInboundImages(msg.inboundImages))
                        }
                        if (msg.inboundAudios.isNotEmpty()) {
                            put("inboundAudios", MuseChatPresentation.encodeInboundAudios(msg.inboundAudios))
                        }
                        if (msg.inboundFile != null) {
                            put("inboundFile", InboundFilePolicy.encode(msg.inboundFile))
                        }
                    }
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
                    val imgPath = obj.optString("img", "").ifBlank { null }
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
                            localImagePath = imgPath,
                            localVoicePath = obj.optString("voice", "").ifBlank { null },
                            localMimeType = obj.optString("mime", "").ifBlank { null },
                            deliveryStatus = obj.optString("delivery", "").ifBlank { null },
                            deliveryError = obj.optString("deliveryError", "").ifBlank { null },
                            widgets = MuseChatPresentation.decodeWidgets(obj.optJSONArray("widgets")?.toString()),
                            inboundImages = MuseChatPresentation.decodeInboundImages(
                                obj.optJSONArray("inboundImages")?.toString()
                            ),
                            inboundAudios = MuseChatPresentation.decodeInboundAudios(
                                obj.optJSONArray("inboundAudios")?.toString()
                            ),
                            inboundFile = InboundFilePolicy.decode(obj.optJSONObject("inboundFile")),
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
