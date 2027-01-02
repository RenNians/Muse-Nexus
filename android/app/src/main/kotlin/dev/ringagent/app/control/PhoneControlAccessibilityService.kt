// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/**
 * 独立的 6B 实验性受控手机操控无障碍服务（零 Root 默认引擎）。
 *
 * 与现有零读屏的 [dev.ringagent.app.island.DynamicIslandAccessibilityService] 严格物理隔离：
 * - 不开启 6B 实验性操控时，用户无需在系统中开启本服务；
 * - 不跨异步调用长期持有 `AccessibilityNodeInfo`，每次读取即时转为纯 Kotlin [RawUiNode] 并释放引用；
 * - 实时追踪前台窗口切换事件，供协调器执行“用户切走自动熔断”保护。
 */
class PhoneControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _activeService.value = this
        Log.i(TAG, "PhoneControlAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.trim().orEmpty()
            val cls = event.className?.toString()?.trim().orEmpty()
            // 忽略非全屏弹窗/输入法/系统状态栏覆盖，避免误覆盖真实前台 App 识别。
            if (pkg.isNotEmpty() && pkg != "com.android.systemui" && !cls.contains("Toast", ignoreCase = true)) {
                _foregroundContext.value = ForegroundAppContext(
                    packageName = pkg,
                    activityName = cls,
                )
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "PhoneControlAccessibilityService interrupted")
    }

    override fun onDestroy() {
        if (_activeService.value === this) {
            _activeService.value = null
        }
        Log.i(TAG, "PhoneControlAccessibilityService destroyed")
        super.onDestroy()
    }

    /** 实时读取当前活动窗口包名与原始节点列表（在调用内即时完成脱敏前采集）。 */
    fun captureRawTree(): Pair<ForegroundAppContext, List<RawUiNode>>? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString()?.trim().orEmpty()
            .ifBlank { _foregroundContext.value?.packageName.orEmpty() }
        val act = _foregroundContext.value?.takeIf { it.packageName == pkg }?.activityName.orEmpty()
        val nodes = ArrayList<RawUiNode>(96)

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH || nodes.size >= MAX_RAW_NODES) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val bounds = UiNodeBounds(rect.left, rect.top, rect.right, rect.bottom)
            nodes.add(
                RawUiNode(
                    text = node.text?.toString().orEmpty(),
                    contentDesc = node.contentDescription?.toString().orEmpty(),
                    resourceId = node.viewIdResourceName.orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    bounds = bounds,
                    visibleToUser = node.isVisibleToUser,
                    enabled = node.isEnabled,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checked = if (node.isCheckable) node.isChecked else null,
                    password = node.isPassword,
                ),
            )
            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                visit(child, depth + 1)
            }
        }

        visit(root, 0)
        return ForegroundAppContext(packageName = pkg, activityName = act) to nodes
    }

    /** 尝试按匹配控件的原生无障碍点击；返回 false 时由上层回落坐标手势点击。 */
    fun tryClickMatchedNode(targetNode: UiNodeElement): Boolean {
        val root = rootInActiveWindow ?: return false
        val matched = findMatchingLiveNode(root, targetNode, requireEditable = false) ?: return false
        if (matched.isPassword) return false
        var cursor: AccessibilityNodeInfo? = matched
        var hops = 0
        while (cursor != null && hops < 4) {
            if (cursor.isClickable) {
                return cursor.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cursor = cursor.parent
            hops++
        }
        return false
    }

    /** 通过无障碍 `ACTION_SET_TEXT` 原生输入中文/Unicode 文本（严禁向密码框写入）。 */
    fun tryNativeSetText(text: String, targetNode: UiNodeElement?): Boolean {
        val root = rootInActiveWindow ?: return false
        val liveTarget = if (targetNode != null) {
            findMatchingLiveNode(root, targetNode, requireEditable = true)
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } ?: findFirstEditableNode(root) ?: return false

        if (liveTarget.isPassword) return false
        if (!liveTarget.isFocused) {
            liveTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            liveTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return liveTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** 通过系统 `dispatchGesture` 派发精确单指点击手势。 */
    suspend fun dispatchTapGesture(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build(), 2_500L)
    }

    /** 通过系统 `dispatchGesture` 派发平滑单指滑动手势。 */
    suspend fun dispatchSwipeGesture(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.toLong())
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build(), durationMs + 2_500L)
    }

    /** 执行白名单安全全局导航动作。 */
    fun performSafeGlobalKey(key: PhoneControlSafeKey): Boolean {
        val action = when (key) {
            PhoneControlSafeKey.BACK -> GLOBAL_ACTION_BACK
            PhoneControlSafeKey.HOME -> GLOBAL_ACTION_HOME
            PhoneControlSafeKey.RECENTS -> GLOBAL_ACTION_RECENTS
        }
        return performGlobalAction(action)
    }

    /** Android 11+ 官方受控截屏（系统自动拦截 `FLAG_SECURE` 隐私窗口）。 */
    suspend fun takeControlledScreenshot(): EngineScreenshotResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return EngineScreenshotResult.Failure("无障碍受控截屏需要 Android 11 及以上系统")
        }
        val deferred = CompletableDeferred<EngineScreenshotResult>()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val outcome = runCatching {
                        val hwBuffer = result.hardwareBuffer
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, result.colorSpace)
                                ?: return@runCatching EngineScreenshotResult.Failure("系统返回空截图缓冲区")
                            val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap.recycle()
                            try {
                                val out = ByteArrayOutputStream()
                                swBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                EngineScreenshotResult.Success(
                                    pngBytes = out.toByteArray(),
                                    width = swBitmap.width,
                                    height = swBitmap.height,
                                )
                            } finally {
                                swBitmap.recycle()
                            }
                        } finally {
                            hwBuffer.close()
                        }
                    }.getOrElse { err ->
                        EngineScreenshotResult.Failure("截屏解码失败：${err.message ?: err.javaClass.simpleName}")
                    }
                    deferred.complete(outcome)
                }

                override fun onFailure(errorCode: Int) {
                    val outcome = if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                        EngineScreenshotResult.BlockedSecure("当前页面声明了系统 FLAG_SECURE 隐私保护，已自动拒绝截屏。")
                    } else {
                        EngineScreenshotResult.Failure("系统截屏返回错误码：$errorCode")
                    }
                    deferred.complete(outcome)
                }
            },
        )
        return withTimeoutOrNull(5_000L) { deferred.await() }
            ?: EngineScreenshotResult.Failure("无障碍截屏超时")
    }

    private suspend fun dispatchGestureAwait(description: GestureDescription, timeoutMs: Long): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val accepted = withContext(Dispatchers.Main.immediate) {
            dispatchGesture(
                description,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        deferred.complete(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        deferred.complete(false)
                    }
                },
                null,
            )
        }
        if (!accepted) return false
        return withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
    }

    private fun findMatchingLiveNode(
        root: AccessibilityNodeInfo,
        target: UiNodeElement,
        requireEditable: Boolean,
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = -1
        val rect = Rect()

        fun scan(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH) return
            if (node.isVisibleToUser && (!requireEditable || node.isEditable)) {
                node.getBoundsInScreen(rect)
                var score = 0
                if (rect.left == target.bounds.left && rect.top == target.bounds.top &&
                    rect.right == target.bounds.right && rect.bottom == target.bounds.bottom
                ) {
                    score += 10
                }
                if (target.resourceId.isNotBlank() && node.viewIdResourceName == target.resourceId) {
                    score += 6
                }
                if (target.text.isNotBlank() && node.text?.toString()?.trim() == target.text) {
                    score += 4
                }
                if (target.contentDesc.isNotBlank() && node.contentDescription?.toString()?.trim() == target.contentDesc) {
                    score += 3
                }
                if (score > bestScore && score >= 6) {
                    bestScore = score
                    best = node
                }
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                scan(child, depth + 1)
            }
        }

        scan(root, 0)
        return best
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun scan(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > MAX_TREE_DEPTH) return null
            if (node.isVisibleToUser && node.isEditable && !node.isPassword) return node
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                scan(child, depth + 1)?.let { return it }
            }
            return null
        }
        return scan(root, 0)
    }

    companion object {
        private const val TAG = "PhoneControlA11y"
        private const val MAX_TREE_DEPTH = 32
        private const val MAX_RAW_NODES = 600

        private val _activeService = MutableStateFlow<PhoneControlAccessibilityService?>(null)
        val activeService: StateFlow<PhoneControlAccessibilityService?> = _activeService.asStateFlow()

        private val _foregroundContext = MutableStateFlow<ForegroundAppContext?>(null)
        val foregroundContext: StateFlow<ForegroundAppContext?> = _foregroundContext.asStateFlow()

        fun isServiceConnected(): Boolean = _activeService.value != null

        fun isEnabledInSettings(context: Context): Boolean {
            if (_activeService.value != null) return true
            val enabled = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            }.getOrNull().orEmpty()
            if (enabled.isBlank()) return false
            val expected = ComponentName(context, PhoneControlAccessibilityService::class.java)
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
