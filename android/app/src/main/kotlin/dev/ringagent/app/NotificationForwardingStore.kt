package dev.ringagent.app

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** 设备上可管理转发的应用（合并系统启动器应用、已开启应用与近期实际发过通知的应用）。 */
data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val lastObservedMs: Long = 0L,
)

/**
 * 通知转发的本机配置：按应用授权，并可按通知通道、通知内容类型进一步筛选。
 *
 * 应用授权是主开关，不依赖通道列表；Android 26+ 的通知监听服务可查询部分系统通道信息，
 * 同时监听服务会记住实际收到的通道号与应用包名，供系统不返回通道列表或非启动器应用补全。
 * 通道规则只保存“用户主动关闭的通道”，新通道默认放行，避免升级或应用新增通道后悄悄漏消息。
 * 隐私过滤永远先于类型/通道之外的转发判断。
 */
object NotificationForwardingStore {
    private const val PREFS = "ringagent_notif_forward_v2"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ENABLED_APPS = "enabled_apps"
    private const val KEY_ENABLED_TYPES = "enabled_types"
    private const val KEY_OBSERVED_APPS = "observed_apps_ts"
    private const val KEY_SENT = "sent_total"
    private const val KEY_BLOCKED = "blocked_total"
    private const val KEY_FAILED = "failed_total"
    private const val KEY_SCHEMA = "schema_version"
    private const val SCHEMA_APP_LEVEL = 6
    private const val KEY_DISABLED_CHANNELS_PREFIX = "disabled_channels::"
    private const val KEY_OBSERVED_CHANNELS_PREFIX = "observed_channels::"
    private const val MAX_OBSERVED_CHANNELS_PER_APP = 64
    private const val MAX_OBSERVED_APPS = 120
    private const val OBSERVED_APP_PERSIST_INTERVAL_MS = 5 * 60_000L

    private var appContext: Context? = null
    private var enabledApps: MutableSet<String> = mutableSetOf()
    private var enabledTypes: MutableSet<NotificationContentType> = NotificationContentType.DEFAULT_ENABLED.toMutableSet()
    private var disabledChannels: MutableMap<String, MutableSet<String>> = mutableMapOf()
    private var observedChannels: MutableMap<String, MutableSet<String>> = mutableMapOf()
    private var observedApps: MutableMap<String, Long> = mutableMapOf()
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
        val oldSchema = prefs.getInt(KEY_SCHEMA, 0)
        val savedTypes = prefs.getStringSet(KEY_ENABLED_TYPES, null)
        enabledTypes = NotificationContentType.migrateSavedKeys(
            savedKeys = savedTypes,
            oldSchemaVersion = oldSchema,
            targetSchemaVersion = SCHEMA_APP_LEVEL,
        ).toMutableSet()
        runCatching {
            val en = JSONObject(prefs.getString(KEY_ENABLED_APPS, "{}") ?: "{}")
            en.keys().forEach { pkg -> if (en.optBoolean(pkg, false)) enabledApps += pkg }
            if (oldSchema < SCHEMA_APP_LEVEL) {
                // 升级到 7 分类 schema 时持久化迁移结果（拆解旧 service 并顺手关闭推广营销），
                // 同时清理早期遗留字段。
                prefs.edit()
                    .putInt(KEY_SCHEMA, SCHEMA_APP_LEVEL)
                    .putStringSet(KEY_ENABLED_TYPES, enabledTypes.map { it.key }.toSet())
                    .remove("channel_rules")
                    .remove("configured_apps")
                    .apply()
            }
        }
        observedApps = mutableMapOf()
        runCatching {
            val obs = JSONObject(prefs.getString(KEY_OBSERVED_APPS, "{}") ?: "{}")
            obs.keys().forEach { pkg ->
                val ts = obs.optLong(pkg, 0L)
                if (pkg.isNotBlank() && ts > 0L) observedApps[pkg] = ts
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

    /** 恢复推荐的 5 开 2 关分类组合（默认关闭社区动态与推广营销）。 */
    @Synchronized
    fun resetRecommendedTypes(context: Context) {
        val ctx = load(context)
        enabledTypes = NotificationContentType.DEFAULT_ENABLED.toMutableSet()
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
     * 记录实际发过通知的应用包名与不透明通道号，用于补全非启动器应用和系统未列出的通道。
     * 绝不保存任何通知标题、正文或发送者；同一应用时间戳写入按 5 分钟节流以减少磁盘写入。
     */
    @Synchronized
    fun recordObservedActivity(
        context: Context,
        pkg: String,
        channelId: String?,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val ctx = load(context)
        val cleanPkg = pkg.trim()
        if (cleanPkg.isEmpty() || cleanPkg == ctx.packageName) return
        val editor = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        var dirty = false
        var newAppDiscovered = false

        val prevTs = observedApps[cleanPkg]
        if (prevTs == null || timestampMs - prevTs >= OBSERVED_APP_PERSIST_INTERVAL_MS) {
            newAppDiscovered = prevTs == null
            observedApps[cleanPkg] = timestampMs
            if (observedApps.size > MAX_OBSERVED_APPS) {
                val trimKeys = observedApps.entries
                    .sortedBy { it.value }
                    .take(observedApps.size - MAX_OBSERVED_APPS)
                    .map { it.key }
                trimKeys.forEach { observedApps.remove(it) }
            }
            val json = JSONObject()
            observedApps.forEach { (k, v) -> json.put(k, v) }
            editor.putString(KEY_OBSERVED_APPS, json.toString())
            dirty = true
        }

        val id = channelId?.trim().orEmpty()
        if (id.isNotEmpty()) {
            val observed = observedChannels.getOrPut(cleanPkg) { mutableSetOf() }
            if (id !in observed && observed.size < MAX_OBSERVED_CHANNELS_PER_APP) {
                observed += id
                editor.putStringSet(KEY_OBSERVED_CHANNELS_PREFIX + cleanPkg, observed.toSet())
                dirty = true
            }
        }

        if (dirty) editor.apply()
        if (newAppDiscovered) notifyConfigChanged()
    }

    /** 兼容旧调用入口：同步记录应用活跃与通道号。 */
    @Synchronized
    fun recordObservedChannel(context: Context, pkg: String, channelId: String?) {
        recordObservedActivity(context, pkg, channelId)
    }

    @Synchronized
    fun getObservedAppTimes(context: Context): Map<String, Long> {
        load(context)
        return observedApps.toMap()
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

    /** 系统已安装可启动应用 + 已开启应用 + 近期实际发过通知的非启动器/系统应用。 */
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
        val observedMap = getObservedAppTimes(context)
        val extraPackages = linkedSetOf<String>().apply {
            addAll(getEnabledApps(context))
            addAll(observedMap.keys)
        }
        extraPackages.forEach { pkg ->
            if (pkg != context.packageName && pkg !in map) {
                val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull() ?: pkg
                map[pkg] = label
            }
        }
        return map.entries
            .sortedWith(compareBy({ it.value.lowercase() }, { it.key }))
            .map { InstalledAppEntry(it.key, it.value, observedMap[it.key] ?: 0L) }
    }

    /** 应用标签查询；包不存在时返回包名，不让 UI 崩溃。 */
    fun appLabel(context: Context, pkg: String): String {
        return runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }
}
