// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.ringagent.app.AppearanceStore
import dev.ringagent.app.DynamicIslandController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private class IslandOverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun onAttach() {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDetach() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }
}

/**
 * 灵动岛双模式全局窗口宿主（120fps 零 relayoutWindow + 双模式自动热切换）：
 *
 * 1. **真·挖孔融合模式（优先，零 Root）**：当用户已授权最小权限 [DynamicIslandAccessibilityService]
 *    且开启挖孔融合偏好时，使用 `TYPE_ACCESSIBILITY_OVERLAY` 挂载窗口，层级高于系统状态栏，
 *    可精准包住前摄挖孔并响应全区域触摸，同时保持左右两侧状态栏下拉 100% 畅通；
 * 2. **标准悬浮窗降级模式（默认兜底）**：未授权无障碍时自动退回 `TYPE_APPLICATION_OVERLAY`，
 *    并借助 [DynamicIslandGeometry] 将锚点安全落在状态栏底边下方，杜绝上半部分点不动。
 */
class DynamicIslandWindowHost(
    private val appContext: Context,
    private val onReturnToCall: () -> Unit,
    private val onToggleSpeaker: () -> Unit,
    private val onToggleMute: () -> Unit,
    private val onHangup: () -> Unit,
    private val onConfirmFile: (transferId: String) -> Unit = {},
    private val onConfirmAllFiles: () -> Unit = {},
    private val onRejectFile: (transferId: String) -> Unit = {},
    private val onOpenFile: (transferId: String, forceChooser: Boolean) -> Unit = { _, _ -> },
    private val onOpenAppChat: () -> Unit = {},
    private val onQuickCall: () -> Unit = {},
    private val onPhoneControlEmergencyStop: () -> Unit = {},
    private val onPhoneControlConfirm: (Boolean) -> Unit = {},
    private val onTogglePhoneControlMaster: () -> Unit = {},
    private val onOpenPhoneControlSettings: () -> Unit = {},
    private val onPhoneControlQuickScan: () -> Unit = {},
    private val onPhoneControlHighResShare: () -> Unit = {},
    private val onCyclePhoneControlOcrMode: () -> Unit = {},
    private val onResetPhoneControlSteps: () -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var stateJob: Job? = null
    private var appearanceJob: Job? = null
    private var a11yJob: Job? = null
    private var shadeJob: Job? = null
    private var displayCallbacksRegistered: Boolean = false

    private val displayManager: DisplayManager? by lazy {
        appContext.getSystemService(DisplayManager::class.java)
    }

    /** 监听横竖屏旋转、折叠屏内外屏展开/折起与外接屏变化，即时重算灵动岛几何锚点与画布尺寸。 */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = scheduleDisplayMetricsRefresh()
        override fun onDisplayRemoved(displayId: Int) = scheduleDisplayMetricsRefresh()
        override fun onDisplayChanged(displayId: Int) = scheduleDisplayMetricsRefresh()
    }

    private val configCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            scheduleDisplayMetricsRefresh()
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    private val pendingDisplayRefreshRunnable = Runnable {
        val cfg = AppearanceStore.state.value
        refreshPlacementAndLayout(cfg.islandTopOffsetDp, cfg.islandCompactScale)
    }

    private var activeWindowManager: WindowManager? = null
    private var attachedWithA11y: Boolean = false
    private var overlayView: ComposeView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var lifecycleOwner: IslandOverlayLifecycleOwner? = null
    private var windowExpanded: Boolean = false

    /** 由宿主握手驱动的内容展开态：画布扩容 layout 完成后才放行弹簧，收起落稳后再缩画布。 */
    private val contentExpanded = mutableStateOf(false)
    private val currentPlacement = mutableStateOf(computeCurrentPlacement(useA11y = false))

    fun start() {
        if (stateJob != null) return
        registerDisplayObservers()

        stateJob = scope.launch {
            // 使用 collectLatest，防止短暂闪过 Hidden 时 170ms 延迟阻塞紧随到达的活跃状态。
            DynamicIslandController.snapshot.collectLatest { snap ->
                overlayView?.visibility = if (snap.captureSuppressed) View.INVISIBLE else View.VISIBLE
                val primary = snap.primary
                if (primary is DynamicIslandState.Hidden) {
                    contentExpanded.value = false
                    delay(170L)
                    if (DynamicIslandController.snapshot.value.primary is DynamicIslandState.Hidden) {
                        detachOverlay()
                    }
                } else {
                    val wantExpanded = isStateExpanded(primary)
                    val wantA11y = shouldUseAccessibilityLayer()
                    if (overlayView != null && attachedWithA11y != wantA11y) {
                        detachOverlaySync()
                    }
                    if (overlayView == null) {
                        ensureOverlayAttached(initialExpanded = wantExpanded)
                    } else if (wantExpanded) {
                        if (windowExpanded) {
                            contentExpanded.value = true
                        } else {
                            applyWindowBounds(expanded = true) {
                                val latest = DynamicIslandController.snapshot.value.primary
                                if (latest !is DynamicIslandState.Hidden && isStateExpanded(latest)) {
                                    contentExpanded.value = true
                                }
                            }
                        }
                    } else {
                        contentExpanded.value = false
                    }
                }
            }
        }

        appearanceJob = scope.launch {
            AppearanceStore.state.collect { cfg ->
                val wantA11y = shouldUseAccessibilityLayer()
                if (overlayView != null && attachedWithA11y != wantA11y) {
                    reattachPreservingState()
                } else {
                    refreshPlacementAndLayout(cfg.islandTopOffsetDp, cfg.islandCompactScale)
                }
            }
        }

        a11yJob = scope.launch {
            DynamicIslandAccessibilityService.activeService.collect {
                val wantA11y = shouldUseAccessibilityLayer()
                if (overlayView != null && attachedWithA11y != wantA11y) {
                    reattachPreservingState()
                } else if (overlayView == null) {
                    refreshAttachmentIfNeeded()
                }
            }
        }

        shadeJob = scope.launch {
            DynamicIslandAccessibilityService.systemShadeVisible.collect { shadeVisible ->
                updateShadeTouchPassthrough(shadeVisible)
            }
        }
    }

    /** 权限刚授权或开关刚打开时主动尝试挂载，避免等待下一次状态变更。 */
    fun refreshAttachmentIfNeeded() {
        runOnMain {
            val current = DynamicIslandController.snapshot.value.primary
            if (current !is DynamicIslandState.Hidden) {
                val wantA11y = shouldUseAccessibilityLayer()
                when {
                    overlayView == null -> ensureOverlayAttached(initialExpanded = isStateExpanded(current))
                    attachedWithA11y != wantA11y -> reattachPreservingState()
                    else -> {
                        val cfg = AppearanceStore.state.value
                        refreshPlacementAndLayout(cfg.islandTopOffsetDp, cfg.islandCompactScale)
                    }
                }
            }
        }
    }

    fun destroy() {
        unregisterDisplayObservers()
        stateJob?.cancel()
        stateJob = null
        appearanceJob?.cancel()
        appearanceJob = null
        a11yJob?.cancel()
        a11yJob = null
        shadeJob?.cancel()
        shadeJob = null
        detachOverlay()
        scope.cancel()
    }

    private fun shouldUseAccessibilityLayer(): Boolean {
        val cfg = AppearanceStore.state.value
        return cfg.islandPreferCutoutOverlay && DynamicIslandAccessibilityService.activeService.value != null
    }

    private fun computeCurrentPlacement(
        useA11y: Boolean,
        offsetDp: Float = AppearanceStore.state.value.islandTopOffsetDp,
        compactScale: Float = AppearanceStore.state.value.islandCompactScale,
    ): IslandWindowPlacement {
        val hostCtx: Context = DynamicIslandAccessibilityService.activeService.value ?: appContext
        val metrics = DynamicIslandDisplayAdapter.readMetrics(hostCtx)
        return DynamicIslandGeometry.computePlacement(
            metrics = metrics,
            usingAccessibilityOverlay = useA11y,
            userOffsetDp = offsetDp,
            compactScale = compactScale,
        )
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun reattachPreservingState() {
        runOnMain {
            detachOverlaySync()
            val latest = DynamicIslandController.snapshot.value.primary
            if (latest !is DynamicIslandState.Hidden) {
                ensureOverlayAttached(initialExpanded = isStateExpanded(latest))
            }
        }
    }

    /** 系统下拉通知栏/控制中心展开期间将隐藏的灵动岛窗口设为不可触摸，避免隐形窗口吞噬系统面板点击。 */
    private fun updateShadeTouchPassthrough(shadeVisible: Boolean) {
        mainHandler.post {
            val view = overlayView ?: return@post
            val params = overlayParams ?: return@post
            if (!attachedWithA11y) return@post
            val wantNonTouchable = shadeVisible
            val hasNonTouchable = (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (wantNonTouchable != hasNonTouchable) {
                params.flags = if (wantNonTouchable) {
                    params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
                runCatching { activeWindowManager?.updateViewLayout(view, params) }
            }
        }
    }

    private fun refreshPlacementAndLayout(offsetDp: Float, compactScale: Float) {
        mainHandler.post {
            val nextPlacement = computeCurrentPlacement(
                useA11y = attachedWithA11y,
                offsetDp = offsetDp,
                compactScale = compactScale,
            )
            currentPlacement.value = nextPlacement
            val view = overlayView ?: return@post
            val params = overlayParams ?: return@post
            val nextY = dpToPx(nextPlacement.anchorTopDp)
            val targetW = dpToPx(if (windowExpanded) nextPlacement.expandedWindowWidthDp else nextPlacement.compactWindowWidthDp)
            val targetH = dpToPx(if (windowExpanded) nextPlacement.expandedWindowHeightDp else nextPlacement.compactWindowHeightDp)
            if (params.y != nextY || params.width != targetW || params.height != targetH) {
                params.y = nextY
                params.width = targetW
                params.height = targetH
                runCatching { activeWindowManager?.updateViewLayout(view, params) }
            }
        }
    }

    private fun applyWindowBounds(expanded: Boolean, onLaidOut: (() -> Unit)? = null) {
        val action = Runnable {
            val view = overlayView ?: return@Runnable
            val params = overlayParams ?: return@Runnable
            val placement = computeCurrentPlacement(useA11y = attachedWithA11y)
            currentPlacement.value = placement
            val targetW = dpToPx(if (expanded) placement.expandedWindowWidthDp else placement.compactWindowWidthDp)
            val targetH = dpToPx(if (expanded) placement.expandedWindowHeightDp else placement.compactWindowHeightDp)
            val targetY = dpToPx(placement.anchorTopDp)
            if (params.width != targetW || params.height != targetH || params.y != targetY) {
                params.width = targetW
                params.height = targetH
                params.y = targetY
                windowExpanded = expanded
                runCatching { activeWindowManager?.updateViewLayout(view, params) }
            }
            if (onLaidOut != null) {
                view.requestLayout()
                view.doOnLayout { onLaidOut() }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    private fun ensureOverlayAttached(initialExpanded: Boolean = false) {
        runOnMain {
            if (overlayView != null) return@runOnMain

            val a11yService = DynamicIslandAccessibilityService.activeService.value
            val useA11y = AppearanceStore.state.value.islandPreferCutoutOverlay && a11yService != null
            if (!useA11y && !Settings.canDrawOverlays(appContext)) {
                Log.w(TAG, "Neither Accessibility overlay nor SYSTEM_ALERT_WINDOW granted; skipping attach")
                return@runOnMain
            }

            val hostContext: Context = if (useA11y) a11yService!! else appContext
            val wm = hostContext.getSystemService(WindowManager::class.java) ?: return@runOnMain
            val placement = computeCurrentPlacement(useA11y = useA11y)
            currentPlacement.value = placement

            val owner = IslandOverlayLifecycleOwner()
            owner.onAttach()

            val view = ComposeView(hostContext).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        val snapshot by DynamicIslandController.snapshot.collectAsState()
                        val shadeVisible by DynamicIslandAccessibilityService.systemShadeVisible.collectAsState()
                        val livePlacement = currentPlacement.value
                        DynamicIslandMorphSurface(
                            snapshot = snapshot,
                            placement = livePlacement,
                            shadeOccluding = useA11y && shadeVisible,
                            animationExpanded = contentExpanded.value,
                            onCollapseSettled = {
                                val latest = DynamicIslandController.snapshot.value.primary
                                if (latest !is DynamicIslandState.Hidden &&
                                    !isStateExpanded(latest) &&
                                    !contentExpanded.value
                                ) {
                                    applyWindowBounds(expanded = false)
                                }
                            },
                            onUserInteractingChanged = { interacting ->
                                DynamicIslandController.setUserInteracting(interacting)
                            },
                            onToggleExpand = { DynamicIslandController.toggleExpanded() },
                            onCollapse = { DynamicIslandController.collapseCurrent() },
                            onDismissTransient = { DynamicIslandController.dismissTransient() },
                            onReturnToCall = {
                                if ((snapshot.primary as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onReturnToCall()
                                }
                            },
                            onToggleSpeaker = {
                                if ((snapshot.primary as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.toggleDemoSpeaker()
                                } else {
                                    onToggleSpeaker()
                                }
                            },
                            onToggleMute = {
                                if ((snapshot.primary as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.toggleDemoMute()
                                } else {
                                    onToggleMute()
                                }
                            },
                            onHangup = {
                                if ((snapshot.primary as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onHangup()
                                }
                            },
                            onConfirmFile = { id ->
                                if (id.startsWith("demo-")) {
                                    DynamicIslandController.completeDemoFile(id)
                                } else {
                                    onConfirmFile(id)
                                }
                            },
                            onConfirmAllFiles = {
                                val hub = snapshot.primary as? DynamicIslandState.FileHub
                                if (hub?.isDemo == true) {
                                    DynamicIslandController.completeAllDemoFiles()
                                } else {
                                    onConfirmAllFiles()
                                }
                            },
                            onRejectFile = { id ->
                                if (id.startsWith("demo-")) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onRejectFile(id)
                                }
                            },
                            onOpenFile = { id, forceChooser ->
                                if (id.startsWith("demo-")) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    DynamicIslandController.dismissTransient()
                                    onOpenFile(id, forceChooser)
                                }
                            },
                            onOpenAppChat = {
                                DynamicIslandController.dismissTransient()
                                onOpenAppChat()
                            },
                            onQuickCall = {
                                DynamicIslandController.dismissTransient()
                                onQuickCall()
                            },
                            onPhoneControlEmergencyStop = {
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onPhoneControlEmergencyStop()
                                }
                            },
                            onPhoneControlConfirm = { approved ->
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onPhoneControlConfirm(approved)
                                }
                            },
                            onTogglePhoneControlMaster = {
                                onTogglePhoneControlMaster()
                            },
                            onOpenPhoneControlSettings = {
                                DynamicIslandController.collapseCurrent()
                                onOpenPhoneControlSettings()
                            },
                            onPhoneControlQuickScan = {
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onPhoneControlQuickScan()
                                }
                            },
                            onPhoneControlHighResShare = {
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onPhoneControlHighResShare()
                                }
                            },
                            onCyclePhoneControlOcrMode = {
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo != true) {
                                    onCyclePhoneControlOcrMode()
                                }
                            },
                            onResetPhoneControlSteps = {
                                val pc = snapshot.primary as? DynamicIslandState.PhoneControlActive
                                if (pc?.isDemo != true) {
                                    onResetPhoneControlSteps()
                                }
                            },
                        )
                    }
                }
            }

            val windowType = if (useA11y) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val initW = dpToPx(if (initialExpanded) placement.expandedWindowWidthDp else placement.compactWindowWidthDp)
            val initH = dpToPx(if (initialExpanded) placement.expandedWindowHeightDp else placement.compactWindowHeightDp)
            val topY = dpToPx(placement.anchorTopDp)

            val params = WindowManager.LayoutParams(
                initW,
                initH,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // 禁止系统自动按状态栏/导航栏 Insets 下推窗口，确保无障碍盖层能够精准覆盖挖孔区。
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            runCatching {
                wm.addView(view, params)
                activeWindowManager = wm
                attachedWithA11y = useA11y
                overlayView = view
                overlayParams = params
                lifecycleOwner = owner
                windowExpanded = initialExpanded
                contentExpanded.value = initialExpanded
                Log.i(
                    TAG,
                    "Dynamic Island attached mode=${if (useA11y) "ACCESSIBILITY" else "STANDARD"} " +
                        "y=$topY size=${initW}x${initH} splitWings=${placement.useCutoutSplitWings}",
                )
            }.onFailure { err ->
                owner.onDetach()
                Log.e(TAG, "Failed to attach Dynamic Island (${if (useA11y) "A11Y" else "STD"}): ${err.message}", err)
            }
        }
    }

    private fun detachOverlay() {
        mainHandler.post { detachOverlaySync() }
    }

    private fun detachOverlaySync() {
        val view = overlayView ?: return
        overlayView = null
        overlayParams = null
        windowExpanded = false
        contentExpanded.value = false
        runCatching { activeWindowManager?.removeViewImmediate(view) }
        activeWindowManager = null
        runCatching { lifecycleOwner?.onDetach() }
        lifecycleOwner = null
    }

    private fun isStateExpanded(state: DynamicIslandState): Boolean = when (state) {
        is DynamicIslandState.CallActive -> state.expanded
        is DynamicIslandState.PhoneControlActive -> state.expanded
        is DynamicIslandState.Alert -> state.expanded
        is DynamicIslandState.FileHub -> state.expanded
        is DynamicIslandState.Thinking -> state.expanded
        is DynamicIslandState.Standby -> state.expanded
        is DynamicIslandState.Hidden -> false
    }

    private fun registerDisplayObservers() {
        if (displayCallbacksRegistered) return
        runCatching {
            displayManager?.registerDisplayListener(displayListener, mainHandler)
            appContext.registerComponentCallbacks(configCallbacks)
            displayCallbacksRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to register display/config observers: ${err.message}")
        }
    }

    private fun unregisterDisplayObservers() {
        mainHandler.removeCallbacks(pendingDisplayRefreshRunnable)
        if (!displayCallbacksRegistered) return
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        runCatching { appContext.unregisterComponentCallbacks(configCallbacks) }
        displayCallbacksRegistered = false
    }

    private fun scheduleDisplayMetricsRefresh() {
        // 旋转或折叠屏切换期间系统会在 50ms 内连续派发多条事件，轻度防抖避免重复 relayout。
        mainHandler.removeCallbacks(pendingDisplayRefreshRunnable)
        mainHandler.postDelayed(pendingDisplayRefreshRunnable, 60L)
    }

    private fun dpToPx(dp: Float): Int {
        val hostCtx: Context = DynamicIslandAccessibilityService.activeService.value ?: appContext
        return (dp * hostCtx.resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val TAG = "DynamicIslandHost"
    }
}
