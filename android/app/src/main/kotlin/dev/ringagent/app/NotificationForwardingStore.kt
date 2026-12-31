package dev.ringagent.app

import android.content.Context
import android.provider.Telephony

/**
 * 常用通知/短信白名单预设项。
 */
data class WhitelistAppPreset(
    val id: String,
    val label: String,
    val packages: Set<String>,
)

/**
 * 通知与短信白名单转发配置存储（完全在手机端保存与管理）。
 */
object NotificationForwardingStore {

    private const val PREFS_NAME = "ringagent_p0_prefs"
    private const val KEY_ENABLED = "notif_forward_enabled"
    private const val KEY_WHITELIST = "notif_forward_whitelist_pkgs"
    private const val KEY_SENT_COUNT = "notif_forward_sent_count"
    private const val KEY_BLOCKED_COUNT = "notif_forward_blocked_count"

    val PRESETS: List<WhitelistAppPreset> = listOf(
        WhitelistAppPreset(
            id = "sms",
            label = "短信 / 信息",
            packages = setOf(
                "com.android.mms",
                "com.google.android.apps.messaging",
                "com.oplus.mms",
                "com.coloros.mms",
            ),
        ),
        WhitelistAppPreset("wechat", "微信", setOf("com.tencent.mm")),
        WhitelistAppPreset("cainiao", "菜鸟快递", setOf("com.cainiao.wireless")),
        WhitelistAppPreset("sf", "顺丰速运", setOf("com.sf.activity")),
        WhitelistAppPreset("meituan", "美团", setOf("com.sankuai.meituan", "com.sankuai.meituan.takeoutnew")),
        WhitelistAppPreset("eleme", "饿了么", setOf("me.ele")),
        WhitelistAppPreset("alipay", "支付宝", setOf("com.eg.android.AlipayGphone")),
        WhitelistAppPreset("qq", "QQ", setOf("com.tencent.mobileqq")),
    )

    private val defaultWhitelist: Set<String> = setOf(
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.oplus.mms",
        "com.coloros.mms",
        "com.cainiao.wireless",
        "com.sf.activity",
        "com.sankuai.meituan",
        "com.sankuai.meituan.takeoutnew",
        "me.ele",
    )

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun getWhitelist(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_WHITELIST, null)
        return saved?.toSet() ?: defaultWhitelist
    }

    fun togglePreset(context: Context, preset: WhitelistAppPreset, enabled: Boolean): Set<String> {
        val current = getWhitelist(context).toMutableSet()
        val extraSms = if (preset.id == "sms") {
            runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        } else {
            null
        }
        val targets = buildSet {
            addAll(preset.packages)
            if (!extraSms.isNullOrBlank()) add(extraSms)
        }
        if (enabled) current.addAll(targets) else current.removeAll(targets)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_WHITELIST, current)
            .apply()
        return current
    }

    fun isPresetChecked(whitelist: Set<String>, preset: WhitelistAppPreset): Boolean =
        preset.packages.any { it in whitelist }

    fun isPackageAllowed(context: Context, packageName: String): Boolean {
        val whitelist = getWhitelist(context)
        if (packageName in whitelist) return true
        // 若用户勾选了短信预设，自动放行系统当前默认短信应用包名
        val smsPreset = PRESETS.first()
        if (isPresetChecked(whitelist, smsPreset)) {
            val defaultSms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
            if (!defaultSms.isNullOrBlank() && defaultSms == packageName) return true
        }
        return false
    }

    fun recordSent(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_SENT_COUNT, prefs.getInt(KEY_SENT_COUNT, 0) + 1).apply()
    }

    fun recordBlocked(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BLOCKED_COUNT, prefs.getInt(KEY_BLOCKED_COUNT, 0) + 1).apply()
    }

    fun getStats(context: Context): Pair<Int, Int> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SENT_COUNT, 0) to prefs.getInt(KEY_BLOCKED_COUNT, 0)
    }
}
