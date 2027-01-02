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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.NotificationContentType
import dev.ringagent.app.NotificationDiagnosticsStore
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.RingNotificationListenerService
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme

private enum class NotificationForwardTab(val label: String) {
    RULES("规则与分类"),
    APPS("应用管理"),
    DIAGNOSTICS("转发记录"),
}

/**
 * 独立的「通知转发」二级设置页。
 *
 * 顶部常驻三标签分段切换栏（规则与分类 / 应用管理 / 转发记录），下方各标签独立滚动，
 * 将所有已转发、已拦截与失败的通知明细统一归口于此，避免在「动态」页刷屏重复展示。
 */
@Composable
fun NotificationForwardingScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    var activeTab by rememberSaveable { mutableStateOf(NotificationForwardTab.RULES) }
    val diagnosticEntries by NotificationDiagnosticsStore.entries.collectAsState()
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.04f).coerceIn(0.45f, 0.90f)
    } else {
        0.95f
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部吸顶三标签栏
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = barBgAlpha))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.divider.copy(alpha = if (theme.isDark) 0.28f else 0.35f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                NotificationForwardTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    val title = if (tab == NotificationForwardTab.DIAGNOSTICS && diagnosticEntries.isNotEmpty()) {
                        "${tab.label} (${diagnosticEntries.size})"
                    } else {
                        tab.label
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) theme.canvasElevated else Color.Transparent,
                            )
                            .clickable { activeTab = tab }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            color = if (selected) theme.textPrimary else theme.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )

        when (activeTab) {
            NotificationForwardTab.RULES -> NotificationRulesTab(
                ui = ui,
                actions = actions,
                onJumpToApps = { activeTab = NotificationForwardTab.APPS },
                onJumpToDiagnostics = { activeTab = NotificationForwardTab.DIAGNOSTICS },
                modifier = Modifier.weight(1f),
            )
            NotificationForwardTab.APPS -> NotificationAppsTab(
                modifier = Modifier.weight(1f),
            )
            NotificationForwardTab.DIAGNOSTICS -> NotificationDiagnosticsTab(
                notifForwardEnabled = ui.notifForwardEnabled,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 标签 1：总开关、监听服务实时状态、7 类内容分拣开关与隐私说明。 */
@Composable
private fun NotificationRulesTab(
    ui: RingAppUiState,
    actions: RingAppActions,
    onJumpToApps: () -> Unit,
    onJumpToDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val configRevision by NotificationForwardingStore.configRevision.collectAsState()
    val statsRevision by NotificationForwardingStore.statsRevision.collectAsState()
    val listenerConnected by RingNotificationListenerService.isConnected.collectAsState()
    val stats = remember(statsRevision) { NotificationForwardingStore.getStats(context) }
    val failedCount = remember(statsRevision) { NotificationForwardingStore.getFailedCount(context) }
    val enabledTypes = remember(configRevision) { NotificationForwardingStore.getEnabledTypes(context) }
    val enabledAppsCount = remember(configRevision) { NotificationForwardingStore.getEnabledApps(context).size }
    var rebindFeedback by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 卡片 1：总开关与统计摘要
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
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("通知转发总开关", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (ui.notifForwardEnabled) {
                                "已开启 · 当前已授权 $enabledAppsCount 个应用"
                            } else {
                                "默认关闭，不预选任何应用"
                            },
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = ui.notifForwardEnabled,
                        onCheckedChange = actions.onToggleNotifForward,
                        colors = RingSwitchColors(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatBadge(
                        label = "已转发",
                        value = "${stats.first}",
                        accent = theme.accentEmerald,
                        modifier = Modifier.weight(1f),
                    )
                    StatBadge(
                        label = "隐私拦截",
                        value = "${stats.second}",
                        accent = theme.accentAmber,
                        modifier = Modifier.weight(1f),
                    )
                    StatBadge(
                        label = "发送失败",
                        value = "$failedCount",
                        accent = if (failedCount > 0) theme.accentRed else theme.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onJumpToApps,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                    ) {
                        Text("管理应用 ($enabledAppsCount)", color = theme.accentPrimary, fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = onJumpToDiagnostics,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                    ) {
                        Text("查看诊断记录", color = theme.textPrimary, fontSize = 12.5.sp)
                    }
                }
            }
        }

        // 卡片 2：系统通知监听服务健康状态与一键恢复
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val (dotColor, statusTitle, statusSubtitle) = when {
                    !ui.hasNotificationListenerPermission -> Triple(
                        theme.accentRed,
                        "尚未开启系统通知使用权",
                        "需要先在 Android 系统设置里授予 Nexus「通知使用权」，服务才能接收通知。",
                    )
                    listenerConnected -> Triple(
                        theme.accentEmerald,
                        "通知监听服务已连接",
                        "系统通道运行正常，新到达的通知会按下方规则在本机过滤后串行转发。",
                    )
                    else -> Triple(
                        theme.accentAmber,
                        "已授权，但监听服务暂未连接",
                        "系统可能在省电或重启后暂时解绑了监听服务，点击下方可请求重新绑定。",
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(statusTitle, color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(statusSubtitle, color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)

                if (!ui.hasNotificationListenerPermission) {
                    Button(
                        onClick = actions.onOpenNotifListenerSettings,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentPrimary,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("前往系统设置开启通知使用权", fontSize = 13.sp)
                    }
                } else if (!listenerConnected) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                val ok = RingNotificationListenerService.requestRebindSafe(context)
                                rebindFeedback = if (ok) {
                                    "已向系统发起重新绑定请求，请稍候 1–2 秒观察状态。"
                                } else {
                                    "重新绑定请求未生效，建议前往系统设置关闭再重新开启通知使用权。"
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accentPrimary,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("重新绑定监听", fontSize = 12.5.sp)
                        }
                        OutlinedButton(
                            onClick = actions.onOpenNotifListenerSettings,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("系统权限设置", color = theme.textPrimary, fontSize = 12.5.sp)
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = actions.onOpenNotifListenerSettings,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("查看系统通知使用权设置", color = theme.textSecondary, fontSize = 12.5.sp)
                    }
                }

                rebindFeedback?.let { msg ->
                    Text(msg, color = theme.accentPrimary, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        }

        // 卡片 3：7 类精细通知类型分拣
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "允许转发的通知类型（${enabledTypes.size}/${NotificationContentType.entries.size}）",
                        color = theme.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "恢复推荐",
                        color = theme.accentPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { NotificationForwardingStore.resetRecommendedTypes(context) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
                Text(
                    text = "只对已授权应用生效。媒体播放条、下载进度条等系统噪音已自动剥离；登录/支付验证码与系统隐藏的敏感内容始终优先在本地拦截。",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                if (enabledTypes.isEmpty()) {
                    Text(
                        text = "所有通知类型均已关闭：当前不会转发任何通知。",
                        color = theme.accentRed,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                NotificationContentType.entries.forEachIndexed { index, type ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(theme.divider.copy(alpha = 0.6f)),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = type.label,
                                    color = theme.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (!type.defaultEnabled) {
                                    Text(
                                        text = "默认关闭",
                                        color = theme.textMuted,
                                        fontSize = 10.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(theme.divider.copy(alpha = 0.25f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            Text(
                                text = type.description,
                                color = theme.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )
                        }
                        Switch(
                            checked = type in enabledTypes,
                            onCheckedChange = { on -> NotificationForwardingStore.setTypeEnabled(context, type, on) },
                            colors = RingSwitchColors(),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun StatBadge(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(theme.divider.copy(alpha = 0.14f))
            .border(0.5.dp, theme.divider.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(value, color = accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, color = theme.textSecondary, fontSize = 11.sp)
    }
}
