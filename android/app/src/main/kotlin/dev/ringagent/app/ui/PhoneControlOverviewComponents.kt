// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.control.PhoneControlConfig
import dev.ringagent.app.control.PhoneControlConfirmMode
import dev.ringagent.app.control.PhoneControlEngineKind
import dev.ringagent.app.control.PhoneControlEngineMode
import dev.ringagent.app.control.PhoneControlEngineStatus
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme

/**
 * 6B 设置页拆分出的引擎选择卡片、三档确认卡片与首次风险告知确认弹窗，
 * 控制单文件体量并保持设置页高可读性。
 */
@Composable
internal fun PhoneControlEngineSelectorCard(
    selectedMode: PhoneControlEngineMode,
    activeEngineKind: PhoneControlEngineKind?,
    statuses: List<PhoneControlEngineStatus>,
    probing: Boolean,
    onSelectMode: (PhoneControlEngineMode) -> Unit,
    onRefresh: () -> Unit,
    onEngineAction: (PhoneControlEngineKind) -> Unit,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "操控引擎切换（无障碍 / ADB / Root）",
                        color = theme.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = activeEngineKind?.let { "当前生效引擎：${it.shortLabel}" } ?: "当前无已就绪引擎",
                        color = if (activeEngineKind != null) theme.accentEmerald else theme.accentAmber,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    text = if (probing) "检测中…" else "刷新状态",
                    color = theme.accentPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !probing, onClick = onRefresh)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }

            PhoneControlEngineMode.entries.forEach { mode ->
                val selected = selectedMode == mode
                SelectionOptionRow(
                    title = mode.title,
                    subtitle = mode.subtitle,
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.divider),
            )

            statuses.forEach { st ->
                EngineReadinessRow(
                    status = st,
                    onAction = { onEngineAction(st.kind) },
                )
            }

            Text(
                text = "Android 13+ 侧载开启无障碍提示：若系统灰显「Nexus 实验性手机操控」，请进入 系统设置 → 应用管理 → Nexus → 右上角更多 →「允许受限设置」，再返回无障碍开启。灵动岛原有零读屏服务与之完全独立。",
                color = theme.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.5.sp,
            )
        }
    }
}

@Composable
internal fun PhoneControlConfirmModeCard(
    selectedMode: PhoneControlConfirmMode,
    onSelectMode: (PhoneControlConfirmMode) -> Unit,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "操作确认挡位",
                color = theme.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            PhoneControlConfirmMode.entries.forEach { mode ->
                SelectionOptionRow(
                    title = mode.title,
                    subtitle = mode.subtitle,
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                )
            }
        }
    }
}

/** 单轮连续写操作步数上限配置卡：支持 20 / 40 / 80 步或直接关闭上限，并提供当前步数一键清零。 */
@Composable
internal fun PhoneControlStepLimitCard(
    selectedMaxSteps: Int,
    currentStepCount: Int,
    onSelectMaxSteps: (Int) -> Unit,
    onResetSteps: () -> Unit,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "单轮连续步数上限",
                        color = theme.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "仅对点击/滑动/输入/按键计步（读屏与帮扫不计步）；发出新消息、点灵动岛重置或静置 90 秒自动清零。",
                        color = theme.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                if (currentStepCount > 0) {
                    TextButton(onClick = onResetSteps) {
                        Text("清零（$currentStepCount）", fontSize = 12.sp, color = theme.accentPrimary)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                PhoneControlConfig.STEP_LIMIT_PRESETS.forEach { preset ->
                    val selected = selectedMaxSteps == preset
                    val label = if (preset <= 0) "关闭上限" else "$preset 步"
                    val shape = RoundedCornerShape(9.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(
                                if (selected) theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.14f)
                                else theme.divider.copy(alpha = 0.14f),
                            )
                            .border(
                                width = if (selected) 1.dp else 0.5.dp,
                                color = if (selected) theme.accentPrimary else theme.divider.copy(alpha = 0.6f),
                                shape = shape,
                            )
                            .clickable { onSelectMaxSteps(preset) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) theme.accentPrimary else theme.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (selectedMaxSteps <= 0) {
                Text(
                    text = "已关闭步数熔断：硬黑名单、锁屏阻断、高危资金确认与灵动岛一键急停依然全程有效。",
                    color = theme.accentAmber,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                )
            }
        }
    }
}

@Composable
internal fun PhoneControlRiskConfirmDialog(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalRingTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("启用实验性受控手机操控前请确认") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "开启后，在同时满足「总开关开启 + 应用已手动加入白名单 + 工具细项已开启 + 至少一种引擎已就绪」时，云端 Muse 才能读取该应用的脱敏界面并代为点击、滑动或输入。\n\n安全底线：\n• 锁屏、银行/支付/钱包、微信支付收银台、系统安全设置、Root/Shizuku 管理器、密码框与 Nexus 自身始终硬拦截；\n• 执行期间顶部灵动岛常驻红色「急停」，随时可一秒中止并锁死会话。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = theme.textSecondary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onCheckedChange(!checked) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Checkbox(checked = checked, onCheckedChange = onCheckedChange)
                    Text(
                        text = "我已了解实验性手机操控的权限边界，并会按需谨慎勾选白名单应用。",
                        fontSize = 12.5.sp,
                        color = theme.textPrimary,
                        lineHeight = 17.sp,
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = checked, onClick = onConfirm) {
                Text("确认并开启")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("暂不开启")
            }
        },
    )
}

@Composable
private fun SelectionOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) theme.accentPrimary.copy(alpha = if (theme.isDark) 0.16f else 0.10f)
                else theme.divider.copy(alpha = 0.10f),
            )
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) theme.accentPrimary else theme.divider.copy(alpha = 0.5f),
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun EngineReadinessRow(
    status: PhoneControlEngineStatus,
    onAction: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val dotColor = if (status.available) theme.accentEmerald else theme.textMuted
    val actionLabel = when (status.kind) {
        PhoneControlEngineKind.ACCESSIBILITY -> if (status.available) "无障碍设置" else "去开启"
        PhoneControlEngineKind.SHIZUKU -> if (status.available) "已就绪" else "授权 Shizuku"
        PhoneControlEngineKind.ROOT -> if (status.available) "已就绪" else "重新检测"
    }
    val actionAccent = if (status.available && status.kind != PhoneControlEngineKind.ACCESSIBILITY) {
        theme.accentEmerald
    } else {
        theme.accentPrimary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = status.kind.shortLabel,
                color = theme.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = status.detail,
                color = theme.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 15.5.sp,
            )
        }
        Text(
            text = actionLabel,
            color = actionAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(actionAccent.copy(alpha = 0.12f))
                .clickable(onClick = onAction)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}
