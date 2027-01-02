// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Nexus 4×2 桌面伴侣宽卡小组件（兼容 Android 9–16 全部主流桌面，零额外权限）。
 *
 * 展示自适应深浅色液态玻璃卡片、上半身特写 Muse 形象与实时在线状态，
 * 并提供一键打开对话、一键发起语音通话、一键发起实时视频通话的快捷入口。
 */
class NexusAppWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val views = NexusWidgetRenderer.buildCompanion4x2(context)
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            updateAllWidgets(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "dev.ringagent.widget.ACTION_REFRESH"

        /** 通知系统立即刷新桌面上所有 4×2 与 2×2 Nexus 小组件。 */
        fun requestRefresh(context: Context) {
            val app = context.applicationContext
            runCatching { updateAllWidgets(app) }
            runCatching { NexusCompactWidgetProvider.updateAllWidgets(app) }
        }

        /** 请求系统桌面固定 4×2 伴侣宽卡；不支持的桌面返回 false 由界面提示手动添加。 */
        fun requestPinToHomeScreen(context: Context): Boolean {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return false
            if (!appWidgetManager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, NexusAppWidgetProvider::class.java)
            return runCatching {
                appWidgetManager.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
        }

        internal fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val component = ComponentName(context, NexusAppWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val views = NexusWidgetRenderer.buildCompanion4x2(context)
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, views) }
            }
        }
    }
}
