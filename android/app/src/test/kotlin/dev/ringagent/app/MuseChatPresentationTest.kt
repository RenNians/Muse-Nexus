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
}
