// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.view.DisplayCutout
import android.view.WindowInsets
import android.view.WindowManager

/**
 * 屏幕尺寸、状态栏高度与前摄挖孔（DisplayCutout）系统适配器。
 *
 * 严格依赖 Android 标准系统 API 动态读取，绝不针对单一机型硬编码坐标；
 * 兼容居中挖孔、偏左/偏右挖孔、水滴屏、无挖孔与横竖屏旋转。
 */
object DynamicIslandDisplayAdapter {

    fun readMetrics(context: Context): DisplayCutoutMetrics {
        val resources = context.resources
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val wm = context.getSystemService(WindowManager::class.java)

        val screenWidthPx: Int
        val screenHeightPx: Int
        val cutout: DisplayCutout?
        val statusBarPx: Int

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val windowMetrics = wm.currentWindowMetrics
            screenWidthPx = windowMetrics.bounds.width().coerceAtLeast(1)
            screenHeightPx = windowMetrics.bounds.height().coerceAtLeast(1)
            val insets = windowMetrics.windowInsets
            // 部分机型在非 Activity 上下文中 currentWindowMetrics.displayCutout 可能为空，回退到 display.cutout。
            cutout = insets.displayCutout
                ?: wm.maximumWindowMetrics.windowInsets.displayCutout
                ?: runCatching { context.display?.cutout }.getOrNull()
            val barInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            statusBarPx = barInsets.top.takeIf { it > 0 } ?: resolveFallbackStatusBarPx(context)
        } else {
            val dm = resources.displayMetrics
            screenWidthPx = dm.widthPixels.coerceAtLeast(1)
            screenHeightPx = dm.heightPixels.coerceAtLeast(1)
            cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                wm?.defaultDisplay?.cutout
            } else {
                null
            }
            statusBarPx = resolveFallbackStatusBarPx(context)
        }

        val topCutoutRect = resolveTopCutoutRect(cutout)
        val centerFraction = topCutoutRect?.let { rect ->
            ((rect.left + rect.right) * 0.5f / screenWidthPx.toFloat()).coerceIn(0f, 1f)
        }

        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            screenWidthPx > screenHeightPx

        return DisplayCutoutMetrics(
            screenWidthDp = screenWidthPx / density,
            screenHeightDp = screenHeightPx / density,
            statusBarHeightDp = statusBarPx / density,
            cutoutCenterXFraction = centerFraction,
            cutoutWidthDp = (topCutoutRect?.width() ?: 0) / density,
            cutoutTopDp = (topCutoutRect?.top ?: 0) / density,
            cutoutBottomDp = (topCutoutRect?.bottom ?: 0) / density,
            isLandscape = isLandscape,
        )
    }

    private fun resolveTopCutoutRect(cutout: DisplayCutout?): Rect? {
        if (cutout == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val topRect = cutout.boundingRectTop
            if (!topRect.isEmpty) return topRect
        }
        return cutout.boundingRects.firstOrNull { !it.isEmpty && it.top <= 16 }
    }

    private fun resolveFallbackStatusBarPx(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fallback = (32 * context.resources.displayMetrics.density).toInt()
        return if (resId > 0) {
            context.resources.getDimensionPixelSize(resId).coerceAtLeast(fallback / 2)
        } else {
            fallback
        }
    }
}
