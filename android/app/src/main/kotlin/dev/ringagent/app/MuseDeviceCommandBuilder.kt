// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import android.util.Log
import dev.ringagent.app.control.PhoneControlCommandBuilder
import jp.nuits.muse.protocol.Command
import jp.nuits.muse.protocol.JsonType
import jp.nuits.muse.protocol.LinkSession
import jp.nuits.muse.protocol.Parameter
import org.json.JSONObject
import java.io.File

/**
 * Nexus 全量官方协议工具指令构造器（从 [MuseGadgetController.kt] 拆离）。
 *
 * 与 [PhoneControlCommandBuilder] 协同工作，将 17 项核心/管家工具与 6 项 6B 手机操控工具
 * 按当前授权集合统一过滤后注册至云端 Muse 官方控制通道。
 */
internal object MuseDeviceCommandBuilder {

    private const val TAG = "MuseGadgetCtrl"

    fun buildCommands(
        appContext: Context,
        link: LinkSession,
        butlerSkills: ButlerSkillExecutor,
        enabledToolIds: Set<String>,
        fallbackCallerName: () -> String,
        nextTransferId: () -> String,
        onIncomingRing: (callerName: String, mode: String, greetingText: String) -> Unit,
        onIncomingFile: (IncomingFileRequest) -> String,
        executeGuardedTool: suspend (toolId: String, block: suspend () -> JSONObject) -> JSONObject,
    ): List<Command> {
        fun sdkDescription(toolId: String): String {
            val base = MuseToolCatalog.tools.first { it.id == toolId }.sdkDescription
            if (toolId != "nexus.status") return base
            val allowed = DeviceStatusPermissions.allowed.value
            return if (allowed.isEmpty()) {
                "$base Currently the user has not authorized any status field; the tool returns not_authorized with 未获得任何设备状态授权."
            } else {
                "$base Currently authorized fields only: ${allowed.joinToString(", ") { it.key }}. Never claim values for other fields."
            }
        }

        val ringCmd = Command(
            name = "nexus.ring",
            description = sdkDescription("nexus.ring"),
            optional = mapOf(
                "caller_name" to Parameter(JsonType.STRING, "Caller display name"),
                "mode" to Parameter(JsonType.STRING, "Call mode: normal or alarm_wakeup"),
                "greeting_text" to Parameter(JsonType.STRING, "Reason or greeting displayed on incoming screen"),
            ),
        ) { args ->
            executeGuardedTool("nexus.ring") {
                val fallbackName = fallbackCallerName().ifBlank { "Muse" }
                val caller = args.optString("caller_name", fallbackName).ifBlank { fallbackName }
                val mode = args.optString("mode", "normal").ifBlank { "normal" }
                val greeting = args.optString("greeting_text", "")
                onIncomingRing(caller, mode, greeting)
                JSONObject().put("status", "ringing")
            }
        }

        val sendVoiceCmd = Command(
            name = "nexus.send_voice",
            description = sdkDescription("nexus.send_voice"),
            optional = mapOf(
                "text" to Parameter(JsonType.STRING, "Transcript for the audio already supplied in audio_base64"),
                "audio_base64" to Parameter(JsonType.STRING, "Base64 MP3/WAV/M4A audio bytes explicitly supplied by the caller"),
            ),
        ) { args ->
            executeGuardedTool("nexus.send_voice") {
                val text = args.optString("text", "").trim()
                val b64 = args.optString("audio_base64", "").trim()
                val bytes = if (b64.isNotBlank()) {
                    runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                } else {
                    null
                }
                if (bytes == null || bytes.isEmpty()) {
                    JSONObject()
                        .put("status", "error")
                        .put("error", "audio_required")
                        .put(
                            "message",
                            "No audio data was supplied. This tool does not convert text to speech, does not fetch audio by message_id, and must not be used to pre-mark a future reply. For a spoken reply, use Muse's native voice mode directly; Nexus renders official audio attachments automatically.",
                        )
                } else {
                    val id = "mv_${System.currentTimeMillis()}"
                    val file = File(File(appContext.cacheDir, "tts"), "$id.mp3").apply {
                        parentFile?.mkdirs()
                        writeBytes(bytes)
                    }
                    val dur = ChatVoicePlayer.readAudioDurationSec(file)
                    RingChatAndFeedStore.appendMessage(
                        ChatUiMessage(
                            id = id,
                            role = ChatRole.ASSISTANT,
                            text = text.ifBlank { "语音消息" },
                            voiceDurationSec = dur,
                            ttsAudioPath = file.absolutePath,
                            isVoiceMessage = true,
                        ),
                    )
                    JSONObject().put("status", "voice_bubble_delivered").put("duration_sec", dur)
                }
            }
        }

        val statusCmd = Command(
            name = "nexus.status",
            description = sdkDescription("nexus.status"),
        ) {
            executeGuardedTool("nexus.status") {
                butlerSkills.readDeviceStatus()
            }
        }

        val alertCmd = Command(
            name = "nexus.alert",
            description = sdkDescription("nexus.alert"),
            required = mapOf(
                "title" to Parameter(JsonType.STRING, "Short alert title"),
                "message" to Parameter(JsonType.STRING, "Alert message text"),
            ),
            optional = mapOf(
                "accent" to Parameter(JsonType.STRING, "Color accent: sky, emerald, amber, or rose"),
                "duration_sec" to Parameter(JsonType.INTEGER, "Display duration in seconds (3..15)"),
            ),
        ) { args ->
            executeGuardedTool("nexus.alert") {
                butlerSkills.showDynamicAlert(
                    title = args.optString("title", "Muse 提醒"),
                    message = args.optString("message", ""),
                    accent = args.optString("accent", "sky"),
                    durationSec = args.optInt("duration_sec", 6),
                )
            }
        }

        val setAlarmCmd = Command(
            name = "nexus.set_alarm",
            description = sdkDescription("nexus.set_alarm"),
            required = mapOf(
                "hour" to Parameter(JsonType.INTEGER, "Hour in 24h format (0..23)"),
                "minute" to Parameter(JsonType.INTEGER, "Minute (0..59)"),
            ),
            optional = mapOf(
                "message" to Parameter(JsonType.STRING, "Alarm label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_alarm") {
                butlerSkills.setSystemAlarm(
                    hour = args.optInt("hour", -1),
                    minute = args.optInt("minute", -1),
                    message = args.optString("message", "Muse 提醒闹钟"),
                )
            }
        }

        val openAppCmd = Command(
            name = "nexus.open_app",
            description = sdkDescription("nexus.open_app"),
            required = mapOf(
                "app" to Parameter(JsonType.STRING, "App name (e.g. 微信, 网易云音乐) or Android package name"),
            ),
        ) { args ->
            executeGuardedTool("nexus.open_app") {
                butlerSkills.openInstalledApp(args.optString("app", ""))
            }
        }

        val clipboardCmd = Command(
            name = "nexus.set_clipboard",
            description = sdkDescription("nexus.set_clipboard"),
            required = mapOf(
                "text" to Parameter(JsonType.STRING, "Text to copy into clipboard"),
            ),
            optional = mapOf(
                "label" to Parameter(JsonType.STRING, "Clipboard label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_clipboard") {
                butlerSkills.setClipboardText(
                    text = args.optString("text", ""),
                    label = args.optString("label", "Nexus"),
                )
            }
        }

        val sendFileCmd = Command(
            name = "nexus.send_file",
            description = sdkDescription("nexus.send_file"),
            required = mapOf(
                "file_name" to Parameter(JsonType.STRING, "Filename with extension"),
            ),
            optional = mapOf(
                "url" to Parameter(JsonType.STRING, "Direct HTTPS download URL"),
                "content_base64" to Parameter(JsonType.STRING, "Inline Base64 content for small files/images"),
                "mime_type" to Parameter(JsonType.STRING, "MIME type such as image/png or application/pdf"),
                "size_bytes" to Parameter(JsonType.INTEGER, "File size in bytes"),
                "caption" to Parameter(JsonType.STRING, "Short note displayed on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.send_file") {
                val transferId = nextTransferId()
                val req = IncomingFileRequest(
                    transferId = transferId,
                    fileName = args.optString("file_name", "").trim(),
                    mimeType = args.optString("mime_type", "application/octet-stream").ifBlank { "application/octet-stream" },
                    sizeBytes = args.optLong("size_bytes", 0L).coerceAtLeast(0L),
                    url = args.optString("url", "").trim().ifBlank { null },
                    contentBase64 = args.optString("content_base64", "").trim().ifBlank { null },
                    caption = args.optString("caption", "").trim().ifBlank { null },
                )
                val outcome = onIncomingFile(req)
                JSONObject()
                    .put("status", outcome)
                    .put("transfer_id", transferId)
                    .put("file_name", req.fileName)
            }
        }

        val soundPlayCmd = MuseSoundPlayerBridge.buildCommand(appContext, link)

        val vibrateCmd = Command(
            name = "nexus.vibrate",
            description = sdkDescription("nexus.vibrate"),
            optional = mapOf(
                "pattern" to Parameter(JsonType.STRING, "Vibration pattern: tap, double, urgent, or find_phone"),
                "message" to Parameter(JsonType.STRING, "Optional short note displayed on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.vibrate") {
                butlerSkills.vibratePhone(
                    pattern = args.optString("pattern", "double"),
                    message = args.optString("message", ""),
                )
            }
        }

        val setTimerCmd = Command(
            name = "nexus.set_timer",
            description = sdkDescription("nexus.set_timer"),
            required = mapOf(
                "seconds" to Parameter(JsonType.INTEGER, "Countdown duration in seconds (1..86400)"),
            ),
            optional = mapOf(
                "message" to Parameter(JsonType.STRING, "Timer label"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_timer") {
                butlerSkills.setSystemTimer(
                    seconds = args.optInt("seconds", -1),
                    message = args.optString("message", "Muse 倒计时"),
                )
            }
        }

        val flashlightCmd = Command(
            name = "nexus.flashlight",
            description = sdkDescription("nexus.flashlight"),
            required = mapOf(
                "action" to Parameter(JsonType.STRING, "Flashlight action: on, off, toggle, or blink"),
            ),
        ) { args ->
            executeGuardedTool("nexus.flashlight") {
                butlerSkills.controlFlashlight(args.optString("action", ""))
            }
        }

        val mediaControlCmd = Command(
            name = "nexus.media_control",
            description = sdkDescription("nexus.media_control"),
            required = mapOf(
                "action" to Parameter(JsonType.STRING, "Media control action: play_pause, play, pause, next, or previous"),
            ),
        ) { args ->
            executeGuardedTool("nexus.media_control") {
                butlerSkills.controlMediaPlayback(args.optString("action", ""))
            }
        }

        val setVolumeCmd = Command(
            name = "nexus.set_volume",
            description = sdkDescription("nexus.set_volume"),
            optional = mapOf(
                "level_percent" to Parameter(JsonType.INTEGER, "Target media volume percent (0..100)"),
                "delta_percent" to Parameter(JsonType.INTEGER, "Relative volume change percent (-100..100)"),
                "mute" to Parameter(JsonType.BOOLEAN, "True to mute media volume, false to restore audible level"),
            ),
        ) { args ->
            executeGuardedTool("nexus.set_volume") {
                val level = if (args.has("level_percent") && !args.isNull("level_percent")) args.optInt("level_percent") else null
                val delta = if (args.has("delta_percent") && !args.isNull("delta_percent")) args.optInt("delta_percent") else null
                val mute = if (args.has("mute") && !args.isNull("mute")) args.optBoolean("mute") else null
                butlerSkills.adjustMediaVolume(levelPercent = level, deltaPercent = delta, mute = mute)
            }
        }

        val createEventCmd = Command(
            name = "nexus.create_event",
            description = sdkDescription("nexus.create_event"),
            required = mapOf(
                "title" to Parameter(JsonType.STRING, "Calendar event title"),
                "start_time" to Parameter(JsonType.STRING, "Start time in YYYY-MM-DD HH:mm or ISO-8601 format"),
            ),
            optional = mapOf(
                "duration_minutes" to Parameter(JsonType.INTEGER, "Duration in minutes (5..1440, default 60)"),
                "location" to Parameter(JsonType.STRING, "Optional event location"),
                "description" to Parameter(JsonType.STRING, "Optional event notes"),
            ),
        ) { args ->
            executeGuardedTool("nexus.create_event") {
                val dur = if (args.has("duration_minutes") && !args.isNull("duration_minutes")) {
                    args.optInt("duration_minutes")
                } else {
                    null
                }
                butlerSkills.createCalendarEventDraft(
                    title = args.optString("title", ""),
                    startTime = args.optString("start_time", ""),
                    durationMinutes = dur,
                    location = args.optString("location", ""),
                    description = args.optString("description", ""),
                )
            }
        }

        val openUrlCmd = Command(
            name = "nexus.open_url",
            description = sdkDescription("nexus.open_url"),
            required = mapOf(
                "url" to Parameter(JsonType.STRING, "Validated public https:// URL"),
            ),
            optional = mapOf(
                "title" to Parameter(JsonType.STRING, "Optional short label shown on Dynamic Island"),
            ),
        ) { args ->
            executeGuardedTool("nexus.open_url") {
                butlerSkills.openSafeHttpsUrl(
                    url = args.optString("url", ""),
                    title = args.optString("title", ""),
                )
            }
        }

        val navigateCmd = Command(
            name = "nexus.navigate",
            description = sdkDescription("nexus.navigate"),
            optional = mapOf(
                "destination" to Parameter(JsonType.STRING, "Destination name or address"),
                "latitude" to Parameter(JsonType.NUMBER, "Target latitude (-90..90)"),
                "longitude" to Parameter(JsonType.NUMBER, "Target longitude (-180..180)"),
            ),
        ) { args ->
            executeGuardedTool("nexus.navigate") {
                val lat = if (args.has("latitude") && !args.isNull("latitude")) args.optDouble("latitude", Double.NaN).takeIf { it.isFinite() } else null
                val lng = if (args.has("longitude") && !args.isNull("longitude")) args.optDouble("longitude", Double.NaN).takeIf { it.isFinite() } else null
                butlerSkills.openMapNavigation(
                    destination = args.optString("destination", ""),
                    latitude = lat,
                    longitude = lng,
                )
            }
        }

        val allCommands = listOf(
            ringCmd,
            sendVoiceCmd,
            statusCmd,
            alertCmd,
            setAlarmCmd,
            openAppCmd,
            clipboardCmd,
            sendFileCmd,
            soundPlayCmd,
            vibrateCmd,
            setTimerCmd,
            flashlightCmd,
            mediaControlCmd,
            setVolumeCmd,
            createEventCmd,
            openUrlCmd,
            navigateCmd,
        ) + PhoneControlCommandBuilder.buildCommands(
            appContext = appContext,
            sdkDescription = ::sdkDescription,
            executeGuardedTool = executeGuardedTool,
        )
        val filtered = allCommands.filter { it.name in enabledToolIds }
        Log.i(TAG, "[ToolSync] registering ${filtered.size}/${allCommands.size} commands: ${filtered.joinToString { it.name }}")
        return filtered
    }
}
