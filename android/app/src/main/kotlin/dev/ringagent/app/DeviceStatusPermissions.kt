package dev.ringagent.app

import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 手机状态字段的独立授权目录。
 *
 * 所有字段默认关闭。未授权的字段既不会出现在 nexus.status 的返回里，
 * 也不会出现在普通文字消息的自动附带前缀里。
 */
enum class DeviceStatusField(val key: String, val label: String, val group: String, val explanation: String) {
    BATTERY("battery_percent", "电量百分比", "电池与充电", "只读取当前电量数值，不读取耗电排行或其他应用的使用情况。"),
    CHARGING("charging", "是否正在充电", "电池与充电", "只判断是否接入充电电源，不区分充电器或电池健康信息。"),
    NETWORK("network", "网络类型", "网络与屏幕", "只区分 Wi‑Fi、移动网络等大类，不读取 Wi‑Fi 名称、IP 或流量记录。"),
    SCREEN_ON("screen_on", "屏幕是否点亮", "网络与屏幕", "只判断屏幕亮着还是熄屏，不读取屏幕上的内容。"),
    DEVICE_LOCKED("device_locked", "是否处于锁屏", "网络与屏幕", "只判断锁屏状态，不读取锁屏密码、图案或生物识别信息。"),
    MODEL("model", "手机型号", "设备信息", "读取系统公开的设备型号名称，用来判断你使用的是什么机型。"),
    ANDROID_VERSION("android_version", "Android 版本", "设备信息", "读取系统版本号，方便判断某些功能是否可用。"),
    NOTIF_FORWARDING_ENABLED("notif_forwarding_enabled", "通知转发总开关状态", "Nexus 统计", "只告诉 Muse 通知转发是否开启，不包含任何通知或短信内容。"),
    NOTIF_FORWARDED_TOTAL("notif_forwarded_total", "已转发通知数量", "Nexus 统计", "只提供累计条数，不包含被转发通知的正文。"),
    OTP_BLOCKED_TOTAL("otp_blocked_total", "已拦截验证码数量", "Nexus 统计", "只提供本地拦截的累计次数，被拦截的内容不会离开手机。"),
}

