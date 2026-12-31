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
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.ExpandMore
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * 顶部全局灵动岛 2.0 悬浮窗宿主。
 *
 * 相比初版的关键进化：
 * 1. 使用固定宽度的居中透明动画舞台 + 内部物理弹簧形变（宽/高/圆角同步回弹），彻底消除跳变感；
 * 2. 所有状态均支持「点一下丝滑展开完整信息，再点或上滑手势收起」；
 * 3. 实时响应 [AppearanceStore] 中的顶部偏移量，一加等挖孔/流体云机型可精准错位摆放。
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

    fun start() {
        if (observeJob != null) return
        observeJob = scope.launch {
            DynamicIslandController.state.collect { state ->
                if (state is DynamicIslandState.Hidden) {
                    // 给退出缩放淡出动效留出 180ms，再彻底卸载悬浮窗释放触摸区域
                    delay(180L)
                    if (DynamicIslandController.state.value is DynamicIslandState.Hidden) {
                        detachOverlay()
                    }
                } else {
                    ensureOverlayAttached()
                }
            }
        }
        appearanceJob = scope.launch {
            AppearanceStore.state.collect { cfg ->
                updateTopOffset(cfg.islandTopOffsetDp)
            }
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

    private fun updateTopOffset(offsetDp: Float) {
        mainHandler.post {
            val view = overlayView ?: return@post
            val params = overlayParams ?: return@post
            val nextY = (offsetDp * context.resources.displayMetrics.density).toInt()
            if (params.y != nextY) {
                params.y = nextY
                runCatching { windowManager?.updateViewLayout(view, params) }
            }
        }
    }

    private fun ensureOverlayAttached() {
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
                            onToggleExpand = { DynamicIslandController.toggleExpanded() },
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
                                        message = "真实文件会在满足体积和 Wi-Fi 条件时自动保存，超限时像刚才这样等你一键确认。",
                                        accentHex = 0xFF34D399L,
                                        sourceLabel = "互动演示",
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

            val topMarginPx = (AppearanceStore.state.value.islandTopOffsetDp * context.resources.displayMetrics.density).toInt()
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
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
                Log.i(TAG, "Dynamic Island 2.0 overlay attached at y=$topMarginPx")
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
            runCatching { windowManager?.removeViewImmediate(view) }
            runCatching { lifecycleOwner?.onDetach() }
            lifecycleOwner = null
        }
    }

    companion object {
        private const val TAG = "DynamicIsland"
    }
}

