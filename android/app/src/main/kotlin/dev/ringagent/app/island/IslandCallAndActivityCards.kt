// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiveAudioWaveform
import dev.ringagent.call.bouncyClick
import dev.ringagent.call.formatCallDuration
import kotlinx.coroutines.delay

/** 语音通话紧凑胶囊：左翼呼吸灯+计时，右翼实时声波。 */
@Composable
fun CompactCallPill(
    call: DynamicIslandState.CallActive,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
) {
    var elapsedMs by remember(call.callId) { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtMs) {
        while (true) {
            elapsedMs = (System.currentTimeMillis() - call.connectedAtMs).coerceAtLeast(0L)
            delay(500L)
        }
    }

    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            IslandPulsingDot(
                color = if (call.isMuted) LiquidColors.AccentAmber else LiquidColors.AccentEmerald,
                size = 7.dp,
            )
            Text(
                text = formatCallDuration(elapsedMs),
                color = tokens.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        },
        rightContent = {
            LiveAudioWaveform(
                level = if (call.isMuted) 0f else call.audioLevel,
                speaking = call.speaking,
                barColor = if (call.speaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
                barCount = 4,
                barWidth = 2.2.dp,
                minBarHeight = 4.dp,
                maxBarHeight = 14.dp,
            )
        },
    )
}

