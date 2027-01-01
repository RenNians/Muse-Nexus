package dev.ringagent.app

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** 设备上可启动的应用（用于通知转发选择，不维护写死的应用清单）。 */
data class InstalledAppEntry(val packageName: String, val label: String)

/**
 * 通知转发的本机配置：按应用授权，并可按通知通道、通知内容类型进一步筛选。
 *
 * 应用授权是主开关，不依赖通道列表；Android 26+ 的通知监听服务可查询部分系统通道信息，
 * 同时监听服务会记住实际收到的通道号，供系统不返回通道列表时补全。通道规则只保存“用户主动关闭的通道”，
 * 新通道默认放行，避免升级或应用新增通道后悄悄漏消息。隐私过滤永远先于类型/通道之外的转发判断。
 */
object NotificationForwardingStore {
    private const val PREFS = "ringagent_notif_forward_v2"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ENABLED_APPS = "enabled_apps"
    private const val KEY_ENABLED_TYPES = "enabled_types"
    private const val KEY_SENT = "sent_total"
    private const val KEY_BLOCKED = "blocked_total"
    private const val KEY_FAILED = "failed_total"
    private const val KEY_SCHEMA = "schema_version"
    private const val SCHEMA_APP_LEVEL = 5
    private const val KEY_DISABLED_CHANNELS_PREFIX = "disabled_channels::"
    private const val KEY_OBSERVED_CHANNELS_PREFIX = "observed_channels::"
    private const val MAX_OBSERVED_CHANNELS_PER_APP = 64

    private var appContext: Context? = null
    private var enabledApps: MutableSet<String> = mutableSetOf()
    private var enabledTypes: MutableSet<NotificationContentType> = NotificationContentType.entries.toMutableSet()
    private var disabledChannels: MutableMap<String, MutableSet<String>> = mutableMapOf()
    private var observedChannels: MutableMap<String, MutableSet<String>> = mutableMapOf()
    private var loaded = false

    /** 授权配置变化时递增；只有应用列表与开关需要跟随它重组。 */
    val configRevision = MutableStateFlow(0L)

    /** 转发计数变化时递增；高频通知只刷新统计文字，不重算应用列表。 */
    val statsRevision = MutableStateFlow(0L)

    private fun notifyConfigChanged() {
        configRevision.value += 1L
    }

    private fun notifyStatsChanged() {
        statsRevision.value += 1L
    }

    @Synchronized
    private fun load(context: Context): Context {
        val app = context.applicationContext
        if (loaded && appContext === app) return app
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabledApps = mutableSetOf()
        // 未保存过类型配置（含从旧版升级）时默认全选，避免升级后悄悄漏掉通知。
        enabledTypes = prefs.getStringSet(KEY_ENABLED_TYPES, null)
            ?.mapNotNull { NotificationContentType.fromKey(it) }
            ?.toMutableSet()
            ?: NotificationContentType.entries.toMutableSet()
        runCatching {
            val en = JSONObject(prefs.getString(KEY_ENABLED_APPS, "{}") ?: "{}")
            en.keys().forEach { pkg -> if (en.optBoolean(pkg, false)) enabledApps += pkg }
            if (prefs.getInt(KEY_SCHEMA, 0) < SCHEMA_APP_LEVEL) {
                // 旧版“通道规则”只是决定旧版能否开启应用的中间态；升级后应用级授权直接沿用已开启列表。
                // 旧版被通道规则卡住的条目原本就不在 enabledApps 内，需要用户在新界面主动开启。
                prefs.edit()
                    .putInt(KEY_SCHEMA, SCHEMA_APP_LEVEL)
                    .remove("channel_rules")
                    .remove("configured_apps")
                    .apply()
            }
        }
        disabledChannels = mutableMapOf()
        observedChannels = mutableMapOf()
        prefs.all.forEach { (key, value) ->
            @Suppress("UNCHECKED_CAST")
            val ids = (value as? Set<String>)?.toMutableSet() ?: return@forEach
            when {
                key.startsWith(KEY_DISABLED_CHANNELS_PREFIX) ->
                    disabledChannels[key.removePrefix(KEY_DISABLED_CHANNELS_PREFIX)] = ids
                key.startsWith(KEY_OBSERVED_CHANNELS_PREFIX) ->
                    observedChannels[key.removePrefix(KEY_OBSERVED_CHANNELS_PREFIX)] = ids
            }
        }
        loaded = true
        return app
    }

    private fun persist(ctx: Context) {
        val en = JSONObject()
        enabledApps.forEach { en.put(it, true) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENABLED_APPS, en.toString())
            .putStringSet(KEY_ENABLED_TYPES, enabledTypes.map { it.key }.toSet())
            .apply()
    }

    fun isEnabled(context: Context): Boolean =
        load(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        val ctx = load(context)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        notifyConfigChanged()
    }

    /** 已开启转发的应用。 */
    @Synchronized
    fun getEnabledApps(context: Context): Set<String> {
        load(context)
        return enabledApps.toSet()
    }

    @Synchronized
    fun isAppEnabled(context: Context, pkg: String): Boolean {
        load(context)
        return pkg in enabledApps
    }

    /** 当前允许转发的内容类型；空集合表示用户主动关闭了全部类型。 */
    @Synchronized
    fun getEnabledTypes(context: Context): Set<NotificationContentType> {
        load(context)
        return enabledTypes.toSet()
    }

    @Synchronized
    fun setTypeEnabled(context: Context, type: NotificationContentType, enabled: Boolean) {
        val ctx = load(context)
        if (enabled) enabledTypes += type else enabledTypes -= type
        persist(ctx)
        notifyConfigChanged()
    }

