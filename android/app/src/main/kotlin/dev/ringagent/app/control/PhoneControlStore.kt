// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 6B 实验性受控手机操控配置与本地审计日志持久化仓库。
 *
 * - 默认完全关闭（总开关关、风险告知未勾选、截屏子开关关、应用白名单为空）；
 * - 审计日志采用上限 100 条的环形队列存储，绝不记录密码或敏感输入原文；
 * - 配置变更通过 [config] 暴露给协议控制器、执行协调器与设置界面，便于总开关切换时自动同步云端工具注册表。
 */
object PhoneControlStore {

    private const val PREFS = "nexus_phone_control_v1"
    private const val KEY_MASTER_ENABLED = "master_enabled"
    private const val KEY_RISK_ACCEPTED = "risk_accepted"
    private const val KEY_ENGINE_MODE = "engine_mode"
    private const val KEY_CONFIRM_MODE = "confirm_mode"
    private const val KEY_TAP_FEEDBACK = "tap_feedback_enabled"
    private const val KEY_SCREENSHOT_ENABLED = "screenshot_enabled"
    private const val KEY_SOM_OVERLAY = "som_overlay_enabled"
    private const val KEY_OCR_MODE = "ocr_mode"
    private const val KEY_OCR_FORCED_PACKAGES = "ocr_forced_packages"
    private const val KEY_MAX_STEPS = "max_steps_per_session"
    private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
    private const val KEY_AUDIT_LOG = "audit_log_json"

    private const val MAX_AUDIT_ENTRIES = 100

