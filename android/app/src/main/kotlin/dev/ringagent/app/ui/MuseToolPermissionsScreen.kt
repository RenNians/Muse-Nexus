// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.DeviceStatusField
import dev.ringagent.app.DeviceStatusPermissions
import dev.ringagent.app.MuseToolCatalog
import dev.ringagent.app.MuseToolPermissionPolicy
import dev.ringagent.app.MuseToolPermissionsStore
import dev.ringagent.app.MuseToolPrivacySpec
import dev.ringagent.app.MuseToolRiskTier
import dev.ringagent.app.MuseToolSpec
import dev.ringagent.app.MuseToolSyncStatus
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme

/**
 * 固定在导航栏下方的吸顶同步状态条：
 * 无论列表滚到哪一项开关，用户都能实时看到已授权数量、上次同步时间与「立即同步」操作入口。
 */
@Composable
fun MuseToolSyncStickyBar(
    ui: RingAppUiState,
    onForceSyncNow: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    val syncStatus = ui.museUi.toolSyncStatus
    val syncAccent = when (syncStatus) {
        MuseToolSyncStatus.SYNCED -> theme.accentEmerald
        MuseToolSyncStatus.PENDING_DEBOUNCE, MuseToolSyncStatus.SYNCING -> theme.accentPrimary
        MuseToolSyncStatus.IDLE_OFFLINE -> theme.textMuted
    }
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.04f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }
    val timeSuffix = if (syncStatus == MuseToolSyncStatus.SYNCED && ui.museUi.lastToolSyncTimeLabel.isNotBlank()) {
        " · ${ui.museUi.lastToolSyncTimeLabel}"
    } else {
        ""
    }
    val canForceSync = ui.museUi.isPaired && syncStatus != MuseToolSyncStatus.SYNCING

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.navBarBg.copy(alpha = barBgAlpha)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(syncAccent),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "已授权 ${enabledTools.size} / ${MuseToolCatalog.tools.size} · ${syncStatus.title}$timeSuffix",
                    color = theme.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = syncStatus.detail,
                    color = theme.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (canForceSync) {
                            theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.13f)
                        } else {
                            theme.divider.copy(alpha = 0.45f)
                        }
                    )
                    .clickable(enabled = canForceSync, onClick = onForceSyncNow)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = "立即同步",
                    tint = if (canForceSync) theme.accentPrimary else theme.textMuted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (syncStatus == MuseToolSyncStatus.SYNCING) "同步中" else "立即同步",
                    color = if (canForceSync) theme.accentPrimary else theme.textMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )
    }
}

/**
 * Muse 工具隐私授权中心二级页面内容。
 *
 * 按核心伴侣能力（默认开启）与隐私读取/设备控制（默认关闭）两级清晰展示全部原生工具：
 * - 关闭后协议层彻底从云端注册表剔除，执行层零延迟二次硬拦截；
 * - 连续切换开关自动防抖合并后台刷新控制通道（不影响进行中的语音/视频通话）；离开页面时立刻冲洗尚未提交的同步任务；
 * - `nexus.status` 下方直连手机状态细分字段授权页。
 */
