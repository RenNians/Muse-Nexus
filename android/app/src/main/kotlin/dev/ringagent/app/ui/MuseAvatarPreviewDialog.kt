// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import dev.ringagent.app.MuseAvatarClipKind
import dev.ringagent.app.MuseAvatarPolicy
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.app.MuseTurnState
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingAppearanceConfig
import dev.ringagent.call.bouncyClick

/**
 * 真正边到边的全屏 3D 动态形象预览根浮层（直接叠在 Activity 根容器，彻底避免 Dialog 窗口白边与底部截断）。
 *
 * 支持两种沉浸视图一键切换：
 * 1. **大屏全身欣赏模式**：未裁切展示官方全部 3D 动态循环短片（支持双指放大），底部可切换全部已同步动作；
 * 2. **所见即所得顶栏调节模式**：实时渲染 1:1 聊天页顶部实景模拟台，拖动「头像大小 / 顶部高度 / 形象缩放」
 *    任意滑块时，上方动态大圆头像即刻实时移动、缩放与重新构图，绝不盲调。
 */
@Composable
fun MuseAvatarPreviewOverlay(
    displayName: String,
    turnState: MuseTurnState,
    appearance: RingAppearanceConfig,
    onUpdateAppearance: ((RingAppearanceConfig) -> RingAppearanceConfig) -> Unit,
    onOpenConnectionSettings: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)

    val avatarState by MuseAvatarRepository.state.collectAsState()
    val liveActivity by MuseAvatarRepository.liveActivity.collectAsState()

    val liveDesiredClip = MuseAvatarPolicy.resolveDesiredClipKind(
        activityCode = turnState.activityCode ?: liveActivity.activityCode,
        activityText = turnState.label ?: liveActivity.activityText,
        isTurnActive = turnState.active || liveActivity.isBusy,
        isWaking = liveActivity.isWaking,
    )

    var manualSelectedClip by remember { mutableStateOf<MuseAvatarClipKind?>(null) }
    var showAdjustMode by remember { mutableStateOf(false) }
    var previewScale by remember { mutableFloatStateOf(1f) }
    val transformState = rememberTransformableState { zoomChange, _, _ ->
        previewScale = (previewScale * zoomChange).coerceIn(1f, 2.4f)
    }

    val activeClip = manualSelectedClip ?: liveDesiredClip
    val availableClips = remember(avatarState.clipsByKind) {
        MuseAvatarClipKind.entries.filter { it in avatarState.availableClipKinds }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xF5090D16), Color(0xF8101726), Color(0xFA070A12)),
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            // 1. 顶部控制栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (showAdjustMode) "调节顶部形象显示" else displayName,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (showAdjustMode) {
                            "1:1 实时预览聊天页顶部效果"
                        } else {
                            buildString {
                                append(if (manualSelectedClip == null) "实时跟随 · " else "手动试看 · ")
                                append(activeClip.displayLabel)
                                if (availableClips.isNotEmpty()) append(" · 共 ${availableClips.size} 组动作")
                            }
                        },
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewTopIconPill(
                        icon = Icons.Rounded.Tune,
                        contentDescription = "切换顶栏头像实时调节模式",
                        highlighted = showAdjustMode,
                        onClick = { showAdjustMode = !showAdjustMode },
                    )
                    if (onOpenConnectionSettings != null) {
                        PreviewTopIconPill(
                            icon = Icons.Rounded.Link,
                            contentDescription = "连接与同步设置",
                            highlighted = false,
                            onClick = {
                                onDismiss()
                                onOpenConnectionSettings()
                            },
                        )
                    }
                    PreviewTopIconPill(
                        icon = Icons.Rounded.Close,
                        contentDescription = "关闭全屏预览",
                        highlighted = false,
                        onClick = onDismiss,
                    )
                }
            }

            // 2. 中央动态自适应舞台（严格占用剩余空间，绝不顶出屏幕外）
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (showAdjustMode) {
                    // 所见即所得：1:1 模拟聊天页顶部实景，实时响应头像大小、顶距与 3D 缩放
                    ChatHeaderLivePreviewStage(
                        displayName = displayName,
                        appearance = appearance,
                        desiredClip = activeClip,
                        animate = true,
                        darkBackdrop = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val stageSide = min(maxWidth, maxHeight).coerceAtMost(420.dp)
                    Box(
                        modifier = Modifier
                            .size(stageSide)
                            .graphicsLayer {
                                scaleX = previewScale
                                scaleY = previewScale
                            }
                            .transformable(state = transformState)
                            .clip(RoundedCornerShape(30.dp))
                            .border(1.2.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(30.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        MuseDynamicAvatarView(
                            displayName = displayName,
                            size = stageSide,
                            desiredClip = activeClip,
                            shape = RoundedCornerShape(30.dp),
                            cropToPortrait = false,
                            preferDark = false,
                            playbackEnabled = true,
                            fallbackBgColor = Color(0xFF1A2233),
                            fallbackTextColor = Color.White,
                            fallbackFontSize = 64.sp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // 3. 底部功能区（调节模式展示 3 条实时滑块，欣赏模式展示全部动作切换条）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showAdjustMode) {
                    AvatarTuningSlidersCard(
                        appearance = appearance,
                        onUpdateAppearance = onUpdateAppearance,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ClipChoiceChip(
                        label = "实时跟随",
                        selected = manualSelectedClip == null,
                        leadingSparkle = true,
                        onClick = {
                            manualSelectedClip = null
                            previewScale = 1f
                        },
                    )
                    availableClips.forEach { kind ->
                        ClipChoiceChip(
                            label = kind.displayLabel,
                            selected = manualSelectedClip == kind,
                            leadingSparkle = false,
                            onClick = {
                                manualSelectedClip = kind
                                previewScale = 1f
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 聊天页顶栏 1:1 实景模拟预览台（全屏调节模式与「外观与壁纸」设置页共用）。
 *
 * 完整还原状态栏下沿基准线、可动态上下移动的居中大圆 3D 动态头像、`● Muse` 胶囊铭牌、
 * 右上角双键胶囊与下方参考气泡，让每一次拖动滑块都清晰可见。
 */
@Composable
fun ChatHeaderLivePreviewStage(
    displayName: String,
    appearance: RingAppearanceConfig,
    desiredClip: MuseAvatarClipKind = MuseAvatarClipKind.IDLE,
    animate: Boolean = true,
    darkBackdrop: Boolean = false,
    onAvatarClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val avatarSize = appearance.chatAvatarSizeDp.coerceIn(54f, 96f).dp
    val topOffset = appearance.chatAvatarTopOffsetDp.coerceIn(0f, 28f).dp
    val contentZoom = appearance.chatAvatarContentZoom.coerceIn(0.60f, 1.80f)
    val useDark = darkBackdrop || theme.isDark

    val cardBg = if (useDark) Color(0xFF151C2B) else Color(0xFFF1F5F9)
    val cardBorder = if (useDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)
    val pillBg = if (useDark) Color(0xCC1E2430) else Color(0xEBFFFFFF)
    val pillBorder = if (useDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)
    val pillText = if (useDark) Color(0xFFF3F4F6) else Color(0xFF111827)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(22.dp)),
    ) {
        // 状态栏下沿参考条，直观显示顶部高度偏移距离
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (useDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "状态栏下沿基准线",
                color = pillText.copy(alpha = 0.55f),
                fontSize = 10.5.sp,
            )
            Text(
                text = "大小 ${appearance.chatAvatarSizeDp.toInt()}dp · 顶距 +${appearance.chatAvatarTopOffsetDp.toInt()}dp · ${String.format("%.2fx", contentZoom)}",
                color = if (useDark) Color(0xFF93C5FD) else theme.accentPrimary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // 真实比例的顶栏模拟区域
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .padding(horizontal = 12.dp),
        ) {
            // 底部淡淡的参考气泡，方便观察头像和聊天内容的留白关系
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (useDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.85f))
                    .border(0.6.dp, cardBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "拖动下方滑块，头像大小、位置与缩放实时生效",
                    color = pillText.copy(alpha = 0.72f),
                    fontSize = 11.5.sp,
                )
            }

            // 右上角参考双键胶囊
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = topOffset + 12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBg)
                    .border(0.7.dp, pillBorder, RoundedCornerShape(999.dp))
                    .height(36.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Videocam, contentDescription = null, tint = pillText, modifier = Modifier.size(17.dp))
                Box(modifier = Modifier.width(0.7.dp).height(14.dp).background(pillBorder))
                Icon(Icons.Rounded.Call, contentDescription = null, tint = pillText, modifier = Modifier.size(16.dp))
            }

            // 正中央：真实大小、真实顶距、真实内部缩放的动态大圆头像 + 分离铭牌
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topOffset)
                    .then(if (onAvatarClick != null) Modifier.clickable(onClick = onAvatarClick) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(avatarSize)
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .border(1.5.dp, Color.White.copy(alpha = if (useDark) 0.35f else 0.95f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    MuseDynamicAvatarView(
                        displayName = displayName,
                        size = avatarSize,
                        desiredClip = desiredClip,
                        shape = CircleShape,
                        cropToPortrait = true,
                        contentZoom = contentZoom,
                        playbackEnabled = animate,
                        fallbackFontSize = 22.sp,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(pillBg)
                        .border(0.7.dp, pillBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 2.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF10B981)),
                    )
                    Text(
                        text = displayName,
                        color = pillText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AvatarTuningSlidersCard(
    appearance: RingAppearanceConfig,
    onUpdateAppearance: ((RingAppearanceConfig) -> RingAppearanceConfig) -> Unit,
) {
    val theme = LocalRingTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xE6141C2B))
            .border(0.9.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "拖动实时调整上方预览",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable {
                        onUpdateAppearance {
                            it.copy(
                                chatAvatarSizeDp = 72f,
                                chatAvatarTopOffsetDp = 6f,
                                chatAvatarContentZoom = 1.0f,
                            )
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = "恢复默认",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
                Text("恢复默认", color = Color.White, fontSize = 11.5.sp)
            }
        }

        CompactDarkSliderRow(
            label = "头像圆圈大小",
            valueText = "${appearance.chatAvatarSizeDp.toInt()} dp",
            value = appearance.chatAvatarSizeDp,
            valueRange = 54f..96f,
            accent = theme.accentPrimary,
            onValueChange = { v -> onUpdateAppearance { it.copy(chatAvatarSizeDp = v) } },
        )
        CompactDarkSliderRow(
            label = "顶部高度位置",
            valueText = "+${appearance.chatAvatarTopOffsetDp.toInt()} dp",
            value = appearance.chatAvatarTopOffsetDp,
            valueRange = 0f..28f,
            accent = theme.accentPrimary,
            onValueChange = { v -> onUpdateAppearance { it.copy(chatAvatarTopOffsetDp = v) } },
        )
        CompactDarkSliderRow(
            label = "头像内 3D 形象缩放",
            valueText = String.format("%.2fx", appearance.chatAvatarContentZoom),
            value = appearance.chatAvatarContentZoom,
            valueRange = 0.60f..1.80f,
            accent = theme.accentPrimary,
            onValueChange = { v -> onUpdateAppearance { it.copy(chatAvatarContentZoom = v) } },
        )
    }
}

@Composable
private fun PreviewTopIconPill(
    icon: ImageVector,
    contentDescription: String,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (highlighted) Color(0xFF2563EB) else Color.White.copy(alpha = 0.14f))
            .border(0.8.dp, Color.White.copy(alpha = 0.24f), CircleShape)
            .bouncyClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun ClipChoiceChip(
    label: String,
    selected: Boolean,
    leadingSparkle: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color(0xFF2563EB) else Color.White.copy(alpha = 0.13f))
            .border(
                width = 0.8.dp,
                color = if (selected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingSparkle) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun CompactDarkSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = Color.White.copy(alpha = 0.86f), fontSize = 12.sp)
            Text(valueText, color = Color(0xFF93C5FD), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.height(28.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
            ),
        )
    }
}
