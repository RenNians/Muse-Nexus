package dev.ringagent.app

import java.io.File
import kotlin.math.abs

/**
 * 从官方 `/chat/history` 解析出的权威单条事件，保留服务端原始顺位。
 *
 * 合并引擎会先按 `cloudMessageId` 聚合同一条消息的多次事件（如正文与附带音图），
 * 再以官方顺序为准对齐本地消息列表，彻底避免时钟偏差或补齐历史导致的消息错位。
 */
sealed interface CanonicalHistoryEntry {
    val cloudMessageId: String
    val timestampMs: Long?

    data class UserMessage(
        override val cloudMessageId: String,
        val text: String,
        override val timestampMs: Long?,
        val inboundImages: List<ChatInboundImage> = emptyList(),
    ) : CanonicalHistoryEntry

    data class AssistantMessage(
        override val cloudMessageId: String,
        val text: String,
        override val timestampMs: Long?,
        val widgets: List<ChatOptionWidget> = emptyList(),
        val inboundImages: List<ChatInboundImage> = emptyList(),
        val inboundAudios: List<ChatInboundAudio> = emptyList(),
        val inboundFile: ChatInboundFile? = null,
        /** 为 true 表示这是 `delta.presentation` 媒体补丁，不应覆盖已有的真实正文。 */
        val isPresentationSupplement: Boolean = false,
    ) : CanonicalHistoryEntry
}

/** 聊天消息的纯逻辑合并与排序引擎（不依赖 Android 框架，便于完整单元测试）。 */
object ChatHistoryMerger {

    /** 实时消息到达时允许的本机/云端时钟偏差容忍窗口，防止刚发出的问答因几秒时差排反。 */
    private const val LIVE_CLOCK_SKEW_TOLERANCE_MS = 60_000L

    /** 认领本机尚未绑定云端 ID 的乐观消息时允许的最大时间窗。 */
    private const val LOCAL_CLAIM_WINDOW_MS = 10 * 60 * 1_000L

    /** 官方 `/chat/history` 助手消息常见前缀，与官方 SDK `ReplayScopeKt.bare` 保持一致。 */
    private const val ASSISTANT_MESSAGE_ID_PREFIX = "assistant-msg-"

