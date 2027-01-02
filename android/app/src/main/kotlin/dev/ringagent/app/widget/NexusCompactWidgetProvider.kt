// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Nexus 2×2 桌面迷你方卡小组件（适配桌面空间紧凑场景）。
 *
 * 居中呈现正圆上半身特写 Muse 形象与在线状态，底部提供对话与实时视频双图标快捷入口。
 */
class NexusCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val views = NexusWidgetRenderer.buildCompact2x2(context)
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == NexusAppWidgetProvider.ACTION_REFRESH) {
            updateAllWidgets(context)
        }
    }

    companion object {
        /** 请求系统桌面固定 2×2 迷你方卡；不支持的桌面返回 false 由界面提示手动添加。 */
        fun requestPinToHomeScreen(context: Context): Boolean {
            val appWidgetManager = AppWidgetManager.getInstance(context) ?: return false
            if (!appWidgetManager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, NexusCompactWidgetProvider::class.java)
            return runCatching {
                appWidgetManager.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
        }

        internal fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val component = ComponentName(context, NexusCompactWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val views = NexusWidgetRenderer.buildCompact2x2(context)
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, views) }
            }
        }
    }
}