    /**
     * 本地隐私过滤通过后，再判断内容类型是否获准转发。
     * 隐私拦截发生在类型过滤之前，因此关闭某个类型不会导致被拦截的验证码被放行。
     */
    @Synchronized
    fun isTypeAllowed(context: Context, type: NotificationContentType): Boolean {
        load(context)
        return type in enabledTypes
    }

    /** 总开关开启且应用被授权即可进入隐私过滤；验证码拦截等仍由 PrivacyRedactor 先行执行。 */
    fun isForwardAllowed(context: Context, pkg: String): Boolean {
        return isEnabled(context) && isAppEnabled(context, pkg)
    }

    /** 应用级开关：不依赖任何系统通道查询，随时可以开启或关闭。 */
    @Synchronized
    fun setAppEnabled(context: Context, pkg: String, enabled: Boolean) {
        val ctx = load(context)
        if (pkg.isBlank() || pkg == ctx.packageName) return
        if (enabled) enabledApps += pkg else enabledApps -= pkg
        persist(ctx)
        notifyConfigChanged()
    }

    /** 用户主动关闭的通道号集合；没有记录表示全部放行。 */
    @Synchronized
    fun getDisabledChannels(context: Context, pkg: String): Set<String> {
        load(context)
        return disabledChannels[pkg]?.toSet() ?: emptySet()
    }

    /** 通道级开关只改变以后到达的通知；新通道默认放行。 */
    @Synchronized
    fun setChannelEnabled(context: Context, pkg: String, channelId: String, enabled: Boolean) {
        val ctx = load(context)
        if (pkg.isBlank() || channelId.isBlank() || pkg == ctx.packageName) return
        val disabled = disabledChannels.getOrPut(pkg) { mutableSetOf() }
        val changed = if (enabled) disabled.remove(channelId) else disabled.add(channelId)
        if (!changed) return
        val editor = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        val key = KEY_DISABLED_CHANNELS_PREFIX + pkg
        if (disabled.isEmpty()) {
            disabledChannels.remove(pkg)
            editor.remove(key)
        } else {
            editor.putStringSet(key, disabled.toSet())
        }
        editor.apply()
        notifyConfigChanged()
    }

    @Synchronized
    fun isChannelAllowed(context: Context, pkg: String, channelId: String?): Boolean {
        if (channelId.isNullOrBlank()) return true
        load(context)
        return channelId !in (disabledChannels[pkg] ?: emptySet())
    }

    /**
     * 只记录不透明的通道号用于后续补全选择列表，不保存任何通知标题、正文或发送者。
     * 监听器在应用授权判断之前调用它，因此尚未开启转发的应用也能在面板里看到实际出现过的通道。
     */
    @Synchronized
    fun recordObservedChannel(context: Context, pkg: String, channelId: String?) {
        val ctx = load(context)
        val id = channelId?.trim().orEmpty()
        if (pkg.isBlank() || id.isEmpty() || pkg == ctx.packageName) return
        val observed = observedChannels.getOrPut(pkg) { mutableSetOf() }
        if (id in observed || observed.size >= MAX_OBSERVED_CHANNELS_PER_APP) return
        observed += id
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_OBSERVED_CHANNELS_PREFIX + pkg, observed.toSet())
            .apply()
    }

    @Synchronized
    fun getObservedChannels(context: Context, pkg: String): Set<String> {
        load(context)
        return observedChannels[pkg]?.toSet() ?: emptySet()
    }

    @Synchronized
    fun recordSent(context: Context) {
        val ctx = load(context)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_SENT, prefs.getInt(KEY_SENT, 0) + 1).apply()
        notifyStatsChanged()
    }

    @Synchronized
    fun recordBlocked(context: Context) {
        val ctx = load(context)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BLOCKED, prefs.getInt(KEY_BLOCKED, 0) + 1).apply()
        notifyStatsChanged()
    }

    /** 已通过本地隐私过滤、但提交给 Muse 通道失败的通知数量。 */
    @Synchronized
    fun recordFailed(context: Context) {
        val ctx = load(context)
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_FAILED, prefs.getInt(KEY_FAILED, 0) + 1).apply()
        notifyStatsChanged()
    }

    fun getStats(context: Context): Pair<Int, Int> {
        val prefs = load(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SENT, 0) to prefs.getInt(KEY_BLOCKED, 0)
    }

    fun getFailedCount(context: Context): Int {
        val prefs = load(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_FAILED, 0)
    }

    /** 系统已安装且可启动的应用；已开启但暂时没有启动图标的应用也会补充进列表。 */
    fun listInstalledApps(context: Context): List<InstalledAppEntry> {
        val pm = context.packageManager
        val map = linkedMapOf<String, String>()
        runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val resolved = pm.queryIntentActivities(intent, 0)
            resolved.forEach { ri ->
                val pkg = ri.activityInfo?.applicationInfo?.packageName ?: return@forEach
                if (pkg == context.packageName) return@forEach
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                map[pkg] = label
            }
        }
        getEnabledApps(context).forEach { pkg ->
            if (pkg != context.packageName && pkg !in map) {
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull() ?: pkg
                map[pkg] = label
            }
        }
        return map.entries.sortedWith(compareBy({ it.value.lowercase() }, { it.key })).map { InstalledAppEntry(it.key, it.value) }
    }

    /** 应用标签查询；包不存在时返回包名，不让 UI 崩溃。 */
    fun appLabel(context: Context, pkg: String): String {
        return runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }
}
