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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import dev.ringagent.call.bouncyClick

/**
 * 6B 实验性受控手机操控紧凑胶囊：
 * - 左翼呼吸灯 + 实时步数与简短动作摘要；
 * - 右翼常驻红色「急停」快捷键，无需先展开即可一秒刹停。
 */
@Composable
fun CompactPhoneControlPill(
    control: DynamicIslandState.PhoneControlActive,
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
            IslandPulsingDot(color = dotColor, size = 7.dp)
            val compactText = if (placement.useCutoutSplitWings) {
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
 * 6B 实验性受控手机操控展开监控与确认卡片：
 * - 展示当前引擎标签、目标应用、步数进度与实时动作摘要；
 * - 命中高危/审慎/每步确认规则时展开「允许本次 / 拒绝」决策条；
 * - 全程保留醒目红色「一键急停」按钮，随时中止操控并锁死会话。
 */
@Composable
fun ExpandedPhoneControlCard(
    control: DynamicIslandState.PhoneControlActive,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IslandActionButton(
                    label = "收起",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onCollapse,
                    modifier = Modifier.weight(0.85f),
                )
                IslandActionButton(
                    label = "一键急停",
                    background = LiquidColors.AccentRed,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Stop,
                    onClick = onEmergencyStop,
                    modifier = Modifier.weight(1.35f),
                )
            }
        }
    }
}
