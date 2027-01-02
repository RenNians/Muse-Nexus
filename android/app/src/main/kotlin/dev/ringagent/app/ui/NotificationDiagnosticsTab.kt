// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.NotificationDiagnosticBlockKind
import dev.ringagent.app.NotificationDiagnosticEntry
import dev.ringagent.app.NotificationDiagnosticOutcome
import dev.ringagent.app.NotificationDiagnosticsStore
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DiagnosticFilter(val label: String) {
    ALL("全部"),
    FORWARDED("已转发"),
    BLOCKED("已拦截"),
    FAILED("失败"),
}

/**
 * 标签 3：通知转发实时诊断面板。
 *
 * 展示固定上限 50 条的内存环形诊断队列，让用户一眼定位“某条通知为什么没转发”并支持
 * 一键将未授权应用或已关闭分类加入放行，同时严守敏感正文不留存边界。
 */
@Composable
fun NotificationDiagnosticsTab(
    notifForwardEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val entries by NotificationDiagnosticsStore.entries.collectAsState()
    val configRevision by NotificationForwardingStore.configRevision.collectAsState()
    val enabledApps = remember(configRevision) { NotificationForwardingStore.getEnabledApps(context) }
    val enabledTypes = remember(configRevision) { NotificationForwardingStore.getEnabledTypes(context) }
    var filter by remember { mutableStateOf(DiagnosticFilter.ALL) }

    val filtered = remember(entries, filter) {
        when (filter) {
            DiagnosticFilter.ALL -> entries
            DiagnosticFilter.FORWARDED -> entries.filter { it.outcome == NotificationDiagnosticOutcome.FORWARDED }
            DiagnosticFilter.BLOCKED -> entries.filter { it.outcome == NotificationDiagnosticOutcome.BLOCKED }
            DiagnosticFilter.FAILED -> entries.filter { it.outcome == NotificationDiagnosticOutcome.FAILED }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "diag_notice") {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "轻量内存环形记录（最多 ${NotificationDiagnosticsStore.MAX_ENTRIES} 条）",
                        color = theme.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "仅暂存于内存（满 ${NotificationDiagnosticsStore.MAX_ENTRIES} 条自动覆盖最旧记录，占用恒定约 10–20 KB，不会持续增长，也不写入磁盘，重启自动清空）。验证码等隐私拦截与未授权应用不留存正文。",
                        color = theme.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                    if (!notifForwardEnabled) {
                        Text(
                            text = "当前通知转发总开关已关闭，请先在「规则与分类」中开启后再观察实时诊断。",
                            color = theme.accentAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        item(key = "diag_filter_bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticFilter.entries.forEach { tab ->
                        val selected = filter == tab
                        val shape = RoundedCornerShape(15.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(
                                    if (selected) theme.accentPrimary.copy(alpha = 0.16f)
                                    else theme.divider.copy(alpha = 0.16f),
                                )
                                .border(
                                    1.dp,
                                    if (selected) theme.accentPrimary else theme.divider,
                                    shape,
                                )
                                .clickable { filter = tab }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = tab.label,
                                color = if (selected) theme.accentPrimary else theme.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                if (entries.isNotEmpty()) {
                    Text(
                        text = "清空",
                        color = theme.accentRed,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { NotificationDiagnosticsStore.clear() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "diag_empty") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Text(
                        text = if (entries.isEmpty()) {
                            "暂无诊断记录。收到新通知后，这里会实时显示它被转发、拦截或失败的具体原因。"
                        } else {
                            "当前筛选条件下暂无记录。"
                        },
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(items = filtered, key = { it.id }) { entry ->
                DiagnosticEntryCard(
                    entry = entry,
                    isAppCurrentlyEnabled = entry.packageName in enabledApps,
                    isTypeCurrentlyEnabled = entry.contentType?.let { it in enabledTypes } ?: true,
                    onQuickEnableApp = {
                        NotificationForwardingStore.setAppEnabled(context, entry.packageName, true)
                    },
                    onQuickEnableType = {
                        entry.contentType?.let { type ->
                            NotificationForwardingStore.setTypeEnabled(context, type, true)
                        }
                    },
                )
            }
        }

        item(key = "diag_bottom_space") {
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun DiagnosticEntryCard(
    entry: NotificationDiagnosticEntry,
    isAppCurrentlyEnabled: Boolean,
    isTypeCurrentlyEnabled: Boolean,
    onQuickEnableApp: () -> Unit,
    onQuickEnableType: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val outcomeColor = when (entry.outcome) {
        NotificationDiagnosticOutcome.FORWARDED -> theme.accentEmerald
        NotificationDiagnosticOutcome.BLOCKED -> theme.accentAmber
        NotificationDiagnosticOutcome.FAILED -> theme.accentRed
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.appLabel,
                        color = theme.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = timeText,
                        color = theme.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    text = entry.outcome.label,
                    color = outcomeColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(outcomeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }

            Text(
                text = entry.reason,
                color = theme.textPrimary,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
            )

            // 包名、分类与通道元数据
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                entry.contentType?.let { type ->
                    Text(
                        text = type.label,
                        color = theme.accentPrimary,
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(theme.accentPrimary.copy(alpha = 0.12f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = buildString {
                        append(entry.packageName)
                        if (!entry.channelId.isNullOrBlank()) {
                            append(" · ch:")
                            append(entry.channelId)
                        }
                    },
                    color = theme.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            // 正文预览或隐私留空说明
            if (entry.preview.isNotEmpty()) {
                Text(
                    text = entry.preview,
                    color = theme.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(theme.divider.copy(alpha = 0.12f))
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                )
            } else {
                val redactedHint = when (entry.blockKind) {
                    NotificationDiagnosticBlockKind.PRIVACY_REDACTED -> "敏感通知正文已在本地丢弃，未留存"
                    NotificationDiagnosticBlockKind.APP_NOT_ALLOWED -> "未授权应用未读取通知正文"
                    NotificationDiagnosticBlockKind.CHANNEL_DISABLED -> "已关闭通道未读取通知正文"
                    NotificationDiagnosticBlockKind.NOISE_FILTERED -> "系统噪音通知未读取正文"
                    else -> null
                }
                if (redactedHint != null) {
                    Text(text = redactedHint, color = theme.textMuted, fontSize = 11.sp)
                }
            }

            // 快捷修复按钮：未授权应用或已关闭分类一键放行
            if (entry.blockKind == NotificationDiagnosticBlockKind.APP_NOT_ALLOWED) {
                QuickActionPill(
                    text = if (isAppCurrentlyEnabled) "已开启此应用转发" else "一键开启此应用转发",
                    done = isAppCurrentlyEnabled,
                    onClick = onQuickEnableApp,
                )
            } else if (entry.blockKind == NotificationDiagnosticBlockKind.TYPE_DISABLED && entry.contentType != null) {
                QuickActionPill(
                    text = if (isTypeCurrentlyEnabled) {
                        "「${entry.contentType.label}」分类已开启"
                    } else {
                        "一键开启「${entry.contentType.label}」分类"
                    },
                    done = isTypeCurrentlyEnabled,
                    onClick = onQuickEnableType,
                )
            }
        }
    }
}

@Composable
private fun QuickActionPill(
    text: String,
    done: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val accent = if (done) theme.accentEmerald else theme.accentPrimary
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(0.8.dp, accent.copy(alpha = 0.45f), shape)
            .clickable(enabled = !done, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = text,
            color = accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
