// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.WallpaperFeedbackTone
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.rememberWallpaperBitmap

/**
 * 设置中心二级子页集合（外观与壁纸 + 连接与配对），从 [SettingsScreens.kt] 拆离以保持模块精炼。
 */
@Composable
internal fun AppearanceSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
    avatarPreviewOpen: Boolean = false,
    onOpenAvatarPreview: () -> Unit = {},
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance
    val previewWallpaper = rememberWallpaperBitmap(cfg.wallpaperPath, cfg.wallpaperVersion)

    // 实时预览窗口：直接渲染当前主题与选定壁纸效果
    val previewShape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(previewShape)
            .background(theme.canvas)
            .border(0.6.dp, theme.divider, previewShape),
    ) {
        if (previewWallpaper != null) {
            val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cfg.wallpaperBlurDp > 0.5f) {
                Modifier.blur(cfg.wallpaperBlurDp.dp)
            } else {
                Modifier
            }
            Image(
                bitmap = previewWallpaper,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurMod),
            )
            val scrim = if (theme.isDark) Color.Black else Color(0xFFF2F2F7)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrim.copy(alpha = cfg.scrimAlpha.coerceIn(0f, 0.70f))),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "效果预览",
                color = theme.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp)
                    val bubbleAlpha = if (cfg.hasWallpaper) (cfg.glassOpacity + 0.08f).coerceIn(0.36f, 0.94f) else 1f
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(theme.bubbleAssistantBg.copy(alpha = bubbleAlpha))
                            .border(0.6.dp, theme.divider, shape)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "端到端加密通道已就绪。",
                            color = theme.textPrimary,
                            fontSize = 13.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp))
                            .background(theme.bubbleUserStart)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "外观与毛玻璃参数已实时生效。",
                            color = Color.White,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }

    // 深色 / 浅色切换
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("色彩模式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeChoiceTile(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
                ThemeChoiceTile(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 自定义壁纸
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("自定义壁纸", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (cfg.hasWallpaper) "已启用相册壁纸，可在浅色与深色模式下叠加使用。" else "当前为默认纯净背景，可从相册选择任意图片作为背景壁纸。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            if (ui.wallpaperFeedback.isNotBlank()) {
                val feedbackColor = when (ui.wallpaperFeedbackTone) {
                    WallpaperFeedbackTone.PROGRESS -> theme.accentPrimary
                    WallpaperFeedbackTone.ERROR -> theme.accentRed
                    WallpaperFeedbackTone.SUCCESS -> theme.accentEmerald
                    WallpaperFeedbackTone.IDLE -> theme.textSecondary
                }
                Text(
                    text = ui.wallpaperFeedback,
                    color = feedbackColor,
                    fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换壁纸" else "选择相册图片", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(
                        onClick = actions.onClearWallpaper,
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("恢复默认", fontSize = 13.sp)
                    }
                }
            }
        }
    }

    // 毛玻璃参数滑块
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("毛玻璃与壁纸微调", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            LabeledSlider(
                label = "表面不透明度（启用壁纸时生效）",
                valueText = "${(cfg.glassOpacity * 100).toInt()}%",
                value = cfg.glassOpacity,
                valueRange = 0.28f..0.94f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(glassOpacity = v) } },
            )
            LabeledSlider(
                label = "壁纸高斯模糊（Android 12+）",
                valueText = "${cfg.wallpaperBlurDp.toInt()} dp",
                value = cfg.wallpaperBlurDp,
                valueRange = 0f..24f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(wallpaperBlurDp = v) } },
            )
            LabeledSlider(
                label = "背景可读性遮罩",
                valueText = "${(cfg.scrimAlpha * 100).toInt()}%",
                value = cfg.scrimAlpha,
                valueRange = 0f..0.68f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(scrimAlpha = v) } },
            )
        }
    }

    // 聊天顶栏 Muse 形象显示与缩放调节（1:1 所见即所得实时预览台）
    val museDisplayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("顶部 Muse 形象微调", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenAvatarPreview,
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("大屏预览", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            actions.onUpdateAppearance {
                                it.copy(
                                    chatAvatarSizeDp = 72f,
                                    chatAvatarTopOffsetDp = 6f,
                                    chatAvatarContentZoom = 1.0f,
                                )
                            }
                        },
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("恢复默认", fontSize = 12.sp)
                    }
                }
            }

            ChatHeaderLivePreviewStage(
                displayName = museDisplayName,
                appearance = cfg,
                animate = !avatarPreviewOpen,
                darkBackdrop = theme.isDark,
                onAvatarClick = onOpenAvatarPreview,
                modifier = Modifier.fillMaxWidth(),
            )

            LabeledSlider(
                label = "头像圆圈大小",
                valueText = "${cfg.chatAvatarSizeDp.toInt()} dp",
                value = cfg.chatAvatarSizeDp,
                valueRange = 54f..96f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarSizeDp = v) } },
            )
            LabeledSlider(
                label = "顶部高度位置",
                valueText = "+${cfg.chatAvatarTopOffsetDp.toInt()} dp",
                value = cfg.chatAvatarTopOffsetDp,
                valueRange = 0f..28f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarTopOffsetDp = v) } },
            )
            LabeledSlider(
                label = "头像内 3D 形象缩放（同步应用于桌面小组件）",
                valueText = String.format("%.2fx", cfg.chatAvatarContentZoom),
                value = cfg.chatAvatarContentZoom,
                valueRange = 0.60f..1.80f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarContentZoom = v) } },
            )
        }
    }
}

