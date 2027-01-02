// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiveAudioWaveform
import dev.ringagent.call.bouncyClick

/**
 * 6B 实验性受控手机操控紧凑胶囊（支持与语音通话双活共存）：
 * - 左翼：普通操控显示呼吸灯 + 步数；若同时处于语音通话中，自动切换为实时声波 + 步数；
 * - 右翼：常驻红色「急停」快捷键，无需先展开即可一秒刹停。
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
    val dotColor = if (control.awaitingConfirmation) LiquidColors.AccentAmber else LiquidColors.AccentRed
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
            val compactText = if (placement.useCutoutSplitWings || hasBackgroundCall) {
                "${control.stepCount}/${control.maxSteps}"
            } else {
                "${control.engineLabel} · ${control.stepCount}/${control.maxSteps}"
            }
            Text(
                text = compactText,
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
                    .background(LiquidColors.AccentRed)
                    .bouncyClick(onClick = onEmergencyStop)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "急停",
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        },
    )
}

/**
 * 6B 实验性受控手机操控展开监控与确认卡片（支持通话双活副控栏与最新消息摘要）：
 * - 展示当前引擎标签、目标应用、步数进度与实时动作摘要；
 * - 命中高危/审慎/每步确认规则时展开「允许本次 / 拒绝」决策条；
 * - 通话与操控双活共存时，底部附带紧凑通话副控栏（实时字幕 / 全屏 / 静音 / 挂断）；
 * - 非确认态提供「回对话」快捷入口，方便随时切回查看 Muse 聊天详情。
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
) {
    val accent = if (control.awaitingConfirmation) LiquidColors.AccentAmber else LiquidColors.AccentRed
    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .heightIn(max = placement.maxExpandedHeightDp.dp)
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
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PanTool,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (control.isDemo) "手机操控演示" else "受控操控中",
                        color = tokens.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = "${control.engineLabel} · ${control.stepCount}/${control.maxSteps}",
                        color = accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
                Text(
                    text = "目标应用：${control.targetAppLabel.ifBlank { "当前前台" }}",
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

        // 中间摘要与双活通话副控区放在可滚动容器内，确保横屏/小屏与大字体下底部「确认/急停」按钮永不被裁切。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(tokens.innerSurface)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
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

            // 通话 + 操控双活副控条：无需退出操控即可看到 Muse 实时语音字幕并一键静音/回全屏/挂断。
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
                    background = LiquidColors.AccentRed,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Stop,
                    onClick = onEmergencyStop,
                    modifier = Modifier.weight(1.25f),
                )
            }
        }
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
