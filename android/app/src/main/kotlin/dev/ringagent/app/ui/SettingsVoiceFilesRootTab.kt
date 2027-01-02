// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.app.ui.onboarding.VoiceprintEnrollmentCard
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import dev.ringagent.root.RootGuardRule

/**
 * 设置中心二级子页集合（语音与声纹锁 / 文件传输策略 / 系统保活与 Root 增强），
 * 从 [SettingsScreens.kt] 拆离以控制单文件体量与职责边界。
 */
@Composable
internal fun VoiceAndWakeSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("语音引擎模式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "已固定为 Muse 官方直连：Noise XX 加密，原生双向实时语音，低延迟直达云端实例。本地声纹锁会在你开口后先在手机上验证，通过后才把声音送往官方通话。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }

    var customPhrasesDraft by remember(ui.kwsCustomPhrases) { mutableStateOf(ui.kwsCustomPhrases) }
    var customPhrasesSavedHint by remember { mutableStateOf("") }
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
                Text("离线唤醒与快捷方式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = ui.kwsLiveStatus,
                    color = if (ui.kwsLiveStatus.startsWith("监听中")) theme.accentEmerald else theme.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "• 离线唤醒：本地跑极轻模型不联网不花钱，喊出唤醒词即震动弹出灵动岛接通 Muse 语音。\n" +
                    "• 快捷方式：设为「默认数字助理」后可长按电源键 / 蓝牙耳机键 0 耗电唤醒；下拉控制中心可添加「呼叫 Muse」磁贴。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("启用离线语音唤醒", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(checked = ui.kwsEnabled, onCheckedChange = actions.onToggleKws, colors = RingSwitchColors())
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅亮屏时监听（息屏释放麦克风省电）", color = theme.textSecondary, fontSize = 13.sp)
                Switch(
                    checked = ui.kwsScreenOnOnly,
                    onCheckedChange = actions.onToggleKwsScreenOnOnly,
                    enabled = ui.kwsEnabled,
                    colors = RingSwitchColors(),
                )
            }

            // 双唤醒引擎切换：官方 Hey Muse / 自定义中文离线唤醒词
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ModeSegmentChip(
                    label = WakeEngineMode.OFFICIAL_HEY_MUSE.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.OFFICIAL_HEY_MUSE,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.OFFICIAL_HEY_MUSE) },
                    modifier = Modifier.weight(1f),
                )
                ModeSegmentChip(
                    label = WakeEngineMode.CUSTOM_CHINESE_KWS.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.CUSTOM_CHINESE_KWS) },
                    modifier = Modifier.weight(1f),
                )
            }

            if (ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS) {
                OutlinedTextField(
                    value = customPhrasesDraft,
                    onValueChange = {
                        customPhrasesDraft = it
                        customPhrasesSavedHint = ""
                    },
                    label = { Text("自定义唤醒词（逗号分隔，至少 3 字汉字，支持 Muse/Nexus）") },
                    placeholder = { Text("例如：你好Muse，你好奈克瑟斯") },
                    singleLine = false,
                    maxLines = 2,
                    colors = RingTextFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            actions.onSaveKwsCustomPhrases(customPhrasesDraft)
                            customPhrasesSavedHint = "已保存并重启离线唤醒词监听"
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = RingPrimaryButtonColors(),
                    ) {
                        Text("保存并生效", fontSize = 12.5.sp)
                    }
                    if (customPhrasesSavedHint.isNotBlank()) {
                        Text(customPhrasesSavedHint, color = theme.accentEmerald, fontSize = 11.5.sp)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onStartMuseDirectCall,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Text("发起语音通话", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onOpenDefaultAssistantSettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("默认数字助理", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 与新用户引导共用同一套大字提词器、VAD 静音裁剪、3 档灵敏度与即时测分声纹卡
    VoiceprintEnrollmentCard(ui = ui, actions = actions)
}

/** 二级页：文件自动下载策略。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilesSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val fileSettings = ui.fileSettings
    val capOptions = listOf(0, 5, 10, 25, 50)

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("文件自动下载策略", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "满足体积上限与网络条件时自动保存，超限时通过灵动岛弹窗请求手动确认。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                capOptions.forEach { cap ->
                    val selected = fileSettings.autoDownloadMaxMb == cap
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) theme.accentPrimary else theme.divider.copy(alpha = 0.5f))
                            .bouncyClick { actions.onFileSettingsChange(fileSettings.copy(autoDownloadMaxMb = cap)) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = if (cap == 0) "全部手动确认" else "<= $cap MB",
                            color = if (selected) Color.White else theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅 Wi-Fi 下自动下载", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(
                    checked = fileSettings.wifiOnly,
                    onCheckedChange = { actions.onFileSettingsChange(fileSettings.copy(wifiOnly = it)) },
                    colors = RingSwitchColors(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("图片自动保存至相册", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(
                    checked = fileSettings.saveImagesToGallery,
                    onCheckedChange = { actions.onFileSettingsChange(fileSettings.copy(saveImagesToGallery = it)) },
                    colors = RingSwitchColors(),
                )
            }
        }
    }
}

/** 二级页：系统保活与透明 Root 增强独立开关。 */
@Composable
internal fun RootGuardSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val rootAvailable = ui.rootStatus?.available == true

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (rootAvailable) (ui.rootStatus?.detail ?: "已获取 Root 权限") else "标准无 Root 模式",
                color = if (rootAvailable) theme.accentEmerald else theme.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "所有 Root 操作均独立隔离于 feature-root 并完全透明。下方每一项均可单独开启或撤销，开关状态实时读取自当前系统配置。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onApplyRootGuard,
                    enabled = rootAvailable && !ui.rootRunning,
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (ui.rootRunning) "正在执行..." else "一键全部开启", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = actions.onRefreshRootRules,
                    enabled = !ui.rootRunning,
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("刷新状态", fontSize = 13.sp)
                }
            }
            if (ui.rootActionMsg.isNotBlank()) {
                Text(ui.rootActionMsg, color = theme.accentPrimary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }

    // 7 项系统保活与权限独立开关 + 1 项强力叫醒音量开关
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Root 细粒度能力开关（实时系统状态）",
                color = theme.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            RootGuardRule.entries.forEachIndexed { idx, rule ->
                val checked = ui.rootRuleStates[rule] == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(rule.description, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                        Text(rule.commandHint, color = theme.textMuted, fontSize = 10.5.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = checked,
                        onCheckedChange = { next -> actions.onToggleRootRule(rule, next) },
                        enabled = rootAvailable && !ui.rootRunning,
                        colors = RingSwitchColors(),
                    )
                }
                if (idx < RootGuardRule.entries.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(theme.divider),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.divider),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("强力叫醒自动拉高铃声音量", color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text("仅在 alarm_wakeup 叫醒模式下生效，自动将闹钟音量拉至 75%。", color = theme.textSecondary, fontSize = 11.5.sp)
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = ui.rootForceUnmute,
                    onCheckedChange = actions.onToggleRootForceUnmute,
                    enabled = rootAvailable,
                    colors = RingSwitchColors(),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("配置向导", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            OutlinedButton(
                onClick = onReplayOnboarding,
                shape = RoundedCornerShape(10.dp),
                border = RingOutlinedButtonBorder(),
                colors = OutlinedButtonDefaultsColor(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("重新启动初始化引导", fontSize = 13.sp)
            }
        }
    }
}