/** 二级页：连接与配对。 */
@Composable
internal fun ConnectionSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val museUi = ui.museUi

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Muse 官方通道配对", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            val statusColor = when {
                museUi.connectedVmId != null -> theme.accentEmerald
                museUi.wakePhase == dev.ringagent.app.WakePhase.NETWORK_ERROR ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.AUTH_EXPIRED ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.VM_UNAVAILABLE -> theme.accentRed
                museUi.wakePhase == dev.ringagent.app.WakePhase.WAKING ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.CHECKING ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.COOLDOWN -> theme.accentAmber
                else -> theme.accentPrimary
            }
            Text(
                text = "当前状态：${museUi.linkStatus}",
                color = statusColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (museUi.connectedVmId == null && museUi.wakeDiagnosticTrace.isNotBlank()) {
                Text(
                    text = "最近诊断：${museUi.wakeDiagnosticTrace}",
                    color = theme.textMuted,
                    fontSize = 11.sp,
                )
            }
            if (museUi.hasSdkToken) {
                Text("已保存 Token：${museUi.sdkTokenHint}  ·  BLE：${museUi.bleName}", color = theme.textMuted, fontSize = 11.5.sp)
            }
            if (museUi.pairingStatus.isNotBlank()) {
                Text(museUi.pairingStatus, color = theme.textSecondary, fontSize = 12.sp)
            }
            if (ui.museTokenHintMsg.isNotBlank()) {
                Text(ui.museTokenHintMsg, color = theme.accentPrimary, fontSize = 12.sp)
            }

            var showSdkToken by remember { mutableStateOf(false) }
            OutlinedTextField(
                value = ui.museSdkTokenInput,
                onValueChange = actions.onMuseSdkTokenInputChange,
                label = { Text("Muse SDK Token（mgst_...）") },
                singleLine = true,
                visualTransformation = if (showSdkToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showSdkToken = !showSdkToken }) {
                        Text(if (showSdkToken) "隐藏" else "显示", fontSize = 12.sp)
                    }
                },
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onSaveMuseSdkToken,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Text("保存 Token", fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        if (museUi.isPairingWindowOpen) actions.onStopMuseBlePairing()
                        else actions.onStartMuseBlePairing(museUi.isPaired)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (museUi.isPairingWindowOpen) theme.accentAmber else Color(0xFF5856D6),
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            museUi.isPairingWindowOpen -> "停止广播"
                            museUi.isPaired -> "重新配对"
                            else -> "蓝牙配对"
                        },
                        fontSize = 13.sp,
                    )
                }
            }
            if (museUi.isPaired) {
                if (museUi.connectedVmId == null && museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE) {
                    Button(
                        onClick = actions.onOpenOfficialMuseApp,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentAmber,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("去官方 Muse App 唤醒（醒后自动连上）", fontSize = 12.5.sp, maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (museUi.connectedVmId == null) {
                        val wakeBusy = museUi.wakePhase == dev.ringagent.app.WakePhase.CHECKING
                        val inCooldown = museUi.wakePhase == dev.ringagent.app.WakePhase.COOLDOWN && museUi.wakeCooldownSeconds > 0
                        val wakeBtnLabel = when {
                            wakeBusy -> "正在检测..."
                            inCooldown -> "排队冷却（${museUi.wakeCooldownSeconds}s）"
                            museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE -> "重新检测"
                            else -> "唤醒并重连"
                        }
                        Button(
                            onClick = actions.onForceReconnectMuse,
                            enabled = !wakeBusy && !inCooldown,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = RingPrimaryButtonColors(),
                        ) {
                            Text(wakeBtnLabel, fontSize = 12.5.sp, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = actions.onUnpairMuse,
                        modifier = if (museUi.connectedVmId == null) Modifier.weight(1f) else Modifier,
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("解除设备配对", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}
