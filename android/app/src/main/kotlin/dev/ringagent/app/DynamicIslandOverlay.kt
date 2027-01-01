package dev.ringagent.app

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiveAudioWaveform
import dev.ringagent.call.bouncyClick
import dev.ringagent.call.formatCallDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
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
 * 顶部全局灵动岛悬浮窗宿主（v3.0 零 relayoutWindow 120fps 果冻弹跳根因修复版）。
 *
 * 根因修复要点：
 * 1. 废弃 WRAP_CONTENT 悬浮窗（先前 Compose 动画每帧改宽高都会触发 WMS 同步 relayoutWindow IPC，
 *    导致真机 120fps 掉成 8fps 超级慢动作）；改为「紧凑/展开」两档固定透明画布，
 *    展开前单次瞬扩画布，动画全程在固定 Surface 内纯 GPU 120fps 丝滑完成，收起落稳后再单次缩回；
 * 2. 展开/收起采用高刚度低阻尼果冻弹簧（stiffness=1350f, dampingRatio=0.46f），一戳即刻 DuangDuang 弹开；
 * 3. 提供 [refreshAttachmentIfNeeded]，在用户刚授予悬浮窗权限或开启常驻胶囊时瞬间挂载。
 */
class DynamicIslandOverlay(
    private val context: Context,
    private val onReturnToCall: () -> Unit,
    private val onToggleMute: () -> Unit,
    private val onHangup: () -> Unit,
    private val onConfirmFile: (transferId: String) -> Unit = {},
    private val onRejectFile: (transferId: String) -> Unit = {},
    private val onOpenAppChat: () -> Unit = {},
    private val onQuickCall: () -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observeJob: Job? = null
    private var appearanceJob: Job? = null
    private var overlayView: ComposeView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var windowExpanded: Boolean = false
    /** 由宿主控制的内容展开态：只有透明画布已切到展开尺寸并完成布局后，才允许启动弹簧动画。 */
    private val contentExpanded = mutableStateOf(false)

    fun start() {
        if (observeJob != null) return
        observeJob = scope.launch {
            DynamicIslandController.state.collect { state ->
                if (state is DynamicIslandState.Hidden) {
                    contentExpanded.value = false
                    delay(170L)
                    if (DynamicIslandController.state.value is DynamicIslandState.Hidden) {
                        detachOverlay()
                    }
                } else {
                    val wantExpanded = isStateExpanded(state)
                    if (overlayView == null) {
                        ensureOverlayAttached(initialExpanded = wantExpanded)
                    } else if (wantExpanded) {
                        // 画布扩容与内容弹簧必须分两帧：等 ComposeView 真正按新宽度完成布局后再启动动画，
                        // 否则首帧仍按旧中心排版，会被新窗口左缘裁切，看起来像突然向左抽搐。
                        if (windowExpanded) {
                            contentExpanded.value = true
                        } else {
                            applyWindowBounds(expanded = true) {
                                val latest = DynamicIslandController.state.value
                                if (latest !is DynamicIslandState.Hidden && isStateExpanded(latest)) {
                                    contentExpanded.value = true
                                }
                            }
                        }
                    } else {
                        // 收起不在固定毫秒数后硬缩窗；由 Compose 在宽度弹簧真正到达终点后回调再缩画布。
                        contentExpanded.value = false
                    }
                }
            }
        }
        appearanceJob = scope.launch {
            AppearanceStore.state.collect { cfg ->
                updateTopOffset(cfg.islandTopOffsetDp)
            }
        }
    }

    /** 权限刚放行或开关刚开启时主动复检挂载，避免状态未变更导致悬浮窗迟迟不出现。 */
    fun refreshAttachmentIfNeeded() {
        val current = DynamicIslandController.state.value
        if (current !is DynamicIslandState.Hidden && overlayView == null) {
            ensureOverlayAttached(initialExpanded = isStateExpanded(current))
        }
    }

    fun destroy() {
        observeJob?.cancel()
        observeJob = null
        appearanceJob?.cancel()
        appearanceJob = null
        detachOverlay()
        scope.cancel()
    }

    private fun isStateExpanded(state: DynamicIslandState): Boolean = when (state) {
        is DynamicIslandState.CallActive -> state.expanded
        is DynamicIslandState.Alert -> state.expanded
        is DynamicIslandState.FilePrompt -> state.expanded
        is DynamicIslandState.Standby -> state.expanded
        is DynamicIslandState.Hidden -> false
    }

    private fun dpToPx(dp: Int): Int = (dp * context.resources.displayMetrics.density).toInt()

    /** 读取系统状态栏真实像素高度，保证默认悬浮位置紧贴挖孔下沿、又不被系统状态栏拦截点击。 */
    private fun resolveStatusBarHeightPx(): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fallback = (36 * context.resources.displayMetrics.density).toInt()
        return if (resId > 0) context.resources.getDimensionPixelSize(resId).coerceAtLeast(fallback / 2) else fallback
    }

    private fun computeTargetY(offsetDp: Float): Int {
        // 基准设为状态栏高度的 52%（紧贴前摄挖孔下沿，外观更精致且全区域稳妥可点）
        val basePx = (resolveStatusBarHeightPx() * 0.52f).toInt()
        val deltaPx = (offsetDp * context.resources.displayMetrics.density).toInt()
        return (basePx + deltaPx).coerceAtLeast(4)
    }

    private fun applyWindowBounds(expanded: Boolean, onLaidOut: (() -> Unit)? = null) {
        val action = Runnable {
            val view = overlayView ?: return@Runnable
            val params = overlayParams ?: return@Runnable
            val targetW = dpToPx(if (expanded) EXPANDED_WIN_WIDTH_DP else COMPACT_WIN_WIDTH_DP)
            val targetH = dpToPx(if (expanded) EXPANDED_WIN_HEIGHT_DP else COMPACT_WIN_HEIGHT_DP)
            if (params.width != targetW || params.height != targetH) {
                params.width = targetW
                params.height = targetH
                windowExpanded = expanded
                runCatching { windowManager?.updateViewLayout(view, params) }
            }
            if (onLaidOut != null) {
                // updateViewLayout 的尺寸生效在下一帧；主动请求重排并等真实 layout 完成后再放行动画。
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

    private fun updateTopOffset(offsetDp: Float) {
        mainHandler.post {
            val view = overlayView ?: return@post
            val params = overlayParams ?: return@post
            val nextY = computeTargetY(offsetDp)
            if (params.y != nextY) {
                params.y = nextY
                runCatching { windowManager?.updateViewLayout(view, params) }
            }
        }
    }

    private fun ensureOverlayAttached(initialExpanded: Boolean = false) {
        mainHandler.post {
            if (overlayView != null) return@post
            if (!Settings.canDrawOverlays(context)) {
                Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted, skipping Dynamic Island attach")
                return@post
            }
            val wm = windowManager ?: return@post

            val owner = OverlayLifecycleOwner()
            owner.onAttach()

            val view = ComposeView(context).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        val state by DynamicIslandController.state.collectAsState()
                        DynamicIslandSurface(
                            state = state,
                            animationExpanded = contentExpanded.value,
                            onCollapseSettled = {
                                val latest = DynamicIslandController.state.value
                                if (latest !is DynamicIslandState.Hidden &&
                                    !isStateExpanded(latest) &&
                                    !contentExpanded.value
                                ) {
                                    applyWindowBounds(expanded = false)
                                }
                            },
                            onToggleExpand = {
                                DynamicIslandController.toggleExpanded()
                            },
                            onReturnToCall = {
                                if ((state as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onReturnToCall()
                                }
                            },
                            onToggleMute = {
                                if ((state as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.toggleExpanded()
                                } else {
                                    onToggleMute()
                                }
                            },
                            onHangup = {
                                if ((state as? DynamicIslandState.CallActive)?.isDemo == true) {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onHangup()
                                }
                            },
                            onDismissTransient = { DynamicIslandController.dismissTransient() },
                            onConfirmFile = { id ->
                                if (id == "demo-file") {
                                    DynamicIslandController.showAlert(
                                        title = "演示下载已完成",
                                        message = "符合体积与 Wi-Fi 策略的文件会自动保存，超限时将弹出此确认卡片。",
                                        accentHex = 0xFF30D158L,
                                        sourceLabel = "交互演示",
                                        startExpanded = true,
                                    )
                                } else {
                                    onConfirmFile(id)
                                }
                            },
                            onRejectFile = { id ->
                                if (id == "demo-file") {
                                    DynamicIslandController.dismissTransient()
                                } else {
                                    onRejectFile(id)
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
                        )
                    }
                }
            }

            val topMarginPx = computeTargetY(AppearanceStore.state.value.islandTopOffsetDp)
            val initW = dpToPx(if (initialExpanded) EXPANDED_WIN_WIDTH_DP else COMPACT_WIN_WIDTH_DP)
            val initH = dpToPx(if (initialExpanded) EXPANDED_WIN_HEIGHT_DP else COMPACT_WIN_HEIGHT_DP)
            val params = WindowManager.LayoutParams(
                initW,
                initH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topMarginPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            runCatching {
                wm.addView(view, params)
                overlayView = view
                overlayParams = params
                lifecycleOwner = owner
                windowExpanded = initialExpanded
                contentExpanded.value = initialExpanded
                Log.i(TAG, "Dynamic Island v3.0 attached at y=$topMarginPx size=${initW}x${initH}")
            }.onFailure { err ->
                owner.onDetach()
                Log.e(TAG, "Failed to attach Dynamic Island overlay: ${err.message}", err)
            }
        }
    }

    private fun detachOverlay() {
        mainHandler.post {
            val view = overlayView ?: return@post
            overlayView = null
            overlayParams = null
            windowExpanded = false
            contentExpanded.value = false
            runCatching { windowManager?.removeViewImmediate(view) }
            runCatching { lifecycleOwner?.onDetach() }
            lifecycleOwner = null
        }
    }

    companion object {
        private const val TAG = "DynamicIsland"
        private const val COMPACT_WIN_WIDTH_DP = 192
        private const val COMPACT_WIN_HEIGHT_DP = 46
        private const val EXPANDED_WIN_WIDTH_DP = 356
        private const val EXPANDED_WIN_HEIGHT_DP = 256
    }
}

@Composable
private fun DynamicIslandSurface(
    state: DynamicIslandState,
    animationExpanded: Boolean,
    onCollapseSettled: () -> Unit,
    onToggleExpand: () -> Unit,
    onReturnToCall: () -> Unit,
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
    onDismissTransient: () -> Unit,
    onConfirmFile: (String) -> Unit,
    onRejectFile: (String) -> Unit,
    onOpenAppChat: () -> Unit,
    onQuickCall: () -> Unit,
) {
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { mounted = true }

    val visible = mounted && state !is DynamicIslandState.Hidden
    // 宽度目标由宿主握手信号驱动：扩画布并完成 layout 后才展开，弹簧落稳后才缩回画布。
    val (compactWidth, expandedWidth) = when (state) {
        is DynamicIslandState.Standby -> 112f to 308f
        is DynamicIslandState.CallActive -> 156f to 320f
        is DynamicIslandState.Alert -> 164f to 320f
        is DynamicIslandState.FilePrompt -> 164f to 320f
        is DynamicIslandState.Hidden -> 112f to 112f
    }
    val targetWidthValue = if (animationExpanded) expandedWidth else compactWidth
    val animatedWidth = remember { Animatable(targetWidthValue) }
    LaunchedEffect(targetWidthValue) {
        animatedWidth.animateTo(
            targetValue = targetWidthValue,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        )
        if (!animationExpanded) {
            onCollapseSettled()
        }
    }
    val cornerRadius = (
        15f + 7f * ((animatedWidth.value - compactWidth) / (expandedWidth - compactWidth).coerceAtLeast(1f))
            .coerceIn(0f, 1f)
    ).dp

    // 填满固定尺寸的透明 Window Surface，顶部水平居中；展开态点击卡片外透明区域立刻收起
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (animationExpanded) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleExpand,
                    )
                } else {
                    Modifier
                }
            )
            .padding(top = 4.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(90)) + scaleIn(
                initialScale = 0.72f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = spring(dampingRatio = 0.50f, stiffness = 1200f),
            ),
            exit = fadeOut(tween(80)) + scaleOut(
                targetScale = 0.78f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = tween(90, easing = FastOutSlowInEasing),
            ),
        ) {
            val shape = RoundedCornerShape(cornerRadius)
            val wholeClickModifier = if (!animationExpanded) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggleExpand,
                )
            } else {
                // 拦截展开态卡片自身点击，防止穿透到外层透明收起区
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
            }

            Box(
                modifier = Modifier
                    .width(animatedWidth.value.dp)
                    .shadow(
                        elevation = if (animationExpanded) 12.dp else 4.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.42f),
                        spotColor = Color.Black.copy(alpha = 0.52f),
                    )
                    .clip(shape)
                    .background(LiquidColors.IslandBlack.copy(alpha = 0.96f))
                    .border(
                        width = 0.6.dp,
                        color = Color.White.copy(alpha = if (animationExpanded) 0.18f else 0.12f),
                        shape = shape,
                    )
                    .then(wholeClickModifier),
            ) {
                // 轻量淡入淡出切换，与外层单组果冻弹簧完全协同、无冲突震荡
                AnimatedContent(
                    targetState = state,
                    contentAlignment = Alignment.TopCenter,
                    transitionSpec = {
                        fadeIn(tween(110)) togetherWith fadeOut(tween(65))
                    },
                    contentKey = {
                        when (it) {
                            is DynamicIslandState.Hidden -> "hidden"
                            is DynamicIslandState.Standby -> if (animationExpanded) "standby_exp" else "standby_cmp"
                            is DynamicIslandState.CallActive -> if (animationExpanded) "call_exp" else "call_cmp"
                            is DynamicIslandState.Alert -> "alert_${it.id}_${animationExpanded}"
                            is DynamicIslandState.FilePrompt -> "file_${it.transferId}_${animationExpanded}"
                        }
                    },
                    label = "islandFastContent",
                ) { current ->
                    when (current) {
                        is DynamicIslandState.Hidden -> Unit
                        is DynamicIslandState.Standby -> {
                            if (animationExpanded) {
                                ExpandedStandbyIsland(
                                    standby = current,
                                    onCollapse = onToggleExpand,
                                    onQuickCall = onQuickCall,
                                    onOpenChat = onOpenAppChat,
                                )
                            } else {
                                CompactStandbyIsland(standby = current)
                            }
                        }
                        is DynamicIslandState.CallActive -> {
                            if (animationExpanded) {
                                ExpandedCallIsland(
                                    call = current,
                                    onCollapse = onToggleExpand,
                                    onReturnToCall = onReturnToCall,
                                    onToggleMute = onToggleMute,
                                    onHangup = onHangup,
                                )
                            } else {
                                CompactCallIsland(call = current)
                            }
                        }
                        is DynamicIslandState.Alert -> {
                            if (animationExpanded) {
                                ExpandedAlertIsland(
                                    alert = current,
                                    onCollapse = onToggleExpand,
                                    onOpenChat = onOpenAppChat,
                                    onDismiss = onDismissTransient,
                                )
                            } else {
                                CompactAlertIsland(alert = current)
                            }
                        }
                        is DynamicIslandState.FilePrompt -> {
                            if (animationExpanded) {
                                ExpandedFileIsland(
                                    prompt = current,
                                    onCollapse = onToggleExpand,
                                    onConfirm = { onConfirmFile(current.transferId) },
                                    onReject = { onRejectFile(current.transferId) },
                                    onDismiss = { onRejectFile(current.transferId) },
                                )
                            } else {
                                CompactFileIsland(prompt = current)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 紧凑待机小药丸：112dp × 28dp，极简克制。 */
@Composable
private fun CompactStandbyIsland(standby: DynamicIslandState.Standby) {
    Row(
        modifier = Modifier
            .width(112.dp)
            .height(28.dp)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (standby.online) LiquidColors.AccentEmerald else LiquidColors.AccentAmber),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "Nexus",
            color = LiquidColors.TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ExpandedStandbyIsland(
    standby: DynamicIslandState.Standby,
    onCollapse: () -> Unit,
    onQuickCall: () -> Unit,
    onOpenChat: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(308.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (standby.online) LiquidColors.AccentEmerald else LiquidColors.AccentAmber),
                )
                Column {
                    Text("Nexus", color = LiquidColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(standby.statusText, color = LiquidColors.TextSecondary, fontSize = 11.sp)
                }
            }
            IslandClosePill(onClick = onCollapse)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LiquidColors.AccentBlue)
                    .bouncyClick(onClick = onQuickCall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("语音通话", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .bouncyClick(onClick = onOpenChat),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("打开对话", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** 紧凑通话胶囊：156dp × 30dp，短小精致。 */
@Composable
private fun CompactCallIsland(call: DynamicIslandState.CallActive) {
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtMs) {
        while (true) {
            elapsedMs = System.currentTimeMillis() - call.connectedAtMs
            delay(500L)
        }
    }

    Row(
        modifier = Modifier
            .width(156.dp)
            .height(30.dp)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (call.isMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald),
            )
            Text(
                text = formatCallDuration(elapsedMs),
                color = LiquidColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }

        LiveAudioWaveform(
            level = if (call.isMuted) 0f else call.audioLevel,
            speaking = call.speaking,
            barColor = if (call.speaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
            barCount = 4,
            barWidth = 2.2.dp,
            minBarHeight = 4.dp,
            maxBarHeight = 13.dp,
        )
    }
}

@Composable
private fun ExpandedCallIsland(
    call: DynamicIslandState.CallActive,
    onCollapse: () -> Unit,
    onReturnToCall: () -> Unit,
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
) {
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtMs) {
        while (true) {
            elapsedMs = System.currentTimeMillis() - call.connectedAtMs
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .width(320.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(LiquidColors.AccentBlue),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = call.callerName.take(1).ifBlank { "M" },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column {
                    Text(
                        text = if (call.isDemo) "${call.callerName} · 通话演示" else "${call.callerName} · 语音通话",
                        color = LiquidColors.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = formatCallDuration(elapsedMs) +
                            if (call.isMuted) " · 已静音" else if (call.speaking) " · 回复中" else " · 聆听中",
                        color = LiquidColors.TextSecondary,
                        fontSize = 11.sp,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiveAudioWaveform(
                    level = if (call.isMuted) 0f else call.audioLevel,
                    speaking = call.speaking,
                    barColor = if (call.speaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
                    barCount = 4,
                    barWidth = 2.4.dp,
                    minBarHeight = 4.dp,
                    maxBarHeight = 14.dp,
                )
                IslandClosePill(onClick = onCollapse)
            }
        }

        if (call.subtitle.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = call.subtitle,
                    color = LiquidColors.TextPrimary.copy(alpha = 0.92f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .bouncyClick(onClick = onReturnToCall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.OpenInFull, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (call.isDemo) "结束演示" else "全屏", color = Color.White, fontSize = 12.sp)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (call.isMuted) LiquidColors.AccentAmber else Color.White.copy(alpha = 0.12f))
                    .bouncyClick(onClick = onToggleMute),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val tint = if (call.isMuted) LiquidColors.CanvasDeep else Color.White
                Icon(
                    imageVector = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(if (call.isMuted) "取消静音" else "静音", color = tint, fontSize = 12.sp)
            }

            Box(
                modifier = Modifier
                    .width(50.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LiquidColors.AccentRed)
                    .bouncyClick(onClick = onHangup),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.CallEnd, contentDescription = "挂断", tint = Color.White, modifier = Modifier.size(17.dp))
            }
        }
    }
}

/** 紧凑提醒胶囊：164dp × 30dp，短小耐看，整块点击展开。 */
@Composable
private fun CompactAlertIsland(alert: DynamicIslandState.Alert) {
    val accent = Color(alert.accentHex)
    Row(
        modifier = Modifier
            .width(164.dp)
            .height(30.dp)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(11.dp),
            )
        }
        Text(
            text = alert.title,
            color = LiquidColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ExpandedAlertIsland(
    alert: DynamicIslandState.Alert,
    onCollapse: () -> Unit,
    onOpenChat: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = Color(alert.accentHex)
    Column(
        modifier = Modifier
            .width(320.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = alert.title,
                    color = LiquidColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(alert.sourceLabel, color = LiquidColors.TextSecondary, fontSize = 11.sp)
            }
            IslandClosePill(onClick = onDismiss)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 11.dp, vertical = 9.dp),
        ) {
            Text(
                text = alert.message,
                color = LiquidColors.TextPrimary.copy(alpha = 0.94f),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(33.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .bouncyClick(onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Text("收起", color = LiquidColors.TextPrimary, fontSize = 12.sp)
            }
            if (!alert.actionLabel.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(33.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent)
                        .bouncyClick(onClick = onOpenChat),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(alert.actionLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 紧凑文件胶囊：164dp × 30dp。 */
@Composable
private fun CompactFileIsland(prompt: DynamicIslandState.FilePrompt) {
    Row(
        modifier = Modifier
            .width(164.dp)
            .height(30.dp)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(LiquidColors.AccentSky.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = LiquidColors.AccentSky, modifier = Modifier.size(11.dp))
        }
        Text(
            text = prompt.fileName,
            color = LiquidColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ExpandedFileIsland(
    prompt: DynamicIslandState.FilePrompt,
    onCollapse: () -> Unit,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(320.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(LiquidColors.AccentSky.copy(alpha = 0.22f))
                    .clickable(onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Description, contentDescription = null, tint = LiquidColors.AccentSky, modifier = Modifier.size(15.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = prompt.fileName,
                    color = LiquidColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${prompt.sizeLabel} · ${prompt.statusText}",
                    color = LiquidColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IslandClosePill(onClick = onDismiss)
        }

        if (prompt.requiresConfirmation) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(33.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .bouncyClick(onClick = onReject),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", color = LiquidColors.TextPrimary, fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(33.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LiquidColors.AccentBlue)
                        .bouncyClick(onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("确认下载", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        } else {
            // 下载中：给出真实字节进度和可中断出口；总大小未知时只隐藏进度条，保留取消按钮。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val progress = prompt.progress?.coerceIn(0f, 1f)
                if (progress != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.14f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .height(4.dp)
                                .background(LiquidColors.AccentSky),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                Box(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .bouncyClick(onClick = onReject)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消下载", color = LiquidColors.TextPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun IslandClosePill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .bouncyClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "关闭",
            tint = LiquidColors.TextSecondary,
            modifier = Modifier.size(13.dp),
        )
    }
}