    /**
     * 统一归一云端消息 ID：官方 `/chat/history` 的 `message.assistant` 常带 `assistant-msg-` 前缀，
     * 而实时流 `LiveReplies` 返回去掉前缀的裸 UUID；统一去前缀后再比较与持久化，彻底杜绝同一条回复重复出现。
     */
    fun canonicalCloudMessageId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return trimmed.removePrefix(ASSISTANT_MESSAGE_ID_PREFIX).ifBlank { null }
    }

    /**
     * 自愈清理本机已落盘的重复云端消息（典型场景：同一助手回复分别以 `assistant-msg-<uuid>` 与 `<uuid>` 存了两份）。
     * 保留较早的权威位置与时间戳，并无损合并文本、选项、音图与文件状态。
     */
    fun deduplicateByCanonicalCloudId(
        messages: List<ChatUiMessage>,
        fileExists: (String) -> Boolean = ::defaultAudioFileExists,
    ): List<ChatUiMessage> {
        if (messages.isEmpty()) return messages
        val result = ArrayList<ChatUiMessage>(messages.size)
        val indexByKey = HashMap<Pair<ChatRole, String>, Int>(messages.size)
        for (msg in messages) {
            val canonicalId = canonicalCloudMessageId(msg.cloudMessageId)
            if (canonicalId == null) {
                result += msg
                continue
            }
            val normalizedMsg = normalizeMessageCloudId(msg, canonicalId)
            val key = normalizedMsg.role to canonicalId
            val prevIdx = indexByKey[key]
            if (prevIdx == null) {
                indexByKey[key] = result.size
                result += normalizedMsg
            } else {
                result[prevIdx] = mergeDuplicatePersistedMessages(result[prevIdx], normalizedMsg, fileExists)
            }
        }
        return healOrphanLocalImageDuplicates(result)
    }

    /**
     * 自愈清理历史上因实时流缺少附件元数据而遗留的孤立本地图片重复气泡：
     * 当本机已发送且未绑定 `cloudMessageId` 的本地图片气泡，在时间窗内对应到一条权威云端图片用户气泡时，
     * 将本机清晰图路径无损合并回云端权威气泡，并移除多余的本地孤立副本。
     */
    private fun healOrphanLocalImageDuplicates(messages: List<ChatUiMessage>): List<ChatUiMessage> {
        if (messages.size < 2) return messages
        val mutable = messages.toMutableList()
        val removeIndices = HashSet<Int>()
        val healedCloudIndices = HashSet<Int>()

        for (i in mutable.indices) {
            val item = mutable[i]
            if (item.role != ChatRole.USER ||
                item.cloudMessageId != null ||
                item.localImagePath.isNullOrBlank() ||
                item.deliveryStatus != ChatDeliveryStatus.SENT
            ) {
                continue
            }
            val localFileName = extractFileName(item.localImagePath)
            val localClean = DeviceStatusPermissions.splitStatusPrefix(item.text).body.trim()
            val matchIdx = mutable.indices.firstOrNull { j ->
                if (j == i || j in removeIndices || j in healedCloudIndices) return@firstOrNull false
                val target = mutable[j]
                if (target.role != ChatRole.USER || target.cloudMessageId.isNullOrBlank()) return@firstOrNull false
                if (abs(target.timestampMs - item.timestampMs) > LOCAL_CLAIM_WINDOW_MS) return@firstOrNull false
                matchesCloudImageCounterpart(target, localFileName, localClean)
            }
            if (matchIdx != null) {
                val target = mutable[matchIdx]
                val cleanTargetText = MuseChatPresentation.stripEmbeddedWorkspaceImageMarkers(target.text)
                mutable[matchIdx] = target.copy(
                    text = cleanTargetText.ifBlank { item.text },
                    localImagePath = target.localImagePath ?: item.localImagePath,
                    localMimeType = target.localMimeType ?: item.localMimeType,
                )
                healedCloudIndices += matchIdx
                removeIndices += i
            }
        }
        if (removeIndices.isEmpty()) return messages
        return mutable.filterIndexed { idx, _ -> idx !in removeIndices }
    }

    private fun matchesCloudImageCounterpart(
        canonical: ChatUiMessage,
        localFileName: String,
        localCleanText: String,
    ): Boolean {
        val cloudFileNames = buildSet {
            canonical.inboundImages.forEach { img ->
                val name = extractFileName(img.remotePath)
                if (name.isNotBlank()) add(name)
            }
            addAll(MuseChatPresentation.extractWorkspaceImageFileNames(canonical.text))
        }
        if (localFileName.isNotBlank() && localFileName in cloudFileNames) {
            return true
        }
        if (canonical.inboundImages.isNotEmpty() && localCleanText.isNotBlank()) {
            val canonicalClean = DeviceStatusPermissions.splitStatusPrefix(
                MuseChatPresentation.stripEmbeddedWorkspaceImageMarkers(canonical.text),
            ).body.trim()
            if (canonicalClean == localCleanText) return true
        }
        return false
    }

    private fun extractFileName(path: String?): String =
        path?.trim().orEmpty().replace('\\', '/').substringAfterLast('/')

    private fun normalizeMessageCloudId(msg: ChatUiMessage, canonicalId: String): ChatUiMessage {
        val normalizedId = if (
            msg.role == ChatRole.ASSISTANT &&
            msg.id == "cloud_${ASSISTANT_MESSAGE_ID_PREFIX}$canonicalId"
        ) {
            "cloud_$canonicalId"
        } else {
            msg.id
        }
        return if (msg.cloudMessageId == canonicalId && msg.id == normalizedId) {
            msg
        } else {
            msg.copy(id = normalizedId, cloudMessageId = canonicalId)
        }
    }

    private fun mergeDuplicatePersistedMessages(
        prev: ChatUiMessage,
        incoming: ChatUiMessage,
        fileExists: (String) -> Boolean,
    ): ChatUiMessage {
        val mergedText = when {
            prev.text.isBlank() -> incoming.text
            incoming.text.isBlank() -> prev.text
            incoming.text.length > prev.text.length -> incoming.text
            else -> prev.text
        }
        return prev.copy(
            text = mergedText,
            timestampMs = minOf(prev.timestampMs, incoming.timestampMs),
            streaming = prev.streaming && incoming.streaming,
            badge = prev.badge ?: incoming.badge,
            isVoiceMessage = prev.isVoiceMessage || incoming.isVoiceMessage,
            voiceDurationSec = prev.voiceDurationSec ?: incoming.voiceDurationSec,
            ttsAudioPath = prev.ttsAudioPath ?: incoming.ttsAudioPath,
            localImagePath = prev.localImagePath ?: incoming.localImagePath,
            localVoicePath = prev.localVoicePath ?: incoming.localVoicePath,
            localMimeType = prev.localMimeType ?: incoming.localMimeType,
            deliveryStatus = prev.deliveryStatus ?: incoming.deliveryStatus,
            deliveryError = prev.deliveryError ?: incoming.deliveryError,
            widgets = when {
                incoming.widgets.isEmpty() -> prev.widgets
                prev.widgets.isEmpty() -> incoming.widgets
                else -> mergeWidgets(prev.widgets, incoming.widgets)
            },
            inboundImages = when {
                incoming.inboundImages.isEmpty() -> prev.inboundImages
                prev.inboundImages.isEmpty() -> incoming.inboundImages
                else -> mergeInboundImages(prev.inboundImages, incoming.inboundImages)
            },
            inboundAudios = when {
                incoming.inboundAudios.isEmpty() -> prev.inboundAudios
                prev.inboundAudios.isEmpty() -> incoming.inboundAudios
                else -> mergeInboundAudios(prev.inboundAudios, incoming.inboundAudios, fileExists)
            },
            inboundFile = mergeInboundFile(prev.inboundFile, incoming.inboundFile),
        )
    }

    /** 本机新发送或系统提示直接追加到当前对话末尾。 */
    fun appendLocal(
        current: List<ChatUiMessage>,
        message: ChatUiMessage,
        maxItems: Int,
    ): List<ChatUiMessage> = (current + message).takeLast(maxItems)

    /**
     * 实时流或单条事件插入/更新云端助手消息。
     *
     * - 已有同 `cloudMessageId`：原地更新正文、附件与状态，保留本机 id 与既有位置；
     * - 全新消息：按时间戳插入正确位置（而不是盲目拼在队尾），并针对实时消息做好时钟偏差保护。
     */
    fun upsertCloudAssistant(
        current: List<ChatUiMessage>,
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
        nowMs: Long = System.currentTimeMillis(),
        maxItems: Int = 120,
        fileExists: (String) -> Boolean = ::defaultAudioFileExists,
    ): Pair<List<ChatUiMessage>, ChatUiMessage> {
        val normalizedId = canonicalCloudMessageId(cloudMessageId) ?: cloudMessageId
        val existingIdx = current.indexOfLast { canonicalCloudMessageId(it.cloudMessageId) == normalizedId }
        if (existingIdx >= 0) {
            val prev = normalizeMessageCloudId(current[existingIdx], normalizedId)
            val mergedText = when {
                isPresentationSupplement && prev.text.isNotBlank() -> prev.text
                prev.streaming || text.isNotBlank() -> text
                else -> prev.text
            }
            val updatedMsg = prev.copy(
                text = mergedText,
                timestampMs = timestampMs ?: prev.timestampMs,
                streaming = streaming,
                cloudMessageId = normalizedId,
                isVoiceMessage = isVoiceMessage || prev.isVoiceMessage,
                voiceDurationSec = voiceDurationSec ?: prev.voiceDurationSec,
                ttsAudioPath = ttsAudioPath ?: prev.ttsAudioPath,
                widgets = if (widgets.isNullOrEmpty()) prev.widgets else mergeWidgets(prev.widgets, widgets),
                inboundImages = if (inboundImages.isNullOrEmpty()) prev.inboundImages
                else mergeInboundImages(prev.inboundImages, inboundImages),
                inboundAudios = if (inboundAudios.isNullOrEmpty()) prev.inboundAudios
                else mergeInboundAudios(prev.inboundAudios, inboundAudios, fileExists),
                inboundFile = mergeInboundFile(prev.inboundFile, inboundFile),
            )
            val next = current.toMutableList().apply { set(existingIdx, updatedMsg) }
            return next to updatedMsg
        }

        val effectiveTs = timestampMs ?: nowMs
        val created = ChatUiMessage(
            id = "cloud_$normalizedId",
            role = ChatRole.ASSISTANT,
            text = text,
            timestampMs = effectiveTs,
            streaming = streaming,
            cloudMessageId = normalizedId,
            isVoiceMessage = isVoiceMessage,
            voiceDurationSec = voiceDurationSec,
            ttsAudioPath = ttsAudioPath,
            widgets = widgets.orEmpty(),
            inboundImages = inboundImages.orEmpty(),
            inboundAudios = inboundAudios.orEmpty(),
            inboundFile = inboundFile,
        )
        val insertIdx = computeInsertIndex(current, effectiveTs, isLive = isLive)
        val next = current.toMutableList().apply { add(insertIdx, created) }.takeLast(maxItems)
        return next to created
    }

    /**
     * 导入或认领单条云端用户消息。
     *
     * 优先匹配同 `cloudMessageId`，其次按时间就近认领本机刚发出的文本、图片或语音乐观气泡；
     * 认领后同步绑定云端 ID 与权威时间，未认领到时按时间戳插入正确位置。
     */
    fun importCloudUser(
        current: List<ChatUiMessage>,
        cloudMessageId: String,
        text: String,
        timestampMs: Long?,
        inboundImages: List<ChatInboundImage> = emptyList(),
        isLive: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        maxItems: Int = 120,
    ): Pair<List<ChatUiMessage>, Boolean> {
        val trimmed = text.trim()
        val normalizedId = canonicalCloudMessageId(cloudMessageId).orEmpty()
        if (normalizedId.isBlank() || (trimmed.isBlank() && inboundImages.isEmpty())) {
            return current to false
        }
        val existingIdx = current.indexOfLast { canonicalCloudMessageId(it.cloudMessageId) == normalizedId }
        if (existingIdx >= 0) {
            val old = current[existingIdx]
            if (old.role != ChatRole.USER) return current to false
            val repaired = repairExistingUserMessage(old, trimmed, timestampMs, inboundImages)
                .copy(cloudMessageId = normalizedId)
            if (repaired == old) return current to false
            val next = current.toMutableList().apply { set(existingIdx, repaired) }
            return next to true
        }

        val effectiveTs = timestampMs ?: nowMs
        val candidateIdx = findLocalUserClaimCandidate(
            messages = current,
            trimmedText = trimmed,
            timestampMs = effectiveTs,
            inboundImages = inboundImages,
            excludedIndices = emptySet(),
        )
        if (candidateIdx != null) {
            val old = current[candidateIdx]
            val claimed = claimLocalUserMessage(old, normalizedId, trimmed, timestampMs, inboundImages)
            val next = current.toMutableList().apply { set(candidateIdx, claimed) }
            return next to true
        }

        val imported = ChatUiMessage(
            id = "cloud_user_$normalizedId",
            role = ChatRole.USER,
            text = trimmed,
            timestampMs = effectiveTs,
            cloudMessageId = normalizedId,
            deliveryStatus = ChatDeliveryStatus.SENT,
            inboundImages = inboundImages,
        )
        val insertIdx = computeInsertIndex(current, effectiveTs, isLive = isLive)
        val next = current.toMutableList().apply { add(insertIdx, imported) }.takeLast(maxItems)
        return next to true
    }

    /**
     * 将官方 `/chat/history` 返回的整批权威历史原子合并到本机对话列表。
     *
     * 核心保证：
     * 1. 同批云端消息严格服从服务端先后顺位，不受手机/服务器时钟偏差影响；
     * 2. 旧版乱序落库的消息在同步一次后自动归位，不丢失本地缓存附件与原气泡 id；
     * 3. 尚未上云的本机发送中/失败消息、系统提示以及早于快照窗口的本地记录全部妥善安置。
     */
    fun mergeCanonicalHistory(
        current: List<ChatUiMessage>,
        rawEntries: List<CanonicalHistoryEntry>,
        widgetUpdates: List<MuseChatPresentation.WidgetStateUpdate> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        maxItems: Int = 120,
        fileExists: (String) -> Boolean = ::defaultAudioFileExists,
    ): List<ChatUiMessage> {
        if (rawEntries.isEmpty() && widgetUpdates.isEmpty()) {
            return deduplicateByCanonicalCloudId(current, fileExists).takeLast(maxItems)
        }

        val dedupedCurrent = deduplicateByCanonicalCloudId(current, fileExists)
        val orderedEntries = normalizeChronologicalOrder(rawEntries)
        val aggregated = aggregateEntriesByCloudId(orderedEntries)

        val consumedLocalIndices = HashSet<Int>()
        val canonicalMerged = ArrayList<ChatUiMessage>(aggregated.size)

        for (entry in aggregated) {
            val canonicalEntryId = canonicalCloudMessageId(entry.cloudMessageId) ?: entry.cloudMessageId
            val byCloudIdx = dedupedCurrent.indices.lastOrNull { idx ->
                idx !in consumedLocalIndices &&
                    canonicalCloudMessageId(dedupedCurrent[idx].cloudMessageId) == canonicalEntryId
            }
            val matchedIdx = when {
                byCloudIdx != null -> byCloudIdx
                entry is CanonicalHistoryEntry.UserMessage -> {
                    val refTs = entry.timestampMs ?: nowMs
                    findLocalUserClaimCandidate(
                        messages = dedupedCurrent,
                        trimmedText = entry.text.trim(),
                        timestampMs = refTs,
                        inboundImages = entry.inboundImages,
                        excludedIndices = consumedLocalIndices,
                    )
                }
                else -> null
            }

            if (matchedIdx != null) {
                consumedLocalIndices += matchedIdx
                val old = dedupedCurrent[matchedIdx]
                val merged = when (entry) {
                    is CanonicalHistoryEntry.UserMessage -> {
                        if (canonicalCloudMessageId(old.cloudMessageId) == canonicalEntryId) {
                            repairExistingUserMessage(old, entry.text.trim(), entry.timestampMs, entry.inboundImages)
                                .copy(cloudMessageId = canonicalEntryId)
                        } else {
                            claimLocalUserMessage(
                                old = old,
                                cloudMessageId = canonicalEntryId,
                                trimmedText = entry.text.trim(),
                                timestampMs = entry.timestampMs,
                                inboundImages = entry.inboundImages,
                            )
                        }
                    }
                    is CanonicalHistoryEntry.AssistantMessage -> {
                        mergeExistingAssistantMessage(old, entry.copy(cloudMessageId = canonicalEntryId), fileExists)
                    }
                }
                canonicalMerged += merged
            } else {
                val created = when (entry) {
                    is CanonicalHistoryEntry.UserMessage -> ChatUiMessage(
                        id = "cloud_user_$canonicalEntryId",
                        role = ChatRole.USER,
                        text = entry.text.trim(),
                        timestampMs = entry.timestampMs ?: nowMs,
                        cloudMessageId = canonicalEntryId,
                        deliveryStatus = ChatDeliveryStatus.SENT,
                        inboundImages = entry.inboundImages,
                    )
                    is CanonicalHistoryEntry.AssistantMessage -> ChatUiMessage(
                        id = "cloud_$canonicalEntryId",
                        role = ChatRole.ASSISTANT,
                        text = entry.text,
                        timestampMs = entry.timestampMs ?: nowMs,
                        streaming = false,
                        cloudMessageId = canonicalEntryId,
                        widgets = entry.widgets,
                        inboundImages = entry.inboundImages,
                        inboundAudios = entry.inboundAudios,
                        inboundFile = entry.inboundFile,
                    )
                }
                canonicalMerged += created
            }
        }

        // 把未被权威快照覆盖的本地条目按时间归入“早于快照 / 快照缝隙 / 晚于快照”三段，
        // 严格保持 canonicalMerged 内部相对顺序不变。
        // 同时自愈旧版因自动附带手机状态前缀未认领而遗留的重复本机用户气泡（每条权威气泡最多吸收一条孤立本机副本）。
        val windowStartTs = canonicalMerged.firstOrNull()?.timestampMs
        val windowEndTs = canonicalMerged.lastOrNull()?.timestampMs
        val beforeWindow = ArrayList<ChatUiMessage>()
        val insideWindow = ArrayList<ChatUiMessage>()
        val afterWindow = ArrayList<ChatUiMessage>()
        val healedCanonicalUserIds = HashSet<String>()

        for (i in dedupedCurrent.indices) {
            if (i in consumedLocalIndices) continue
            val item = dedupedCurrent[i]
            if (item.role == ChatRole.USER &&
                item.cloudMessageId == null &&
                item.deliveryStatus == ChatDeliveryStatus.SENT
            ) {
                val localClean = DeviceStatusPermissions.splitStatusPrefix(item.text).body.trim()
                // 1) 自愈旧版因自动附带手机状态前缀未认领而遗留的重复本机文字气泡
                val legacyShadow = canonicalMerged.firstOrNull { canonical ->
                    val cid = canonical.cloudMessageId
                    if (canonical.role != ChatRole.USER || cid.isNullOrBlank() || cid in healedCanonicalUserIds) {
                        return@firstOrNull false
                    }
                    val split = DeviceStatusPermissions.splitStatusPrefix(canonical.text)
                    split.statusSummary != null &&
                        split.body.trim() == localClean &&
                        abs(canonical.timestampMs - item.timestampMs) <= LOCAL_CLAIM_WINDOW_MS
                }
                if (legacyShadow?.cloudMessageId != null) {
                    healedCanonicalUserIds += legacyShadow.cloudMessageId
                    continue
                }
                // 2) 自愈旧版因实时流未带图片附件元数据而遗留的重复本机图片气泡
                if (!item.localImagePath.isNullOrBlank()) {
                    val localFileName = extractFileName(item.localImagePath)
                    val imageShadowIdx = canonicalMerged.indexOfFirst { canonical ->
                        val cid = canonical.cloudMessageId
                        if (canonical.role != ChatRole.USER || cid.isNullOrBlank() || cid in healedCanonicalUserIds) {
                            return@indexOfFirst false
                        }
                        if (abs(canonical.timestampMs - item.timestampMs) > LOCAL_CLAIM_WINDOW_MS) {
                            return@indexOfFirst false
                        }
                        matchesCloudImageCounterpart(canonical, localFileName, localClean)
                    }
                    if (imageShadowIdx >= 0) {
                        val target = canonicalMerged[imageShadowIdx]
                        val cleanTargetText = MuseChatPresentation.stripEmbeddedWorkspaceImageMarkers(target.text)
                        canonicalMerged[imageShadowIdx] = target.copy(
                            text = cleanTargetText.ifBlank { item.text },
                            localImagePath = target.localImagePath ?: item.localImagePath,
                            localMimeType = target.localMimeType ?: item.localMimeType,
                        )
                        target.cloudMessageId?.let { healedCanonicalUserIds += it }
                        continue
                    }
                }
            }
            val isUnsentLocal = item.role == ChatRole.USER &&
                item.cloudMessageId == null &&
                (item.deliveryStatus == ChatDeliveryStatus.SENDING || item.deliveryStatus == ChatDeliveryStatus.FAILED)
            when {
                canonicalMerged.isEmpty() -> afterWindow += item
                item.streaming -> afterWindow += item
                isUnsentLocal && windowEndTs != null && item.timestampMs >= windowEndTs - LIVE_CLOCK_SKEW_TOLERANCE_MS -> {
                    afterWindow += item
                }
                windowStartTs != null && item.timestampMs < windowStartTs -> beforeWindow += item
                windowEndTs != null && item.timestampMs >= windowEndTs -> afterWindow += item
                else -> insideWindow += item
            }
        }

        // 早于权威快照窗口的旧本地缓存若曾因旧版逻辑乱序，用稳定排序按时间理顺，同毫秒保持原相对顺序。
        beforeWindow.sortBy { it.timestampMs }

        // 将落在快照时间窗内的本地独立消息（例如本机系统提示）按时间温和插入缝隙。
        val combinedWindow = canonicalMerged.toMutableList()
        for (extra in insideWindow) {
            val idx = combinedWindow.indexOfFirst { it.timestampMs > extra.timestampMs }
            if (idx < 0) combinedWindow.add(extra) else combinedWindow.add(idx, extra)
        }

        var result: List<ChatUiMessage> = buildList(beforeWindow.size + combinedWindow.size + afterWindow.size) {
            addAll(beforeWindow)
            addAll(combinedWindow)
            addAll(afterWindow)
        }

        if (widgetUpdates.isNotEmpty()) {
            result = applyWidgetUpdates(result, widgetUpdates)
        }
        return result.takeLast(maxItems)
    }

    internal fun mergeWidgets(
        previous: List<ChatOptionWidget>,
        incoming: List<ChatOptionWidget>,
    ): List<ChatOptionWidget> {
        val oldById = previous.associateBy { it.id }
        return incoming.map { fresh ->
            val old = oldById[fresh.id] ?: return@map fresh
            val selected = fresh.selectedText
                ?: old.selectedText?.takeIf { old.stateVersion >= fresh.stateVersion }
            val keepLocalPending = selected == null && old.pendingSelection != null && fresh.stateVersion <= old.stateVersion
            val keepLocalError = selected == null && old.sendError != null && fresh.stateVersion <= old.stateVersion
            fresh.copy(
                selectedText = selected,
                stateVersion = maxOf(fresh.stateVersion, old.stateVersion),
                pendingSelection = if (keepLocalPending) old.pendingSelection else null,
                sendError = if (keepLocalError) old.sendError else null,
                retryable = if (keepLocalError) old.retryable else false,
            )
        }
    }

    internal fun mergeInboundImages(
        previous: List<ChatInboundImage>,
        incoming: List<ChatInboundImage>,
    ): List<ChatInboundImage> {
        val oldById = previous.associateBy { it.id }
        return incoming.map { fresh ->
            val old = oldById[fresh.id]
            if (old?.localPath != null) fresh.copy(localPath = old.localPath, error = null) else fresh
        }
    }

    internal fun mergeInboundAudios(
        previous: List<ChatInboundAudio>,
        incoming: List<ChatInboundAudio>,
        fileExists: (String) -> Boolean = ::defaultAudioFileExists,
    ): List<ChatInboundAudio> {
        val oldById = previous.associateBy { it.id }
        return incoming.map { fresh ->
            val old = oldById[fresh.id]
            if (old?.localPath != null && fileExists(old.localPath)) {
                fresh.copy(
                    localPath = old.localPath,
                    error = null,
                    durationMs = if (fresh.durationMs > 0L) fresh.durationMs else old.durationMs,
                )
            } else {
                // 缓存被用户或系统清理后不再沿用旧路径，让界面重新下载而不是卡在失效文件上。
                fresh.copy(localPath = null, error = null)
            }
        }
    }

    /**
     * 计算新消息的插入下标。
     *
     * 常规情况下按 `timestampMs` 升序插入到最后一个 `<= timestampMs` 的元素之后；
     * 若为实时流刚到达的新消息，且与当前最后一条消息的差值落在时钟偏差容忍窗内，
     * 直接追加在末尾，防止手机本地时间略快于服务器时把回复插到用户问题之前。
     */
    private fun computeInsertIndex(
        current: List<ChatUiMessage>,
        timestampMs: Long,
        isLive: Boolean,
    ): Int {
        if (current.isEmpty()) return 0
        val tailTs = current.last().timestampMs
        if (timestampMs >= tailTs) return current.size
        if (isLive && tailTs - timestampMs <= LIVE_CLOCK_SKEW_TOLERANCE_MS) {
            return current.size
        }
        val insertPos = current.indexOfLast { it.timestampMs <= timestampMs }
        return if (insertPos < 0) 0 else insertPos + 1
    }

    /**
     * 兜底检测服务端返回数组方向：正常 `/chat/history` 为从旧到新，若检测到整体明显从新到旧则先反转。
     */
    private fun normalizeChronologicalOrder(entries: List<CanonicalHistoryEntry>): List<CanonicalHistoryEntry> {
        val timed = entries.mapNotNull { it.timestampMs }
        if (timed.size < 2) return entries
        var asc = 0
        var desc = 0
        for (i in 1 until timed.size) {
            when {
                timed[i] > timed[i - 1] -> asc++
                timed[i] < timed[i - 1] -> desc++
            }
        }
        return if (timed.first() > timed.last() && desc > asc) entries.asReversed() else entries
    }

    /**
     * 合并同批次里共享同一 `cloudMessageId` 的多条事件，保留其首次出现的权威顺位。
     */
    private fun aggregateEntriesByCloudId(entries: List<CanonicalHistoryEntry>): List<CanonicalHistoryEntry> {
        val result = ArrayList<CanonicalHistoryEntry>(entries.size)
        val indexByCloudId = HashMap<String, Int>(entries.size)
        for (entry in entries) {
            val id = canonicalCloudMessageId(entry.cloudMessageId) ?: continue
            val normalizedEntry = when (entry) {
                is CanonicalHistoryEntry.UserMessage -> entry.copy(cloudMessageId = id)
                is CanonicalHistoryEntry.AssistantMessage -> entry.copy(cloudMessageId = id)
            }
            val existingPos = indexByCloudId[id]
            if (existingPos == null) {
                indexByCloudId[id] = result.size
                result += normalizedEntry
            } else {
                val prev = result[existingPos]
                result[existingPos] = combineSameCloudEntry(prev, normalizedEntry)
            }
        }
        return result
    }

    private fun combineSameCloudEntry(
        prev: CanonicalHistoryEntry,
        incoming: CanonicalHistoryEntry,
    ): CanonicalHistoryEntry {
        if (prev is CanonicalHistoryEntry.UserMessage && incoming is CanonicalHistoryEntry.UserMessage) {
            return prev.copy(
                text = incoming.text.ifBlank { prev.text },
                timestampMs = prev.timestampMs ?: incoming.timestampMs,
                inboundImages = if (incoming.inboundImages.isEmpty()) prev.inboundImages
                else mergeInboundImages(prev.inboundImages, incoming.inboundImages),
            )
        }
        if (prev is CanonicalHistoryEntry.AssistantMessage && incoming is CanonicalHistoryEntry.AssistantMessage) {
            val mergedText = when {
                !incoming.isPresentationSupplement && incoming.text.isNotBlank() -> incoming.text
                prev.text.isNotBlank() -> prev.text
                else -> incoming.text
            }
            val mergedWidgets = if (incoming.widgets.isEmpty()) prev.widgets
            else mergeWidgets(prev.widgets, incoming.widgets)
            val mergedImages = if (incoming.inboundImages.isEmpty()) prev.inboundImages
            else mergeInboundImages(prev.inboundImages, incoming.inboundImages)
            val mergedAudios = if (incoming.inboundAudios.isEmpty()) prev.inboundAudios
            else mergeInboundAudios(prev.inboundAudios, incoming.inboundAudios)
            val mergedFile = mergeInboundFile(prev.inboundFile, incoming.inboundFile)
            return prev.copy(
                text = mergedText,
                timestampMs = prev.timestampMs ?: incoming.timestampMs,
                widgets = mergedWidgets,
                inboundImages = mergedImages,
                inboundAudios = mergedAudios,
                inboundFile = mergedFile,
                isPresentationSupplement = prev.isPresentationSupplement && incoming.isPresentationSupplement,
            )
        }
        return prev
    }

    private fun findLocalUserClaimCandidate(
        messages: List<ChatUiMessage>,
        trimmedText: String,
        timestampMs: Long,
        inboundImages: List<ChatInboundImage>,
        excludedIndices: Set<Int>,
    ): Int? {
        val incomingFileNames = buildSet {
            inboundImages.forEach { img ->
                val name = extractFileName(img.remotePath)
                if (name.isNotBlank()) add(name)
            }
            addAll(MuseChatPresentation.extractWorkspaceImageFileNames(trimmedText))
        }
        // 最高精度匹配：云端附件路径或占位符里的文件名与本机未绑定图片气泡的文件名完全一致。
        if (incomingFileNames.isNotEmpty()) {
            val exactImageCandidate = messages.indices
                .filter { idx ->
                    idx !in excludedIndices &&
                        messages[idx].role == ChatRole.USER &&
                        messages[idx].cloudMessageId == null &&
                        !messages[idx].localImagePath.isNullOrBlank() &&
                        extractFileName(messages[idx].localImagePath) in incomingFileNames &&
                        abs(messages[idx].timestampMs - timestampMs) <= LOCAL_CLAIM_WINDOW_MS
                }
                .minByOrNull { idx -> abs(messages[idx].timestampMs - timestampMs) }
            if (exactImageCandidate != null) return exactImageCandidate
        }

        val markerStripped = MuseChatPresentation.stripEmbeddedWorkspaceImageMarkers(trimmedText)
        val strippedIncoming = DeviceStatusPermissions.splitStatusPrefix(markerStripped).body.trim()
        val textCandidate = if (trimmedText.isBlank() && strippedIncoming.isBlank()) null else messages.indices
            .filter { idx ->
                val localText = messages[idx].text.trim()
                val localWire = ChatDeliveryPolicy.wireTextFor(messages[idx]).trim()
                idx !in excludedIndices &&
                    messages[idx].role == ChatRole.USER &&
                    messages[idx].cloudMessageId == null &&
                    abs(messages[idx].timestampMs - timestampMs) <= LOCAL_CLAIM_WINDOW_MS &&
                    (localText == trimmedText ||
                        localWire == trimmedText ||
                        (markerStripped.isNotBlank() && (localText == markerStripped || localWire == markerStripped)) ||
                        (strippedIncoming.isNotBlank() &&
                            (localText == strippedIncoming || localWire == strippedIncoming)))
            }
            .minByOrNull { idx -> abs(messages[idx].timestampMs - timestampMs) }
        if (textCandidate != null) return textCandidate

        // 本机发图时先显示本地副本，官方事件可能是纯占位符或纯图附件。
        if (inboundImages.isNotEmpty() || incomingFileNames.isNotEmpty()) {
            val imageCandidate = messages.indices
                .filter { idx ->
                    idx !in excludedIndices &&
                        messages[idx].role == ChatRole.USER &&
                        messages[idx].cloudMessageId == null &&
                        !messages[idx].localImagePath.isNullOrBlank() &&
                        abs(messages[idx].timestampMs - timestampMs) <= LOCAL_CLAIM_WINDOW_MS
                }
                .minByOrNull { idx -> abs(messages[idx].timestampMs - timestampMs) }
            if (imageCandidate != null) return imageCandidate
        }

        // 本机发语音气泡本地文案是“语音消息（N秒）”，云端回显则为转写文本，按时间就近认领以防重复生成两条气泡。
        if (inboundImages.isEmpty() && trimmedText.isNotBlank()) {
            val voiceCandidate = messages.indices
                .filter { idx ->
                    idx !in excludedIndices &&
                        messages[idx].role == ChatRole.USER &&
                        messages[idx].cloudMessageId == null &&
                        !messages[idx].localVoicePath.isNullOrBlank() &&
                        abs(messages[idx].timestampMs - timestampMs) <= LOCAL_CLAIM_WINDOW_MS
                }
                .minByOrNull { idx -> abs(messages[idx].timestampMs - timestampMs) }
            if (voiceCandidate != null) return voiceCandidate
        }
        return null
    }

    private fun repairExistingUserMessage(
        old: ChatUiMessage,
        trimmedText: String,
        timestampMs: Long?,
        inboundImages: List<ChatInboundImage>,
    ): ChatUiMessage {
        val keepLocalPreview = !old.localImagePath.isNullOrBlank()
        val keepLocalVoice = !old.localVoicePath.isNullOrBlank()
        val repairedImages = if (keepLocalPreview) old.inboundImages
        else mergeInboundImages(old.inboundImages, inboundImages)
        val repairedText = when {
            keepLocalVoice -> old.text
            trimmedText.isNotBlank() -> trimmedText
            keepLocalPreview -> old.text
            else -> ""
        }
        return old.copy(
            text = repairedText,
            timestampMs = timestampMs ?: old.timestampMs,
            inboundImages = repairedImages,
            deliveryStatus = ChatDeliveryStatus.SENT,
            deliveryError = null,
        )
    }

    private fun claimLocalUserMessage(
        old: ChatUiMessage,
        cloudMessageId: String,
        trimmedText: String,
        timestampMs: Long?,
        inboundImages: List<ChatInboundImage>,
    ): ChatUiMessage {
        val keepLocalPreview = !old.localImagePath.isNullOrBlank()
        return old.copy(
            cloudMessageId = cloudMessageId,
            timestampMs = timestampMs ?: old.timestampMs,
            inboundImages = if (keepLocalPreview) old.inboundImages
            else mergeInboundImages(old.inboundImages, inboundImages),
            deliveryStatus = ChatDeliveryStatus.SENT,
            deliveryError = null,
        )
    }

    private fun mergeExistingAssistantMessage(
        old: ChatUiMessage,
        entry: CanonicalHistoryEntry.AssistantMessage,
        fileExists: (String) -> Boolean,
    ): ChatUiMessage {
        val canonicalId = canonicalCloudMessageId(entry.cloudMessageId) ?: entry.cloudMessageId
        val normalizedOld = normalizeMessageCloudId(old, canonicalId)
        val mergedText = when {
            entry.isPresentationSupplement && normalizedOld.text.isNotBlank() -> normalizedOld.text
            normalizedOld.streaming || entry.text.isNotBlank() -> entry.text
            else -> normalizedOld.text
        }
        return normalizedOld.copy(
            text = mergedText,
            timestampMs = entry.timestampMs ?: normalizedOld.timestampMs,
            streaming = false,
            cloudMessageId = canonicalId,
            widgets = if (entry.widgets.isEmpty()) normalizedOld.widgets else mergeWidgets(normalizedOld.widgets, entry.widgets),
            inboundImages = if (entry.inboundImages.isEmpty()) normalizedOld.inboundImages
            else mergeInboundImages(normalizedOld.inboundImages, entry.inboundImages),
            inboundAudios = if (entry.inboundAudios.isEmpty()) normalizedOld.inboundAudios
            else mergeInboundAudios(normalizedOld.inboundAudios, entry.inboundAudios, fileExists),
            inboundFile = mergeInboundFile(normalizedOld.inboundFile, entry.inboundFile),
        )
    }

    /**
     * 合并官方历史或实时事件里的文件元数据时，绝不能把本机已经开始的下载、已保存的 URI 或已取消状态覆盖回初态。
     */
    private fun mergeInboundFile(previous: ChatInboundFile?, incoming: ChatInboundFile?): ChatInboundFile? {
        if (incoming == null) return previous
        if (previous == null) return incoming
        return previous.copy(
            fileName = incoming.fileName.ifBlank { previous.fileName },
            mimeType = incoming.mimeType.ifBlank { previous.mimeType },
            sizeBytes = previous.sizeBytes ?: incoming.sizeBytes,
            caption = previous.caption ?: incoming.caption,
            sourceUrl = previous.sourceUrl ?: incoming.sourceUrl,
            remoteWorkspacePath = previous.remoteWorkspacePath ?: incoming.remoteWorkspacePath,
        )
    }

    private fun applyWidgetUpdates(
        messages: List<ChatUiMessage>,
        updates: List<MuseChatPresentation.WidgetStateUpdate>,
    ): List<ChatUiMessage> {
        var next = messages
        for (update in updates) {
            val selectedText = update.selectedText
            if (selectedText.isNullOrBlank()) continue
            next = next.map { msg ->
                if (msg.widgets.none { it.id == update.widgetId && update.version >= it.stateVersion && selectedText in it.options }) {
                    msg
                } else {
                    val widgets = msg.widgets.map { w ->
                        if (w.id == update.widgetId && update.version >= w.stateVersion && selectedText in w.options) {
                            w.copy(
                                selectedText = selectedText,
                                stateVersion = maxOf(w.stateVersion, update.version),
                                pendingSelection = null,
                                sendError = null,
                                retryable = false,
                            )
                        } else w
                    }
                    msg.copy(widgets = widgets)
                }
            }
        }
        return next
    }

    private fun defaultAudioFileExists(path: String): Boolean {
        val file = File(path)
        return file.isFile && file.length() > 0L
    }
}
