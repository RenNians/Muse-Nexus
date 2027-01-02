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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.control.PhoneControlAuditEntry
import dev.ringagent.app.control.PhoneControlAuditOutcome
import dev.ringagent.app.control.PhoneControlStore
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AuditFilter(val label: String) {
    ALL("全部"),
    ALLOWED("已执行"),
    BLOCKED("已拦截/急停"),
}

/**
 * 6B 标签 3：本地操作审计记录（最多保留最近 100 条，绝不留存密码或输入原文）。
 */
@Composable
fun PhoneControlAuditTab(
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val logs by PhoneControlStore.auditLogs.collectAsState()
    var filter by remember { mutableStateOf(AuditFilter.ALL) }

    val filtered = remember(logs, filter) {
        logs.filter { entry ->
            when (filter) {
                AuditFilter.ALL -> true
                AuditFilter.ALLOWED -> entry.outcome == PhoneControlAuditOutcome.ALLOWED
                AuditFilter.BLOCKED -> entry.outcome != PhoneControlAuditOutcome.ALLOWED
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "audit_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "本机环形保留最近 100 条操控审计记录（包含时间、引擎、目标应用、动作摘要与放行或拦截原因），绝不记录密码或敏感输入原文。",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AuditFilter.entries.forEach { tab ->
                        val count = when (tab) {
                            AuditFilter.ALL -> logs.size
                            AuditFilter.ALLOWED -> logs.count { it.outcome == PhoneControlAuditOutcome.ALLOWED }
                            AuditFilter.BLOCKED -> logs.count { it.outcome != PhoneControlAuditOutcome.ALLOWED }
                        }
                        val selected = filter == tab
                        val shape = RoundedCornerShape(16.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(
                                    if (selected) theme.accentPrimary.copy(alpha = 0.16f)
                                    else theme.divider.copy(alpha = 0.16f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) theme.accentPrimary else theme.divider,
                                    shape = shape,
                                )
                                .clickable { filter = tab }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "${tab.label} ($count)",
                                color = if (selected) theme.accentPrimary else theme.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                if (logs.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { PhoneControlStore.clearAuditLogs(context) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("清空本地操控记录", fontSize = 12.sp)
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "audit_empty") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Text(
                        text = if (logs.isEmpty()) {
                            "暂无手机操控审计记录。当云端触发任意受控操控请求（无论放行、拒绝还是急停）时，均会实时记录于此。"
                        } else {
                            "当前筛选条件下没有记录。"
                        },
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(items = filtered, key = { it.id }) { entry ->
                AuditEntryCard(entry = entry)
            }
        }

        item(key = "audit_bottom_spacer") {
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun AuditEntryCard(entry: PhoneControlAuditEntry) {
    val theme = LocalRingTheme.current
    val timeLabel = remember(entry.timestampMs) {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val outcomeColor = when (entry.outcome) {
        PhoneControlAuditOutcome.ALLOWED -> theme.accentEmerald
        PhoneControlAuditOutcome.DENIED_POLICY, PhoneControlAuditOutcome.DENIED_USER -> theme.accentAmber
        PhoneControlAuditOutcome.EMERGENCY_STOP, PhoneControlAuditOutcome.FAILED -> theme.accentRed
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.outcome.label,
                        color = outcomeColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(outcomeColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                    entry.engine?.let { eng ->
                        Text(
                            text = eng.shortLabel,
                            color = theme.accentPrimary,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(theme.accentPrimary.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 1.5.dp),
                        )
                    }
                    Text(
                        text = entry.actionType.displayLabel,
                        color = theme.textSecondary,
                        fontSize = 11.sp,
                    )
                }
                Text(
                    text = timeLabel,
                    color = theme.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(
                text = "${entry.appLabel.ifBlank { "未知应用" }} · ${entry.summary}",
                color = theme.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            if (entry.packageName.isNotBlank()) {
                Text(
                    text = entry.packageName,
                    color = theme.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (entry.reason.isNotBlank()) {
                Text(
                    text = entry.reason,
                    color = theme.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}
