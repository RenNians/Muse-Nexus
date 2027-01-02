package dev.ringagent.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseChatPresentationTest {
    @Test
    fun parsesOfficialMessageAssistantWidget() {
        val row = JSONObject(
            """
            {
              "event_name": "message.assistant",
              "role": "assistant",
              "visibility": "public",
              "display_text": "选一个吧\n[[hatch_widget:widget-1]]",
              "payload": {
                "kind": null,
                "widgets": [{
                  "kind": "option",
                  "widget_id": "widget-1",
                  "display_text": "早餐吃什么",
                  "data": {"options": ["豆浆", "面包"], "button_style": "pill"},
                  "state": {"version": 1, "data": {"selectedText": "豆浆"}}
                }]
              }
            }
            """.trimIndent(),
        )

        assertEquals("选一个吧", MuseChatPresentation.assistantText(row))
        assertTrue(MuseChatPresentation.isPublicAssistant(row))
        val widgets = MuseChatPresentation.parseOptionWidgets(row)
        assertEquals(1, widgets.size)
        with(widgets.single()) {
            assertEquals("widget-1", id)
            assertEquals(listOf("豆浆", "面包"), options)
            assertEquals("早餐吃什么", title)
            assertEquals("豆浆", selectedText)
            assertEquals(1, stateVersion)
            assertNull(pendingSelection)
        }
    }

    @Test
    fun complexOrMalformedWidgetsNeverBecomePlainTextButtons() {
        val actionWidget = JSONObject(
            """{"kind":"option","widget_id":"w1","data":{"options":["打开"],"actions":[{"type":"open_url"}]}}""",
        )
        val duplicateWidget = JSONObject(
            """{"kind":"option","widget_id":"w2","data":{"options":["A","A"]}}""",
        )
        val valid = JSONObject("""{"kind":"option","widget_id":"w3","data":{"options":["好"]}}""")
        val row = JSONObject().put("payload", JSONObject().put("widgets", JSONArray(listOf(actionWidget, duplicateWidget, valid))))

        val widgets = MuseChatPresentation.parseOptionWidgets(row)
        assertEquals(listOf("w3"), widgets.map { it.id })
        assertNull(widgets.single().selectedText)
    }

    @Test
    fun parsesOfficialDeltaPresentationImageAndRejectsUnsafePaths() {
        val row = JSONObject(
            """
            {
              "event_name": "delta.presentation",
              "message_id": "assistant-image-1",
              "role": "assistant",
              "visibility": "public",
              "display_text": "图片已生成",
              "display_text_updated_at_ms": 1798801964261,
              "payload": {
                "id": "widget-image-1",
                "kind": "image",
                "data": {"images": [{
                  "path": "sandbox://workspace/imagine_media/icon-one.webp",
                  "mime": "image/webp",
                  "width": 1600,
                  "height": 1600,
                  "byte_len": 104450,
                  "label": "示例图标",
                  "missing": false
                }]}
              }
            }
            """.trimIndent(),
        )

        val images = MuseChatPresentation.parseImages(row)
        assertEquals(1, images.size)
        with(images.single()) {
            assertEquals("widget-image-1", id)
            assertEquals("workspace/imagine_media/icon-one.webp", remotePath)
            assertEquals("image/webp", mimeType)
            assertEquals(1600, width)
            assertEquals(1600, height)
            assertEquals(104450L, byteLength)
            assertEquals("示例图标", label)
            assertNull(localPath)
        }
        assertEquals(1798801964261L, MuseChatPresentation.eventTimestampMs(row))

        val badPathRow = JSONObject(row.toString()).apply {
            getJSONObject("payload").getJSONObject("data").getJSONArray("images")
                .getJSONObject(0).put("path", "sandbox://workspace/../secret.png")
        }
        assertTrue(MuseChatPresentation.parseImages(badPathRow).isEmpty())
        val missingRow = JSONObject(row.toString()).apply {
            getJSONObject("payload").getJSONObject("data").getJSONArray("images")
                .getJSONObject(0).put("missing", true)
        }
        assertTrue(MuseChatPresentation.parseImages(missingRow).isEmpty())
    }

    @Test
    fun parsesWidgetStateUpdateAndPersistsPendingStateRoundTrip() {
        val updateRow = JSONObject(
            """
            {"event_name":"widget.state_updated","payload":{
              "widget_id":"widget-1","state":{"version":2,"data":{"selectedText":"面包"}}
            }}
            """.trimIndent(),
        )
        val update = MuseChatPresentation.parseWidgetStateUpdate(updateRow)
        assertNotNull(update)
        assertEquals("widget-1", update!!.widgetId)
        assertEquals("面包", update.selectedText)
        assertEquals(2, update.version)

        val original = listOf(
            ChatOptionWidget(
                id = "widget-1",
                options = listOf("豆浆", "面包"),
                title = "早餐吃什么",
                selectedText = "豆浆",
                stateVersion = 1,
            ),
        )
        val encoded = MuseChatPresentation.encodeWidgets(original)
        assertEquals(original, MuseChatPresentation.decodeWidgets(encoded.toString()))

        val images = listOf(
            ChatInboundImage(
                id = "widget-image-1",
                remotePath = "workspace/imagine_media/demo.webp",
                mimeType = "image/webp",
                width = 1600,
                height = 1600,
                byteLength = 104450L,
                label = "示例图标",
                localPath = "/data/user/0/dev.ringagent.app/no_backup/muse_chat_media/demo.webp",
            ),
        )
        val restored = MuseChatPresentation.decodeInboundImages(
            MuseChatPresentation.encodeInboundImages(images).toString(),
        )
        assertEquals(images, restored)
        assertFalse(MuseChatPresentation.decodeInboundImages("not-json").isNotEmpty())
    }

    @Test
    fun parsesOfficialUserImageAttachmentsAndKeepsUnrelatedPlaceholderText() {
        val row = JSONObject(
            """
            {
              "event_name": "message.user",
              "role": "user",
              "payload": {
                "role": "user",
                "display_text": "[image:image/png workspace/user/media_library/image/photo.png]\n看看这张图\n[image:image/png workspace/user/media_library/image/typed.png]",
                "metadata": {
                  "attachments": [{
                    "mime_type": "image/png",
                    "path": "workspace/user/media_library/image/photo.png",
                    "bytes_len": 394948,
                    "width": 1080,
                    "height": 2376,
                    "caption": "截图说明"
                  }],
                  "parts": [
                    {"type": "file_ref", "mime_type": "image/png", "path": "workspace/user/media_library/image/photo.png"},
                    {"type": "text", "text": "看看这张图"}
                  ]
                }
              }
            }
            """.trimIndent(),
        )

        val images = MuseChatPresentation.parseUserImages(row)
        assertEquals(1, images.size)
        with(images.single()) {
            assertEquals("file:workspace/user/media_library/image/photo.png", id)
            assertEquals("workspace/user/media_library/image/photo.png", remotePath)
            assertEquals("image/png", mimeType)
            assertEquals(1080, width)
            assertEquals(2376, height)
            assertEquals(394948L, byteLength)
            assertEquals("截图说明", label)
            assertNull(localPath)
        }
        assertEquals(
            "看看这张图\n[image:image/png workspace/user/media_library/image/typed.png]",
            MuseChatPresentation.userText(row),
        )
    }

    @Test
    fun parsesImageOnlyUserMessageFromPartsAndRejectsUnsafeAttachments() {
        val row = JSONObject(
            """
            {
              "event_name": "message.user",
              "role": "user",
              "payload": {
                "role": "user",
                "display_text": "[image:image/jpeg sandbox://workspace/user/media_library/image/only.jpeg]\n",
                "metadata": {
                  "attachments": [],
                  "parts": [
                    {"type": "file_ref", "mime_type": "image/jpeg", "path": "workspace/user/media_library/image/only.jpeg", "bytes_len": 1200},
                    {"type": "text", "text": ""}
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val images = MuseChatPresentation.parseUserImages(row)
        assertEquals(1, images.size)
        assertEquals("image/jpeg", images.single().mimeType)
        assertEquals(1200L, images.single().byteLength)
        assertEquals("", MuseChatPresentation.userText(row))

        val unsafe = JSONObject(
            """
            {
              "payload": {
                "display_text": "[image:image/png workspace/../secret.png]",
                "metadata": {
                  "attachments": [
                    {"mime_type": "image/png", "path": "workspace/../secret.png"},
                    {"mime_type": "application/pdf", "path": "workspace/user/report.pdf"},
                    {"mime_type": "image/jpeg", "path": "https://example.com/a.jpg"}
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        assertTrue(MuseChatPresentation.parseUserImages(unsafe).isEmpty())
        assertEquals(
            "[image:image/png workspace/../secret.png]",
            MuseChatPresentation.userText(unsafe),
        )

        val textOnly = JSONObject("""{"payload":{"display_text":"  普通消息  ","metadata":{"attachments":[]}}}""")
        assertTrue(MuseChatPresentation.parseUserImages(textOnly).isEmpty())
        assertEquals("普通消息", MuseChatPresentation.userText(textOnly))
    }

    @Test
    fun parsesOfficialAssistantAudioResourcesAndKeepsOptionalDurationAndLabel() {
        val row = JSONObject(
            """
            {
              "event_name": "message.assistant",
              "role": "assistant",
              "resources": [
                {
                  "type": "audio",
                  "mime_type": "audio/mpeg",
                  "path": "sandbox://workspace/generated/podcast-episode.mp3",
                  "byte_len": 1234567,
                  "duration": 13.5,
                  "label": "科技播客示例"
                },
                {
                  "type": "image",
                  "mime_type": "image/png",
                  "path": "sandbox://workspace/generated/cover.png"
                }
              ]
            }
            """.trimIndent(),
        )

        val audios = MuseChatPresentation.parseAudios(row)
        assertEquals(1, audios.size)
        with(audios.single()) {
            assertEquals("audio:workspace/generated/podcast-episode.mp3", id)
            assertEquals("workspace/generated/podcast-episode.mp3", remotePath)
            assertEquals("audio/mpeg", mimeType)
            assertEquals(1234567L, byteLength)
            assertEquals(13500L, durationMs)
            assertEquals("科技播客示例", label)
            assertNull(localPath)
            assertNull(error)
        }
    }

    @Test
    fun parsesGeneratedAudioPresentationVariantsWithoutInventingMetadata() {
        val nested = JSONObject(
            """
            {
              "event_name": "delta.presentation",
              "payload": {
                "id": "voice-widget-1",
                "kind": "generated_audio",
                "data": {
                  "audio": {
                    "path": "workspace/generated/chapter-one.m4a",
                    "content_type": "audio/mp4",
                    "size_bytes": 4567,
                    "duration_ms": 75567,
                    "title": "第一章"
                  }
                }
              }
            }
            """.trimIndent(),
        )
        val nestedAudio = MuseChatPresentation.parseAudios(nested).single()
        assertEquals("audio:workspace/generated/chapter-one.m4a", nestedAudio.id)
        assertEquals("audio/mp4", nestedAudio.mimeType)
        assertEquals(4567L, nestedAudio.byteLength)
        assertEquals(75567L, nestedAudio.durationMs)
        assertEquals("第一章", nestedAudio.label)

        val bareData = JSONObject(
            """
            {
              "event_name": "delta.presentation",
              "payload": {
                "kind": "voice_note",
                "data": {
                  "path": "sandbox://workspace/generated/note.wav",
                  "durationMs": 2500,
                  "bytes_len": 32000
                }
              }
            }
            """.trimIndent(),
        )
        with(MuseChatPresentation.parseAudios(bareData).single()) {
            assertEquals("workspace/generated/note.wav", remotePath)
            assertEquals("audio/wav", mimeType)
            assertEquals(2500L, durationMs)
            assertEquals(32000L, byteLength)
            assertNull(label)
        }

        val barePath = JSONObject(
            """{"event_name":"delta.presentation","payload":{"audio":"workspace/generated/part.opus"}}""",
        )
        with(MuseChatPresentation.parseAudios(barePath).single()) {
            assertEquals("workspace/generated/part.opus", remotePath)
            assertEquals("audio/opus", mimeType)
            assertEquals(0L, durationMs)
            assertEquals(0L, byteLength)
        }
    }

    @Test
    fun rejectsUnsafeOrNonAudioResourcesAndPersistsAudioStateRoundTrip() {
        val row = JSONObject(
            """
            {
              "payload": {
                "resources": [
                  {"type":"audio","mime_type":"audio/mpeg","path":"workspace/../secret.mp3"},
                  {"type":"audio","mime_type":"audio/mpeg","path":"https://example.com/a.mp3"},
                  {"type":"file","mime_type":"application/octet-stream","path":"workspace/generated/a.exe"},
                  {"type":"audio","mime_type":"text/html","path":"workspace/generated/page.mp3"},
                  {"type":"audio","mime_type":"audio/mpeg","path":"workspace/generated/missing.mp3","missing":true},
                  {"type":"audio","mime_type":"audio/mpeg","path":"workspace/generated/ok.mp3","id":"one"},
                  {"type":"audio","mime_type":"audio/mpeg","path":"workspace/generated/ok.mp3","id":"duplicate"}
                ]
              }
            }
            """.trimIndent(),
        )
        val parsed = MuseChatPresentation.parseAudios(row)
        // text/html 不是受支持的音频类型，即使扩展名伪装成 mp3 也不接收。
        assertEquals(listOf("audio:one"), parsed.map { it.id })

        val stored = listOf(
            ChatInboundAudio(
                id = "audio:voice-widget-1",
                remotePath = "workspace/generated/chapter-one.mp3",
                mimeType = "audio/mpeg",
                byteLength = 4567L,
                durationMs = 75567L,
                label = "第一章",
                localPath = "/data/user/0/dev.ringagent.app/no_backup/muse_generated_audio/abc.mp3",
                error = "读取失败",
            ),
        )
        val restored = MuseChatPresentation.decodeInboundAudios(
            MuseChatPresentation.encodeInboundAudios(stored).toString(),
        )
        assertEquals(stored, restored)
        assertTrue(MuseChatPresentation.decodeInboundAudios("not-json").isEmpty())
    }

    @Test
    fun audioCaptionDuplicatesOfficialLabelButKeepsAdditionalExplanation() {
        val official = ChatInboundAudio(
            id = "audio:voice-1",
            remotePath = "workspace/generated/voice.mp3",
            mimeType = "audio/mpeg",
            label = "Voice message",
        )
        // 真机上官方把相同的通用标题同时放进正文与资源 label，只保留音频卡片上的那一份。
        assertEquals("", MuseChatPresentation.visibleAssistantCaption("Voice message", listOf(official)))
        assertEquals("", MuseChatPresentation.visibleAssistantCaption("  voice message.  ", listOf(official)))
        assertEquals("", MuseChatPresentation.visibleAssistantCaption("语音消息", listOf(official)))
        // “Voice message” 只是控件类型占位，不是语音内容或用户想看的标题，卡片内也不再重复。
        assertNull(MuseChatPresentation.visibleAudioLabel(official))

        val chineseLabel = official.copy(label = "第一章")
        assertEquals("第一章", MuseChatPresentation.visibleAudioLabel(chineseLabel))
        assertEquals("", MuseChatPresentation.visibleAssistantCaption("第一章", listOf(chineseLabel)))
        assertEquals(
            "第一章\n这里还有补充说明",
            MuseChatPresentation.visibleAssistantCaption("第一章\n这里还有补充说明", listOf(chineseLabel)),
        )

        // 没有官方附件时属于旧版/普通文本，不能吞掉用户本来应看到的正文。
        assertEquals("Voice message", MuseChatPresentation.visibleAssistantCaption("Voice message", emptyList()))
    }

    @Test
    fun eventTimestampPrefersOccurredAtOverLaterDisplayUpdateAndHandlesFormats() {
        val editedLater = JSONObject(
            """
            {
              "occurred_at_ms": 1798801000000,
              "payload": {
                "display_text_updated_at_ms": 1798809999000
              }
            }
            """.trimIndent(),
        )
        assertEquals(1798801000000L, MuseChatPresentation.eventTimestampMsOrNull(editedLater))

        val secondsTs = JSONObject("""{"created_at_ms": 1798801000}""")
        assertEquals(1798801000000L, MuseChatPresentation.eventTimestampMsOrNull(secondsTs))

        val isoTs = JSONObject("""{"created_at": "2027-01-02T06:00:00Z"}""")
        assertEquals(1798869600000L, MuseChatPresentation.eventTimestampMsOrNull(isoTs))

        val missingTs = JSONObject("""{"event_name": "message.assistant"}""")
        assertNull(MuseChatPresentation.eventTimestampMsOrNull(missingTs))
    }

    @Test
    fun parsesRealtimeUserImageMarkerWhenMetadataAttachmentsOmitted() {
        val liveEchoWithoutMetadata = JSONObject(
            """
            {
              "event_name": "message.user",
              "role": "user",
              "message_id": "user-msg-live-1",
              "payload": {
                "role": "user",
                "display_text": "视频通话中拍了一张照片给你看\n[image:image/jpeg workspace/user/media_library/image/call_img_1700000000000.jpg]"
              }
            }
            """.trimIndent(),
        )
        val images = MuseChatPresentation.parseUserImages(liveEchoWithoutMetadata)
        assertEquals(1, images.size)
        assertEquals(
            "workspace/user/media_library/image/call_img_1700000000000.jpg",
            images.single().remotePath,
        )
        assertEquals("image/jpeg", images.single().mimeType)
        assertEquals("视频通话中拍了一张照片给你看", MuseChatPresentation.userText(liveEchoWithoutMetadata))
    }
}
