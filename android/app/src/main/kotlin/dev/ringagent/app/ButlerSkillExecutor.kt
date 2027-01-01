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
class ButlerSkillExecutor(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val filtered = DeviceStatusPermissions.filteredJson(appContext)
        if (filtered.length() == 0) {
            return JSONObject().put("status", "not_authorized").put("message", "未获得任何设备状态授权")
        }
        return filtered.put("status", "ok")
    }

    /** 在顶部灵动岛展示一条自定义提醒卡片。 */
    fun showDynamicAlert(title: String, message: String, accent: String, durationSec: Int): JSONObject {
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
            accentHex = hex,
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
                accentHex = 0xFF34D399L,
                durationMs = 5_000L,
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
                accentHex = 0xFF38BDF8L,
                durationMs = 3_500L,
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
            accentHex = 0xFF34D399L,
            durationMs = 4_500L,
        )
        RingChatAndFeedStore.recordFeed(
            category = FeedCategory.SKILL,
            title = "已写入剪贴板",
            detail = text.take(80),
            accentHex = 0xFF34D399L,
        )
        return JSONObject().put("status", "copied").put("length", text.length)
    }

    companion object {
        private const val TAG = "ButlerSkills"
    }
}
