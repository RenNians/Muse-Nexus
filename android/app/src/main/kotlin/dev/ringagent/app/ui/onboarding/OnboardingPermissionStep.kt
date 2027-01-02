// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick

/**
 * 引导第 3 步：分层权限检查（基础建议 vs 可选增强）+ Android 13–16 侧载「允许受限设置」破局指引。
 *
 * 面向普通无 Root 大众用户设计，不强制 Root，每一项权限均明确告知用途。
 */
@Composable
fun OnboardingPermissionStep(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val summary = OnboardingContentCatalog.summarizePermissions(
        sdkInt = Build.VERSION.SDK_INT,
        hasRecordAudio = ui.hasRecordAudioPermission,
        hasBluetooth = ui.hasBluetoothPermission,
        hasPostNotifications = ui.hasPostNotificationsPermission,
        hasBatteryOptimizationIgnored = ui.hasBatteryOptimizationIgnored,
        hasOverlay = ui.hasOverlayPermission,
        hasAccessibilityIsland = ui.hasAccessibilityIslandPermission,
        hasFullScreenIntent = ui.hasFullScreenPermission,
        hasNotificationListener = ui.hasNotificationListenerPermission,
    )
    var showRestrictedGuide by remember(summary.needsRestrictedSettingsGuide) {
        mutableStateOf(summary.needsRestrictedSettingsGuide)
    }

    Text("权限与后台保活", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "完全免 Root 使用。建议先授好基础权限以保证通话、通知与后台在线，其余增强能力按需开启即可。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    // 分组 1：基础建议权限
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("基础体验（建议开启）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "${summary.essentialGranted}/${summary.essentialTotal} 就绪",
                    color = if (summary.allEssentialReady) theme.accentEmerald else theme.accentPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            if (!ui.hasRecordAudioPermission ||
                (summary.needsBluetoothRuntimePermission && !ui.hasBluetoothPermission) ||
                (summary.needsNotificationRuntimePermission && !ui.hasPostNotificationsPermission)
            ) {
                Button(
                    onClick = actions.onRequestCorePermissions,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentPrimary,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("一键申请麦克风 / 蓝牙 / 通知权限", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }

            OnboardingPermissionRow(
                title = "麦克风权限",
                subtitle = "用于实时语音/视频通话、发语音与离线唤醒",
                granted = ui.hasRecordAudioPermission,
                actionText = "去授权",
                onClick = actions.onRequestMicrophonePermission,
            )
            if (summary.needsBluetoothRuntimePermission) {
                OnboardingPermissionRow(
                    title = "附近蓝牙设备权限",
                    subtitle = "Android 12+ 官方 BLE 配对必需",
                    granted = ui.hasBluetoothPermission,
                    actionText = "去授权",
                    onClick = actions.onRequestBluetoothPermission,
                )
            }
            if (summary.needsNotificationRuntimePermission) {
                OnboardingPermissionRow(
                    title = "系统通知权限",
                    subtitle = "用于保活前台服务状态栏与新消息提醒",
                    granted = ui.hasPostNotificationsPermission,
                    actionText = "去授权",
                    onClick = actions.onRequestCorePermissions,
                )
            }
            OnboardingPermissionRow(
                title = "忽略电池优化（后台保活）",
                subtitle = "减少国产系统息屏杀后台导致通道掉线",
                granted = ui.hasBatteryOptimizationIgnored,
                actionText = "去设置",
                onClick = actions.onOpenBatteryOptimizationSettings,
            )
        }
    }

    // 分组 2：可选增强能力
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("可选增强（按需开启）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "${summary.optionalGranted}/${summary.optionalTotal} 已开",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                )
            }

            OnboardingPermissionRow(
                title = "悬浮窗权限（标准灵动岛）",
                subtitle = "跨应用显示灵动岛胶囊、通话控制与文件气泡",
                granted = ui.hasOverlayPermission,
                actionText = "去开启",
                onClick = actions.onOpenOverlayPermission,
            )
            OnboardingPermissionRow(
                title = "灵动岛挖孔融合（零读屏无障碍）",
                subtitle = "可选进阶：盖在状态栏挖孔区且不挡下拉，绝不读取屏幕内容",
                granted = ui.hasAccessibilityIslandPermission,
                actionText = "去开启",
                onClick = actions.onOpenAccessibilitySettings,
            )
            OnboardingPermissionRow(
                title = "全屏来电提醒",
                subtitle = "锁屏状态下呼入时弹出全屏接听界面",
                granted = ui.hasFullScreenPermission,
                actionText = "去检查",
                onClick = actions.onOpenFullScreenPermission,
            )
            OnboardingPermissionRow(
                title = "通知使用权（白名单转发）",
                subtitle = "仅将你勾选的应用通知转发给 Muse，验证码默认本地拦截",
                granted = ui.hasNotificationListenerPermission,
                actionText = "去开启",
                onClick = actions.onOpenNotifListenerSettings,
            )
        }
    }

    // Android 13–16 侧载 APK「允许受限设置」排障折叠卡
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .bouncyClick { showRestrictedGuide = !showRestrictedGuide },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = theme.accentAmber,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Android 13–16 开关变灰无法开启？（受限设置排查）",
                        color = theme.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Icon(
                    imageVector = if (showRestrictedGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = theme.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            AnimatedVisibility(visible = showRestrictedGuide) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(theme.divider))
                    Text(
                        text = "通过 GitHub Release 或浏览器下载安装 APK 时，系统会默认保护「无障碍」与「通知使用权」开关并提示「出于安全考虑，此设置目前不可用」：\n" +
                            "1. 先点一次系统里变灰的开关让系统弹出提示；\n" +
                            "2. 点下方按钮进入 Nexus 应用信息页 → 右上角「⋮」菜单 → 选择「允许受限设置」；\n" +
                            "3. 验证锁屏密码后，返回无障碍或通知使用权即可正常打开。",
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    OutlinedButton(
                        onClick = actions.onOpenAppDetailsSettings,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(0.9.dp, theme.accentAmber.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SettingsApplications,
                            contentDescription = null,
                            tint = theme.accentAmber,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("打开 Nexus 应用信息页（去点允许受限设置）", color = theme.textPrimary, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingPermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionText: String,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (granted) theme.accentEmerald else theme.textMuted,
            modifier = Modifier.size(19.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
        Text(
            text = if (granted) "已就绪" else actionText,
            color = if (granted) theme.accentEmerald else theme.accentPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background((if (granted) theme.accentEmerald else theme.accentPrimary).copy(alpha = 0.12f))
                .bouncyClick(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
