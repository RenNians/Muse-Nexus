// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 最小权限灵动岛无障碍覆盖层服务（零 Root、零读屏）。
 *
 * 仅用于两件事：
 * 1. 提供 `TYPE_ACCESSIBILITY_OVERLAY` 系统窗口上下文，使灵动岛能够绘制在系统状态栏与前摄挖孔之上、
 *    完整响应点击与手势，同时因窗口仅包住中间胶囊，绝不影响左右两侧下拉通知栏与控制中心；
 * 2. 通过轻量 `TYPE_WINDOW_STATE_CHANGED` 感知系统下拉通知中心/控制中心展开态，自动让位避让。
 *
 * 隐私边界：配置中明确声明 `canRetrieveWindowContent="false"`，不读取任何屏幕文字或控件树。
 */
class DynamicIslandAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _activeService.value = this
        _systemShadeVisible.value = false
        Log.i(TAG, "DynamicIslandAccessibilityService connected (TYPE_ACCESSIBILITY_OVERLAY ready)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString().orEmpty()
        val cls = event.className?.toString().orEmpty()
        if (pkg.isBlank()) return

        val isSystemUi = pkg == "com.android.systemui"
        val isShadeOrPanel = isSystemUi && (
            cls.contains("Shade", ignoreCase = true) ||
                cls.contains("Panel", ignoreCase = true) ||
                cls.contains("QuickSettings", ignoreCase = true) ||
                cls.contains("ControlCenter", ignoreCase = true)
            )
        _systemShadeVisible.value = isShadeOrPanel
    }

    override fun onInterrupt() {
        // 无障碍反馈中断无需特殊清理，窗口生命周期交由 DynamicIslandWindowHost 统一管理。
    }

    override fun onDestroy() {
        if (_activeService.value === this) {
            _activeService.value = null
            _systemShadeVisible.value = false
        }
        Log.i(TAG, "DynamicIslandAccessibilityService destroyed")
        super.onDestroy()
    }

    companion object {
        private const val TAG = "IslandA11yService"

        private val _activeService = MutableStateFlow<DynamicIslandAccessibilityService?>(null)
        val activeService: StateFlow<DynamicIslandAccessibilityService?> = _activeService.asStateFlow()

        private val _systemShadeVisible = MutableStateFlow(false)
        val systemShadeVisible: StateFlow<Boolean> = _systemShadeVisible.asStateFlow()

        /** 检查当前无障碍覆盖层服务是否已在系统设置中开启并连接。 */
        fun isServiceConnected(): Boolean = _activeService.value != null

        /** 兼容进程冷启动阶段检查系统设置开关状态。 */
        fun isEnabledInSettings(context: Context): Boolean {
            if (_activeService.value != null) return true
            val enabled = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            }.getOrNull().orEmpty()
            if (enabled.isBlank()) return false
            val expected = ComponentName(context, DynamicIslandAccessibilityService::class.java)
            val flat = expected.flattenToString()
            val shortFlat = expected.flattenToShortString()
            return enabled.split(':').any { token ->
                token.equals(flat, ignoreCase = true) || token.equals(shortFlat, ignoreCase = true)
            }
        }

        fun buildAccessibilitySettingsIntent(): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
