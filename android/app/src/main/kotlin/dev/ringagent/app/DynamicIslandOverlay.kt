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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import dev.ringagent.call.formatCallDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 为 WindowManager 顶层悬浮 ComposeView 提供完整的 Lifecycle 与 SavedState 宿主环境。
 */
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
 * 顶部全局灵动岛悬浮窗宿主（挂靠于 ForegroundService，支持跨 App 实时展示）。
 *
 * 严格遵循「空闲彻底隐身卸载」原则：
 * - 当状态为 [DynamicIslandState.Hidden] 时，立即从 WindowManager 移除视图；
 * - 仅在通话切后台、有提醒或文件卡片时挂出顶部居中胶囊，围绕顶部前置摄像头挖孔自然延展。
 */
class DynamicIslandOverlay(
    private val context: Context,
    private val onReturnToCall: () -> Unit,
    private val onToggleMute: () -> Unit,
    private val onHangup: () -> Unit,
    private val onConfirmFile: (transferId: String) -> Unit = {},
    private val onRejectFile: (transferId: String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observeJob: Job? = null
    private var overlayView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null

    fun start() {
        if (observeJob != null) return
        observeJob = scope.launch {
            DynamicIslandController.state.collect { state ->
                if (state is DynamicIslandState.Hidden) {
                    detachOverlay()
                } else {
                    ensureOverlayAttached()
                }
            }
        }
    }

    fun destroy() {
        observeJob?.cancel()
        observeJob = null
        detachOverlay()
        scope.cancel()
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
                            onReturnToCall = onReturnToCall,
                            onToggleMute = onToggleMute,
                            onHangup = onHangup,
                            onDismissTransient = { DynamicIslandController.dismissTransient() },
                            onConfirmFile = onConfirmFile,
                            onRejectFile = onRejectFile,
                        )
                    }
                }
            }

            val topMarginPx = (8 * context.resources.displayMetrics.density).toInt()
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
                lifecycleOwner = owner
                Log.i(TAG, "Dynamic Island overlay attached")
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
) {
    if (state is DynamicIslandState.Hidden) return

    val isExpanded = (state is DynamicIslandState.CallActive && state.expanded) ||
        state is DynamicIslandState.Alert ||
        state is DynamicIslandState.FilePrompt

    val targetCorner by animateDpAsState(
        targetValue = if (isExpanded) 28.dp else 999.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "islandCorner",
    )
    val shape = RoundedCornerShape(targetCorner)

    Box(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(shape)
            .background(LiquidColors.IslandBlack.copy(alpha = 0.96f))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.08f),
                        Color.Transparent,
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.06f),
                    )
                ),
                shape = shape,
            ),
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            contentKey = {
                when (it) {
                    is DynamicIslandState.Hidden -> "hidden"
                    is DynamicIslandState.CallActive -> if (it.expanded) "call_expanded" else "call_compact"
                    is DynamicIslandState.Alert -> "alert_${it.id}"
                    is DynamicIslandState.FilePrompt -> "file_${it.transferId}"
                }
            },
            label = "islandContent",
        ) { current ->
            when (current) {
                is DynamicIslandState.Hidden -> Unit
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
                    AlertIslandCard(
                        alert = current,
                        onDismiss = onDismissTransient,
                    )
                }
                is DynamicIslandState.FilePrompt -> {
                    FilePromptIslandCard(
                        prompt = current,
                        onConfirm = { onConfirmFile(current.transferId) },
                        onReject = { onRejectFile(current.transferId) },
                        onDismiss = onDismissTransient,
                    )
                }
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
            .widthIn(min = 204.dp)
            .height(36.dp)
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

        Spacer(modifier = Modifier.width(16.dp))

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
            .width(332.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                        text = "${call.callerName} · 实时通话",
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
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(onClick = onCollapse),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "收起",
                        tint = LiquidColors.TextSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        if (call.subtitle.isNotBlank()) {
            Text(
                text = call.subtitle,
                color = LiquidColors.TextPrimary.copy(alpha = 0.90f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 回到全屏通话
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onReturnToCall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = "回到全屏",
                    tint = Color.White,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text("全屏", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }

            // 静音切换
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (call.isMuted) LiquidColors.AccentAmber else Color.White.copy(alpha = 0.14f)
                    )
                    .clickable(onClick = onToggleMute),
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

            // 挂断
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(LiquidColors.AccentRed)
                    .clickable(onClick = onHangup),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CallEnd,
                    contentDescription = "挂断",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AlertIslandCard(
    alert: DynamicIslandState.Alert,
    onDismiss: () -> Unit,
) {
    val accent = Color(alert.accentHex)
    Row(
        modifier = Modifier
            .width(332.dp)
            .clickable(onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = alert.message,
                color = LiquidColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "关闭",
            tint = LiquidColors.TextMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun FilePromptIslandCard(
    prompt: DynamicIslandState.FilePrompt,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(332.dp)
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
                    .background(LiquidColors.AccentSky.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Description,
                    contentDescription = null,
                    tint = LiquidColors.AccentSky,
                    modifier = Modifier.size(18.dp),
                )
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "关闭",
                tint = LiquidColors.TextMuted,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onDismiss),
            )
        }

        if (prompt.requiresConfirmation) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onReject),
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
                        .clickable(onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("确认下载", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
