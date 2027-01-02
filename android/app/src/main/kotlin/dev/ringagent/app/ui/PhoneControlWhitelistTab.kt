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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.ringagent.app.InstalledAppEntry
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.control.PhoneControlPolicy
import dev.ringagent.app.control.PhoneControlStore
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class WhitelistFilter(val label: String) {
    ALL("全部应用"),
    ALLOWED("已放行"),
    LOCKED("安全锁定"),
}

/**
 * 6B 标签 2：受控手机操控应用白名单管理（默认空列表，硬黑名单应用清晰标注并禁止勾选）。
 */
@Composable
fun PhoneControlWhitelistTab(
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val config by PhoneControlStore.config.collectAsState()

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(WhitelistFilter.ALL) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var allApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(refreshTick) {
        if (allApps.isEmpty()) loading = true
        allApps = withContext(Dispatchers.IO) {
            runCatching { NotificationForwardingStore.listInstalledApps(context) }.getOrDefault(emptyList())
        }
        loading = false
    }

    val keyword = query.trim().lowercase()
    val allowedCount = remember(allApps, config.allowedPackages) {
        allApps.count { it.packageName in config.allowedPackages }
    }
    val lockedCount = remember(allApps) {
        allApps.count { PhoneControlPolicy.isHardBlacklistedPackage(it.packageName) }
    }

    val filteredApps = remember(allApps, config.allowedPackages, filter, keyword) {
        allApps
            .asSequence()
            .filter { entry ->
                val locked = PhoneControlPolicy.isHardBlacklistedPackage(entry.packageName)
                when (filter) {
                    WhitelistFilter.ALL -> true
                    WhitelistFilter.ALLOWED -> entry.packageName in config.allowedPackages && !locked
                    WhitelistFilter.LOCKED -> locked
                }
            }
            .filter { entry ->
                keyword.isEmpty() ||
                    entry.label.lowercase().contains(keyword) ||
                    entry.packageName.lowercase().contains(keyword)
            }
            .sortedWith(
                compareByDescending<InstalledAppEntry> { it.packageName in config.allowedPackages }
                    .thenBy { PhoneControlPolicy.isHardBlacklistedPackage(it.packageName) }
                    .thenBy { it.label.lowercase() },
            )
            .toList()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "whitelist_header") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "采用默认空白名单策略：仅下方手动勾选放行的应用允许被读取界面与操作。金融/支付、银行、系统安全设置与 Nexus 自身已被安全锁定，无法加入白名单。",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("搜索应用名称或包名", fontSize = 13.sp) },
                    shape = RoundedCornerShape(10.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WhitelistFilter.entries.forEach { tab ->
                        val count = when (tab) {
                            WhitelistFilter.ALL -> allApps.size
                            WhitelistFilter.ALLOWED -> allowedCount
                            WhitelistFilter.LOCKED -> lockedCount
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
                if (config.allowedPackages.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { PhoneControlStore.clearWhitelist(context) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("一键清空白名单（已放行 ${config.allowedPackages.size} 项）", fontSize = 12.sp)
                    }
                }
            }
        }

        if (loading && allApps.isEmpty()) {
            item(key = "loading") {
                Text("正在读取已安装应用列表…", color = theme.textSecondary, fontSize = 12.5.sp)
            }
        } else if (filteredApps.isEmpty()) {
            item(key = "empty") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    val emptyMsg = when {
                        keyword.isNotEmpty() -> "没有匹配「$query」的应用。"
                        filter == WhitelistFilter.ALLOWED -> "当前白名单为空，切到「全部应用」按需勾选想放行的应用（如浏览器、音乐或外卖等）。"
                        else -> "未读取到应用列表，请点击下方刷新。"
                    }
                    Text(
                        text = emptyMsg,
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(items = filteredApps, key = { it.packageName }) { app ->
                val locked = PhoneControlPolicy.isHardBlacklistedPackage(app.packageName)
                val allowed = !locked && app.packageName in config.allowedPackages
                val forceOcr = allowed && app.packageName in config.ocrForcedPackages
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = app.label,
                                        color = if (locked) theme.textSecondary else theme.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (locked) {
                                        Text(
                                            text = "安全锁定 · 不可放行",
                                            color = theme.accentRed,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(theme.accentRed.copy(alpha = 0.13f))
                                                .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = app.packageName,
                                    color = theme.textMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            Switch(
                                checked = allowed,
                                enabled = !locked,
                                onCheckedChange = { checked ->
                                    PhoneControlStore.setPackageAllowed(context, app.packageName, checked)
                                },
                                colors = RingSwitchColors(),
                            )
                        }
                        if (allowed) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "半残无障碍页可单独固定「总是 OCR 补盲」",
                                    color = theme.textSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                val pillShape = RoundedCornerShape(999.dp)
                                Box(
                                    modifier = Modifier
                                        .clip(pillShape)
                                        .background(
                                            if (forceOcr) theme.accentPrimary.copy(alpha = 0.18f)
                                            else theme.divider.copy(alpha = 0.18f),
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (forceOcr) theme.accentPrimary else theme.divider,
                                            shape = pillShape,
                                        )
                                        .clickable {
                                            PhoneControlStore.setPackageForceOcr(context, app.packageName, !forceOcr)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = if (forceOcr) "已固定 OCR 补盲" else "跟随智能补盲",
                                        color = if (forceOcr) theme.accentPrimary else theme.textSecondary,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (forceOcr) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "footer") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { refreshTick++ },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(if (loading) "刷新中…" else "刷新应用列表", color = theme.textPrimary, fontSize = 13.sp)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
