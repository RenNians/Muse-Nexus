// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.MuseToolCatalog
import dev.ringagent.app.MuseToolPermissionPolicy
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme

/**
 * 引导第 5 步：隐私默认边界承诺 + 灵动岛交互试玩 + 桌面小组件纯手动添加指引 + 可选手册/作息偏好。
 *
 * 桌面小组件刻意不调用各家魔改系统碎片化严重的自动固定接口，改为清晰的三步手动添加指引，
 * 保证全机型零困惑、零兼容报错。
 */
@Composable
fun OnboardingPrivacyAndReadyStep(
    ui: RingAppUiState,
    actions: RingAppActions,
    onOpenToolGuide: () -> Unit,
    onOpenProfilePrompt: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val totalTools = MuseToolCatalog.tools.size
    val defaultOpenCount = MuseToolPermissionPolicy.defaultEnabledToolIds.size
    val defaultClosedCount = (totalTools - defaultOpenCount).coerceAtLeast(0)

    Text("准备就绪 · 隐私边界与玩法", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "每一项手机能力都由你在本机掌控。先看看默认隐私边界，再顺手试试灵动岛与桌面伴侣卡片。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    // 卡片 1：默认隐私边界承诺
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = theme.accentEmerald, modifier = Modifier.size(18.dp))
                Text("默认隐私边界（共 $totalTools 项工具）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = "• 默认开启（$defaultOpenCount 项基础能力）：灵动岛提醒、来电唤醒、语音消息、入站文件与短音效；\n" +
                    "• 默认关闭（$defaultClosedCount 项敏感/控制能力）：手机状态读取、剪贴板、系统控制等均需你手动开启；\n" +
                    "• 实验性手机操控（6B）默认彻底关闭，且永远锁定银行/支付/锁屏硬黑名单。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onOpenToolGuide,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("查看工具手册", color = theme.textPrimary, fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = onOpenProfilePrompt,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("定制生活偏好", color = theme.textPrimary, fontSize = 12.5.sp)
                }
            }
        }
    }

    // 卡片 2：灵动岛试玩
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text("试一试顶部灵动岛", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            if (!ui.hasOverlayPermission && !ui.hasAccessibilityIslandPermission) {
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentAmber,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("先授予悬浮窗权限以预览灵动岛", fontSize = 13.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onDemoIslandMessage,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentPrimary,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("测试消息胶囊", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onDemoIslandCall,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                ) {
                    Icon(Icons.Rounded.Layers, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("测试通话胶囊", color = theme.textPrimary, fontSize = 12.5.sp)
                }
            }
        }
    }

    // 卡片 3：桌面小组件纯手动添加三步指引
    ManualDesktopWidgetGuideCard()
}

/**
 * 通用桌面伴侣小组件手动添加指引卡（复用于新用户引导第 5 步与设置页）。
 */
@Composable
fun ManualDesktopWidgetGuideCard() {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Rounded.Widgets, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                Text("把 Muse 伴侣卡片放到手机桌面", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = "桌面小组件支持展示同步形象与在线状态，一键直达文字对话、语音或实时视频通话。为兼容各品牌安卓桌面，请按以下步骤手动添加：",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            OnboardingContentCatalog.manualWidgetSteps.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(theme.accentPrimary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = step.index.toString(),
                            color = theme.accentPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(step.title, color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(step.detail, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}
