// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.ringagent.app.VoiceprintPolicy
import dev.ringagent.app.VoiceprintSensitivity
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.app.ui.RingAppActions
import dev.ringagent.app.ui.RingAppUiState
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick

/**
 * 引导第 4 步：端侧离线语音唤醒 + 端侧声纹锁（提词器录入 + 即时测分，全程本地运行且完全可选）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingVoiceWakeStep(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    var customPhrasesDraft by remember(ui.kwsCustomPhrases) { mutableStateOf(ui.kwsCustomPhrases) }
    var customPhrasesSavedHint by remember { mutableStateOf("") }

    Text("语音唤醒与端侧声纹锁", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "两项能力均在手机本地离线推理，不上传额外音频、不耗云端额度；现在不配也没关系，之后随时可在「设置 → 语音与声纹锁」调整。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    if (!ui.hasRecordAudioPermission) {
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Mic, contentDescription = null, tint = theme.accentAmber, modifier = Modifier.size(20.dp))
                Text(
                    text = "体验离线唤醒或录入声纹前，需要先授予麦克风权限。",
                    color = theme.textPrimary,
                    fontSize = 12.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = actions.onRequestMicrophonePermission,
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary, contentColor = Color.White),
                ) {
                    Text("授予", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 卡片 1：端侧离线语音唤醒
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                    Text("离线语音唤醒（可选）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = ui.kwsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !ui.hasRecordAudioPermission) {
                            actions.onRequestMicrophonePermission()
                        } else {
                            actions.onToggleKws(enabled)
                        }
                    },
                    colors = onboardingSwitchColors(),
                )
            }
            Text(
                text = "当前状态：${ui.kwsLiveStatus}。喊出唤醒词即可免手动拉起灵动岛与 Muse 实时语音。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )

            // 引擎选择：官方 Hey Muse / 自定义中文词
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegmentTabChip(
                    label = WakeEngineMode.OFFICIAL_HEY_MUSE.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.OFFICIAL_HEY_MUSE,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.OFFICIAL_HEY_MUSE) },
                    modifier = Modifier.weight(1f),
                )
                SegmentTabChip(
                    label = WakeEngineMode.CUSTOM_CHINESE_KWS.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.CUSTOM_CHINESE_KWS) },
                    modifier = Modifier.weight(1f),
                )
            }

            if (ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS) {
                Text("快速点选推荐唤醒词，或下方自定义：", color = theme.textSecondary, fontSize = 12.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    OnboardingContentCatalog.presetWakePhrases.forEach { preset ->
                        val active = customPhrasesDraft.trim() == preset
                        Text(
                            text = preset,
                            color = if (active) Color.White else theme.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) theme.accentPrimary else theme.divider.copy(alpha = 0.45f))
                                .bouncyClick {
                                    customPhrasesDraft = preset
                                    actions.onSaveKwsCustomPhrases(preset)
                                    customPhrasesSavedHint = "已设为「$preset」"
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = customPhrasesDraft,
                    onValueChange = {
                        customPhrasesDraft = it
                        customPhrasesSavedHint = ""
                    },
                    label = { Text("自定义唤醒词（至少 3 字汉字，支持 Muse/Nexus）") },
                    singleLine = true,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            actions.onSaveKwsCustomPhrases(customPhrasesDraft)
                            customPhrasesSavedHint = "已保存并同步至离线唤醒引擎"
                        },
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary, contentColor = Color.White),
                    ) {
                        Text("保存唤醒词", fontSize = 12.5.sp)
                    }
                    if (customPhrasesSavedHint.isNotBlank()) {
                        Text(
                            text = customPhrasesSavedHint,
                            color = theme.accentEmerald,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅亮屏时监听（息屏自动释放麦克风省电）", color = theme.textSecondary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = ui.kwsScreenOnOnly,
                    onCheckedChange = actions.onToggleKwsScreenOnOnly,
                    enabled = ui.kwsEnabled,
                    colors = onboardingSwitchColors(),
                )
            }
        }
    }

    // 卡片 2：端侧声纹锁（与设置页共用的提词器录入 + 即时测分组件）
    VoiceprintEnrollmentCard(ui = ui, actions = actions)
}

/**
 * 端侧声纹锁（CAM++）统一录入、灵敏度切换与即时自测卡片。
 * 同时复用于「新用户引导第 4 步」与「设置 → 语音与声纹锁」，确保两处体验与能力完全一致。
 */