/** 语音通话展开卡片：实时字幕 + 全屏 / 音频出口切换（免提/听筒/蓝牙） / 静音 / 挂断。 */
@Composable
fun ExpandedCallCard(
    call: DynamicIslandState.CallActive,
    phoneControlReady: Boolean = false,
    phoneControlEnabled: Boolean = false,
    phoneControlEmergencyStopped: Boolean = false,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onReturnToCall: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
    onTogglePhoneControl: () -> Unit = {},
) {
    var elapsedMs by remember(call.callId) { mutableLongStateOf(0L) }
    LaunchedEffect(call.connectedAtMs) {
        while (true) {
            elapsedMs = (System.currentTimeMillis() - call.connectedAtMs).coerceAtLeast(0L)
            delay(500L)
        }
    }

    val routeLabel = when (call.audioRouteWireValue) {
        "bluetooth" -> "蓝牙"
        "speaker" -> "免提"
        else -> "听筒"
    }
    val routeIcon = when (call.audioRouteWireValue) {
        "bluetooth" -> Icons.Rounded.BluetoothAudio
        "speaker" -> Icons.AutoMirrored.Rounded.VolumeUp
        else -> Icons.Rounded.PhoneInTalk
    }

    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .heightIn(max = placement.maxExpandedHeightDp.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(LiquidColors.AccentBlue),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = call.callerName.take(1).ifBlank { "M" },
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column {
                    Text(
                        text = if (call.isDemo) "${call.callerName} · 通话演示" else "${call.callerName} · 语音通话",
                        color = tokens.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatCallDuration(elapsedMs) +
                            if (call.isMuted) " · 已静音" else if (call.speaking) " · 回复中" else " · 聆听中",
                        color = tokens.textSecondary,
                        fontSize = 11.sp,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LiveAudioWaveform(
                    level = if (call.isMuted) 0f else call.audioLevel,
                    speaking = call.speaking,
                    barColor = if (call.speaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
                    barCount = 4,
                    barWidth = 2.3.dp,
                    minBarHeight = 4.dp,
                    maxBarHeight = 14.dp,
                )
                IslandClosePill(tokens = tokens, onClick = onCollapse)
            }
        }

        if (call.subtitle.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(11.dp))
                    .background(tokens.innerSurface)
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Text(
                    text = call.subtitle,
                    color = tokens.textPrimary.copy(alpha = 0.94f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            IslandActionButton(
                label = if (call.isDemo) "结束" else "全屏",
                background = tokens.secondaryButtonBg,
                contentColor = tokens.textPrimary,
                icon = Icons.Rounded.OpenInFull,
                onClick = onReturnToCall,
                modifier = Modifier.weight(1f),
            )
            IslandActionButton(
                label = routeLabel,
                background = if (call.speakerOn) LiquidColors.AccentSky.copy(alpha = 0.24f) else tokens.secondaryButtonBg,
                contentColor = if (call.speakerOn) LiquidColors.AccentSky else tokens.textPrimary,
                icon = routeIcon,
                onClick = onToggleSpeaker,
                modifier = Modifier.weight(1f),
            )
            IslandActionButton(
                label = if (call.isMuted) "已静" else "静音",
                background = if (call.isMuted) LiquidColors.AccentAmber else tokens.secondaryButtonBg,
                contentColor = if (call.isMuted) LiquidColors.CanvasDeep else tokens.textPrimary,
                icon = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                onClick = onToggleMute,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(LiquidColors.AccentRed)
                    .bouncyClick(onClick = onHangup),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.CallEnd, contentDescription = "挂断", tint = Color.White, modifier = Modifier.size(17.dp))
            }
        }

        // 通话中快捷操控条：严格区分急停锁定态与普通开关态，避免文案与动作反转。
        if (!call.isDemo && phoneControlReady) {
            val (btnLabel, btnBg, btnFg) = when {
                phoneControlEmergencyStopped -> Triple(
                    "手机操控已急停（点此解除锁定）",
                    LiquidColors.AccentRed,
                    Color.White,
                )
                phoneControlEnabled -> Triple(
                    "手机操控：已开启（点此关闭）",
                    LiquidColors.AccentEmerald.copy(alpha = 0.22f),
                    LiquidColors.AccentEmerald,
                )
                else -> Triple(
                    "进入通话手机操控模式",
                    tokens.secondaryButtonBg,
                    tokens.textPrimary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                IslandActionButton(
                    label = btnLabel,
                    background = btnBg,
                    contentColor = btnFg,
                    icon = Icons.Rounded.PanTool,
                    onClick = onTogglePhoneControl,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 云端思考/执行任务紧凑胶囊（应用在后台时轻柔展示进度，不打扰当前操作）。 */
@Composable
fun CompactThinkingPill(
    thinking: DynamicIslandState.Thinking,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
) {
    val accent = Color(0xFF8B7BFF)
    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            if (!placement.useCutoutSplitWings) {
                Text(
                    text = thinking.label,
                    color = tokens.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = "Muse",
                    color = tokens.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        },
        rightContent = {
            IslandPulsingDot(color = accent, size = 7.dp)
            if (placement.useCutoutSplitWings) {
                Text(
                    text = thinking.label.take(4),
                    color = tokens.textSecondary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
        },
    )
}

@Composable
fun ExpandedThinkingCard(
    thinking: DynamicIslandState.Thinking,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onOpenChat: () -> Unit,
) {
    val accent = Color(0xFF8B7BFF)
    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = thinking.label,
                    color = tokens.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "云端任务完成后会自动提示",
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                )
            }
            IslandClosePill(tokens = tokens, onClick = onCollapse)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IslandActionButton(
                label = "打开对话",
                background = accent,
                contentColor = Color.White,
                onClick = onOpenChat,
                modifier = Modifier.weight(1f),
            )
            IslandActionButton(
                label = "收起",
                background = tokens.secondaryButtonBg,
                contentColor = tokens.textPrimary,
                onClick = onCollapse,
                modifier = Modifier.width(78.dp),
            )
        }
    }
}

/** 通用提醒 / 后台新回复 / 离线唤醒 / 手机管家技能紧凑胶囊。 */
@Composable
fun CompactAlertPill(
    alert: DynamicIslandState.Alert,
    hasBackgroundCall: Boolean,
    hasBackgroundPhoneControl: Boolean = false,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
    onEmergencyStop: () -> Unit = {},
) {
    val accent = Color(alert.accentHex)
    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = resolveAlertIcon(alert.kind),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(12.dp),
                )
            }
            if (!placement.useCutoutSplitWings) {
                Text(
                    text = alert.title,
                    color = tokens.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        rightContent = {
            if (hasBackgroundPhoneControl) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LiquidColors.AccentRed)
                        .bouncyClick(onClick = onEmergencyStop)
                        .padding(horizontal = 7.dp, vertical = 2.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "急停",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            } else if (placement.useCutoutSplitWings) {
                Text(
                    text = alert.title.take(5),
                    color = tokens.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasBackgroundCall) {
                IslandPulsingDot(color = LiquidColors.AccentEmerald, size = 6.dp)
            }
        },
    )
}

@Composable
fun ExpandedAlertCard(
    alert: DynamicIslandState.Alert,
    hasBackgroundPhoneControl: Boolean = false,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
    onEmergencyStop: () -> Unit = {},
) {
    val accent = Color(alert.accentHex)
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
                    imageVector = resolveAlertIcon(alert.kind),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = alert.title,
                    color = tokens.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = alert.sourceLabel,
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                )
            }
            IslandClosePill(tokens = tokens, onClick = onDismiss)
        }

        if (alert.message.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(11.dp))
                    .background(tokens.innerSurface)
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text(
                    text = alert.message,
                    color = tokens.textPrimary.copy(alpha = 0.94f),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (hasBackgroundPhoneControl) {
                IslandActionButton(
                    label = "急停",
                    background = LiquidColors.AccentRed,
                    contentColor = Color.White,
                    icon = Icons.Rounded.Stop,
                    onClick = onEmergencyStop,
                    modifier = Modifier.weight(0.85f),
                )
            } else {
                IslandActionButton(
                    label = "收起",
                    background = tokens.secondaryButtonBg,
                    contentColor = tokens.textPrimary,
                    onClick = onCollapse,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!alert.actionLabel.isNullOrBlank()) {
                IslandActionButton(
                    label = alert.actionLabel,
                    background = accent,
                    contentColor = Color.White,
                    onClick = onPrimaryAction,
                    modifier = Modifier.weight(1.15f),
                )
            }
        }
    }
}

/** 常驻待命紧凑胶囊（复用支持 6B 手机操控总开关待命亮起）。 */
@Composable
fun CompactStandbyPill(
    standby: DynamicIslandState.Standby,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    compactWidthDp: Float,
) {
    val dotColor = when {
        standby.phoneControlEmergencyStopped && standby.phoneControlEnabled -> LiquidColors.AccentRed
        standby.phoneControlEnabled && standby.online -> LiquidColors.AccentSky
        standby.online -> LiquidColors.AccentEmerald
        else -> LiquidColors.AccentAmber
    }
    CutoutWingCompactBar(
        placement = placement,
        compactWidthDp = compactWidthDp,
        leftContent = {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        },
        rightContent = {
            Text(
                text = if (standby.phoneControlEnabled) "操控" else "Nexus",
                color = tokens.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        },
    )
}

@Composable
fun ExpandedStandbyCard(
    standby: DynamicIslandState.Standby,
    placement: IslandWindowPlacement,
    tokens: IslandSkinTokens,
    onCollapse: () -> Unit,
    onQuickCall: () -> Unit,
    onOpenChat: () -> Unit,
    onTogglePhoneControl: () -> Unit = {},
    onOpenPhoneControlSettings: () -> Unit = {},
    onPhoneControlQuickScan: () -> Unit = {},
    onPhoneControlHighResShare: () -> Unit = {},
    onCyclePhoneControlOcrMode: () -> Unit = {},
    onResetPhoneControlSteps: () -> Unit = {},
) {
    val dotColor = when {
        standby.phoneControlEmergencyStopped && standby.phoneControlEnabled -> LiquidColors.AccentRed
        standby.phoneControlEnabled && standby.online -> LiquidColors.AccentSky
        standby.online -> LiquidColors.AccentEmerald
        else -> LiquidColors.AccentAmber
    }
    Column(
        modifier = Modifier
            .width(placement.expandedCardWidthDp.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Column {
                    Text(
                        text = if (standby.phoneControlEnabled) "Nexus 操控台" else "Nexus",
                        color = tokens.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(standby.statusText, color = tokens.textSecondary, fontSize = 11.sp)
                }
            }
            IslandClosePill(tokens = tokens, onClick = onCollapse)
        }
        // 手机操控总开关开启且未急停时，待命展开直接展示统一操控控制台（OCR 状态药丸、最近微时间线与一键帮扫/高清递图）。
        if (standby.phoneControlEnabled && !standby.phoneControlEmergencyStopped) {
            PhoneControlStandbyConsolePanel(
                engineLabel = standby.phoneControlEngineLabel,
                ocrBadge = standby.phoneControlOcrBadge,
                stepCount = standby.phoneControlStepCount,
                maxSteps = standby.phoneControlMaxSteps,
                recentSteps = standby.phoneControlRecentSteps,
                quickScanBusy = standby.phoneControlQuickScanBusy,
                tokens = tokens,
                onQuickScan = onPhoneControlQuickScan,
                onHighResShare = onPhoneControlHighResShare,
                onCycleOcrMode = onCyclePhoneControlOcrMode,
                onResetSteps = onResetPhoneControlSteps,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IslandActionButton(
                label = "语音通话",
                background = LiquidColors.AccentBlue,
                contentColor = Color.White,
                icon = Icons.Rounded.Call,
                onClick = onQuickCall,
                modifier = Modifier.weight(1f),
            )
            IslandActionButton(
                label = "打开对话",
                background = tokens.secondaryButtonBg,
                contentColor = tokens.textPrimary,
                icon = Icons.Rounded.ChatBubbleOutline,
                onClick = onOpenChat,
                modifier = Modifier.weight(1f),
            )
        }
        if (standby.phoneControlReady) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val (pcLabel, pcBg, pcTint) = when {
                    standby.phoneControlEmergencyStopped ->
                        Triple("解除急停锁定", LiquidColors.AccentRed, Color.White)
                    standby.phoneControlEnabled ->
                        Triple("手机操控：开", LiquidColors.AccentSky.copy(alpha = 0.22f), LiquidColors.AccentSky)
                    else ->
                        Triple("开启手机操控", tokens.secondaryButtonBg, tokens.textPrimary)
                }
                IslandActionButton(
                    label = pcLabel,
                    background = pcBg,
                    contentColor = pcTint,
                    icon = Icons.Rounded.PanTool,
                    onClick = onTogglePhoneControl,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .width(40.dp)
                        .height(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(tokens.secondaryButtonBg)
                        .bouncyClick(onClick = onOpenPhoneControlSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "手机操控设置",
                        tint = tokens.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private fun resolveAlertIcon(kind: IslandAlertKind): ImageVector = when (kind) {
    IslandAlertKind.MESSAGE -> Icons.Rounded.ChatBubbleOutline
    IslandAlertKind.ALARM -> Icons.Rounded.Alarm
    IslandAlertKind.CLIPBOARD -> Icons.Rounded.ContentPaste
    IslandAlertKind.OPEN_APP -> Icons.AutoMirrored.Rounded.Launch
    IslandAlertKind.WAKEUP -> Icons.Rounded.GraphicEq
    IslandAlertKind.ERROR -> Icons.Rounded.ErrorOutline
    IslandAlertKind.REMINDER, IslandAlertKind.INFO -> Icons.Rounded.NotificationsActive
}