@Composable
fun MuseToolPermissionsSubContent(
    ui: RingAppUiState,
    onOpenDeviceStatusPermissions: () -> Unit,
    onOpenPhoneControlSettings: () -> Unit = {},
    onFlushPendingSync: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    val allowedStatusFields by DeviceStatusPermissions.allowed.collectAsState()
    val phoneControlConfig by dev.ringagent.app.control.PhoneControlStore.config.collectAsState()
    val catalogById = MuseToolCatalog.tools.associateBy { it.id }

    DisposableEffect(Unit) {
        onDispose { onFlushPendingSync() }
    }

    // 快捷操作与安全边界说明卡
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "关闭后的工具会从官方协议注册表与设备说明中移除，并在本机执行入口二次硬拦截；拨动开关后约 1.5 秒自动在后台刷新控制通道（通话中亦可同步，不中断语音）。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val isAlreadyDefault = enabledTools == MuseToolPermissionPolicy.defaultEnabledToolIds
                OutlinedButton(
                    onClick = { MuseToolPermissionsStore.resetToDefaults(context) },
                    enabled = !isAlreadyDefault,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("恢复推荐默认", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = { MuseToolPermissionsStore.disableAll(context) },
                    enabled = enabledTools.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("一键全部关闭", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 分风险层级展示全部原生工具
    MuseToolRiskTier.entries.forEach { tier ->
        val tierSpecs = MuseToolPermissionPolicy.specsForTier(tier)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = tier.title,
                        color = theme.accentPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = tier.defaultLabel,
                        color = theme.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(theme.divider.copy(alpha = 0.45f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = tier.subtitle,
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            if (tier == MuseToolRiskTier.EXPERIMENTAL_CONTROL) {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPhoneControlSettings)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (phoneControlConfig.masterEnabled) {
                                    "实验性手机操控总开关：已开启（白名单 ${phoneControlConfig.allowedPackages.size} 应用）"
                                } else {
                                    "实验性手机操控总开关：当前关闭（${dev.ringagent.app.control.PhoneControlPolicy.controlToolIds.size} 项工具不会向云端注册）"
                                },
                                color = if (phoneControlConfig.masterEnabled) theme.accentEmerald else theme.accentAmber,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "点此配置无障碍 / ADB (Shizuku) / Root 引擎、应用白名单、确认挡位与审计记录",
                                color = theme.textSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = theme.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            tierSpecs.forEach { privacySpec ->
                val toolSpec = catalogById[privacySpec.toolId] ?: return@forEach
                val enabled = toolSpec.id in enabledTools
                ToolPermissionItemCard(
                    toolSpec = toolSpec,
                    privacySpec = privacySpec,
                    enabled = enabled,
                    onToggle = { checked ->
                        MuseToolPermissionsStore.setEnabled(context, toolSpec.id, checked)
                    },
                    statusDetailCount = if (toolSpec.id == "nexus.status") {
                        allowedStatusFields.size to DeviceStatusField.entries.size
                    } else {
                        null
                    },
                    onOpenDeviceStatusPermissions = if (toolSpec.id == "nexus.status") {
                        onOpenDeviceStatusPermissions
                    } else {
                        null
                    },
                )
            }
        }
    }

    Text(
        text = "说明：关闭全部工具不会影响正常文字对话、官方实时语音通话、离线唤醒与灵动岛基础展示。个性化提示词也会同步按已开启的工具动态生成。",
        color = theme.textMuted,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun ToolPermissionItemCard(
    toolSpec: MuseToolSpec,
    privacySpec: MuseToolPrivacySpec,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    statusDetailCount: Pair<Int, Int>? = null,
    onOpenDeviceStatusPermissions: (() -> Unit)? = null,
) {
    val theme = LocalRingTheme.current
    val badgeColor = when (privacySpec.tier) {
        MuseToolRiskTier.CORE_EXPERIENCE -> theme.accentPrimary
        MuseToolRiskTier.PRIVACY_AND_CONTROL -> theme.accentAmber
        MuseToolRiskTier.EXPERIMENTAL_CONTROL -> theme.accentRed
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            text = toolSpec.name,
                            color = theme.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = privacySpec.riskBadge,
                            color = badgeColor,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(badgeColor.copy(alpha = if (theme.isDark) 0.16f else 0.11f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = toolSpec.id,
                            color = theme.textMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = if (enabled) "已向云端开放" else "已关闭并拦截",
                            color = if (enabled) theme.accentEmerald else theme.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    colors = RingSwitchColors(),
                )
            }

            Text(
                text = privacySpec.privacyImpact,
                color = theme.textPrimary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Text(
                text = "边界：${privacySpec.boundaryNote}",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.5.sp,
            )

            if (statusDetailCount != null && onOpenDeviceStatusPermissions != null) {
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(theme.divider),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenDeviceStatusPermissions)
                        .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "管理手机状态细分字段",
                        color = theme.accentPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "已选 ${statusDetailCount.first} / ${statusDetailCount.second}",
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = theme.accentPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (enabled && statusDetailCount.first == 0) {
                    Text(
                        text = "提示：总开关已开，但 ${DeviceStatusField.entries.size} 项状态字段目前全关，需点上方勾选字段后 Muse 才能读到具体数值。",
                        color = theme.accentAmber,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                } else if (!enabled) {
                    Text(
                        text = "总开关关闭时不会向云端注册 nexus.status；细分页内的「发文字时自动附带状态」为独立开关。",
                        color = theme.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}
