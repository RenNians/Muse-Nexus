package dev.ringagent.app

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import android.util.Log
import dev.ringagent.app.island.IslandAlertKind
import org.json.JSONObject

/**
 * Nexus 原生手机生活管家技能执行器（由云端 Muse 通过官方 `device.skills` 直接调用）。
 *
 * 所有能力默认零 Root 即可运行：
 * - `nexus.status`：实时电量、充电、网络、亮屏/锁屏状态；
 * - `nexus.alert`：在手机顶部灵动岛弹出高优先级提醒胶囊；
 * - `nexus.set_alarm`：调用系统闹钟设置真实闹钟；
 * - `nexus.open_app`：按中文别名或包名启动已安装应用；
 * - `nexus.set_clipboard`：将文本直接写入手机剪贴板并弹灵动岛提示。
 */
class ButlerSkillExecutor(
    context: Context,
    private val isToolAuthorized: (String) -> Boolean = { toolId ->
        MuseToolPermissionsStore.isEnabled(context.applicationContext, toolId)
    },
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deviceActions = ButlerDeviceActions(appContext, isToolAuthorized)

    /** 执行层二次硬拦截：工具未授权时立刻返回标准拒绝结构，拒绝任何绕过调用。 */
    private fun checkAuthorizedOrDeny(toolId: String): JSONObject? {
        if (isToolAuthorized(toolId)) return null
        Log.w(TAG, "[ToolGate] blocked direct execution of disabled tool=$toolId")
        return MuseToolPermissionPolicy.buildDisabledPayload(toolId)
    }

    private val appAliases: Map<String, String> = mapOf(
        "微信" to "com.tencent.mm",
        "wechat" to "com.tencent.mm",
        "qq" to "com.tencent.mobileqq",
        "支付宝" to "com.eg.android.AlipayGphone",
        "alipay" to "com.eg.android.AlipayGphone",
        "网易云" to "com.netease.cloudmusic",
        "网易云音乐" to "com.netease.cloudmusic",
        "qq音乐" to "com.tencent.qqmusic",
        "哔哩哔哩" to "tv.danmaku.bili",
        "b站" to "tv.danmaku.bili",
        "bilibili" to "tv.danmaku.bili",
        "抖音" to "com.ss.android.ugc.aweme",
        "小红书" to "com.xingin.xhs",
        "淘宝" to "com.taobao.taobao",
        "京东" to "com.jingdong.app.mall",
        "高德" to "com.autonavi.minimap",
        "高德地图" to "com.autonavi.minimap",
        "美团" to "com.sankuai.meituan",
        "饿了么" to "me.ele",
        "菜鸟" to "com.cainiao.wireless",
        "设置" to "com.android.settings",
        "浏览器" to "com.android.chrome",
        "chrome" to "com.android.chrome",
    )

    /** 读取手机状态；只返回用户在「手机状态授权」中明确允许的字段，未授权字段完全省略。 */
    fun readDeviceStatus(): JSONObject {
        checkAuthorizedOrDeny("nexus.status")?.let { return it }
        val filtered = DeviceStatusPermissions.filteredJson(appContext)
        if (filtered.length() == 0) {
            return JSONObject().put("status", "not_authorized").put("message", "未获得任何设备状态授权")
        }
        return filtered.put("status", "ok")
    }

    /** 在顶部灵动岛展示一条自定义提醒卡片。 */
    fun showDynamicAlert(title: String, message: String, accent: String, durationSec: Int): JSONObject {
        checkAuthorizedOrDeny("nexus.alert")?.let { return it }
        val hex = when (accent.lowercase()) {
            "emerald", "green", "success" -> 0xFF34D399L
            "amber", "yellow", "warn" -> 0xFFFBBF24L
            "rose", "red", "urgent" -> 0xFFFB7185L
            else -> 0xFF38BDF8L
        }
        val clampedMs = durationSec.coerceIn(3, 15) * 1000L
        DynamicIslandController.showAlert(
            title = title.ifBlank { "Muse 提醒" },
            message = message.ifBlank { "有一条新提醒" },
            kind = IslandAlertKind.REMINDER,
            accentHex = hex,
            sourceLabel = "Muse 提醒",
            durationMs = clampedMs,
        )
        RingChatAndFeedStore.recordFeed(
            category = FeedCategory.SKILL,
            title = "灵动岛提醒：${title.ifBlank { "Muse 提醒" }}",
            detail = message.ifBlank { "有一条新提醒" },
            accentHex = hex,
        )
        return JSONObject()
            .put("status", "shown")
            .put("duration_sec", clampedMs / 1000L)
    }

    /** 通过系统 AlarmClock Intent 设定一个真实系统闹钟。 */
    fun setSystemAlarm(hour: Int, minute: Int, message: String): JSONObject {
        checkAuthorizedOrDeny("nexus.set_alarm")?.let { return it }
        if (hour !in 0..23 || minute !in 0..59) {
            return JSONObject().put("status", "invalid_time").put("error", "hour must be 0..23 and minute 0..59")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, message.ifBlank { "Muse 提醒闹钟" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            val timeLabel = String.format("%02d:%02d", hour, minute)
            DynamicIslandController.showAlert(
                title = "已定好闹钟 $timeLabel",
                message = message.ifBlank { "Muse 已帮你设好系统闹钟" },
                kind = IslandAlertKind.ALARM,
                accentHex = 0xFF34D399L,
                sourceLabel = "系统闹钟",
                actionLabel = null,
                durationMs = 4_500L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已设系统闹钟 $timeLabel",
                detail = message.ifBlank { "Muse 提醒闹钟" },
                accentHex = 0xFF34D399L,
            )
            JSONObject().put("status", "scheduled").put("time", timeLabel).put("message", message)
        }.getOrElse { err ->
            Log.e(TAG, "Failed to set alarm: ${err.message}", err)
            JSONObject().put("status", "failed").put("error", err.message ?: "无法调用系统闹钟")
        }
    }

    /** 按中文别名或包名启动手机上已安装的应用。 */
    fun openInstalledApp(appQuery: String): JSONObject {
        checkAuthorizedOrDeny("nexus.open_app")?.let { return it }
        val raw = appQuery.trim()
        if (raw.isBlank()) {
            return JSONObject().put("status", "invalid_params").put("error", "app is required")
        }
        var resolvedPkg = appAliases[raw.lowercase()] ?: raw
        if (runCatching { appContext.packageManager.getLaunchIntentForPackage(resolvedPkg) }.getOrNull() == null) {
            // 除了内置别名与包名，也支持直接说应用在桌面上显示的名称（中英文均可）。
            val wanted = raw.lowercase()
            val matched = runCatching {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                appContext.packageManager.queryIntentActivities(intent, 0).firstOrNull { ri ->
                    val label = ri.loadLabel(appContext.packageManager)?.toString()?.trim().orEmpty()
                    label.equals(raw, ignoreCase = true) || label.lowercase() == wanted
                }?.activityInfo?.applicationInfo?.packageName
            }.getOrNull()
            if (!matched.isNullOrBlank()) resolvedPkg = matched
        }
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(resolvedPkg)
            ?: return JSONObject().put("status", "not_found").put("package", resolvedPkg)

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(launchIntent)
            DynamicIslandController.showAlert(
                title = "正在打开 $raw",
                message = "由云端 Muse 启动 ($resolvedPkg)",
                kind = IslandAlertKind.OPEN_APP,
                accentHex = 0xFF38BDF8L,
                sourceLabel = "应用启动",
                actionLabel = null,
                durationMs = 3_200L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已打开应用：$raw",
                detail = resolvedPkg,
            )
            JSONObject().put("status", "launched").put("package", resolvedPkg)
        }.getOrElse { err ->
            JSONObject().put("status", "failed").put("error", err.message ?: "启动应用失败")
        }
    }

    /** 将文本写入 Android 剪贴板并在灵动岛弹出确认提示。 */
    fun setClipboardText(text: String, label: String): JSONObject {
        checkAuthorizedOrDeny("nexus.set_clipboard")?.let { return it }
        if (text.isBlank()) {
            return JSONObject().put("status", "invalid_params").put("error", "text is required")
        }
        mainHandler.post {
            runCatching {
                val cm = appContext.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText(label.ifBlank { "Nexus" }, text))
            }
        }
        DynamicIslandController.showAlert(
            title = "已写入手机剪贴板",
            message = text.take(80),
            kind = IslandAlertKind.CLIPBOARD,
            accentHex = 0xFF34D399L,
            sourceLabel = "剪贴板同步",
            actionLabel = null,
            durationMs = 4_000L,
        )
        RingChatAndFeedStore.recordFeed(
            category = FeedCategory.SKILL,
            title = "已写入剪贴板",
            detail = text.take(80),
            accentHex = 0xFF34D399L,
        )
        return JSONObject().put("status", "copied").put("length", text.length)
    }

    /** 触发预设波形手机震动反馈。 */
    fun vibratePhone(pattern: String, message: String): JSONObject =
        deviceActions.vibratePhone(pattern, message)

    /** 设定真实的系统倒计时。 */
    fun setSystemTimer(seconds: Int, message: String): JSONObject =
        deviceActions.setSystemTimer(seconds, message)

    /** 控制设备后置手电筒（开/关/切换/闪烁）。 */
    fun controlFlashlight(action: String): JSONObject =
        deviceActions.controlFlashlight(action)

    /** 发送标准系统媒体控制按键（播放/暂停/切歌）。 */
    fun controlMediaPlayback(action: String): JSONObject =
        deviceActions.controlMediaPlayback(action)

    /** 调节手机媒体音量并展示系统音量条。 */
    fun adjustMediaVolume(levelPercent: Int?, deltaPercent: Int?, mute: Boolean?): JSONObject =
        deviceActions.adjustMediaVolume(levelPercent, deltaPercent, mute)

    /** 预填系统日历日程确认页。 */
    fun createCalendarEventDraft(
        title: String,
        startTime: String,
        durationMinutes: Int?,
        location: String,
        description: String,
    ): JSONObject = deviceActions.createCalendarEventDraft(
        title = title,
        startTimeRaw = startTime,
        durationMinutes = durationMinutes,
        location = location,
        description = description,
    )

    /** 校验安全 HTTPS 链接后由手机默认浏览器打开。 */
    fun openSafeHttpsUrl(url: String, title: String): JSONObject =
        deviceActions.openSafeHttpsUrl(url, title)

    /** 通过标准 `geo:` 协议唤起手机已安装地图应用导航。 */
    fun openMapNavigation(destination: String, latitude: Double?, longitude: Double?): JSONObject =
        deviceActions.openMapNavigation(destination, latitude, longitude)

    companion object {
        private const val TAG = "ButlerSkills"
    }
}
