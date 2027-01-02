// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.control.PhoneControlTimelineEntry
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiveAudioWaveform
import dev.ringagent.call.bouncyClick

/**
 * 6B 实验性受控手机操控紧凑胶囊（柔和青蓝执行态，支持与语音通话双活共存）：
 * - 左翼：不再展示生硬的步数分式（如 N/20），直接展示直观动作阶段（如「读屏」「扫屏」「点击」「滑动」），通话共存时自动切为声波；
 * - 右翼：只读阶段展示克制的细「停」胶囊，写动作或高危确认态展示醒目「急停」，一秒刹停且不刺眼。
 */
@Composable
fun CompactPhoneControlPill(
    control: DynamicIslandState.PhoneControlActive,
    hasBackgroundCall: Boolean = false,
    backgroundCallMuted: Boolean = false,
    backgroundCallSpeaking: Boolean = false,
    backgroundCallAudioLevel: Float = 0f,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
    onEmergencyStop: () -> Unit,
) {
    val dotColor = if (control.awaitingConfirmation) LiquidColors.AccentAmber else LiquidColors.AccentSky
    val stopBg = if (control.awaitingConfirmation || control.phase.isWritePhase) {
        LiquidColors.AccentRed.copy(alpha = 0.88f)
    } else {
        LiquidColors.AccentRed.copy(alpha = 0.24f)
    }
    val stopTextColor = if (control.awaitingConfirmation || control.phase.isWritePhase) {
        Color.White
    } else {
        Color(0xFFFF8A80)
    }

    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            if (hasBackgroundCall) {
                LiveAudioWaveform(
                    level = if (backgroundCallMuted) 0f else backgroundCallAudioLevel,
                    speaking = backgroundCallSpeaking,
                    barColor = if (backgroundCallMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald,
                    barCount = 3,
                    barWidth = 2.dp,
                    minBarHeight = 4.dp,
                    maxBarHeight = 12.dp,
                )
            } else {
                IslandPulsingDot(color = dotColor, size = 7.dp)
            }
            Text(
                text = control.phase.shortBadge,
                color = tokens.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        rightContent = {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(stopBg)
                    .bouncyClick(onClick = onEmergencyStop)
                    .padding(horizontal = 7.5.dp, vertical = 2.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (control.awaitingConfirmation || control.phase.isWritePhase) "急停" else "停",
                    color = stopTextColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        },
    )
}

/**
 * 6B 实验性受控手机操控展开便携控制台（与待命态视觉统一、柔和青蓝主色 + 琥珀确认态）：
 * - 顶部：引擎徽章 + 可点切的 OCR 状态药丸 + 精致细步数进度条；
 * - 中部：实时动作摘要 + 最近 3 步动作微时间线 + 通话双活副控栏；
 * - 操作区：支持「一键帮扫」（本地 OCR 融合秒发）与「高清递图」（官方 2 MiB 清晰截图通道）+ 回对话 + 急停。
 */
@Composable
fun ExpandedPhoneControlCard(
    control: DynamicIslandState.PhoneControlActive,
    hasBackgroundCall: Boolean = false,
    backgroundCallSubtitle: String = "",
    backgroundCallMuted: Boolean = false,
    latestReplySnippet: String = "",
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onOpenChat: () -> Unit = {},
    onReturnToCall: () -> Unit = {},
    onToggleMute: () -> Unit = {},
    onHangup: () -> Unit = {},
    onConfirmDecision: (Boolean) -> Unit,
    onEmergencyStop: () -> Unit,
    onQuickScan: () -> Unit = {},
    onHighResShare: () -> Unit = {},
    onCycleOcrMode: () -> Unit = {},
    onResetSteps: () -> Unit = {},
) {
    val accent = if (control.awaitingConfirmation) LiquidColors.AccentAmber else LiquidColors.AccentSky
    val unlimited = control.maxSteps <= 0
    val stepFraction = if (unlimited) {
        0f
    } else {
        (control.stepCount.toFloat() / control.maxSteps.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    }

    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .heightIn(max = placement.maxExpandedHeightDp.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 顶栏：标题 + 引擎/OCR 状态徽章 + 收起
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PanTool,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = when {
                            control.isDemo -> "操控台演示"
                            control.awaitingConfirmation -> "等待高危确认"
                            else -> "手机操控中"
                        },
                        color = tokens.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = control.engineLabel,
                        color = accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
                    )
                    if (control.ocrBadge.isNotBlank() && !control.awaitingConfirmation) {
                        IslandOcrModePill(
                            label = control.ocrBadge,
                            tokens = tokens,
                            onClick = onCycleOcrMode,
                        )
                    }
                }
                Text(
                    text = "${control.targetAppLabel.ifBlank { "当前前台" }} · ${control.phase.shortBadge}",
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!control.awaitingConfirmation) {
                IslandClosePill(tokens = tokens, onClick = onCollapse)
            }
        }

        // 细步数进度条（将步数信息优雅收进展开台；支持无上限展示与一键清零）
        PhoneControlStepProgressBar(
            stepCount = control.stepCount,
            maxSteps = control.maxSteps,
            fraction = stepFraction,
            accent = accent,
            tokens = tokens,
            onResetSteps = onResetSteps,
        )

        // 中部可滚动区：主状态摘要 + 最近微时间线 + 双活通话条
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(tokens.innerSurface)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (control.awaitingConfirmation && control.confirmationRiskLabel.isNotBlank()) {
                        Text(
                            text = "⚠ ${control.confirmationRiskLabel}",
                            color = LiquidColors.AccentAmber,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = control.actionSummary,
                        color = tokens.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (control.awaitingConfirmation && control.confirmationReason.isNotBlank()) {
                        Text(
                            text = control.confirmationReason,
                            color = tokens.textSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (!hasBackgroundCall && latestReplySnippet.isNotBlank()) {
                        Text(
                            text = "Muse：$latestReplySnippet",
                            color = tokens.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!control.awaitingConfirmation && control.recentSteps.isNotEmpty()) {
                PhoneControlMicroTimeline(
                    entries = control.recentSteps,
                    tokens = tokens,
                )
            }

            if (hasBackgroundCall) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(LiquidColors.AccentEmerald.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IslandPulsingDot(
                        color = if (backgroundCallMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald,
                        size = 6.dp,
                    )
                    Text(
                        text = backgroundCallSubtitle.ifBlank { if (backgroundCallMuted) "通话中（已静音）" else "语音通话同步进行中…" },
                        color = tokens.textPrimary.copy(alpha = 0.92f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    MiniIslandIconButton(
                        icon = Icons.Rounded.OpenInFull,
                        contentDesc = "返回全屏通话",
                        bg = tokens.secondaryButtonBg,
                        tint = tokens.textPrimary,
                        onClick = onReturnToCall,
                    )
                    MiniIslandIconButton(
                        icon = if (backgroundCallMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDesc = if (backgroundCallMuted) "取消静音" else "静音",
                        bg = if (backgroundCallMuted) LiquidColors.AccentAmber else tokens.secondaryButtonBg,
                        tint = if (backgroundCallMuted) LiquidColors.CanvasDeep else tokens.textPrimary,
                        onClick = onToggleMute,
                    )
                    MiniIslandIconButton(
                        icon = Icons.Rounded.CallEnd,
                        contentDesc = "挂断通话",
                        bg = LiquidColors.AccentRed,
                        tint = Color.White,
                        onClick = onHangup,
                    )
                }
            }
        }

        if (control.awaitingConfirmation) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                IslandActionButton(
                    label = "拒绝",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    icon = Icons.Rounded.Close,
                    onClick = { onConfirmDecision(false) },
                    modifier = Modifier.weight(1f),
                )
                IslandActionButton(
                    label = "允许本次",
                    background = LiquidColors.AccentEmerald,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Check,
                    onClick = { onConfirmDecision(true) },
                    modifier = Modifier.weight(1.15f),
                )
                IslandActionButton(
                    label = "急停",
                    background = LiquidColors.AccentRed,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Stop,
                    onClick = onEmergencyStop,
                    modifier = Modifier.weight(0.85f),
                )
            }
        } else {
            // 用户主动协同排：一键帮扫（OCR 秒发） + 高清递图（2 MiB 清晰通道）
            PhoneControlUserAssistRow(
                busy = control.quickScanBusy,
                tokens = tokens,
                onQuickScan = onQuickScan,
                onHighResShare = onHighResShare,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                IslandActionButton(
                    label = "回对话",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    icon = Icons.Rounded.ChatBubbleOutline,
                    onClick = onOpenChat,
                    modifier = Modifier.weight(0.95f),
                )
                IslandActionButton(
                    label = "一键急停",
                    background = LiquidColors.AccentRed.copy(alpha = 0.88f),
                    contentColor = Color.White,
                    icon = Icons.Rounded.Stop,
                    onClick = onEmergencyStop,
                    modifier = Modifier.weight(1.15f),
                )
            }
        }
    }
}

/**
 * 供待命态操控卡片复用的便携控制台区块（实现待命态与执行态无缝视觉统一）。
 */
@Composable
fun PhoneControlStandbyConsolePanel(
    engineLabel: String,
    ocrBadge: String,
    stepCount: Int,
    maxSteps: Int,
    recentSteps: List<PhoneControlTimelineEntry>,
    quickScanBusy: Boolean,
    tokens: IslandSkinTokens,
    onQuickScan: () -> Unit,
    onHighResShare: () -> Unit,
    onCycleOcrMode: () -> Unit,
    onResetSteps: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.innerSurface)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = engineLabel.ifBlank { "操控待命" },
                    color = LiquidColors.AccentSky,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(LiquidColors.AccentSky.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                if (ocrBadge.isNotBlank()) {
                    IslandOcrModePill(
                        label = ocrBadge,
                        tokens = tokens,
                        onClick = onCycleOcrMode,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (maxSteps <= 0) "已执行 $stepCount 步 · 无上限" else "本轮 $stepCount/$maxSteps 步",
                    color = tokens.textSecondary,
                    fontSize = 10.5.sp,
                )
                if (stepCount > 0) {
                    Text(
                        text = "重置",
                        color = LiquidColors.AccentSky,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidColors.AccentSky.copy(alpha = 0.16f))
                            .clickable(onClick = onResetSteps)
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
            }
        }

        if (recentSteps.isNotEmpty()) {
            PhoneControlMicroTimeline(
                entries = recentSteps,
                tokens = tokens,
            )
        }

        PhoneControlUserAssistRow(
            busy = quickScanBusy,
            tokens = tokens,
            onQuickScan = onQuickScan,
            onHighResShare = onHighResShare,
        )
    }
}

@Composable
private fun IslandOcrModePill(
    label: String,
    tokens: IslandSkinTokens,
    onClick: () -> Unit,
) {
    val active = !label.contains("关") && !label.contains("未")
    val tint = if (active) LiquidColors.AccentEmerald else tokens.textSecondary
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(tint.copy(alpha = if (active) 0.16f else 0.12f))
            .border(0.75.dp, tint.copy(alpha = 0.45f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.5.dp, vertical = 1.5.dp),
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PhoneControlStepProgressBar(
    stepCount: Int,
    maxSteps: Int,
    fraction: Float,
    accent: Color,
    tokens: IslandSkinTokens,
    onResetSteps: () -> Unit,
) {
    val unlimited = maxSteps <= 0
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (unlimited) "本轮步数（已关上限）" else "本轮安全步数",
                color = tokens.textSecondary,
                fontSize = 10.sp,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (unlimited) "已执行 $stepCount 步" else "$stepCount / $maxSteps",
                    color = tokens.textPrimary.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (stepCount > 0) {
                    Text(
                        text = "重置",
                        color = LiquidColors.AccentSky,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidColors.AccentSky.copy(alpha = 0.16f))
                            .clickable(onClick = onResetSteps)
                            .padding(horizontal = 5.5.dp, vertical = 1.dp),
                    )
                }
            }
        }
        if (!unlimited) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction.coerceAtLeast(if (stepCount > 0) 0.05f else 0f))
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent),
                )
            }
        }
    }
}

