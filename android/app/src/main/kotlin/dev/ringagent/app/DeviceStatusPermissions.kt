package dev.ringagent.app

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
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
    RINGER_MODE("ringer_mode", "响铃与勿扰模式", "场景与音频", "只区分响铃、震动、静音或勿扰状态，帮助 Muse 判断此刻是否适合出声提醒，不读取勿扰白名单联系人。"),
    AUDIO_OUTPUT("audio_output", "蓝牙耳机与音频出口", "场景与音频", "只判断是否连接蓝牙音频或有线耳机，不读取蓝牙设备名称、型号或 MAC 地址。"),
    MEDIA_PLAYING("media_playing", "媒体是否正在播放", "场景与音频", "只判断当前是否有音乐或视频正在播放，不读取歌名、视频标题或正在使用的应用名称。"),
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
        runCatching {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            result[DeviceStatusField.RINGER_MODE] = classifyRingerMode(
                interruptionFilter = nm.currentInterruptionFilter,
                ringerMode = am.ringerMode,
            )
            val outputTypes = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            result[DeviceStatusField.AUDIO_OUTPUT] = classifyAudioOutput(outputTypes)
            result[DeviceStatusField.MEDIA_PLAYING] = am.isMusicActive
        }
        return result
    }

    /** 纯分类逻辑：综合勿扰模式与铃声模式，返回中立中文标签（便于 JVM 单测）。 */
    internal fun classifyRingerMode(interruptionFilter: Int, ringerMode: Int): String {
        val isDnd = interruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
            interruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            interruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS
        if (isDnd) return "勿扰"
        return when (ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "静音"
            AudioManager.RINGER_MODE_VIBRATE -> "震动"
            else -> "响铃"
        }
    }

    /** 纯分类逻辑：从输出设备类型集合中识别蓝牙音频 / 有线耳机 / 扬声器，不暴露设备名或地址。 */
    internal fun classifyAudioOutput(deviceTypes: Collection<Int>): String {
        val bluetoothTypes = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
        val wiredTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        return when {
            deviceTypes.any { it in bluetoothTypes } -> "蓝牙音频"
            deviceTypes.any { it in wiredTypes } -> "有线耳机"
            else -> "扬声器"
        }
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

    private const val STATUS_PREFIX_START = "[手机状态（由 Nexus 在本机附带）："

    /** 将 Nexus 自动附带的手机状态前缀与用户原始正文拆分，便于气泡干净展示及历史认领匹配。 */
    data class SplitStatusPrefixedMessage(
        val statusSummary: String?,
        val body: String,
    )

    /**
     * 拆分由 [composeStatusPrefix] 生成的本机状态前缀。
     * 仅匹配精确的 Nexus 前缀头且后面确实跟着正文，普通消息或用户手写的其他方括号文本保持原样。
     */
    fun splitStatusPrefix(raw: String): SplitStatusPrefixedMessage {
        if (!raw.startsWith(STATUS_PREFIX_START)) {
            return SplitStatusPrefixedMessage(statusSummary = null, body = raw)
        }
        val newlineIdx = raw.indexOf('\n')
        if (newlineIdx <= STATUS_PREFIX_START.length) {
            return SplitStatusPrefixedMessage(statusSummary = null, body = raw)
        }
        val headerLine = raw.substring(0, newlineIdx).trimEnd('\r', ' ')
        if (!headerLine.endsWith("]")) {
            return SplitStatusPrefixedMessage(statusSummary = null, body = raw)
        }
        val summary = headerLine.substring(STATUS_PREFIX_START.length, headerLine.length - 1).trim()
        val body = raw.substring(newlineIdx + 1)
        if (summary.isEmpty() || body.isBlank()) {
            return SplitStatusPrefixedMessage(statusSummary = null, body = raw)
        }
        return SplitStatusPrefixedMessage(statusSummary = summary, body = body)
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
        val canRinger = DeviceStatusField.RINGER_MODE in allowedNow && raw[DeviceStatusField.RINGER_MODE] != null
        val canAudioOut = DeviceStatusField.AUDIO_OUTPUT in allowedNow && raw[DeviceStatusField.AUDIO_OUTPUT] != null
        val canMedia = DeviceStatusField.MEDIA_PLAYING in allowedNow && raw[DeviceStatusField.MEDIA_PLAYING] != null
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
        if (canRinger) parts += "${raw[DeviceStatusField.RINGER_MODE]}模式"
        if (canAudioOut) parts += "音频出口：${raw[DeviceStatusField.AUDIO_OUTPUT]}"
        if (canMedia) parts += if (raw[DeviceStatusField.MEDIA_PLAYING] == true) "媒体播放中" else "当前无媒体播放"
        if (parts.isEmpty()) return message
        return "${STATUS_PREFIX_START}${parts.joinToString("；")}]\n$message"
    }
}
