// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import dev.ringagent.app.island.DynamicIslandAccessibilityService

/**
 * 轻量非拦截点击落点光圈与滑动轨迹视觉反馈覆盖层（可选开关，默认开启）。
 *
 * - 始终声明 `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`，绝不拦截用户触摸或抢占输入框焦点；
 * - 单次动画持续约 0.6s，播完即刻从 `WindowManager` 摘除，不在后台长期常驻空窗口；
 * - 优先复用已授权的无障碍覆盖层类型，否则降级使用 `TYPE_APPLICATION_OVERLAY`；两者均未授权时静默跳过。
 */
class TapFeedbackOverlay(
    private val appContext: Context,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun showTapRipple(x: Int, y: Int) {
        mainHandler.post {
            attachTransientEffect(durationMs = 600L) { hostCtx ->
                TapRippleEffectView(hostCtx, x.toFloat(), y.toFloat())
            }
        }
    }

    fun showSwipeTrail(x1: Int, y1: Int, x2: Int, y2: Int, swipeDurationMs: Int) {
        val totalMs = (swipeDurationMs.coerceIn(180, 900) + 260).toLong()
        mainHandler.post {
            attachTransientEffect(durationMs = totalMs) { hostCtx ->
                SwipeTrailEffectView(hostCtx, x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat())
            }
        }
    }

    private fun attachTransientEffect(
        durationMs: Long,
        createView: (Context) -> AnimatedFeedbackView,
    ) {
        val a11yCtx: Context? = PhoneControlAccessibilityService.activeService.value
            ?: DynamicIslandAccessibilityService.activeService.value
        val useA11y = a11yCtx != null
        if (!useA11y && !Settings.canDrawOverlays(appContext)) return

        val hostCtx = a11yCtx ?: appContext
        val wm = hostCtx.getSystemService(WindowManager::class.java) ?: return
        val windowType = if (useA11y) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val effectView = createView(hostCtx)
        val added = runCatching {
            wm.addView(effectView, params)
            true
        }.getOrDefault(false)
        if (!added) return

        effectView.startAnimation(durationMs) {
            runCatching { wm.removeViewImmediate(effectView) }
        }
    }

    private abstract class AnimatedFeedbackView(context: Context) : View(context) {
        protected var progress: Float = 0f

        fun startAnimation(durationMs: Long, onFinished: () -> Unit) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    progress = anim.animatedValue as Float
                    invalidate()
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = onFinished()
                        override fun onAnimationCancel(animation: Animator) = onFinished()
                    },
                )
                start()
            }
        }
    }

    private class TapRippleEffectView(
        context: Context,
        private val cx: Float,
        private val cy: Float,
    ) : AnimatedFeedbackView(context) {

        private val density = context.resources.displayMetrics.density
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            val alphaFactor = (1f - progress).coerceIn(0f, 1f)
            val radius = (10f + 34f * progress) * density
            fillPaint.color = Color.argb((110 * alphaFactor).toInt(), 56, 189, 248)
            ringPaint.color = Color.argb((235 * alphaFactor).toInt(), 56, 189, 248)
            canvas.drawCircle(cx, cy, (8f * (1f - progress * 0.35f)) * density, fillPaint)
            canvas.drawCircle(cx, cy, radius, ringPaint)
        }
    }

    private class SwipeTrailEffectView(
        context: Context,
        private val x1: Float,
        private val y1: Float,
        private val x2: Float,
        private val y2: Float,
    ) : AnimatedFeedbackView(context) {

        private val density = context.resources.displayMetrics.density
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 4.5f * density
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            val moveT = (progress / 0.72f).coerceIn(0f, 1f)
            val fadeT = if (progress <= 0.72f) 1f else ((1f - progress) / 0.28f).coerceIn(0f, 1f)
            val curX = x1 + (x2 - x1) * moveT
            val curY = y1 + (y2 - y1) * moveT
            linePaint.color = Color.argb((170 * fadeT).toInt(), 56, 189, 248)
            dotPaint.color = Color.argb((235 * fadeT).toInt(), 125, 211, 252)
            canvas.drawLine(x1, y1, curX, curY, linePaint)
            canvas.drawCircle(curX, curY, 10f * density, dotPaint)
        }
    }
}