    private val _config = MutableStateFlow(PhoneControlConfig())
    val config: StateFlow<PhoneControlConfig> = _config.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<PhoneControlAuditEntry>>(emptyList())
    val auditLogs: StateFlow<List<PhoneControlAuditEntry>> = _auditLogs.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawAllowed = prefs.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()).orEmpty()
            .filterNot { PhoneControlPolicy.isHardBlacklistedPackage(it) }
            .toCollection(LinkedHashSet())
        val rawOcrForced = prefs.getStringSet(KEY_OCR_FORCED_PACKAGES, emptySet()).orEmpty()
            .filter { it in rawAllowed }
            .toCollection(LinkedHashSet())
        val riskAccepted = prefs.getBoolean(KEY_RISK_ACCEPTED, false)
        val masterEnabled = riskAccepted && prefs.getBoolean(KEY_MASTER_ENABLED, false)
        _config.value = PhoneControlConfig(
            masterEnabled = masterEnabled,
            riskAccepted = riskAccepted,
            engineMode = PhoneControlEngineMode.fromWire(prefs.getString(KEY_ENGINE_MODE, null)),
            confirmMode = PhoneControlConfirmMode.fromWire(prefs.getString(KEY_CONFIRM_MODE, null)),
            tapFeedbackEnabled = prefs.getBoolean(KEY_TAP_FEEDBACK, true),
            screenshotEnabled = prefs.getBoolean(KEY_SCREENSHOT_ENABLED, false),
            somOverlayEnabled = prefs.getBoolean(KEY_SOM_OVERLAY, true),
            ocrMode = PhoneControlOcrMode.fromWire(prefs.getString(KEY_OCR_MODE, null)),
            ocrForcedPackages = rawOcrForced,
            allowedPackages = rawAllowed,
            maxStepsPerSession = PhoneControlConfig.normalizeMaxSteps(
                prefs.getInt(KEY_MAX_STEPS, PhoneControlConfig.DEFAULT_MAX_STEPS),
            ),
        )
        _auditLogs.value = decodeAuditLogs(prefs.getString(KEY_AUDIT_LOG, null))
    }

    private fun ensure(context: Context): Context {
        if (appContext == null) init(context)
        return appContext ?: context.applicationContext
    }

    fun currentConfig(context: Context): PhoneControlConfig {
        ensure(context)
        return _config.value
    }

    /** 勾选风险告知并开启实验性操控总开关。 */
    @Synchronized
    fun setMasterEnabled(context: Context, enabled: Boolean, riskAcceptedNow: Boolean = false): PhoneControlConfig {
        val ctx = ensure(context)
        val cur = _config.value
        val nextRisk = cur.riskAccepted || riskAcceptedNow
        val nextMaster = enabled && nextRisk
        return updateAndPersist(ctx, cur.copy(masterEnabled = nextMaster, riskAccepted = nextRisk))
    }

    @Synchronized
    fun setEngineMode(context: Context, mode: PhoneControlEngineMode): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(engineMode = mode))
    }

    @Synchronized
    fun setConfirmMode(context: Context, mode: PhoneControlConfirmMode): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(confirmMode = mode))
    }

    @Synchronized
    fun setTapFeedbackEnabled(context: Context, enabled: Boolean): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(tapFeedbackEnabled = enabled))
    }

    @Synchronized
    fun setScreenshotEnabled(context: Context, enabled: Boolean): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(screenshotEnabled = enabled))
    }

    @Synchronized
    fun setSomOverlayEnabled(context: Context, enabled: Boolean): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(somOverlayEnabled = enabled))
    }

    @Synchronized
    fun setOcrMode(context: Context, mode: PhoneControlOcrMode): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(ocrMode = mode))
    }

    /** 设置单轮连续写操作步数上限（传 0 表示关闭步数上限）。 */
    @Synchronized
    fun setMaxStepsPerSession(context: Context, maxSteps: Int): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(maxStepsPerSession = PhoneControlConfig.normalizeMaxSteps(maxSteps)))
    }

    /** 为白名单内的单个应用单独开启或关闭「总是 OCR 补盲」（半残无障碍应用一键固定补盲）。 */
    @Synchronized
    fun setPackageForceOcr(context: Context, packageName: String, forced: Boolean): PhoneControlConfig {
        val ctx = ensure(context)
        val pkg = packageName.trim()
        val cur = _config.value
        if (pkg.isEmpty() || pkg !in cur.allowedPackages) return cur
        val next = LinkedHashSet(cur.ocrForcedPackages).apply {
            if (forced) add(pkg) else remove(pkg)
        }
        return updateAndPersist(ctx, cur.copy(ocrForcedPackages = next))
    }

    /** 放行或移出白名单应用；命中硬黑名单的应用无论如何无法被写入白名单。 */
    @Synchronized
    fun setPackageAllowed(context: Context, packageName: String, allowed: Boolean): PhoneControlConfig {
        val ctx = ensure(context)
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return _config.value
        if (allowed && PhoneControlPolicy.isHardBlacklistedPackage(pkg)) {
            return _config.value
        }
        val next = LinkedHashSet(_config.value.allowedPackages).apply {
            if (allowed) add(pkg) else remove(pkg)
        }
        val nextForced = if (allowed) {
            _config.value.ocrForcedPackages
        } else {
            LinkedHashSet(_config.value.ocrForcedPackages).apply { remove(pkg) }
        }
        return updateAndPersist(ctx, _config.value.copy(allowedPackages = next, ocrForcedPackages = nextForced))
    }

    @Synchronized
    fun clearWhitelist(context: Context): PhoneControlConfig {
        val ctx = ensure(context)
        return updateAndPersist(ctx, _config.value.copy(allowedPackages = emptySet(), ocrForcedPackages = emptySet()))
    }

    @Synchronized
    fun recordAudit(context: Context, entry: PhoneControlAuditEntry) {
        val ctx = ensure(context)
        val updated = ArrayList<PhoneControlAuditEntry>(MAX_AUDIT_ENTRIES).apply {
            add(entry)
            addAll(_auditLogs.value.take(MAX_AUDIT_ENTRIES - 1))
        }
        _auditLogs.value = updated
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AUDIT_LOG, encodeAuditLogs(updated))
            .apply()
    }

    @Synchronized
    fun clearAuditLogs(context: Context) {
        val ctx = ensure(context)
        _auditLogs.value = emptyList()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_AUDIT_LOG)
            .apply()
    }

    private fun updateAndPersist(ctx: Context, next: PhoneControlConfig): PhoneControlConfig {
        _config.value = next
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MASTER_ENABLED, next.masterEnabled)
            .putBoolean(KEY_RISK_ACCEPTED, next.riskAccepted)
            .putString(KEY_ENGINE_MODE, next.engineMode.wireValue)
            .putString(KEY_CONFIRM_MODE, next.confirmMode.wireValue)
            .putBoolean(KEY_TAP_FEEDBACK, next.tapFeedbackEnabled)
            .putBoolean(KEY_SCREENSHOT_ENABLED, next.screenshotEnabled)
            .putBoolean(KEY_SOM_OVERLAY, next.somOverlayEnabled)
            .putString(KEY_OCR_MODE, next.ocrMode.wireValue)
            .putStringSet(KEY_OCR_FORCED_PACKAGES, LinkedHashSet(next.ocrForcedPackages))
            .putInt(KEY_MAX_STEPS, next.maxStepsPerSession)
            .putStringSet(KEY_ALLOWED_PACKAGES, LinkedHashSet(next.allowedPackages))
            .apply()
        return next
    }

    private fun encodeAuditLogs(entries: List<PhoneControlAuditEntry>): String {
        val arr = JSONArray()
        entries.take(MAX_AUDIT_ENTRIES).forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("ts", e.timestampMs)
                    .put("engine", e.engine?.wireValue.orEmpty())
                    .put("pkg", e.packageName)
                    .put("app", e.appLabel)
                    .put("action", e.actionType.wireValue)
                    .put("summary", e.summary)
                    .put("outcome", e.outcome.name)
                    .put("reason", e.reason),
            )
        }
        return arr.toString()
    }

    private fun decodeAuditLogs(raw: String?): List<PhoneControlAuditEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), MAX_AUDIT_ENTRIES)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val action = PhoneControlActionType.entries.firstOrNull {
                        it.wireValue == o.optString("action")
                    } ?: PhoneControlActionType.INSPECT
                    val outcome = runCatching {
                        PhoneControlAuditOutcome.valueOf(o.optString("outcome"))
                    }.getOrDefault(PhoneControlAuditOutcome.DENIED_POLICY)
                    add(
                        PhoneControlAuditEntry(
                            id = o.optString("id", "audit_$i"),
                            timestampMs = o.optLong("ts", 0L),
                            engine = PhoneControlEngineKind.fromWire(o.optString("engine")),
                            packageName = o.optString("pkg"),
                            appLabel = o.optString("app"),
                            actionType = action,
                            summary = o.optString("summary"),
                            outcome = outcome,
                            reason = o.optString("reason"),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
