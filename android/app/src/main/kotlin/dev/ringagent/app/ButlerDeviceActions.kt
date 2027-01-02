// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.util.Log
import android.view.KeyEvent
import dev.ringagent.app.island.IslandAlertKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 阶段 6A 新增手机原生设备动作执行器（全部零 Root、受工具隐私授权中心双重硬拦截）。
 *
 * 拆分自 [ButlerSkillExecutor]，避免主执行器演变为上帝文件：
 * - `nexus.vibrate`：多波形震动反馈与找手机节奏；
 * - `nexus.set_timer`：系统原生倒计时；
 * - `nexus.flashlight`：免相机权限控制闪光灯手电筒；
 * - `nexus.media_control`：标准媒体按键播放/暂停/切歌；
 * - `nexus.set_volume`：可视化媒体音量调节（带系统音量条提示）；
 * - `nexus.create_event`：预填系统日历确认页（不读取已有日历）；
 * - `nexus.open_url`：经严格校验后由系统默认浏览器打开 HTTPS 网页；
 * - `nexus.navigate`：标准 `geo:` 协议拉起手机已装地图应用。
 */
class ButlerDeviceActions(
    context: Context,
    private val isToolAuthorized: (String) -> Boolean,
) {

    private val appContext = context.applicationContext
    private val torchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val torchCurrentlyOn = AtomicBoolean(false)

    private fun checkAuthorizedOrDeny(toolId: String): JSONObject? {
        if (isToolAuthorized(toolId)) return null
        Log.w(TAG, "[ToolGate] blocked direct execution of disabled tool=$toolId")
        return MuseToolPermissionPolicy.buildDisabledPayload(toolId)
    }

    /** 触发预设波形震动反馈（支持轻敲、双震、紧急三连震、找手机节奏）。 */
    fun vibratePhone(patternRaw: String, message: String): JSONObject {
        checkAuthorizedOrDeny("nexus.vibrate")?.let { return it }
        val pattern = VibratePattern.parse(patternRaw)
        val vibrator = resolveVibrator()
            ?: return JSONObject().put("status", "unsupported").put("error", "设备无震动马达")
        if (!vibrator.hasVibrator()) {
            return JSONObject().put("status", "unsupported").put("error", "设备不支持震动")
        }
        return runCatching {
            val effect = if (vibrator.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(pattern.timingsMs, pattern.amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(pattern.timingsMs, -1)
            }
            vibrator.vibrate(effect)
            val note = message.trim()
            if (note.isNotEmpty()) {
                DynamicIslandController.showAlert(
                    title = "震动提醒 · ${pattern.label}",
                    message = note.take(80),
                    kind = IslandAlertKind.REMINDER,
                    accentHex = 0xFF38BDF8L,
                    sourceLabel = "震动反馈",
                    durationMs = 4_000L,
                )
            }
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已触发手机震动（${pattern.label}）",
                detail = note.ifBlank { "波形：${pattern.wireValue}" },
                accentHex = 0xFF38BDF8L,
            )
            JSONObject()
                .put("status", "vibrated")
                .put("pattern", pattern.wireValue)
        }.getOrElse { err ->
            Log.e(TAG, "vibratePhone failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "触发震动失败")
        }
    }

    /** 调用系统原生时钟设定真实倒计时（零敏感权限）。 */
    fun setSystemTimer(seconds: Int, message: String): JSONObject {
        checkAuthorizedOrDeny("nexus.set_timer")?.let { return it }
        val durationLabel = ButlerDeviceActionPolicy.formatTimerDuration(seconds)
            ?: return JSONObject()
                .put("status", "invalid_params")
                .put("error", "seconds 必须为 ${ButlerDeviceActionPolicy.MIN_TIMER_SECONDS}..${ButlerDeviceActionPolicy.MAX_TIMER_SECONDS} 之间的整数")

        val label = message.trim().ifBlank { "Muse 倒计时" }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            DynamicIslandController.showAlert(
                title = "已启动倒计时 $durationLabel",
                message = label,
                kind = IslandAlertKind.ALARM,
                accentHex = 0xFF34D399L,
                sourceLabel = "系统倒计时",
                durationMs = 4_500L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已设系统倒计时（$durationLabel）",
                detail = label,
                accentHex = 0xFF34D399L,
            )
            JSONObject()
                .put("status", "timer_started")
                .put("seconds", seconds)
                .put("duration_label", durationLabel)
                .put("message", label)
        }.getOrElse { err ->
            Log.e(TAG, "setSystemTimer failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "无法调用系统倒计时")
        }
    }

    /** 控制设备后置闪光灯手电筒（Android 6+ 无需申请 CAMERA 权限）。 */
    fun controlFlashlight(actionRaw: String): JSONObject {
        checkAuthorizedOrDeny("nexus.flashlight")?.let { return it }
        val action = FlashlightAction.parse(actionRaw)
            ?: return JSONObject()
                .put("status", "invalid_params")
                .put("error", "action 必须为 on / off / toggle / blink")

        val cameraManager = appContext.getSystemService(CameraManager::class.java)
            ?: return JSONObject().put("status", "unsupported").put("error", "无法访问相机服务")
        val cameraId = findFlashCameraId(cameraManager)
            ?: return JSONObject().put("status", "unsupported").put("error", "当前设备未检测到可用闪光灯")

        return runCatching {
            when (action) {
                FlashlightAction.ON -> {
                    cameraManager.setTorchMode(cameraId, true)
                    torchCurrentlyOn.set(true)
                }
                FlashlightAction.OFF -> {
                    cameraManager.setTorchMode(cameraId, false)
                    torchCurrentlyOn.set(false)
                }
                FlashlightAction.TOGGLE -> {
                    val next = !torchCurrentlyOn.get()
                    cameraManager.setTorchMode(cameraId, next)
                    torchCurrentlyOn.set(next)
                }
                FlashlightAction.BLINK -> {
                    torchScope.launch {
                        runCatching {
                            repeat(3) {
                                cameraManager.setTorchMode(cameraId, true)
                                delay(220L)
                                cameraManager.setTorchMode(cameraId, false)
                                delay(180L)
                            }
                            torchCurrentlyOn.set(false)
                        }.onFailure { err ->
                            Log.w(TAG, "flashlight blink failed: ${err.message}")
                        }
                    }
                }
            }
            val finalState = if (action == FlashlightAction.BLINK) "blinking" else if (torchCurrentlyOn.get()) "on" else "off"
            DynamicIslandController.showAlert(
                title = "手电筒：${action.label}",
                message = when (finalState) {
                    "on" -> "已打开后置手电筒"
                    "off" -> "已关闭手电筒"
                    else -> "已闪烁提示 3 次"
                },
                kind = IslandAlertKind.REMINDER,
                accentHex = 0xFFFBBF24L,
                sourceLabel = "手电筒",
                durationMs = 3_000L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "手电筒${action.label}",
                detail = "当前状态：$finalState",
                accentHex = 0xFFFBBF24L,
            )
            JSONObject()
                .put("status", "ok")
                .put("action", action.wireValue)
                .put("torch_state", finalState)
        }.getOrElse { err ->
            Log.e(TAG, "controlFlashlight failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "手电筒控制失败（可能正在被相机占用）")
        }
    }

    /** 发送标准系统媒体控制键（播放/暂停/切歌），不读取任何播放器歌名或页面内容。 */
    fun controlMediaPlayback(actionRaw: String): JSONObject {
        checkAuthorizedOrDeny("nexus.media_control")?.let { return it }
        val action = MediaControlAction.parse(actionRaw)
            ?: return JSONObject()
                .put("status", "invalid_params")
                .put("error", "action 必须为 play_pause / play / pause / next / previous")

        val audioManager = appContext.getSystemService(AudioManager::class.java)
            ?: return JSONObject().put("status", "unsupported").put("error", "无法访问音频服务")

        val keyCode = when (action) {
            MediaControlAction.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MediaControlAction.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaControlAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaControlAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaControlAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }

        return runCatching {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0))
            DynamicIslandController.showAlert(
                title = "媒体控制：${action.label}",
                message = "已向当前活跃播放器发送媒体按键指令",
                kind = IslandAlertKind.REMINDER,
                accentHex = 0xFF38BDF8L,
                sourceLabel = "媒体控制",
                durationMs = 2_800L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "媒体控制：${action.label}",
                detail = "指令：${action.wireValue}",
                accentHex = 0xFF38BDF8L,
            )
            JSONObject()
                .put("status", "dispatched")
                .put("action", action.wireValue)
        }.getOrElse { err ->
            Log.e(TAG, "controlMediaPlayback failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "发送媒体控制键失败")
        }
    }

    /** 调节媒体音量（始终带 FLAG_SHOW_UI 展示系统音量条，保持操作可见）。 */
    fun adjustMediaVolume(
        levelPercent: Int?,
        deltaPercent: Int?,
        mute: Boolean?,
    ): JSONObject {
        checkAuthorizedOrDeny("nexus.set_volume")?.let { return it }
        val audioManager = appContext.getSystemService(AudioManager::class.java)
            ?: return JSONObject().put("status", "unsupported").put("error", "无法访问音频服务")

        val maxIdx = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val curIdx = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val computed = ButlerDeviceActionPolicy.computeTargetVolume(
            currentIndex = curIdx,
            maxIndex = maxIdx,
            levelPercent = levelPercent,
            deltaPercent = deltaPercent,
            mute = mute,
        ) ?: return JSONObject()
            .put("status", "invalid_params")
            .put("error", "请至少提供 level_percent (0..100)、delta_percent (-100..100) 或 mute 之一")

        return runCatching {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                computed.targetIndex,
                AudioManager.FLAG_SHOW_UI,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已调节媒体音量至 ${computed.resultingPercent}%",
                detail = "档位 ${computed.targetIndex} / $maxIdx",
                accentHex = 0xFF38BDF8L,
            )
            JSONObject()
                .put("status", "updated")
                .put("volume_percent", computed.resultingPercent)
                .put("volume_index", computed.targetIndex)
                .put("max_index", maxIdx)
        }.getOrElse { err ->
            Log.e(TAG, "adjustMediaVolume failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "调节音量失败")
        }
    }

    /** 预填系统日历日程草稿页，由用户目视核对后亲自点击保存（零日历读取权限）。 */
    fun createCalendarEventDraft(
        title: String,
        startTimeRaw: String,
        durationMinutes: Int?,
        location: String,
        description: String,
    ): JSONObject {
        checkAuthorizedOrDeny("nexus.create_event")?.let { return it }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            return JSONObject().put("status", "invalid_params").put("error", "title 不能为空")
        }
        val range = ButlerDeviceActionPolicy.parseCalendarRange(startTimeRaw, durationMinutes)
            ?: return JSONObject()
                .put("status", "invalid_params")
                .put("error", "start_time 格式无效，请使用 YYYY-MM-DD HH:mm 或 ISO-8601 格式")

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, cleanTitle)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, range.startMs)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, range.endMs)
            if (location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, location.trim())
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description.trim())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            DynamicIslandController.showAlert(
                title = "已预填系统日程",
                message = "$cleanTitle（请核对后点保存）",
                kind = IslandAlertKind.REMINDER,
                accentHex = 0xFF34D399L,
                sourceLabel = "系统日历",
                durationMs = 4_500L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已唤起日程确认：$cleanTitle",
                detail = "开始时间：$startTimeRaw · 时长 ${range.durationMinutes} 分钟",
                accentHex = 0xFF34D399L,
            )
            JSONObject()
                .put("status", "draft_opened")
                .put("title", cleanTitle)
                .put("start_ms", range.startMs)
                .put("end_ms", range.endMs)
        }.getOrElse { err ->
            Log.e(TAG, "createCalendarEventDraft failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "未找到可用的系统日历应用")
        }
    }

    /** 校验安全 HTTPS 链接后交由手机默认浏览器打开。 */
    fun openSafeHttpsUrl(urlRaw: String, title: String): JSONObject {
        checkAuthorizedOrDeny("nexus.open_url")?.let { return it }
        val validated = ButlerDeviceActionPolicy.validateSafeHttpsUrl(urlRaw)
            ?: return JSONObject()
                .put("status", "invalid_url")
                .put("error", "仅支持公网合法的 https:// 链接，已拒绝非安全协议或本地/私网地址")

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(validated.normalizedUrl)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            val label = title.trim().ifBlank { validated.host }
            DynamicIslandController.showAlert(
                title = "正在打开网页",
                message = label.take(60),
                kind = IslandAlertKind.OPEN_APP,
                accentHex = 0xFF38BDF8L,
                sourceLabel = "浏览器",
                durationMs = 3_500L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已打开网页：$label",
                detail = validated.normalizedUrl.take(120),
                accentHex = 0xFF38BDF8L,
            )
            JSONObject()
                .put("status", "opened")
                .put("host", validated.host)
                .put("url", validated.normalizedUrl)
        }.getOrElse { err ->
            Log.e(TAG, "openSafeHttpsUrl failed: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "无法调用系统浏览器打开链接")
        }
    }

    /** 通过 Android 标准 `geo:` 协议唤起手机已安装的地图应用准备导航（不绑定特定地图厂商）。 */
    fun openMapNavigation(destination: String, latitude: Double?, longitude: Double?): JSONObject {
        checkAuthorizedOrDeny("nexus.navigate")?.let { return it }
        val nav = ButlerDeviceActionPolicy.buildGeoNavigationUri(destination, latitude, longitude)
            ?: return JSONObject()
                .put("status", "invalid_params")
                .put("error", "请提供 destination 目的地名称或有效的 latitude/longitude 坐标")

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(nav.geoUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            DynamicIslandController.showAlert(
                title = "正在打开地图导航",
                message = nav.displayLabel,
                kind = IslandAlertKind.OPEN_APP,
                accentHex = 0xFF34D399L,
                sourceLabel = "地图导航",
                durationMs = 4_000L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已唤起地图导航：${nav.displayLabel}",
                detail = nav.geoUri,
                accentHex = 0xFF34D399L,
            )
            JSONObject()
                .put("status", "opened")
                .put("destination", nav.displayLabel)
                .put("geo_uri", nav.geoUri)
        }.getOrElse { err ->
            Log.e(TAG, "openMapNavigation failed: ${err.message}", err)
            JSONObject().put("status", "no_map_app").put("error", err.message ?: "手机未安装可处理地图导航的应用")
        }
    }

    private fun resolveVibrator(): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    private fun findFlashCameraId(cm: CameraManager): String? = runCatching {
        var fallbackId: String? = null
        for (id in cm.cameraIdList) {
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (!hasFlash) continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) return id
            if (fallbackId == null) fallbackId = id
        }
        fallbackId
    }.getOrNull()

    companion object {
        private const val TAG = "ButlerDeviceActions"
    }
}
