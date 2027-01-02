package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryMergerTest {

    private fun userMsg(
        id: String,
        text: String,
        ts: Long,
        cloudId: String? = null,
        status: String? = ChatDeliveryStatus.SENT,
        localVoicePath: String? = null,
        localImagePath: String? = null,
    ) = ChatUiMessage(
        id = id,
        role = ChatRole.USER,
        text = text,
        timestampMs = ts,
        cloudMessageId = cloudId,
        deliveryStatus = status,
        localVoicePath = localVoicePath,
        localImagePath = localImagePath,
    )

    private fun assistantMsg(
        id: String,
        text: String,
        ts: Long,
        cloudId: String,
        audios: List<ChatInboundAudio> = emptyList(),
    ) = ChatUiMessage(
        id = id,
        role = ChatRole.ASSISTANT,
        text = text,
        timestampMs = ts,
        cloudMessageId = cloudId,
        inboundAudios = audios,
    )

    @Test
    fun canonicalHistoryReordersCorruptedLocalHistoryAndPreservesLocalCaches() {
        val cachedAudio = ChatInboundAudio(
            id = "audio:v1",
            remotePath = "workspace/generated/v1.mp3",
            mimeType = "audio/mpeg",
            durationMs = 4_200L,
            localPath = "/tmp/fake_v1.mp3",
        )
        // 模拟旧版 B1 导致的错位落库：老消息被错插到最末尾，新发的语音与用户消息被挤在中间。
        val corruptedLocal = listOf(
            assistantMsg("cloud_a2", "这是语音回复", ts = 2_000L, cloudId = "a2", audios = listOf(cachedAudio)),
            userMsg("u_new", "我刚发的新消息", ts = 3_000L, cloudId = "u2"),
            userMsg("cloud_user_u1", "更早以前发的消息", ts = 1_000L, cloudId = "u1"),
        )

        val snapshot = listOf(
            CanonicalHistoryEntry.UserMessage("u1", "更早以前发的消息", timestampMs = 1_000L),
            CanonicalHistoryEntry.AssistantMessage(
                cloudMessageId = "a2",
                text = "这是语音回复",
                timestampMs = 2_000L,
                inboundAudios = listOf(cachedAudio.copy(localPath = null)),
            ),
            CanonicalHistoryEntry.UserMessage("u2", "我刚发的新消息", timestampMs = 3_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(
            current = corruptedLocal,
            rawEntries = snapshot,
            fileExists = { it == "/tmp/fake_v1.mp3" },
        )

        assertEquals(listOf("u1", "a2", "u2"), merged.map { it.cloudMessageId })
        // 保留既有本地气泡 id（避免列表闪跳）与已下载音频缓存路径。
        assertEquals("u_new", merged[2].id)
        assertEquals("/tmp/fake_v1.mp3", merged[1].inboundAudios.single().localPath)
    }

    @Test
    fun canonicalHistoryKeepsServerOrderEvenUnderClockSkew() {
        // 手机时钟比云端快 5 秒，用户问题本地时间 10_005_000，云端记录时间 10_000_000，助手 10_001_000。
        val local = listOf(
            userMsg("u_local_1", "你好", ts = 10_005_000L, cloudId = null, status = ChatDeliveryStatus.SENT),
        )
        val snapshot = listOf(
            CanonicalHistoryEntry.UserMessage("c_u1", "你好", timestampMs = 10_000_000L),
            CanonicalHistoryEntry.AssistantMessage("c_a1", "你好呀", timestampMs = 10_001_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(local, snapshot)

        assertEquals(listOf("u_local_1", "cloud_c_a1"), merged.map { it.id })
        assertEquals(listOf("c_u1", "c_a1"), merged.map { it.cloudMessageId })
        assertEquals(10_000_000L, merged[0].timestampMs)
        assertEquals(10_001_000L, merged[1].timestampMs)
    }

    @Test
    fun liveAssistantReplyDoesNotJumpBeforeJustSentUserMessageWhenPhoneClockIsAhead() {
        // 手机时钟比云端快 4 秒：用户刚发的消息本地时间 20_004_000，实时流回来的助手消息云端时间 20_001_000。
        val current = listOf(
            userMsg("u_just_sent", "在吗", ts = 20_004_000L, cloudId = null, status = ChatDeliveryStatus.SENDING),
        )

        val (next, _) = ChatHistoryMerger.upsertCloudAssistant(
            current = current,
            cloudMessageId = "a_live",
            text = "在的",
            streaming = false,
            timestampMs = 20_001_000L,
            isLive = true,
        )

        assertEquals(listOf("u_just_sent", "cloud_a_live"), next.map { it.id })
    }

    @Test
    fun olderBackfillMessageInsertsAtChronologicalSlotInsteadOfTail() {
        val current = listOf(
            userMsg("u1", "早上好", ts = 100_000L, cloudId = "c_u1"),
            assistantMsg("cloud_a2", "中午好", ts = 500_000L, cloudId = "c_a2"),
        )

        val (next, _) = ChatHistoryMerger.upsertCloudAssistant(
            current = current,
            cloudMessageId = "c_a1",
            text = "补回的早安回复",
            streaming = false,
            timestampMs = 200_000L,
            isLive = false,
        )

        assertEquals(listOf("u1", "cloud_c_a1", "cloud_a2"), next.map { it.id })
    }

    @Test
    fun canonicalHistoryNormalizesReversedServerPayload() {
        val reversedFromServer = listOf(
            CanonicalHistoryEntry.AssistantMessage("a2", "第二句回复", timestampMs = 4_000L),
            CanonicalHistoryEntry.UserMessage("u2", "第二句提问", timestampMs = 3_000L),
            CanonicalHistoryEntry.AssistantMessage("a1", "第一句回复", timestampMs = 2_000L),
            CanonicalHistoryEntry.UserMessage("u1", "第一句提问", timestampMs = 1_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(emptyList(), reversedFromServer)

        assertEquals(listOf("u1", "a1", "u2", "a2"), merged.map { it.cloudMessageId })
    }

    @Test
    fun aggregatesMainMessageAndPresentationSupplementWithoutOverwritingText() {
        val audio = ChatInboundAudio(
            id = "audio:voice-1",
            remotePath = "workspace/generated/v.mp3",
            mimeType = "audio/mpeg",
        )
        val entries = listOf(
            CanonicalHistoryEntry.AssistantMessage(
                cloudMessageId = "a1",
                text = "这是带语音的完整说明",
                timestampMs = 1_000L,
                isPresentationSupplement = false,
            ),
            CanonicalHistoryEntry.AssistantMessage(
                cloudMessageId = "a1",
                text = "语音",
                timestampMs = 1_050L,
                inboundAudios = listOf(audio),
                isPresentationSupplement = true,
            ),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(emptyList(), entries)

        assertEquals(1, merged.size)
        assertEquals("这是带语音的完整说明", merged.single().text)
        assertEquals(1, merged.single().inboundAudios.size)
        assertEquals(1_000L, merged.single().timestampMs)
    }

    @Test
    fun claimsLocalVoiceBubbleWhenCloudEchoesTranscriptWithoutDuplicating() {
        val current = listOf(
            userMsg(
                id = "uv_1000_123",
                text = "语音消息（4秒）",
                ts = 50_000L,
                cloudId = null,
                status = ChatDeliveryStatus.SENT,
                localVoicePath = "/data/user/0/dev.ringagent.app/files/chat_voice/uv_1000_123.wav",
            ),
        )

        val (next, changed) = ChatHistoryMerger.importCloudUser(
            current = current,
            cloudMessageId = "c_voice_user_1",
            text = "明天早上九点叫我",
            timestampMs = 51_000L,
            isLive = true,
        )

        assertTrue(changed)
        assertEquals(1, next.size)
        assertEquals("uv_1000_123", next.single().id)
        assertEquals("c_voice_user_1", next.single().cloudMessageId)
        assertEquals("语音消息（4秒）", next.single().text)
        assertEquals(51_000L, next.single().timestampMs)
    }

    @Test
    fun keepsInFlightAndFailedLocalMessagesAtBottomDuringHistorySync() {
        val current = listOf(
            userMsg("u_old", "很久以前", ts = 500L, cloudId = "c_old"),
            userMsg("u_sending", "正在发送的消息", ts = 3_100L, cloudId = null, status = ChatDeliveryStatus.SENDING),
            userMsg("u_failed", "刚失败的消息", ts = 3_200L, cloudId = null, status = ChatDeliveryStatus.FAILED),
        )
        val snapshot = listOf(
            CanonicalHistoryEntry.UserMessage("c_u1", "第一句", timestampMs = 1_000L),
            CanonicalHistoryEntry.AssistantMessage("c_a1", "收到", timestampMs = 2_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(current, snapshot)

        assertEquals(listOf("u_old", "cloud_user_c_u1", "cloud_c_a1", "u_sending", "u_failed"), merged.map { it.id })
        assertFalse(merged.any { it.cloudMessageId == null && it.deliveryStatus == ChatDeliveryStatus.SENT })
    }

    @Test
    fun healsInvertedLegacyMessagesOlderThanCanonicalWindow() {
        val corruptedLegacy = listOf(
            userMsg("legacy_later", "19点的旧消息", ts = 19_000L, cloudId = "c_19"),
            userMsg("legacy_earlier", "15点的更旧消息", ts = 15_000L, cloudId = "c_15"),
        )
        val snapshot = listOf(
            CanonicalHistoryEntry.UserMessage("c_20", "20点的新消息", timestampMs = 20_000L),
            CanonicalHistoryEntry.AssistantMessage("c_21", "20点的回复", timestampMs = 21_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(corruptedLegacy, snapshot)

        assertEquals(listOf("c_15", "c_19", "c_20", "c_21"), merged.map { it.cloudMessageId })
    }

    @Test
    fun preservesInboundFileBubblesAcrossCanonicalHistorySync() {
        val fileBubble = ChatUiMessage(
            id = "file_mft_1",
            role = ChatRole.ASSISTANT,
            text = "会议纪要",
            timestampMs = 15_000L,
            inboundFile = ChatInboundFile(
                transferId = "mft_1",
                fileName = "notes.md",
                mimeType = "text/markdown",
                sizeBytes = 2048L,
                status = InboundFileStatus.COMPLETED,
                savedUri = "content://media/external/downloads/1",
                savedLocationLabel = "下载/Nexus",
                updatedAtMs = 15_000L,
            ),
        )
        val snapshot = listOf(
            CanonicalHistoryEntry.UserMessage("u1", "发一下纪要", timestampMs = 10_000L),
            CanonicalHistoryEntry.AssistantMessage("a1", "发给你啦", timestampMs = 20_000L),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(listOf(fileBubble), snapshot)

        assertEquals(listOf("cloud_user_u1", "file_mft_1", "cloud_a1"), merged.map { it.id })
        assertEquals(InboundFileStatus.COMPLETED, merged[1].inboundFile?.status)
        assertEquals("下载/Nexus", merged[1].inboundFile?.savedLocationLabel)
    }

    @Test
    fun canonicalizesAssistantMsgPrefixBetweenLiveRepliesAndCanonicalHistory() {
        val uuid = "01a2d52a-1d33-7148-b318-a1ae7d946eea"
        // 实时订阅经官方 SDK LiveReplies.feed 去掉 assistant-msg- 前缀，先以裸 UUID 落库。
        val (afterLive, _) = ChatHistoryMerger.upsertCloudAssistant(
            current = emptyList(),
            cloudMessageId = uuid,
            text = "实时收到的完整回复",
            streaming = false,
            timestampMs = 20_001L,
            isLive = true,
        )

        // 随后 /chat/history 返回带 assistant-msg- 前缀的同一条消息。
        val snapshot = listOf(
            CanonicalHistoryEntry.AssistantMessage(
                cloudMessageId = "assistant-msg-$uuid",
                text = "实时收到的完整回复",
                timestampMs = 20_000L,
            ),
        )

        val merged = ChatHistoryMerger.mergeCanonicalHistory(afterLive, snapshot)

        assertEquals(1, merged.size)
        assertEquals(uuid, merged[0].cloudMessageId)
        assertEquals("cloud_$uuid", merged[0].id)
        assertEquals(20_000L, merged[0].timestampMs)
    }

    @Test
    fun selfHealsLegacyDuplicateAssistantPairsSeparatedByFileBubbles() {
        val uuid = "01a2d528-c8f1-7657-b02e-7d273affee3a"
        val fileUuid = "1104a1e8-f4e2-46af-944b-6de6b1b0b184"
        val legacyPersisted = listOf(
            ChatUiMessage(
                id = "cloud_assistant-msg-$uuid",
                role = ChatRole.ASSISTANT,
                text = "给你发了几个测试文件",
                timestampMs = 10_000L,
                cloudMessageId = "assistant-msg-$uuid",
            ),
            ChatUiMessage(
                id = "cloud_$fileUuid",
                role = ChatRole.ASSISTANT,
                text = "PDF 测试",
                timestampMs = 10_050L,
                cloudMessageId = fileUuid,
                inboundFile = ChatInboundFile(
                    transferId = "ws_$fileUuid",
                    fileName = "test.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 599L,
                    status = InboundFileStatus.COMPLETED,
                    savedUri = "content://media/external/downloads/9",
                    savedLocationLabel = "下载/Nexus",
                    remoteWorkspacePath = "workspace/nexus-file-test2/test.pdf",
                    updatedAtMs = 10_050L,
                ),
            ),
            ChatUiMessage(
                id = "cloud_$uuid",
                role = ChatRole.ASSISTANT,
                text = "给你发了几个测试文件",
                timestampMs = 11_000L,
                cloudMessageId = uuid,
            ),
        )

        val healed = ChatHistoryMerger.deduplicateByCanonicalCloudId(legacyPersisted)

        assertEquals(2, healed.size)
        assertEquals(listOf("cloud_$uuid", "cloud_$fileUuid"), healed.map { it.id })
        assertEquals(uuid, healed[0].cloudMessageId)
        assertEquals(10_000L, healed[0].timestampMs)
        assertEquals(InboundFileStatus.COMPLETED, healed[1].inboundFile?.status)
    }

    @Test
    fun presentationSupplementWithPrefixMergesOntoBareLiveAssistantMessage() {
        val uuid = "01a2d52b-0000-7000-8000-000000000001"
        val (afterLive, _) = ChatHistoryMerger.upsertCloudAssistant(
            current = emptyList(),
            cloudMessageId = uuid,
            text = "这是一条带语音的回复",
            streaming = false,
            timestampMs = 30_000L,
            isLive = true,
        )
        val audio = ChatInboundAudio(
            id = "aud_1",
            remotePath = "workspace/audio/a.mp3",
            mimeType = "audio/mpeg",
        )
        val (afterSupplement, _) = ChatHistoryMerger.upsertCloudAssistant(
            current = afterLive,
            cloudMessageId = "assistant-msg-$uuid",
            text = "语音",
            streaming = false,
            inboundAudios = listOf(audio),
            timestampMs = 30_000L,
            isPresentationSupplement = true,
            isLive = true,
        )

        assertEquals(1, afterSupplement.size)
        assertEquals(uuid, afterSupplement[0].cloudMessageId)
        assertEquals("这是一条带语音的回复", afterSupplement[0].text)
        assertEquals(1, afterSupplement[0].inboundAudios.size)
    }

    @Test
    fun claimsLocalUserMessageWhenCloudEchoesAutoAttachedStatusPrefix() {
        val local = userMsg(id = "u_local_1", text = "帮我看看今天天气", ts = 40_000L, cloudId = null)
        val prefixedCloudText = "[手机状态（由 Nexus 在本机附带）：电量 82%（未在充电）；网络 Wi-Fi]\n帮我看看今天天气"
        val (merged, changed) = ChatHistoryMerger.importCloudUser(
            current = listOf(local),
            cloudMessageId = "user-msg-01",
            text = prefixedCloudText,
            timestampMs = 40_500L,
            isLive = true,
        )

        assertEquals(true, changed)
        assertEquals(1, merged.size)
        assertEquals("u_local_1", merged[0].id)
        assertEquals("user-msg-01", merged[0].cloudMessageId)
        assertEquals("帮我看看今天天气", merged[0].text)
    }

    @Test
    fun selfHealsLegacyDuplicateUserBubbleLeftByAutoAttachedStatusPrefix() {
        val localOrphan = userMsg(id = "u_legacy_1", text = "看看现在的工具列表", ts = 50_000L, cloudId = null)
        val cloudPrefixed = userMsg(
            id = "cloud_user_u50",
            text = "[手机状态（由 Nexus 在本机附带）：电量 100%（正在充电）；网络 Wi-Fi]\n看看现在的工具列表",
            ts = 50_400L,
            cloudId = "u50",
        )
        val healed = ChatHistoryMerger.mergeCanonicalHistory(
            current = listOf(localOrphan, cloudPrefixed),
            rawEntries = listOf(
                CanonicalHistoryEntry.UserMessage(
                    cloudMessageId = "u50",
                    text = cloudPrefixed.text,
                    timestampMs = 50_400L,
                )
            ),
            nowMs = 60_000L,
        )

        assertEquals(1, healed.size)
        assertEquals("u50", healed[0].cloudMessageId)
        assertEquals("看看现在的工具列表", DeviceStatusPermissions.splitStatusPrefix(healed[0].text).body)
    }

    @Test
    fun claimsLocalCallPhotoByFileNameEvenWhenLiveEchoContainsRawImageMarker() {
        val local = userMsg(
            id = "call_img_1700000000000",
            text = "视频通话中拍了一张照片给你看",
            ts = 70_000L,
            cloudId = null,
            localImagePath = "/data/user/0/dev.ringagent.app/files/chat_images/call_img_1700000000000.jpg",
        )
        val (merged, changed) = ChatHistoryMerger.importCloudUser(
            current = listOf(local),
            cloudMessageId = "cloud-call-photo-1",
            text = "视频通话中拍了一张照片给你看\n[image:image/jpeg workspace/user/media_library/image/call_img_1700000000000.jpg]",
            timestampMs = 70_225L,
            inboundImages = emptyList(),
            isLive = true,
        )

        assertEquals(true, changed)
        assertEquals(1, merged.size)
        assertEquals("call_img_1700000000000", merged[0].id)
        assertEquals("cloud-call-photo-1", merged[0].cloudMessageId)
        assertEquals("视频通话中拍了一张照片给你看", merged[0].text)
    }

    @Test
    fun selfHealsLegacyOrphanLocalImageDuplicateDuringHistoryMergeAndDedup() {
        val localOrphan = userMsg(
            id = "call_img_1700000000001",
            text = "帮我看看这张图",
            ts = 80_000L,
            cloudId = null,
            localImagePath = "/data/user/0/dev.ringagent.app/files/chat_images/call_img_1700000000001.jpg",
        )
        val cloudPhoto = ChatUiMessage(
            id = "cloud_user_u80",
            role = ChatRole.USER,
            text = "帮我看看这张图",
            timestampMs = 80_250L,
            cloudMessageId = "u80",
            deliveryStatus = ChatDeliveryStatus.SENT,
            inboundImages = listOf(
                ChatInboundImage(
                    id = "file:workspace/user/media_library/image/call_img_1700000000001.jpg",
                    remotePath = "workspace/user/media_library/image/call_img_1700000000001.jpg",
                    mimeType = "image/jpeg",
                )
            ),
        )

        val deduped = ChatHistoryMerger.deduplicateByCanonicalCloudId(listOf(localOrphan, cloudPhoto))
        assertEquals(1, deduped.size)
        assertEquals("u80", deduped[0].cloudMessageId)
        assertEquals(localOrphan.localImagePath, deduped[0].localImagePath)

        val merged = ChatHistoryMerger.mergeCanonicalHistory(
            current = listOf(localOrphan, cloudPhoto),
            rawEntries = listOf(
                CanonicalHistoryEntry.UserMessage(
                    cloudMessageId = "u80",
                    text = "帮我看看这张图",
                    timestampMs = 80_250L,
                    inboundImages = cloudPhoto.inboundImages,
                )
            ),
            nowMs = 90_000L,
        )
        assertEquals(1, merged.size)
        assertEquals("u80", merged[0].cloudMessageId)
        assertEquals(localOrphan.localImagePath, merged[0].localImagePath)
    }
}