@Composable
fun VoiceprintEnrollmentCard(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val vpStatus = ui.vpStatus
    val enrolledCount = vpStatus?.enrolledCount ?: 0
    val sensitivity = vpStatus?.sensitivity ?: VoiceprintSensitivity.BALANCED
    var promptOffset by remember(enrolledCount) { mutableIntStateOf(enrolledCount) }
    val (promptNumber, promptSentence) = VoiceprintPolicy.nextPromptFor(promptOffset)
    val canRecord = !ui.isProcessingVp && (vpStatus?.ready == true)

    // 切换引导步骤或离开语音设置页时立即中止未完成的声纹录音，释放麦克风与通话音频模式。
    DisposableEffect(Unit) {
        onDispose { actions.onCancelVoiceprintCapture() }
    }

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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = theme.accentEmerald, modifier = Modifier.size(18.dp))
                    Text("端侧声纹锁（CAM++）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = vpStatus?.enabled ?: true,
                    onCheckedChange = actions.onToggleVoiceprintLock,
                    enabled = vpStatus?.ready == true,
                    colors = onboardingSwitchColors(),
                )
            }

            Text(
                text = ui.vpMessage,
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )

            // 提词进度指示 + 3 句纯自然中文大字提词卡
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.accentPrimary.copy(alpha = 0.09f))
                    .border(0.7.dp, theme.accentPrimary.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "照着念 · 第 $promptNumber / ${VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT} 句",
                            color = theme.accentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT) { idx ->
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (idx < enrolledCount) theme.accentEmerald
                                            else theme.divider,
                                        ),
                                )
                            }
                        }
                    }
                    Text(
                        text = "换一句",
                        color = theme.accentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .bouncyClick { promptOffset += 1 }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = "「$promptSentence」",
                    color = theme.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 22.sp,
                )
                Text(
                    text = "用平时打电话的自然语速朗读即可，系统会自动裁掉首尾空白静音；建议录满 3 句更稳。",
                    color = theme.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }

            // 录制样本 + 即时自测 + 刷新 / 清空
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (!ui.hasRecordAudioPermission) {
                            actions.onRequestMicrophonePermission()
                        } else {
                            actions.onToggleVoiceprintRecord()
                        }
                    },
                    enabled = canRecord && !ui.isTestingVp,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.isRecordingVp) theme.accentRed else theme.accentPrimary,
                        contentColor = Color.White,
                        disabledContainerColor = theme.divider.copy(alpha = 0.55f),
                        disabledContentColor = theme.textMuted,
                    ),
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            ui.vpWorkState == dev.ringagent.app.ui.VoiceprintWorkState.ENROLLING -> "提取中..."
                            ui.isRecordingVp -> String.format("停止录入（%.1fs）", ui.recordingSec)
                            enrolledCount >= VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT -> "补充录制"
                            else -> "录制第 ${minOf(enrolledCount + 1, VoiceprintPolicy.RECOMMENDED_SAMPLE_COUNT)} 句"
                        },
                        fontSize = 12.5.sp,
                    )
                }

                if (vpStatus?.enrolled == true) {
                    Button(
                        onClick = {
                            if (!ui.hasRecordAudioPermission) {
                                actions.onRequestMicrophonePermission()
                            } else {
                                actions.onToggleVoiceprintSelfTest()
                            }
                        },
                        enabled = canRecord && !ui.isRecordingVp,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (ui.isTestingVp) theme.accentAmber else theme.accentEmerald,
                            contentColor = Color.White,
                            disabledContainerColor = theme.divider.copy(alpha = 0.55f),
                            disabledContentColor = theme.textMuted,
                        ),
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = when {
                                ui.isTestingVp -> String.format("停止自测（%.1fs）", ui.recordingSec)
                                ui.vpWorkState == dev.ringagent.app.ui.VoiceprintWorkState.VERIFYING -> "核验中..."
                                else -> "试说一句测准度"
                            },
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }

            if (ui.vpTestResult.isNotBlank()) {
                val resultColor = when (ui.vpTestPassed) {
                    true -> theme.accentEmerald
                    false -> theme.accentAmber
                    null -> theme.textSecondary
                }
                Text(
                    text = ui.vpTestResult,
                    color = resultColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 18.sp,
                )
            }

            // 灵敏度三档切换：宽松 / 均衡 / 严格
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("拦截灵敏度：${sensitivity.label}（${sensitivity.description}）", color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    VoiceprintSensitivity.entries.forEach { preset ->
                        SegmentTabChip(
                            label = preset.label,
                            selected = sensitivity == preset,
                            onClick = { actions.onChangeVoiceprintSensitivity(preset) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 底部辅助按钮：刷新状态 & 清空重录
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = actions.onRefreshVoiceprint,
                    enabled = !ui.isRecordingVp && !ui.isTestingVp && !ui.isProcessingVp,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = theme.textSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新引擎状态", color = theme.textPrimary, fontSize = 12.sp)
                }
                if (vpStatus?.enrolled == true) {
                    OutlinedButton(
                        onClick = actions.onClearVoiceprint,
                        enabled = !ui.isRecordingVp && !ui.isTestingVp && !ui.isProcessingVp,
                        shape = RoundedCornerShape(9.dp),
                        border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("清空重录", color = theme.textPrimary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) theme.accentPrimary else Color.Transparent)
            .bouncyClick(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else theme.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun onboardingSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = LocalRingTheme.current.accentEmerald,
    uncheckedThumbColor = Color.White,
    uncheckedTrackColor = if (LocalRingTheme.current.isDark) Color(0xFF3A3A3C) else Color(0xFFD1D1D6),
    uncheckedBorderColor = Color.Transparent,
)
