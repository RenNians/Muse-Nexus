// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.ringagent.call.LiquidColors
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 灵动岛弹性形变表面（宽 + 高 + 圆角 + 手势阻尼联动）：
 * - 紧凑态单击带轻微震动弹开；
 * - 展开态支持上滑收起、左右横滑关闭临时提示、点击外部透明区收起；
 * - 手指接触展开卡片期间自动暂停自动收起倒计时，松手后平滑恢复。
 */
@Composable
fun DynamicIslandMorphSurface(
    snapshot: IslandPresentationSnapshot,
    placement: IslandWindowPlacement,
    shadeOccluding: Boolean,
    animationExpanded: Boolean,
    onCollapseSettled: () -> Unit,
    onUserInteractingChanged: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onCollapse: () -> Unit,
    onDismissTransient: () -> Unit,
    onReturnToCall: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
    onConfirmFile: (String) -> Unit,
    onConfirmAllFiles: () -> Unit,
    onRejectFile: (String) -> Unit,
    onOpenFile: (transferId: String, forceChooser: Boolean) -> Unit,
    onOpenAppChat: () -> Unit,
    onQuickCall: () -> Unit,
    onPhoneControlEmergencyStop: () -> Unit = {},
    onPhoneControlConfirm: (Boolean) -> Unit = {},
    onTogglePhoneControlMaster: () -> Unit = {},
    onOpenPhoneControlSettings: () -> Unit = {},
    onPhoneControlQuickScan: () -> Unit = {},
    onPhoneControlHighResShare: () -> Unit = {},
    onCyclePhoneControlOcrMode: () -> Unit = {},
    onResetPhoneControlSteps: () -> Unit = {},
) {
    val state = snapshot.primary
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { mounted = true }

    val visible = mounted && state !is DynamicIslandState.Hidden && !shadeOccluding && !snapshot.captureSuppressed
    val compactWidth = resolveCompactWidthDp(state, placement)
    val expandedWidth = placement.expandedCardWidthDp
    val targetWidth = if (animationExpanded) expandedWidth else compactWidth

    val animatedWidth = remember { Animatable(targetWidth) }
    LaunchedEffect(targetWidth) {
        animatedWidth.animateTo(
            targetValue = targetWidth,
            animationSpec = spring(
                dampingRatio = if (animationExpanded) 0.66f else 0.86f,
                stiffness = if (animationExpanded) 680f else 980f,
            ),
        )
        if (!animationExpanded) {
            onCollapseSettled()
        }
    }

    // 跟手拖拽偏移（用于上滑收起与左右横滑关闭的橡皮筋反馈）。
    // Key 严格使用稳定状态类型 state::class，避免通话音量/进度/步数高频刷新打断拖拽手势。
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val stableStateKey = state::class
    LaunchedEffect(stableStateKey, animationExpanded) {
        dragOffsetX = 0f
        dragOffsetY = 0f
    }
    DisposableEffect(Unit) {
        onDispose { onUserInteractingChanged(false) }
    }

    val expandFraction = ((animatedWidth.value - compactWidth) /
        (expandedWidth - compactWidth).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val cornerRadius = (placement.compactPillHeightDp * 0.5f + 8f * expandFraction).dp
    val accent = resolveStateAccent(state)
    val tokens = DynamicIslandTheme.obsidian(accent = accent, expanded = animationExpanded)

    // 填满固定透明画布；展开态点击卡片外透明区域立即收起。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (animationExpanded) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCollapse()
                        },
                    )
                } else {
                    Modifier
                }
            )
            .padding(top = 2.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(110)) + scaleIn(
                initialScale = 0.76f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = spring(
                    dampingRatio = 0.54f,
                    stiffness = 920f,
                ),
            ),
            exit = fadeOut(tween(95)) + scaleOut(
                targetScale = 0.80f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = tween(100, easing = FastOutSlowInEasing),
            ),
        ) {
            val shape = RoundedCornerShape(cornerRadius)
            // 非消费级指针监听：无论是按住阅读、点按钮还是在多文件列表内滑动，都能立即暂停 3 秒自动收起计时。
            val touchHoldModifier = Modifier.pointerInput(animationExpanded) {
                if (!animationExpanded) return@pointerInput
                try {
                    awaitEachGesture {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val anyDown = event.changes.any { it.pressed }
                            onUserInteractingChanged(anyDown)
                            if (!anyDown) break
                        }
                    }
                } finally {
                    onUserInteractingChanged(false)
                }
            }
            val gestureModifier = Modifier.pointerInput(animationExpanded, stableStateKey) {
                try {
                    detectDragGestures(
                        onDragStart = {
                            onUserInteractingChanged(true)
                        },
                        onDragCancel = {
                            dragOffsetX = 0f
                            dragOffsetY = 0f
                            onUserInteractingChanged(false)
                        },
                        onDragEnd = {
                            val finalX = dragOffsetX
                            val finalY = dragOffsetY
                            dragOffsetX = 0f
                            dragOffsetY = 0f
                            onUserInteractingChanged(false)
                            when {
                                animationExpanded && finalY < -36f -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCollapse()
                                }
                                abs(finalX) > 78f -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onDismissTransient()
                                }
                                !animationExpanded && finalY > 32f -> {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onToggleExpand()
                                }
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            // 适度阻尼跟随手指，避免拖飞出透明窗口边界。
                            dragOffsetX = (dragOffsetX + dragAmount.x * 0.55f).coerceIn(-120f, 120f)
                            dragOffsetY = (dragOffsetY + dragAmount.y * 0.45f).coerceIn(-76f, 52f)
                        },
                    )
                } finally {
                    dragOffsetX = 0f
                    dragOffsetY = 0f
                    onUserInteractingChanged(false)
                }
            }

            val cardClickModifier = if (!animationExpanded) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleExpand()
                    },
                )
            } else {
                // 拦截展开态卡片点击穿透，同时通知控制器刷新倒计时保护。
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        scope.launch {
                            onUserInteractingChanged(true)
                            onUserInteractingChanged(false)
                        }
                    },
                )
            }

            Column(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = dragOffsetX
                        translationY = dragOffsetY
                    }
                    .width(animatedWidth.value.dp)
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = 520f,
                        ),
                    )
                    .shadow(
                        elevation = if (animationExpanded) 14.dp else 5.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = tokens.shadowAlpha),
                        spotColor = Color.Black.copy(alpha = tokens.shadowAlpha),
                    )
                    .clip(shape)
                    .background(tokens.backgroundBrush)
                    .border(
                        width = 0.75.dp,
                        brush = tokens.borderBrush,
                        shape = shape,
                    )
                    .then(touchHoldModifier)
                    .then(gestureModifier)
                    .then(cardClickModifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AnimatedContent(
                    targetState = state,
                    contentAlignment = Alignment.TopCenter,
                    transitionSpec = {
                        // 缩短紧凑态文字与状态切换动画，杜绝高频操控下出现慢半拍视觉拖尾。
                        fadeIn(tween(55)) togetherWith fadeOut(tween(35))
                    },
                    contentKey = { item ->
                        when (item) {
                            is DynamicIslandState.Hidden -> "hidden"
                            is DynamicIslandState.Standby -> "standby_$animationExpanded"
                            is DynamicIslandState.Thinking -> "thinking_$animationExpanded"
                            is DynamicIslandState.CallActive -> "call_${item.callId}_$animationExpanded"
                            is DynamicIslandState.PhoneControlActive -> "pc_${item.awaitingConfirmation}_$animationExpanded"
                            is DynamicIslandState.FileHub -> "files_${item.entries.size}_${item.primaryStatus}_$animationExpanded"
                            is DynamicIslandState.Alert -> "alert_${item.id}_$animationExpanded"
                        }
                    },
                    label = "islandMorphContent",
                ) { current ->
                    when (current) {
                        is DynamicIslandState.Hidden -> Unit
                        is DynamicIslandState.Standby -> {
                            if (animationExpanded) {
                                ExpandedStandbyCard(
                                    standby = current,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onQuickCall = onQuickCall,
                                    onOpenChat = onOpenAppChat,
                                    onTogglePhoneControl = onTogglePhoneControlMaster,
                                    onOpenPhoneControlSettings = onOpenPhoneControlSettings,
                                    onPhoneControlQuickScan = onPhoneControlQuickScan,
                                    onPhoneControlHighResShare = onPhoneControlHighResShare,
                                    onCyclePhoneControlOcrMode = onCyclePhoneControlOcrMode,
                                    onResetPhoneControlSteps = onResetPhoneControlSteps,
                                )
                            } else {
                                CompactStandbyPill(
                                    standby = current,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                )
                            }
                        }
                        is DynamicIslandState.Thinking -> {
                            if (animationExpanded) {
                                ExpandedThinkingCard(
                                    thinking = current,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onOpenChat = onOpenAppChat,
                                )
                            } else {
                                CompactThinkingPill(
                                    thinking = current,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                )
                            }
                        }
                        is DynamicIslandState.CallActive -> {
                            if (animationExpanded) {
                                ExpandedCallCard(
                                    call = current,
                                    phoneControlReady = snapshot.phoneControlQuickReady,
                                    phoneControlEnabled = snapshot.phoneControlQuickEnabled,
                                    phoneControlEmergencyStopped = snapshot.phoneControlEmergencyStopped,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onReturnToCall = onReturnToCall,
                                    onToggleSpeaker = onToggleSpeaker,
                                    onToggleMute = onToggleMute,
                                    onHangup = onHangup,
                                    onTogglePhoneControl = onTogglePhoneControlMaster,
                                )
                            } else {
                                CompactCallPill(
                                    call = current,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                )
                            }
                        }
                        is DynamicIslandState.PhoneControlActive -> {
                            if (animationExpanded) {
                                ExpandedPhoneControlCard(
                                    control = current,
                                    hasBackgroundCall = snapshot.hasActiveCallInBackground,
                                    backgroundCallSubtitle = snapshot.backgroundCallSubtitle,
                                    backgroundCallMuted = snapshot.backgroundCallMuted,
                                    latestReplySnippet = snapshot.latestReplySnippet,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onOpenChat = onOpenAppChat,
                                    onReturnToCall = onReturnToCall,
                                    onToggleMute = onToggleMute,
                                    onHangup = onHangup,
                                    onConfirmDecision = onPhoneControlConfirm,
                                    onEmergencyStop = onPhoneControlEmergencyStop,
                                    onQuickScan = onPhoneControlQuickScan,
                                    onHighResShare = onPhoneControlHighResShare,
                                    onCycleOcrMode = onCyclePhoneControlOcrMode,
                                    onResetSteps = onResetPhoneControlSteps,
                                )
                            } else {
                                CompactPhoneControlPill(
                                    control = current,
                                    hasBackgroundCall = snapshot.hasActiveCallInBackground,
                                    backgroundCallMuted = snapshot.backgroundCallMuted,
                                    backgroundCallSpeaking = snapshot.backgroundCallSpeaking,
                                    backgroundCallAudioLevel = snapshot.backgroundCallAudioLevel,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                    onEmergencyStop = onPhoneControlEmergencyStop,
                                )
                            }
                        }
                        is DynamicIslandState.FileHub -> {
                            if (animationExpanded) {
                                ExpandedFileHubCard(
                                    hub = current,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onDismiss = onDismissTransient,
                                    onConfirmFile = onConfirmFile,
                                    onConfirmAllFiles = onConfirmAllFiles,
                                    onRejectFile = onRejectFile,
                                    onOpenFile = onOpenFile,
                                    onOpenChat = onOpenAppChat,
                                )
                            } else {
                                CompactFileHubPill(
                                    hub = current,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                )
                            }
                        }
                        is DynamicIslandState.Alert -> {
                            if (animationExpanded) {
                                ExpandedAlertCard(
                                    alert = current,
                                    hasBackgroundPhoneControl = snapshot.hasActivePhoneControlInBackground,
                                    placement = placement,
                                    tokens = tokens,
                                    onCollapse = onCollapse,
                                    onPrimaryAction = {
                                        val tid = current.transferId
                                        if (!tid.isNullOrBlank()) {
                                            onOpenFile(tid, false)
                                        } else {
                                            onOpenAppChat()
                                        }
                                    },
                                    onDismiss = onDismissTransient,
                                    onEmergencyStop = onPhoneControlEmergencyStop,
                                )
                            } else {
                                CompactAlertPill(
                                    alert = current,
                                    hasBackgroundCall = snapshot.hasActiveCallInBackground,
                                    hasBackgroundPhoneControl = snapshot.hasActivePhoneControlInBackground,
                                    placement = placement,
                                    tokens = tokens,
                                    compactWidthDp = compactWidth,
                                    onEmergencyStop = onPhoneControlEmergencyStop,
                                )
                            }
                        }
                    }
                }
                // 展开态底部细长上滑收起抓手条（处于内部滚动列表之外，轻推即可顺滑收起）。
                if (animationExpanded && state !is DynamicIslandState.Hidden) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(3.5.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.24f)),
                        )
                    }
                }
            }
        }
    }
}