@Composable
private fun DynamicIslandSurface(
    state: DynamicIslandState,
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
    // 初次挂载时触发入场弹性放大动画
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { mounted = true }

    val visible = mounted && state !is DynamicIslandState.Hidden

    val isExpanded = when (state) {
        is DynamicIslandState.CallActive -> state.expanded
        is DynamicIslandState.Alert -> state.expanded
        is DynamicIslandState.FilePrompt -> state.expanded
        is DynamicIslandState.Standby -> state.expanded
        is DynamicIslandState.Hidden -> false
    }

    val targetWidth by animateDpAsState(
        targetValue = when (state) {
            is DynamicIslandState.Hidden -> 112.dp
            is DynamicIslandState.Standby -> if (state.expanded) 316.dp else 148.dp
            is DynamicIslandState.CallActive -> if (state.expanded) 340.dp else 224.dp
            is DynamicIslandState.Alert -> if (state.expanded) 340.dp else 264.dp
            is DynamicIslandState.FilePrompt -> if (state.expanded) 340.dp else 258.dp
        },
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = 380f,
        ),
        label = "islandWidth",
    )

    val targetCorner by animateDpAsState(
        targetValue = if (isExpanded) 28.dp else 999.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = 380f,
        ),
        label = "islandCorner",
    )

    // 固定居中透明舞台，防止 WindowManager 随内容宽窄闪烁跳动
    Box(
        modifier = Modifier
            .width(356.dp)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.78f,
                animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
            ),
            exit = fadeOut(tween(150)) + scaleOut(
                targetScale = 0.80f,
                animationSpec = tween(150, easing = FastOutSlowInEasing),
            ),
        ) {
            val shape = RoundedCornerShape(targetCorner)
            var dragAccumulator = 0f

            Box(
                modifier = Modifier
                    .width(targetWidth)
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = 0.72f,
                            stiffness = 400f,
                        )
                    )
                    .shadow(
                        elevation = if (isExpanded) 18.dp else 10.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.55f),
                        spotColor = Color.Black.copy(alpha = 0.65f),
                    )
                    .clip(shape)
                    .background(LiquidColors.IslandBlack.copy(alpha = 0.96f))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.10f),
                                Color.Transparent,
                            )
                        )
                    )
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (isExpanded) 0.28f else 0.20f),
                                Color.White.copy(alpha = 0.06f),
                            )
                        ),
                        shape = shape,
                    )
                    .pointerInput(state) {
                        detectVerticalDragGestures(
                            onDragEnd = { dragAccumulator = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                dragAccumulator += dragAmount
                                // 上滑超过 24dp：展开态先收起，紧凑态直接关闭短时卡片
                                if (dragAccumulator < -42f) {
                                    dragAccumulator = 0f
                                    if (isExpanded) {
                                        onToggleExpand()
                                    } else {
                                        onDismissTransient()
                                    }
                                }
                            },
                        )
                    },
            ) {
                AnimatedContent(
                    targetState = state,
                    transitionSpec = {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                    },
                    contentKey = {
                        when (it) {
                            is DynamicIslandState.Hidden -> "hidden"
                            is DynamicIslandState.Standby -> if (it.expanded) "standby_exp" else "standby_cmp"
                            is DynamicIslandState.CallActive -> if (it.expanded) "call_exp" else "call_cmp"
                            is DynamicIslandState.Alert -> "alert_${it.id}_${it.expanded}"
                            is DynamicIslandState.FilePrompt -> "file_${it.transferId}_${it.expanded}"
                        }
                    },
                    label = "islandMorph",
                ) { current ->
                    when (current) {
                        is DynamicIslandState.Hidden -> Unit
                        is DynamicIslandState.Standby -> {
                            if (current.expanded) {
                                ExpandedStandbyIsland(
                                    standby = current,
                                    onCollapse = onToggleExpand,
                                    onQuickCall = onQuickCall,
                                    onOpenChat = onOpenAppChat,
                                )
                            } else {
                                CompactStandbyIsland(
                                    standby = current,
                                    onClick = onToggleExpand,
                                )
                            }
                        }
                        is DynamicIslandState.CallActive -> {
                            if (current.expanded) {
                                ExpandedCallIsland(
                                    call = current,
                                    onCollapse = onToggleExpand,
                                    onReturnToCall = onReturnToCall,
                                    onToggleMute = onToggleMute,
                                    onHangup = onHangup,
                                )
                            } else {
                                CompactCallIsland(
                                    call = current,
                                    onClick = onToggleExpand,
                                )
                            }
                        }
                        is DynamicIslandState.Alert -> {
                            if (current.expanded) {
                                ExpandedAlertIsland(
                                    alert = current,
                                    onCollapse = onToggleExpand,
                                    onOpenChat = onOpenAppChat,
                                    onDismiss = onDismissTransient,
                                )
                            } else {
                                CompactAlertIsland(
                                    alert = current,
                                    onClick = onToggleExpand,
                                )
                            }
                        }
                        is DynamicIslandState.FilePrompt -> {
                            if (current.expanded) {
                                ExpandedFileIsland(
                                    prompt = current,
                                    onCollapse = onToggleExpand,
                                    onConfirm = { onConfirmFile(current.transferId) },
                                    onReject = { onRejectFile(current.transferId) },
                                    onDismiss = onDismissTransient,
                                )
                            } else {
                                CompactFileIsland(
                                    prompt = current,
                                    onClick = onToggleExpand,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStandbyIsland(
    standby: DynamicIslandState.Standby,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (standby.online) LiquidColors.AccentEmerald else LiquidColors.AccentAmber),
            )
            Text(
                text = "灵响 · 念念",
                color = LiquidColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ExpandMore,
            contentDescription = "展开",
            tint = LiquidColors.TextSecondary,
            modifier = Modifier.size(16.dp),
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
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("念", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Column {
                    Text(
                        text = "灵响快捷灵动岛",
                        color = LiquidColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = standby.statusText,
                        color = LiquidColors.TextSecondary,
                        fontSize = 11.sp,
                    )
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
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(LiquidColors.AccentBlue)
                    .bouncyClick(onClick = onQuickCall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Call, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("呼叫念念", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .bouncyClick(onClick = onOpenChat),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("打开对话", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun CompactCallIsland(
    call: DynamicIslandState.CallActive,
    onClick: () -> Unit,
) {
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtMs) {
        while (true) {
            elapsedMs = System.currentTimeMillis() - call.connectedAtMs
            delay(500L)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (call.isMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald),
            )
            Text(
                text = call.callerName,
                color = LiquidColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = formatCallDuration(elapsedMs),
                color = LiquidColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }

        LiveAudioWaveform(
            level = if (call.isMuted) 0f else call.audioLevel,
            speaking = call.speaking,
            barColor = if (call.speaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
            barCount = 5,
            barWidth = 2.6.dp,
            minBarHeight = 4.dp,
            maxBarHeight = 16.dp,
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
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky)
                            )
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = call.callerName.take(1).ifBlank { "念" },
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column {
                    Text(
                        text = if (call.isDemo) "${call.callerName} · 通话演示" else "${call.callerName} · 实时通话",
                        color = LiquidColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = formatCallDuration(elapsedMs) +
                            if (call.isMuted) " · 已静音" else if (call.speaking) " · 正在回复" else " · 聆听中",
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
                    barCount = 5,
                    barWidth = 3.dp,
                    minBarHeight = 4.dp,
                    maxBarHeight = 18.dp,
                )
                IslandClosePill(onClick = onCollapse)
            }
        }

        if (call.subtitle.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.07f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(
                    text = call.subtitle,
                    color = LiquidColors.TextPrimary.copy(alpha = 0.92f),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 4,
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
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .bouncyClick(onClick = onReturnToCall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.OpenInFull, contentDescription = "回到全屏", tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text(if (call.isDemo) "结束演示" else "全屏", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(if (call.isMuted) LiquidColors.AccentAmber else Color.White.copy(alpha = 0.14f))
                    .bouncyClick(onClick = onToggleMute),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                val tint = if (call.isMuted) LiquidColors.CanvasDeep else Color.White
                Icon(
                    imageVector = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    contentDescription = "静音",
                    tint = tint,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (call.isMuted) "取消静音" else "静音",
                    color = tint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(LiquidColors.AccentRed)
                    .bouncyClick(onClick = onHangup),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.CallEnd, contentDescription = "挂断", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** 消息/提醒紧凑胶囊：单击丝滑弹簧展开阅读全文。 */
@Composable
private fun CompactAlertIsland(
    alert: DynamicIslandState.Alert,
    onClick: () -> Unit,
) {
    val accent = Color(alert.accentHex)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = alert.title,
            color = LiquidColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "点击展开",
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 消息/提醒展开卡片：展示完整正文与直达对话/收起操作。 */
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
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = alert.title,
                    color = LiquidColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${alert.sourceLabel} · 上滑或点此收起",
                    color = LiquidColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
            IslandClosePill(onClick = onDismiss)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .clickable(onClick = onCollapse)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = alert.message,
                color = LiquidColors.TextPrimary.copy(alpha = 0.94f),
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .bouncyClick(onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Text("收起胶囊", color = LiquidColors.TextPrimary, fontSize = 12.sp)
            }
            if (!alert.actionLabel.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .bouncyClick(onClick = onOpenChat),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = alert.actionLabel,
                        color = LiquidColors.CanvasDeep,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactFileIsland(
    prompt: DynamicIslandState.FilePrompt,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(LiquidColors.AccentSky.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = LiquidColors.AccentSky, modifier = Modifier.size(14.dp))
        }
        Text(
            text = prompt.fileName,
            color = LiquidColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (prompt.requiresConfirmation) "点此确认" else prompt.sizeLabel,
            color = LiquidColors.AccentSky,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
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
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(LiquidColors.AccentSky.copy(alpha = 0.22f))
                    .clickable(onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Description, contentDescription = null, tint = LiquidColors.AccentSky, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = prompt.fileName,
                    color = LiquidColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${prompt.sizeLabel} · ${prompt.statusText}",
                    color = LiquidColors.TextSecondary,
                    fontSize = 11.5.sp,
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
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .bouncyClick(onClick = onReject),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", color = LiquidColors.TextPrimary, fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(LiquidColors.AccentBlue)
                        .bouncyClick(onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("确认下载", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun IslandClosePill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .bouncyClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "关闭",
            tint = LiquidColors.TextSecondary,
            modifier = Modifier.size(14.dp),
        )
    }
}
