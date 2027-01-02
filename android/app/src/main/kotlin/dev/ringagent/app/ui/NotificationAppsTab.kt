// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app.ui

import android.app.NotificationManager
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
import dev.ringagent.app.NotificationChannelCatalog
import dev.ringagent.app.NotificationChannelInfo
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.RingNotificationListenerService
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AppListFilter(val label: String) {
    ALL("全部"),
    ENABLED("已开启"),
    RECENT("近期收到"),
}

/** 展开某个应用时的通道读取状态；读取失败不影响应用级开关，也不阻止新通知按原规则过滤。 */
private data class AppChannelLoadState(
    val loading: Boolean = false,
    val channels: List<NotificationChannelInfo> = emptyList(),
    val error: String? = null,
    val hint: String? = null,
)

/**
 * 标签 2：通知转发应用与通道管理（LazyColumn 虚拟化列表）。
 *
 * 合并启动器应用、已开启应用以及实际发过通知的非启动器/系统应用；
 * 支持按「全部 / 已开启 / 近期收到」筛选与关键字搜索，并按需展开管理单应用的系统通道。
 */
@Composable
fun NotificationAppsTab(
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AppListFilter.ALL) }
    val configRevision by NotificationForwardingStore.configRevision.collectAsState()
    val enabledApps = remember(configRevision) { NotificationForwardingStore.getEnabledApps(context) }
    var allApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }
    var expandedChannelPkg by remember { mutableStateOf<String?>(null) }
    var channelCache by remember { mutableStateOf<Map<String, AppChannelLoadState>>(emptyMap()) }

    LaunchedEffect(refreshTick, configRevision) {
        if (allApps.isEmpty()) loadingApps = true
        allApps = withContext(Dispatchers.IO) {
            runCatching { NotificationForwardingStore.listInstalledApps(context) }.getOrDefault(emptyList())
        }
        loadingApps = false
    }

    LaunchedEffect(expandedChannelPkg, refreshTick) {
        val pkg = expandedChannelPkg ?: return@LaunchedEffect
        channelCache = channelCache + (pkg to AppChannelLoadState(loading = true))
        val loaded = withContext(Dispatchers.IO) {
            val systemResult = RingNotificationListenerService.queryChannels(pkg)
            val system = systemResult.getOrNull().orEmpty()
            val observed = NotificationForwardingStore.getObservedChannels(context, pkg)
            val merged = NotificationChannelCatalog.merge(system, observed)
            when {
                merged.isNotEmpty() -> AppChannelLoadState(
                    channels = merged,
                    hint = systemResult.exceptionOrNull()?.let { "系统未开放通道列表，以下为本机实际收到过的通道。" },
                )
                systemResult.isFailure -> AppChannelLoadState(
                    error = "系统未向 Nexus 开放此应用的通道列表。不影响开启应用；收到新通知后展开或刷新即可看到实际通道。",
                )
                else -> AppChannelLoadState(
                    hint = "系统暂未返回通知通道；收到该应用通知后，收起再展开即可按通道精细开关。",
                )
            }
        }
        channelCache = channelCache + (pkg to loaded)
    }

    val keyword = query.trim().lowercase()
    val recentCount = remember(allApps) { allApps.count { it.lastObservedMs > 0L } }
    val enabledCount = remember(allApps, enabledApps) { allApps.count { it.packageName in enabledApps } }

    val filteredApps = remember(allApps, enabledApps, filter, keyword) {
        allApps
            .asSequence()
            .filter { entry ->
                when (filter) {
                    AppListFilter.ALL -> true
                    AppListFilter.ENABLED -> entry.packageName in enabledApps
                    AppListFilter.RECENT -> entry.lastObservedMs > 0L
                }
            }
            .filter { entry ->
                keyword.isEmpty() ||
                    entry.label.lowercase().contains(keyword) ||
                    entry.packageName.lowercase().contains(keyword)
            }
            .sortedWith(
                when (filter) {
                    AppListFilter.RECENT -> compareByDescending<InstalledAppEntry> { it.lastObservedMs }
                        .thenBy { it.label.lowercase() }
                    AppListFilter.ENABLED -> compareByDescending<InstalledAppEntry> { it.lastObservedMs > 0L }
                        .thenByDescending { it.lastObservedMs }
                        .thenBy { it.label.lowercase() }
                    AppListFilter.ALL -> compareByDescending<InstalledAppEntry> { it.packageName in enabledApps }
                        .thenByDescending { it.lastObservedMs > 0L }
                        .thenByDescending { it.lastObservedMs }
                        .thenBy { it.label.lowercase() }
                }
            )
            .toList()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    AppListFilter.entries.forEach { tab ->
                        val count = when (tab) {
                            AppListFilter.ALL -> allApps.size
                            AppListFilter.ENABLED -> enabledCount
                            AppListFilter.RECENT -> recentCount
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
            }
        }

        if (loadingApps && allApps.isEmpty()) {
            item(key = "loading") {
                Text("正在读取设备上的应用列表…", color = theme.textSecondary, fontSize = 12.5.sp)
            }
        } else if (filteredApps.isEmpty()) {
            item(key = "empty") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    val emptyText = when {
                        keyword.isNotEmpty() -> "没有匹配「$query」的应用。"
                        filter == AppListFilter.ENABLED -> "还没有开启任何应用的通知转发，可切到「全部」或「近期收到」按需开启。"
                        filter == AppListFilter.RECENT -> "近期尚未观察到发过通知的应用；收到系统通知后，即使是没有桌面图标的系统或分身应用也会出现在这里。"
                        else -> "暂未读取到应用列表，请点击下方刷新。"
                    }
                    Text(
                        text = emptyText,
                        color = theme.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(items = filteredApps, key = { it.packageName }) { app ->
                val isEnabled = app.packageName in enabledApps
                val disabledChannels = remember(configRevision, app.packageName) {
                    NotificationForwardingStore.getDisabledChannels(context, app.packageName)
                }
                val expanded = expandedChannelPkg == app.packageName
                NotifAppRowCard(
                    entry = app,
                    checked = isEnabled,
                    onToggle = { on -> NotificationForwardingStore.setAppEnabled(context, app.packageName, on) },
                    channelsExpanded = expanded,
                    channelState = if (expanded) channelCache[app.packageName] else null,
                    disabledChannels = disabledChannels,
                    onToggleChannels = { expandedChannelPkg = if (expanded) null else app.packageName },
                    onToggleChannel = { channelId, enabled ->
                        NotificationForwardingStore.setChannelEnabled(context, app.packageName, channelId, enabled)
                    },
                )
            }
        }

        item(key = "footer_refresh") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        expandedChannelPkg = null
                        channelCache = emptyMap()
                        refreshTick++
                    },
                    enabled = !loadingApps,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = if (loadingApps) "正在刷新应用列表…" else "刷新应用列表",
                        color = theme.textPrimary,
                        fontSize = 13.sp,
                    )
                }
                Text(
                    text = "已开启应用和近期发过通知的应用会优先排在前面；没有桌面图标的系统服务或分身应用在发过通知后也会自动补全到列表。展开「管理通知通道」可按单个通道关闭不需要的推送。",
                    color = theme.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun NotifAppRowCard(
    entry: InstalledAppEntry,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    channelsExpanded: Boolean,
    channelState: AppChannelLoadState?,
    disabledChannels: Set<String>,
    onToggleChannels: () -> Unit,
    onToggleChannel: (String, Boolean) -> Unit,
) {
    val theme = LocalRingTheme.current
    val timeLabel = remember(entry.lastObservedMs) {
        if (entry.lastObservedMs <= 0L) null
        else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(entry.lastObservedMs))
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = entry.label,
                            color = theme.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (timeLabel != null) {
                            Text(
                                text = "近期 $timeLabel",
                                color = theme.accentPrimary,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(theme.accentPrimary.copy(alpha = 0.12f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = entry.packageName,
                        color = theme.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    val channelCount = channelState?.channels?.size
                    val actionText = when {
                        channelsExpanded -> "收起通知通道"
                        channelCount != null && channelCount > 0 -> "管理通知通道（$channelCount）"
                        else -> "管理通知通道"
                    }
                    Text(
                        text = actionText,
                        color = theme.accentPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onToggleChannels)
                            .padding(vertical = 3.dp),
                    )
                }
                Switch(checked = checked, onCheckedChange = onToggle, colors = RingSwitchColors())
            }

            if (channelsExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(theme.divider.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when {
                        channelState == null || channelState.loading -> {
                            Text("正在读取通知通道…", color = theme.textSecondary, fontSize = 12.sp)
                        }
                        channelState.error != null -> {
                            Text(channelState.error, color = theme.accentRed, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                        else -> {
                            if (channelState.channels.isNotEmpty()) {
                                Text(
                                    text = "关闭某个通道后，该通道的新通知不再转发；未开启的应用仍不会转发任何通知。",
                                    color = theme.textSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                )
                            }
                            channelState.hint?.let {
                                Text(it, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                            }
                            channelState.channels.forEach { channel ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = channel.name,
                                            color = theme.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = channel.id,
                                            color = theme.textSecondary,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        val detail = if (channel.observedOnly) {
                                            channel.description.orEmpty()
                                        } else {
                                            listOfNotNull(
                                                channel.description,
                                                NotificationChannelCatalog.importanceLabel(channel.importance),
                                            ).joinToString(" · ")
                                        }
                                        if (detail.isNotBlank()) {
                                            Text(
                                                text = detail,
                                                color = if (!channel.observedOnly && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                                                    theme.accentRed
                                                } else {
                                                    theme.textMuted
                                                },
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = channel.id !in disabledChannels,
                                        onCheckedChange = { enabled -> onToggleChannel(channel.id, enabled) },
                                        colors = RingSwitchColors(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
