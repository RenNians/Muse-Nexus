// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全部原生手机端工具的本机隐私授权持久化仓库。
 *
 * - 首次初始化按 [MuseToolPermissionPolicy.defaultEnabledToolIds] 落盘（5 开 12 关）；
 * - 每次读写都会防呆确保已初始化，兼容前台服务先于主界面拉起的后台场景；
 * - 状态变更通过 [enabledTools] 暴露给协议控制器、执行器与 UI，避免双向循环依赖。
 */
object MuseToolPermissionsStore {
    private const val PREFS = "muse_tool_permissions_v1"
    private const val KEY_INITIALIZED = "initialized_v1"
    private const val KEY_ALLOW_PREFIX = "allow_"

    private val _enabledTools = MutableStateFlow(MuseToolPermissionPolicy.defaultEnabledToolIds)
    val enabledTools: StateFlow<Set<String>> = _enabledTools.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            val defaults = MuseToolPermissionPolicy.defaultEnabledToolIds
            val editor = prefs.edit().putBoolean(KEY_INITIALIZED, true)
            MuseToolCatalog.tools.forEach { tool ->
                editor.putBoolean(KEY_ALLOW_PREFIX + tool.id, tool.id in defaults)
            }
            editor.apply()
            _enabledTools.value = defaults
            return
        }
        val loaded = MuseToolCatalog.tools
            .filter { tool ->
                val fallback = tool.id in MuseToolPermissionPolicy.defaultEnabledToolIds
                prefs.getBoolean(KEY_ALLOW_PREFIX + tool.id, fallback)
            }
            .mapTo(LinkedHashSet()) { it.id }
        _enabledTools.value = MuseToolPermissionPolicy.normalize(loaded)
    }

    private fun ensure(context: Context): Context {
        if (appContext == null) init(context)
        return appContext ?: context.applicationContext
    }

    fun currentEnabled(context: Context): Set<String> {
        ensure(context)
        return _enabledTools.value
    }

    fun isEnabled(context: Context, toolId: String): Boolean {
        ensure(context)
        return MuseToolPermissionPolicy.isEnabled(toolId, _enabledTools.value)
    }

    @Synchronized
    fun setEnabled(context: Context, toolId: String, enabled: Boolean): Set<String> {
        val ctx = ensure(context)
        if (toolId !in MuseToolPermissionPolicy.allToolIds) return _enabledTools.value
        val next = _enabledTools.value.toMutableSet().apply {
            if (enabled) add(toolId) else remove(toolId)
        }
        val normalized = MuseToolPermissionPolicy.normalize(next)
        _enabledTools.value = normalized
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIALIZED, true)
            .putBoolean(KEY_ALLOW_PREFIX + toolId, enabled)
            .apply()
        return normalized
    }

    /** 恢复至首次安装的推荐默认策略（4 项核心能力开启，4 项高敏能力关闭）。 */
    @Synchronized
    fun resetToDefaults(context: Context): Set<String> {
        val ctx = ensure(context)
        val defaults = MuseToolPermissionPolicy.defaultEnabledToolIds
        persistAll(ctx, defaults)
        return defaults
    }

    /** 一键关闭全部手机端工具，不再向云端暴露任何可控设备能力。 */
    @Synchronized
    fun disableAll(context: Context): Set<String> {
        val ctx = ensure(context)
        persistAll(ctx, emptySet())
        return emptySet()
    }

    private fun persistAll(ctx: Context, target: Set<String>) {
        val normalized = MuseToolPermissionPolicy.normalize(target)
        _enabledTools.value = normalized
        val editor = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIALIZED, true)
        MuseToolCatalog.tools.forEach { tool ->
            editor.putBoolean(KEY_ALLOW_PREFIX + tool.id, tool.id in normalized)
        }
        editor.apply()
    }
}