@Composable
private fun PhoneControlMicroTimeline(
    entries: List<PhoneControlTimelineEntry>,
    tokens: IslandSkinTokens,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.5.dp),
    ) {
        entries.takeLast(3).forEach { item ->
            val (symbol, tint) = when {
                item.failed -> "✕" to LiquidColors.AccentRed
                item.completed -> "✓" to LiquidColors.AccentEmerald
                else -> "●" to LiquidColors.AccentSky
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = symbol,
                    color = tint,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = item.label,
                    color = if (item.completed) tokens.textSecondary else tokens.textPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PhoneControlUserAssistRow(
    busy: Boolean,
    tokens: IslandSkinTokens,
    onQuickScan: () -> Unit,
    onHighResShare: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        IslandActionButton(
            label = if (busy) "帮扫中…" else "一键帮扫",
            background = LiquidColors.AccentSky.copy(alpha = if (busy) 0.45f else 0.90f),
            contentColor = Color(0xFF04131E),
            icon = Icons.Rounded.CenterFocusWeak,
            onClick = { if (!busy) onQuickScan() },
            modifier = Modifier.weight(1.1f),
        )
        IslandActionButton(
            label = "高清递图",
            background = tokens.secondaryButtonBg,
            contentColor = tokens.textPrimary,
            icon = Icons.Rounded.Image,
            onClick = { if (!busy) onHighResShare() },
            modifier = Modifier.weight(0.95f),
        )
    }
}

@Composable
private fun MiniIslandIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDesc: String,
    bg: Color,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(bg)
            .bouncyClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
    }
}