object DeviceStatusPermissions {
    private const val PREFS = "device_status_permissions_v1"
    private const val KEY_AUTO = "auto_attach_status"
    private const val KEY_ALLOW = "allow_"
    private val _allowed = MutableStateFlow<Set<DeviceStatusField>>(emptySet())
    val allowed: StateFlow<Set<DeviceStatusField>> = _allowed.asStateFlow()
    private val _autoAttach = MutableStateFlow(false)
    val autoAttach: StateFlow<Boolean> = _autoAttach.asStateFlow()
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _allowed.value = DeviceStatusField.entries.filter { prefs.getBoolean(KEY_ALLOW + it.key, false) }.toSet()
        _autoAttach.value = prefs.getBoolean(KEY_AUTO, false)
    }

    private fun ensure(context: Context): Context {
        if (appContext == null) init(context)
        return appContext ?: context.applicationContext
    }

    fun isAllowed(context: Context, field: DeviceStatusField): Boolean {
        ensure(context)
        return field in _allowed.value
    }

    @Synchronized
    fun setAllowed(context: Context, field: DeviceStatusField, allow: Boolean) {
        val ctx = ensure(context)
        val next = _allowed.value.toMutableSet().apply { if (allow) add(field) else remove(field) }
        _allowed.value = next
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ALLOW + field.key, allow).apply()
    }

    @Synchronized
    fun revokeAll(context: Context) {
        val ctx = ensure(context)
        _allowed.value = emptySet()
        val edit = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        DeviceStatusField.entries.forEach { edit.putBoolean(KEY_ALLOW + it.key, false) }
        edit.apply()
    }

    @Synchronized
    fun setAutoAttach(context: Context, enabled: Boolean) {
        val ctx = ensure(context)
        _autoAttach.value = enabled
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    /** 读取原始状态；只交给本机过滤层使用，不直接外发。 */
    fun readRaw(context: Context): Map<DeviceStatusField, Any> {
        val app = context.applicationContext
        val result = linkedMapOf<DeviceStatusField, Any>()
        runCatching {
            val bm = app.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level in 0..100) result[DeviceStatusField.BATTERY] = level
            val intent = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = intent?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            result[DeviceStatusField.CHARGING] = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        }
        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            result[DeviceStatusField.NETWORK] = when {
                caps == null -> "无网络"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络"
                else -> "其他网络"
            }
        }
        runCatching {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            result[DeviceStatusField.SCREEN_ON] = pm.isInteractive
            val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            result[DeviceStatusField.DEVICE_LOCKED] = km.isKeyguardLocked
            result[DeviceStatusField.MODEL] = Build.MODEL ?: ""
            result[DeviceStatusField.ANDROID_VERSION] = Build.VERSION.RELEASE ?: ""
            result[DeviceStatusField.NOTIF_FORWARDING_ENABLED] = NotificationForwardingStore.isEnabled(app)
            val stats = NotificationForwardingStore.getStats(app)
            result[DeviceStatusField.NOTIF_FORWARDED_TOTAL] = stats.first
            result[DeviceStatusField.OTP_BLOCKED_TOTAL] = stats.second
        }
        return result
    }

    /** 供 nexus.status 使用的授权过滤结果。未授权字段完全省略，不会写成 0 或 false。 */
    fun filteredJson(context: Context, raw: Map<DeviceStatusField, Any> = readRaw(context)): JSONObject {
        val allowedNow = ensure(context).let { field -> _allowed.value }
        return filteredJsonFor(allowedNow, raw)
    }

    /** 纯过滤逻辑：只保留已授权且实际读取到的字段，便于单元测试。 */
    internal fun filteredEntries(
        allowedNow: Set<DeviceStatusField>,
        raw: Map<DeviceStatusField, Any>,
    ): List<Pair<DeviceStatusField, Any>> {
        return DeviceStatusField.entries.mapNotNull { field ->
            if (field in allowedNow && raw.containsKey(field)) field to raw.getValue(field) else null
        }
    }

    private fun filteredJsonFor(allowedNow: Set<DeviceStatusField>, raw: Map<DeviceStatusField, Any>): JSONObject {
        val out = JSONObject()
        filteredEntries(allowedNow, raw).forEach { (field, value) -> out.put(field.key, value) }
        return out
    }

    /**
     * 独立开关：仅在用户明确开启、且至少授权了一个状态字段时，给普通文字消息加手机状态前缀。
     * 只使用电量、充电、屏幕/锁屏、网络四类；型号、系统版本与统计数绝不自动附带。
     */
    fun prefixForTextMessage(context: Context, message: String): String {
        val ctx = ensure(context)
        if (!_autoAttach.value) return message
        val raw = readRaw(ctx)
        return composeStatusPrefix(_allowed.value, raw, message)
    }

    /**
     * 纯拼接逻辑：自动附带只读取用户已授权的字段，且永远不含型号、系统版本和统计数。
     * 电量与充电状态互为独立授权：只授权电量时不泄露是否在充电，反之亦然。
     */
    internal fun composeStatusPrefix(
        allowedNow: Set<DeviceStatusField>,
        raw: Map<DeviceStatusField, Any>,
        message: String,
    ): String {
        val canBattery = DeviceStatusField.BATTERY in allowedNow && raw[DeviceStatusField.BATTERY] != null
        val canCharging = DeviceStatusField.CHARGING in allowedNow && raw[DeviceStatusField.CHARGING] != null
        val canScreen = DeviceStatusField.SCREEN_ON in allowedNow && raw[DeviceStatusField.SCREEN_ON] != null
        val canLock = DeviceStatusField.DEVICE_LOCKED in allowedNow && raw[DeviceStatusField.DEVICE_LOCKED] != null
        val canNetwork = DeviceStatusField.NETWORK in allowedNow && raw[DeviceStatusField.NETWORK] != null
        val parts = mutableListOf<String>()
        if (canBattery) {
            val chargePart = if (canCharging) {
                val charging = if (raw[DeviceStatusField.CHARGING] == true) "正在充电" else "未在充电"
                "（$charging）"
            } else ""
            parts += "电量 ${raw[DeviceStatusField.BATTERY]}%$chargePart"
        } else if (canCharging) {
            parts += if (raw[DeviceStatusField.CHARGING] == true) "正在充电" else "未在充电"
        }
        if (canScreen || canLock) {
            val screen = if (canScreen) when (raw[DeviceStatusField.SCREEN_ON]) {
                true -> "屏幕点亮"
                false -> "屏幕熄灭"
                else -> ""
            } else ""
            val lock = if (canLock) when (raw[DeviceStatusField.DEVICE_LOCKED]) {
                true -> "已锁屏"
                false -> "已解锁"
                else -> ""
            } else ""
            val s = listOf(screen, lock).filter { it.isNotEmpty() }.joinToString("，")
            if (s.isNotEmpty()) parts += s
        }
        if (canNetwork) parts += "网络 ${raw[DeviceStatusField.NETWORK]}"
        if (parts.isEmpty()) return message
        return "[手机状态（由 Nexus 在本机附带）：${parts.joinToString("；")}]\n$message"
    }
}
