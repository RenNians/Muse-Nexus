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
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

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
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            _lastUiEventElapsedMs.set(SystemClock.elapsedRealtime())
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.trim().orEmpty()
            val cls = event.className?.toString()?.trim().orEmpty()
            if (pkg.isEmpty() || cls.contains("Toast", ignoreCase = true)) return
            // 下拉通知栏/系统安全弹窗覆盖时显式记录 systemui，杜绝沿用过期白名单缓存。
            if (pkg == "com.android.systemui") {
                _foregroundContext.value = ForegroundAppContext(packageName = pkg, activityName = cls)
                return
            }
            val prev = _foregroundContext.value
            // 同一应用内弹出普通 Dialog/PopupWindow 时保留原真实 Activity 名，防止洗掉支付收银台等硬黑名单类名。
            val isGenericPopup = isGenericOverlayClassName(cls) &&
                PhoneControlPolicy.hardBlacklistReason(pkg, cls, false) == null
            val resolvedAct = if (prev != null && prev.packageName == pkg && isGenericPopup && prev.activityName.isNotBlank()) {
                prev.activityName
            } else {
                cls
            }
            _foregroundContext.value = ForegroundAppContext(
                packageName = pkg,
                activityName = resolvedAct,
            )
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

    /**
     * 安全解析当前前台活跃应用包名：
     * - 优先使用 `rootInActiveWindow`；若受浮层影响暂时为空，才在 `windows` 中查找活跃应用窗；
     * - 若任意可见应用窗口命中硬黑名单（如分屏银行/支付/设置），直接返回该黑名单包名以便上层硬拦截；
     * - 若当前焦点停留在系统弹窗/锁屏或找不到有效应用窗，严格 Fail-Closed 返回 `null`。
     */
    fun resolveActiveApplicationPackage(): String? {
        findHardBlacklistedVisibleWindowPackage()?.let { return it }
        val activeRootPkg = runCatching { rootInActiveWindow?.packageName?.toString()?.trim() }.getOrNull().orEmpty()
        if (activeRootPkg.isNotEmpty() && !isPassiveSelfOverlayWindow(activeRootPkg)) {
            return activeRootPkg
        }
        val winList = runCatching { windows }.getOrNull().orEmpty()
        // 若有系统/输入法安全窗当前获得焦点，严禁越过它去读底下的应用。
        val focusedSystem = winList.firstOrNull {
            (it.isFocused || it.isActive) && it.type == AccessibilityWindowInfo.TYPE_SYSTEM
        }
        val focusedSysPkg = runCatching { focusedSystem?.root?.packageName?.toString()?.trim() }.getOrNull().orEmpty()
        if (focusedSysPkg.isNotEmpty() && focusedSysPkg != packageName) {
            return focusedSysPkg
        }
        val appWindow = winList.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused)
        } ?: winList.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val appPkg = runCatching { appWindow?.root?.packageName?.toString()?.trim() }.getOrNull().orEmpty()
        return appPkg.ifBlank { null }
    }

    /** 实时读取当前活动窗口包名与原始节点列表（在调用内即时完成脱敏前采集）。 */
    fun captureRawTree(): Pair<ForegroundAppContext, List<RawUiNode>>? {
        // 先检查同屏所有可见窗口是否含硬黑名单应用（防分屏银行/支付/系统设置漏网）。
        findHardBlacklistedVisibleWindowPackage()?.let { blacklistedPkg ->
            return ForegroundAppContext(packageName = blacklistedPkg, activityName = "") to emptyList()
        }

        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = activeRoot?.packageName?.toString()?.trim().orEmpty()
        val winList = runCatching { windows }.getOrNull().orEmpty()

        // 选择主采集根节点：忽略自身非应用浮层（如灵动岛盖层），绝不忽略 Nexus 自身主应用窗口。
        val primaryRoot: AccessibilityNodeInfo = if (activeRoot != null && !isPassiveSelfOverlayWindow(activePkg)) {
            activeRoot
        } else {
            winList.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused)
            }?.root
                ?: winList.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
                ?: return null
        }

        val pkg = primaryRoot.packageName?.toString()?.trim().orEmpty()
            .ifBlank { _foregroundContext.value?.packageName.orEmpty() }
        val act = _foregroundContext.value?.takeIf { it.packageName == pkg }?.activityName.orEmpty()
        val nodes = ArrayList<RawUiNode>(128)
        var visitedCount = 0

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH || visitedCount >= MAX_VISITED_NODES || nodes.size >= MAX_RAW_NODES) {
                return
            }
            visitedCount++
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val bounds = UiNodeBounds(rect.left, rect.top, rect.right, rect.bottom)
            val nodePkg = node.packageName?.toString().orEmpty()
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable
            val checkable = node.isCheckable
            val password = node.isPassword
            val visible = node.isVisibleToUser
            val isCrossPackage = pkg.isNotEmpty() && nodePkg.isNotEmpty() && nodePkg != pkg

            // 仅把具备文字/交互/敏感语义或跨包信号的有效节点纳入配额，避免微信等深层空容器提前耗尽 MAX_RAW_NODES。
            val keepNode = isCrossPackage ||
                password ||
                (visible && bounds.isValid && (clickable || editable || scrollable || checkable || text.isNotBlank() || desc.isNotBlank()))
            if (keepNode) {
                nodes.add(
                    RawUiNode(
                        packageName = nodePkg,
                        text = text,
                        contentDesc = desc,
                        resourceId = node.viewIdResourceName.orEmpty(),
                        className = node.className?.toString().orEmpty(),
                        bounds = bounds,
                        visibleToUser = visible,
                        enabled = node.isEnabled,
                        clickable = clickable,
                        editable = editable,
                        scrollable = scrollable,
                        checked = if (checkable) node.isChecked else null,
                        password = password,
                    ),
                )
            }
            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (visitedCount >= MAX_VISITED_NODES || nodes.size >= MAX_RAW_NODES) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                visit(child, depth + 1)
            }
        }

        visit(primaryRoot, 0)

        // 若活动根是同应用轻量弹窗（如微信朋友圈点赞/评论浮窗）导致节点很少，补采同包主应用窗口节点以便上下文完整。
        if (pkg.isNotEmpty() && nodes.size < 8) {
            for (win in winList) {
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val winRoot = runCatching { win.root }.getOrNull() ?: continue
                if (winRoot == primaryRoot) continue
                val winPkg = winRoot.packageName?.toString()?.trim().orEmpty()
                if (winPkg == pkg) {
                    visit(winRoot, 0)
                    if (nodes.size >= MAX_RAW_NODES) break
                }
            }
        }

        return ForegroundAppContext(packageName = pkg, activityName = act) to nodes
    }

    private fun findHardBlacklistedVisibleWindowPackage(): String? {
        val winList = runCatching { windows }.getOrNull().orEmpty()
        for (win in winList) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val winPkg = runCatching { win.root?.packageName?.toString()?.trim() }.getOrNull().orEmpty()
            if (winPkg.isNotEmpty() && PhoneControlPolicy.isHardBlacklistedPackage(winPkg)) {
                return winPkg
            }
        }
        return null
    }

    private fun isPassiveSelfOverlayWindow(rootPkg: String): Boolean {
        if (rootPkg != packageName) return false
        val winList = runCatching { windows }.getOrNull().orEmpty()
        // 只要存在自身 TYPE_APPLICATION 窗口处于前台，绝不视为浮层（保持禁止操控 Nexus 自身界面铁律）。
        val hasSelfAppWindow = winList.any { win ->
            win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                runCatching { win.root?.packageName?.toString()?.trim() }.getOrNull() == packageName
        }
        if (hasSelfAppWindow) return false
        return winList.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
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

    /**
     * 通过无障碍 `ACTION_SET_TEXT` 原生输入中文/Unicode 文本，返回 `(writtenOk, submittedOk)`：
     * - 严禁盲目回落首个输入框，且同时校验 `isPassword` 与 [PhoneControlPolicy.isSensitiveNodeSignal]；
     * - Android 11+ 在 [submit] 为 true 时触发 `ACTION_IME_ENTER`，低版本如实返回 `submittedOk = false`。
     */
    fun tryNativeSetText(
        text: String,
        targetNode: UiNodeElement?,
        clearFirst: Boolean = false,
        submit: Boolean = false,
    ): Pair<Boolean, Boolean> {
        val root = rootInActiveWindow ?: return false to false
        val liveTarget = if (targetNode != null) {
            findMatchingLiveNode(root, targetNode, requireEditable = true)
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } ?: return false to false

        if (isLiveNodeSensitive(liveTarget)) return false to false
        if (!liveTarget.isFocused) {
            liveTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            liveTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = liveTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val submitted = if (ok && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                liveTarget.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
        } else {
            false
        }
        return ok to submitted
    }

    private fun isLiveNodeSensitive(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        return PhoneControlPolicy.isSensitiveNodeSignal(
            text = node.text?.toString().orEmpty(),
            contentDesc = node.contentDescription?.toString().orEmpty(),
            resourceId = node.viewIdResourceName.orEmpty(),
            className = node.className?.toString().orEmpty(),
            isPassword = node.isPassword,
        )
    }

    private fun isGenericOverlayClassName(className: String): Boolean {
        val shortName = className.substringAfterLast('.')
        return shortName.equals("Dialog", ignoreCase = true) ||
            shortName.equals("AlertDialog", ignoreCase = true) ||
            shortName.equals("PopupWindow", ignoreCase = true) ||
            shortName.equals("FrameLayout", ignoreCase = true) ||
            shortName.equals("LinearLayout", ignoreCase = true) ||
            shortName.equals("RelativeLayout", ignoreCase = true) ||
            shortName.equals("View", ignoreCase = true) ||
            className.startsWith("android.widget.")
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

    /**
     * Android 11+ 官方受控截屏（系统自动拦截 `FLAG_SECURE` 隐私窗口）。
     * 回调完全在后台线程执行，直接返回软件 [Bitmap]，省去主线程 2K 无损 PNG 编码与二次解码往返。
     */
    suspend fun takeControlledScreenshot(): EngineScreenshotResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return EngineScreenshotResult.Failure("无障碍受控截屏需要 Android 11 及以上系统")
        }
        val deferred = CompletableDeferred<EngineScreenshotResult>()
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            screenshotExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val outcome = runCatching {
                        val hwBuffer = result.hardwareBuffer
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, result.colorSpace)
                                ?: return@runCatching EngineScreenshotResult.Failure("系统返回空截图缓冲区")
                            val swBitmap = try {
                                hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hwBitmap.recycle()
                            }
                            if (swBitmap == null) {
                                return@runCatching EngineScreenshotResult.Failure("系统截图拷贝到软件画布失败")
                            }
                            EngineScreenshotResult.BitmapSuccess(
                                bitmap = swBitmap,
                                width = swBitmap.width,
                                height = swBitmap.height,
                            )
                        } finally {
                            hwBuffer.close()
                        }
                    }.getOrElse { err ->
                        EngineScreenshotResult.Failure("截屏解码失败：${err.message ?: err.javaClass.simpleName}")
                    }
                    if (!deferred.complete(outcome) && outcome is EngineScreenshotResult.BitmapSuccess) {
                        outcome.bitmap.recycle()
                    }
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
        val awaited = withTimeoutOrNull(5_000L) { deferred.await() }
        if (awaited != null) return awaited
        // 防超时瞬间竞态泄漏：若后台回调在超时边界刚完成并持有软件 Bitmap，立即回收。
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        deferred.invokeOnCompletion {
            val late = runCatching { deferred.getCompleted() }.getOrNull()
            if (late is EngineScreenshotResult.BitmapSuccess && !late.bitmap.isRecycled) {
                late.bitmap.recycle()
            }
        }
        return EngineScreenshotResult.Failure("无障碍截屏超时")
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

    companion object {
        private const val TAG = "PhoneControlA11y"
        private const val MAX_TREE_DEPTH = 64
        private const val MAX_VISITED_NODES = 3_000
        private const val MAX_RAW_NODES = 600

        private val screenshotExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "nexus-pc-a11y-shot").apply { isDaemon = true }
        }

        private val _lastUiEventElapsedMs = AtomicLong(0L)

        private val _activeService = MutableStateFlow<PhoneControlAccessibilityService?>(null)
        val activeService: StateFlow<PhoneControlAccessibilityService?> = _activeService.asStateFlow()

        private val _foregroundContext = MutableStateFlow<ForegroundAppContext?>(null)
        val foregroundContext: StateFlow<ForegroundAppContext?> = _foregroundContext.asStateFlow()

        fun isServiceConnected(): Boolean = _activeService.value != null

        /** 最近一次窗口/内容变化的单调时钟时间戳（毫秒），供事件驱动 UI 稳定收敛等待器使用。 */
        fun lastUiEventElapsedMs(): Long = _lastUiEventElapsedMs.get()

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
