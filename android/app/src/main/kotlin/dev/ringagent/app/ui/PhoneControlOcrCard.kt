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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.control.PhoneControlOcrMode
import dev.ringagent.app.control.ocr.OcrModelManager
import dev.ringagent.app.control.ocr.OcrModelManifest
import dev.ringagent.app.control.ocr.OcrModelUiState
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import java.util.Locale

/**
 * 6B 端侧离线 OCR 补盲模型按需下载与策略管理卡片（PP-OCRv5 Mobile · ONNX Runtime ARM64）。
 *
 * 模型不预装进 APK，按需下载至应用私有目录并强制校验 SHA-256，支持一键删除释放空间。
 */
@Composable
fun PhoneControlOcrCard(
    selectedMode: PhoneControlOcrMode,
    forcedPackageCount: Int,
    onSelectMode: (PhoneControlOcrMode) -> Unit,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val modelState by OcrModelManager.state.collectAsState()

    LaunchedEffect(Unit) {
        OcrModelManager.refreshStatus(context)
    }

    val totalMbText = String.format(Locale.US, "%.1f MB", OcrModelManifest.totalExpectedBytes / (1024.0 * 1024.0))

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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "端侧离线屏幕文字识别（OCR 补盲）",
                        color = theme.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${OcrModelManifest.MODEL_DISPLAY_NAME} · 约 $totalMbText · 纯本地推理不传云端",
                        color = theme.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                val (badgeLabel, badgeColor) = when (modelState) {
                    is OcrModelUiState.Ready -> "已就绪" to theme.accentEmerald
                    is OcrModelUiState.Downloading -> "下载中" to theme.accentPrimary
                    is OcrModelUiState.Verifying -> "校验中" to theme.accentPrimary
                    is OcrModelUiState.Error -> "下载异常" to theme.accentRed
                    OcrModelUiState.NotInstalled -> "未下载" to theme.textSecondary
                }
                Text(
                    text = badgeLabel,
                    color = badgeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }

            Text(
                text = "专治半残无障碍应用（如聊天列表、小程序、自绘界面或 Flutter 页）：检测到主内容区缺字或无字大容器时，手机本地数百毫秒内提取全屏文字与坐标并融合为标准 ref 编号，同步遵守密码/验证码脱敏与 FLAG_SECURE 硬拦截。",
                color = theme.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.5.sp,
            )

            // 模型下载、校验、删除控制区
            when (val st = modelState) {
                OcrModelUiState.NotInstalled -> {
                    Button(
                        onClick = { OcrModelManager.startDownload(context) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(9.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentPrimary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("下载离线 PP-OCRv5 模型（约 $totalMbText）", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                is OcrModelUiState.Downloading -> {
                    val doneMb = String.format(Locale.US, "%.1f", st.bytesDownloaded / (1024.0 * 1024.0))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { st.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = theme.accentPrimary,
                            trackColor = theme.divider.copy(alpha = 0.4f),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "(${st.fileIndex}/${st.totalFiles}) ${st.currentFileName} · ${st.sourceLabel}",
                                color = theme.textSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "$doneMb / $totalMbText",
                                color = theme.accentPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        OutlinedButton(
                            onClick = { OcrModelManager.cancelDownload(context) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(9.dp),
                            border = RingOutlinedButtonBorder(),
                            colors = OutlinedButtonDefaultsColor(),
                        ) {
                            Text("取消下载", fontSize = 12.sp)
                        }
                    }
                }

                is OcrModelUiState.Verifying -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = theme.accentPrimary,
                            trackColor = theme.divider.copy(alpha = 0.4f),
                        )
                        Text(
                            text = "正在校验 ${st.fileName} 的 SHA-256 完整性…",
                            color = theme.textSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                }

                is OcrModelUiState.Ready -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "已安装并通过 SHA-256 校验（$totalMbText）" +
                                if (forcedPackageCount > 0) " · 已为 $forcedPackageCount 个应用固定补盲" else "",
                            color = theme.accentEmerald,
                            fontSize = 11.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { OcrModelManager.deleteModels(context) },
                            shape = RoundedCornerShape(8.dp),
                            border = RingOutlinedButtonBorder(),
                            colors = OutlinedButtonDefaultsColor(),
                        ) {
                            Text("删除模型", fontSize = 11.5.sp)
                        }
                    }
                }

                is OcrModelUiState.Error -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = st.message,
                            color = theme.accentRed,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                        Button(
                            onClick = { OcrModelManager.startDownload(context) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(9.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accentPrimary,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text("重试下载（自动回退镜像）", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(theme.divider))

            // 触发策略三档选择（智能补盲 / 总是融合 / 关闭）
            Text("补盲触发策略", color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PhoneControlOcrMode.entries.forEach { mode ->
                    val selected = mode == selectedMode
                    val shape = RoundedCornerShape(9.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(
                                if (selected) theme.accentPrimary.copy(alpha = 0.13f)
                                else theme.divider.copy(alpha = 0.12f),
                            )
                            .border(
                                width = 1.dp,
                                color = if (selected) theme.accentPrimary else theme.divider,
                                shape = shape,
                            )
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = mode.title,
                            color = if (selected) theme.accentPrimary else theme.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                        Text(
                            text = mode.subtitle,
                            color = theme.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                        )
                    }
                }
            }
        }
    }
}
