// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.WallpaperFeedbackTone
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick

/**
 * 引导第 1 步：介绍 Nexus 产品定位并选择界面外观与可选壁纸。
 * 此阶段不触发任何系统敏感权限弹窗，让新用户先看清界面与定位。
 */
@Composable
fun OnboardingWelcomeStep(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    Text("欢迎使用 Nexus", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "开源、中立的 Meta Muse Android 伴侣：云端 Muse 负责思考、记忆与决策，Nexus 为它补齐手机端的语音视频通话、灵动岛与可控原生工具。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HighlightBadge(
            icon = Icons.Rounded.Lock,
            label = "官方加密直连",
            modifier = Modifier.weight(1f),
        )
        HighlightBadge(
            icon = Icons.Rounded.Shield,
            label = "权限逐项可控",
            modifier = Modifier.weight(1f),
        )
        HighlightBadge(
            icon = Icons.Rounded.PhoneAndroid,
            label = "零 Root 普适",
            modifier = Modifier.weight(1f),
        )
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Text("选择偏好的界面外观", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OnboardingThemeChip(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色模式",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
                OnboardingThemeChip(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色模式",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentPrimary,
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换相册壁纸" else "叠加自定义壁纸（可选）", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(
                        onClick = actions.onClearWallpaper,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    ) {
                        Text("恢复默认", color = theme.textPrimary, fontSize = 13.sp)
                    }
                }
            }
            if (ui.wallpaperFeedback.isNotBlank()) {
                val feedbackColor = when (ui.wallpaperFeedbackTone) {
                    WallpaperFeedbackTone.PROGRESS -> theme.accentPrimary
                    WallpaperFeedbackTone.ERROR -> theme.accentRed
                    WallpaperFeedbackTone.SUCCESS -> theme.accentEmerald
                    WallpaperFeedbackTone.IDLE -> theme.textSecondary
                }
                Text(ui.wallpaperFeedback, color = feedbackColor, fontSize = 12.sp)
            }
        }
    }
}

/**
 * 引导第 2 步：连接云端 Muse 实例（实操 4 小步 + 按需触发蓝牙权限 + 休眠预期说明）。
 */
@Composable
fun OnboardingConnectMuseStep(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val museUi = ui.museUi

    Text("连接云端 Muse 实例", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "通过官方 Gadget BLE 协议与云端实例完成一次性配对后，消息、语音、实时视频通话与官方 3D 形象会自动保持同步。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    if (museUi.isPaired) {
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = theme.accentEmerald,
                    modifier = Modifier.size(22.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "当前设备已完成官方配对",
                        color = theme.accentEmerald,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "节点标识：${museUi.pairedNodeId.take(12).ifBlank { "已就绪" }} · 状态：${museUi.linkStatus}，可直接点下方继续。",
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    } else {
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("首次配对步骤", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "1. 打开手机蓝牙（Android 12+ 需允许「附近设备」权限）；\n" +
                        "2. 粘贴你在官方 Muse 获取的 mgst_ SDK Token 并保存；\n" +
                        "3. 点击「开启蓝牙配对」，随后打开官方 Muse App 扫描并确认添加当前设备。",
                    color = theme.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )

                if (!ui.hasBluetoothPermission) {
                    OutlinedButton(
                        onClick = actions.onRequestBluetoothPermission,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.9.dp, theme.accentPrimary),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("先授予「附近蓝牙设备」权限", color = theme.accentPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                var showSdkToken by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = ui.museSdkTokenInput,
                    onValueChange = actions.onMuseSdkTokenInputChange,
                    label = { Text("官方 Muse SDK Token（mgst_...）") },
                    singleLine = true,
                    visualTransformation = if (showSdkToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        androidx.compose.material3.TextButton(onClick = { showSdkToken = !showSdkToken }) {
                            Text(if (showSdkToken) "隐藏" else "显示", fontSize = 12.sp)
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = theme.textPrimary,
                        unfocusedTextColor = theme.textPrimary,
                        focusedBorderColor = theme.accentPrimary,
                        unfocusedBorderColor = if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
                        focusedLabelColor = theme.accentPrimary,
                        unfocusedLabelColor = theme.textSecondary,
                        cursorColor = theme.accentPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = actions.onSaveMuseSdkToken,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentPrimary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("保存 Token", fontSize = 13.sp)
                    }
                    Button(
                        onClick = {
                            if (!ui.hasBluetoothPermission) {
                                actions.onRequestBluetoothPermission()
                            } else {
                                actions.onStartMuseBlePairing(false)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF5856D6),
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(if (museUi.isPairingWindowOpen) "蓝牙广播中..." else "开启蓝牙配对", fontSize = 13.sp)
                    }
                }

                if (ui.museTokenHintMsg.isNotBlank()) {
                    Text(ui.museTokenHintMsg, color = theme.accentPrimary, fontSize = 12.sp)
                }
                if (museUi.pairingStatus.isNotBlank()) {
                    Text(museUi.pairingStatus, color = theme.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("关于长时间闲置后的云端休眠", color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "若长时间未对话，云端 Muse 实例会自动休眠省资源。后续断连时无需重新配对，在「设置 → 连接与配对」点一键前往官方 Muse App 唤起即可自动续连；暂时没准备好 Token 也可以先跳过，稍后再配对。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun HighlightBadge(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(theme.accentPrimary.copy(alpha = 0.10f))
            .border(0.6.dp, theme.accentPrimary.copy(alpha = 0.25f), shape)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = theme.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun OnboardingThemeChip(
    icon: ImageVector,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) theme.accentPrimary.copy(alpha = 0.14f) else theme.divider.copy(alpha = 0.35f))
            .border(if (selected) 1.2.dp else 0.6.dp, if (selected) theme.accentPrimary else theme.divider, shape)
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) theme.accentPrimary else theme.textSecondary, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}