private fun resolveCompactWidthDp(
    state: DynamicIslandState,
    placement: IslandWindowPlacement,
): Float {
    val splitBonus = if (placement.useCutoutSplitWings) placement.centerCutoutGapDp * 0.48f else 0f
    val base = when (state) {
        is DynamicIslandState.Standby -> if (state.phoneControlEnabled) 108f else 96f
        is DynamicIslandState.Thinking -> 132f
        is DynamicIslandState.CallActive -> 138f
        is DynamicIslandState.PhoneControlActive -> 128f
        is DynamicIslandState.FileHub -> 144f
        is DynamicIslandState.Alert -> 144f
        is DynamicIslandState.Hidden -> 96f
    }
    return ((base + splitBonus) * placement.compactScale)
        .coerceIn(84f, placement.compactWindowWidthDp - 8f)
}

private fun resolveStateAccent(state: DynamicIslandState): Color = when (state) {
    is DynamicIslandState.CallActive -> if (state.isMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald
    is DynamicIslandState.PhoneControlActive -> if (state.awaitingConfirmation) LiquidColors.AccentAmber else LiquidColors.AccentSky
    is DynamicIslandState.FileHub -> fileStatusAccent(state.primaryStatus)
    is DynamicIslandState.Alert -> Color(state.accentHex)
    is DynamicIslandState.Thinking -> Color(0xFF8B7BFF)
    is DynamicIslandState.Standby -> when {
        state.phoneControlEmergencyStopped && state.phoneControlEnabled -> LiquidColors.AccentRed
        state.phoneControlEnabled && state.online -> LiquidColors.AccentSky
        state.online -> LiquidColors.AccentEmerald
        else -> LiquidColors.AccentAmber
    }
    is DynamicIslandState.Hidden -> LiquidColors.AccentBlue
}
