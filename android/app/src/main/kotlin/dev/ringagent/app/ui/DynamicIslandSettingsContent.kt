// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlin.math.roundToInt

/**
 * 独立模块化的「设置 → 灵动岛」二级页面内容。
 *
 * 包含：
 * 1. 真·挖孔融合模式（最小权限无障碍盖层，零读屏）与标准悬浮窗双模式权限管理；
 * 2. 全场景互动体验台（新消息、后台通话、单文件确认、多文件汇总、云端思考、语音唤醒）；
 * 3. 收拢态尺寸缩放调节、隐私保护、常驻待命与顶部垂直位置微调。
 */
@Composable
fun DynamicIslandSettingsContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    // 1. 权限与挖孔融合模式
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
                Text("显示模式与系统权限", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = when {
                        ui.hasAccessibilityIslandPermission && cfg.islandPreferCutoutOverlay -> "真·挖孔融合生效中"
                        ui.hasOverlayPermission -> "标准悬浮窗模式"
                        else -> "待授权"
                    },
                    color = when {
                        ui.hasAccessibilityIslandPermission && cfg.islandPreferCutoutOverlay -> theme.accentEmerald
                        ui.hasOverlayPermission -> theme.accentPrimary
                        else -> theme.accentAmber
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = if (ui.hasAccessibilityIslandPermission) {
                    "• 灵动岛无障碍盖层已连接：当前胶囊绘制在状态栏与前摄挖孔之上，全区域可点击，左右两侧下拉通知栏/控制中心不受影响（零读屏）。"
                } else {
                    "• 当前未在系统无障碍中开启「Nexus 灵动岛覆盖层」，因此正运行在状态栏下方的标准悬浮窗模式（系统限制普通悬浮窗无法盖在状态栏上）。\n" +
                        "• 开启步骤：点下方「开启挖孔融合」→ 进入「已下载的应用」→ 找到「Nexus 灵动岛覆盖层」并打开开关（若首次提示受限设置，在应用详情右上角允许受限设置后，请务必再回到无障碍页面打开该开关）。"
                },
                color = if (ui.hasAccessibilityIslandPermission) theme.textSecondary else theme.accentAmber,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onOpenAccessibilitySettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.hasAccessibilityIslandPermission) {
                            theme.accentEmerald.copy(alpha = 0.16f)
                        } else {
                            theme.accentPrimary
                        },
                        contentColor = if (ui.hasAccessibilityIslandPermission) theme.accentEmerald else Color.White,
                    ),
                ) {
                    Text(
                        if (ui.hasAccessibilityIslandPermission) "挖孔盖层已就绪" else "开启挖孔融合",
                        fontSize = 12.sp,
                    )
                }
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.hasOverlayPermission) {
                            theme.accentEmerald.copy(alpha = 0.16f)
                        } else {
                            theme.accentPrimary
                        },
                        contentColor = if (ui.hasOverlayPermission) theme.accentEmerald else Color.White,
                    ),
                ) {
                    Text(
                        if (ui.hasOverlayPermission) "悬浮窗已就绪" else "开启悬浮窗",
                        fontSize = 12.sp,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("优先使用挖孔融合模式", color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (ui.hasAccessibilityIslandPermission) {
                            "已授权无障碍盖层；关闭此开关可随时退回状态栏下方标准模式。"
                        } else {
                            "需先在系统无障碍「已下载的应用」开启 Nexus 灵动岛覆盖层后才会真正生效。"
                        },
                        color = theme.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = ui.hasAccessibilityIslandPermission && cfg.islandPreferCutoutOverlay,
                    onCheckedChange = { enabled ->
                        if (enabled && !ui.hasAccessibilityIslandPermission) {
                            actions.onOpenAccessibilitySettings()
                        } else {
                            actions.onUpdateAppearance { it.copy(islandPreferCutoutOverlay = enabled) }
                        }
                    },
                    colors = islandSwitchColors(),
                )
            }
            if (!ui.hasFullScreenPermission) {
                Button(
                    onClick = actions.onOpenFullScreenPermission,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentAmber.copy(alpha = 0.18f),
                        contentColor = theme.accentAmber,
                    ),
                ) {
                    Text("开启全屏来电权限（锁屏来电需要）", fontSize = 12.sp)
                }
            }
        }
    }

    // 2. 全场景互动体验台
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("全场景互动体验台", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "点击任意场景弹出实时灵动岛：轻触可果冻弹开，上滑收起，左右横滑关闭临时提醒：",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IslandDemoTile(
                    icon = Icons.Rounded.NotificationsActive,
                    label = "新消息",
                    accent = theme.accentPrimary,
                    onClick = actions.onDemoIslandMessage,
                    modifier = Modifier.weight(1f),
                )
                IslandDemoTile(
                    icon = Icons.Rounded.Call,
                    label = "后台通话",
                    accent = theme.accentEmerald,
                    onClick = actions.onDemoIslandCall,
                    modifier = Modifier.weight(1f),
                )
                IslandDemoTile(
                    icon = Icons.Rounded.Description,
                    label = "文件确认",
                    accent = theme.accentAmber,
                    onClick = actions.onDemoIslandFile,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IslandDemoTile(
                    icon = Icons.Rounded.Layers,
                    label = "多文件汇总",
                    accent = theme.accentSky,
                    onClick = actions.onDemoIslandMultiFile,
                    modifier = Modifier.weight(1f),
                )
                IslandDemoTile(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "云端思考",
                    accent = Color(0xFF8B7BFF),
                    onClick = actions.onDemoIslandThinking,
                    modifier = Modifier.weight(1f),
                )
                IslandDemoTile(
                    icon = Icons.Rounded.GraphicEq,
                    label = "语音唤醒",
                    accent = theme.accentEmerald,
                    onClick = actions.onDemoIslandWakeup,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 4. 行为偏好、隐私与位置微调
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("空闲常驻快捷胶囊", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("关闭时仅在有通话、文件、思考或提醒时浮现；开启后常驻极简入口。", color = theme.textSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = cfg.islandPersistentIdle,
                    onCheckedChange = { enabled ->
                        actions.onUpdateAppearance { it.copy(islandPersistentIdle = enabled) }
                    },
                    colors = islandSwitchColors(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("后台新消息显示正文摘要", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("默认关闭以保护公共场景隐私（仅提示收到新回复）；开启后在后台展开 3 秒显示节选。", color = theme.textSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = cfg.islandMessagePreviewDetails,
                    onCheckedChange = { enabled ->
                        actions.onUpdateAppearance { it.copy(islandMessagePreviewDetails = enabled) }
                    },
                    colors = islandSwitchColors(),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("收拢态大小缩放（实时调节紧凑胶囊尺寸）", color = theme.textSecondary, fontSize = 12.sp)
                    Text(
                        text = "${(cfg.islandCompactScale * 100f).roundToInt()}%",
                        color = theme.accentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = cfg.islandCompactScale,
                    onValueChange = { v ->
                        val snapped = (v * 20f).roundToInt() / 20f
                        actions.onUpdateAppearance { it.copy(islandCompactScale = snapped.coerceIn(0.75f, 1.25f)) }
                    },
                    valueRange = 0.75f..1.25f,
                    colors = SliderDefaults.colors(
                        thumbColor = theme.accentPrimary,
                        activeTrackColor = theme.accentPrimary,
                    ),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("顶部位置微调（负值上移贴孔，正值下移）", color = theme.textSecondary, fontSize = 12.sp)
                    Text(
                        text = "${cfg.islandTopOffsetDp.toInt()} dp",
                        color = theme.accentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Slider(
                    value = cfg.islandTopOffsetDp,
                    onValueChange = { v -> actions.onUpdateAppearance { it.copy(islandTopOffsetDp = v) } },
                    valueRange = -24f..56f,
                    colors = SliderDefaults.colors(
                        thumbColor = theme.accentPrimary,
                        activeTrackColor = theme.accentPrimary,
                    ),
                )
            }
        }
    }
}

@Composable
private fun IslandDemoTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(label, color = theme.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun islandSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = LocalRingTheme.current.accentPrimary,
)
