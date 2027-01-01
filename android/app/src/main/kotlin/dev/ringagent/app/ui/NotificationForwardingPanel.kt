package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.NotificationContentType
import dev.ringagent.app.NotificationChannelCatalog
import dev.ringagent.app.NotificationChannelInfo
import dev.ringagent.app.InstalledAppEntry
import dev.ringagent.app.RingNotificationListenerService
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val APP_PAGE_SIZE = 30

/** 展开某个应用时的通道读取状态；读取失败不影响应用级开关，也不阻止新通知按原规则过滤。 */
private data class ChannelLoadState(
    val loading: Boolean = false,
    val channels: List<NotificationChannelInfo> = emptyList(),
    val error: String? = null,
    val hint: String? = null,
)

/**
 * 通知转发设置：应用列表来自系统，每个应用一个主开关，并可按通道与内容类型进一步筛选。
 * 通道列表在展开应用时按需读取，避免一次查询几百个应用；系统不返回时用实际观察到的通道号补全。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationForwardingPanel(ui: RingAppUiState, actions: RingAppActions) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val configRevision by NotificationForwardingStore.configRevision.collectAsState()
    val statsRevision by NotificationForwardingStore.statsRevision.collectAsState()
    val stats = remember(statsRevision) { NotificationForwardingStore.getStats(context) }
    val failedCount = remember(statsRevision) { NotificationForwardingStore.getFailedCount(context) }
    val enabledApps = remember(configRevision) { NotificationForwardingStore.getEnabledApps(context) }
    val enabledTypes = remember(configRevision) { NotificationForwardingStore.getEnabledTypes(context) }
    var allApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var loadingApps by remember { mutableStateOf(true) }
    var visibleLimit by remember { mutableIntStateOf(APP_PAGE_SIZE) }
    var expandedChannelPkg by remember { mutableStateOf<String?>(null) }
    var channelCache by remember { mutableStateOf<Map<String, ChannelLoadState>>(emptyMap()) }
    // PackageManager / 应用标签读取放到 IO 线程，只在进入页面或手动刷新时查询，不跟着每条通知统计重跑。
    LaunchedEffect(refreshTick) {
        expandedChannelPkg = null
        channelCache = emptyMap()
        loadingApps = true
        allApps = withContext(Dispatchers.IO) {
            runCatching { NotificationForwardingStore.listInstalledApps(context) }.getOrDefault(emptyList())
        }
        loadingApps = false
    }
    // 同一时间只展开一个应用；系统通道与“实际见过”的通道号合并后，才决定展示哪些可管理行。
    LaunchedEffect(expandedChannelPkg, refreshTick) {
        val pkg = expandedChannelPkg ?: return@LaunchedEffect
        channelCache = channelCache + (pkg to ChannelLoadState(loading = true))
        val loaded = withContext(Dispatchers.IO) {
            val systemResult = RingNotificationListenerService.queryChannels(pkg)
            val system = systemResult.getOrNull().orEmpty()
            val observed = NotificationForwardingStore.getObservedChannels(context, pkg)
            val merged = NotificationChannelCatalog.merge(system, observed)
            when {
                merged.isNotEmpty() -> ChannelLoadState(
                    channels = merged,
                    hint = systemResult.exceptionOrNull()?.let { "系统没有开放通道列表，以下只包含本机实际收到过的通道。" },
                )
                systemResult.isFailure -> ChannelLoadState(
                error = "系统没有向 Nexus 开放这个应用的通道列表。不影响开启应用；等它发来新通知后，收起再展开（或刷新）就能看到实际出现过的通道。",
                )
                else -> ChannelLoadState(
                    hint = "系统没有返回任何通知通道；收到该应用的通知后，收起再展开（或刷新）就能看到实际出现过的通道。",
                )
            }
        }
        channelCache = channelCache + (pkg to loaded)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("通知转发", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text("默认关闭，不预选任何应用", color = theme.textSecondary, fontSize = 12.sp)
            }
            Switch(
                checked = ui.notifForwardEnabled,
                onCheckedChange = actions.onToggleNotifForward,
                colors = RingSwitchColors(),
            )
        }
        Text(
            "请选择允许哪些应用把通知交给 Muse。隐私过滤始终先执行：登录、支付与银行类验证码在本地拦截，被拦截的正文绝不离开手机；快递/外卖取件码可放行。开启某个应用后，它的新通知会按同一套隐私规则过滤再转发。",
            color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Text("允许转发的通知类型（已选 ${enabledTypes.size}/${NotificationContentType.entries.size}）", color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NotificationContentType.entries.forEach { type ->
                val selected = type in enabledTypes
                val shape = RoundedCornerShape(18.dp)
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) theme.accentPrimary.copy(alpha = 0.18f) else theme.divider.copy(alpha = 0.18f))
                        .border(1.dp, if (selected) theme.accentPrimary else theme.divider, shape)
                        .clickable { NotificationForwardingStore.setTypeEnabled(context, type, !selected) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = (if (selected) "✓ " else "") + type.label,
                        color = if (selected) theme.accentPrimary else theme.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        Text(
            "类型筛选只对已开启的应用生效。分类在手机本地根据系统通知类别、来源应用与内容特征判断，不同应用的命名习惯可能造成误判；不确定的类型建议保持开启，关闭后该类通知不会再转发给 Muse。验证码等敏感通知始终先被本地拦截，与这里选哪类无关。",
            color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            NotificationContentType.entries.forEach { type ->
                Text("· ${type.label}：${type.description}", color = theme.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
            }
        }
        if (enabledTypes.isEmpty()) {
            Text("所有通知类型都已关闭：当前不会转发任何通知。", color = theme.accentRed, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "已转发通知 ${stats.first} 条 · 本地拦截敏感通知 ${stats.second} 条 · 提交失败 ${failedCount} 条",
            color = theme.accentEmerald, fontSize = 12.sp,
        )
        Button(
            onClick = actions.onOpenNotifListenerSettings,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald.copy(alpha = 0.16f) else theme.accentPrimary,
                contentColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald else Color.White,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (ui.hasNotificationListenerPermission) "通知使用权已开启" else "前往系统设置开启通知使用权", fontSize = 13.sp)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("搜索应用名称或包名", fontSize = 13.sp) },
            shape = RoundedCornerShape(10.dp),
        )
        val keyword = query.trim().lowercase()
        LaunchedEffect(keyword, enabledApps) { visibleLimit = APP_PAGE_SIZE }
        val enabledList = remember(allApps, keyword, enabledApps) {
            allApps.filter { it.packageName in enabledApps && (keyword.isEmpty() || it.label.lowercase().contains(keyword) || it.packageName.lowercase().contains(keyword)) }
        }
        val disabledList = remember(allApps, keyword, enabledApps) {
            allApps.filter { it.packageName !in enabledApps && (keyword.isEmpty() || it.label.lowercase().contains(keyword) || it.packageName.lowercase().contains(keyword)) }
        }
        val visibleEnabled = remember(enabledList, visibleLimit) { enabledList.take(visibleLimit) }
        val visibleDisabled = remember(disabledList, visibleLimit) { disabledList.take(visibleLimit) }
        val remainingApps = (enabledList.size - visibleEnabled.size) + (disabledList.size - visibleDisabled.size)

        Text("已开启转发（${enabledList.size}）", color = theme.accentEmerald, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        if (loadingApps && allApps.isEmpty()) {
            Text("正在读取已安装应用…", color = theme.textSecondary, fontSize = 12.sp)
        } else if (enabledList.isEmpty()) {
            Text(if (keyword.isEmpty() && enabledApps.isEmpty()) "还没有开启任何应用。" else "没有匹配搜索条件的已开启应用。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        visibleEnabled.forEach { app ->
            val disabledChannels = remember(configRevision, app.packageName) {
                NotificationForwardingStore.getDisabledChannels(context, app.packageName)
            }
            val expanded = expandedChannelPkg == app.packageName
            NotifAppRow(
                label = app.label,
                pkg = app.packageName,
                checked = true,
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

        Text("未开启转发（${disabledList.size}）", color = theme.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        if (loadingApps && allApps.isEmpty()) {
            // 首个加载占位已显示在“已开启”分组，这里不重复。
        } else if (disabledList.isEmpty()) {
            Text(if (keyword.isEmpty()) "列表中的应用都已开启转发。" else "没有匹配搜索条件的未开启应用。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        visibleDisabled.forEach { app ->
            val disabledChannels = remember(configRevision, app.packageName) {
                NotificationForwardingStore.getDisabledChannels(context, app.packageName)
            }
            val expanded = expandedChannelPkg == app.packageName
            NotifAppRow(
                label = app.label,
                pkg = app.packageName,
                checked = false,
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
        if (remainingApps > 0) {
            OutlinedButton(
                onClick = { visibleLimit += APP_PAGE_SIZE },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("显示更多应用（还有 $remainingApps 个）", color = theme.accentPrimary, fontSize = 13.sp)
            }
        }
        OutlinedButton(onClick = { refreshTick++ }, enabled = !loadingApps, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
            Text(if (loadingApps) "正在刷新应用列表…" else "刷新应用列表", color = theme.textPrimary, fontSize = 13.sp)
        }
                        Text("若应用刚安装或列表未更新，点刷新即可。展开“通知通道”可关闭某个具体通道；新通道默认开启。系统或被应用自己关闭的通道不会把通知交给 Nexus。", color = theme.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun NotifAppRow(
    label: String,
    pkg: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    channelsExpanded: Boolean,
    channelState: ChannelLoadState?,
    disabledChannels: Set<String>,
    onToggleChannels: () -> Unit,
    onToggleChannel: (String, Boolean) -> Unit,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text(pkg, color = theme.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                val channelCount = channelState?.channels?.size
                val action = when {
                    channelsExpanded -> "收起通知通道"
                    channelCount != null && channelCount > 0 -> "管理通知通道（$channelCount）"
                    else -> "管理通知通道"
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onToggleChannels)
                        .padding(vertical = 4.dp, horizontal = 0.dp),
                ) {
                    Text(action, color = theme.accentPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            Switch(checked = checked, onCheckedChange = onToggle, colors = RingSwitchColors())
        }
        if (channelsExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(theme.divider.copy(alpha = 0.10f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    channelState == null || channelState.loading -> Text("正在读取系统通知通道…", color = theme.textSecondary, fontSize = 12.sp)
                    channelState.error != null -> Text(channelState.error, color = theme.accentRed, fontSize = 12.sp, lineHeight = 17.sp)
                    else -> {
                        if (channelState.channels.isNotEmpty()) {
                            Text("关闭某个通道后，该通道的新通知不转发；未开启的应用仍不会转发任何通知。", color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                        channelState.hint?.let { Text(it, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp) }
                        channelState.channels.forEach { channel ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(channel.name, color = theme.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    Text(channel.id, color = theme.textSecondary, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                                    val detail = if (channel.observedOnly) {
                                        channel.description.orEmpty()
                                    } else {
                                        listOfNotNull(channel.description, NotificationChannelCatalog.importanceLabel(channel.importance)).joinToString(" · ")
                                    }
                                    if (detail.isNotBlank()) {
                                        Text(detail, color = if (!channel.observedOnly && channel.importance == android.app.NotificationManager.IMPORTANCE_NONE) theme.accentRed else theme.textMuted, fontSize = 11.sp, lineHeight = 15.sp)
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
