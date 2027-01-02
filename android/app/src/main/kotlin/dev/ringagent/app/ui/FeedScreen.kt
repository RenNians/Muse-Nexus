package dev.ringagent.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ActivityFeedItem
import dev.ringagent.app.FeedCategory
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「动态」页面（Apple 列表质感 + 点击查看完整详情 + 多选 / 全选 / 反选 / 批量删除）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FeedScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    bottomBarInset: Dp,
    onOpenNotificationForwarding: () -> Unit = {},
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    var selectedFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var detailItem by remember { mutableStateOf<ActivityFeedItem?>(null) }
    var copiedNotice by remember { mutableStateOf(false) }

    val filtered = if (selectedFilter == null) {
        ui.feedItems
    } else {
        ui.feedItems.filter { it.category.name == selectedFilter }
    }

    val filteredIds = remember(filtered) { filtered.map { it.id }.toSet() }
    val allFilteredSelected = filteredIds.isNotEmpty() && filteredIds.all { it in selectedIds }

    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.06f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部导航条（正常态显示「选择」，多选态显示「全选 / 反选 / 完成」）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.navBarBg.copy(alpha = barBgAlpha))
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (selectionMode) "已选 ${selectedIds.size} 项" else "动态",
                        color = theme.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    if (selectionMode) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = if (allFilteredSelected) "取消全选" else "全选",
                                color = theme.accentPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    selectedIds = if (allFilteredSelected) {
                                        selectedIds - filteredIds
                                    } else {
                                        selectedIds + filteredIds
                                    }
                                },
                            )
                            Text(
                                text = "反选",
                                color = theme.accentPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    val toggled = filteredIds.filterNot { it in selectedIds }.toSet()
                                    selectedIds = (selectedIds - filteredIds) + toggled
                                },
                            )
                            Text(
                                text = "完成",
                                color = theme.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    selectionMode = false
                                    selectedIds = emptySet()
                                },
                            )
                        }
                    } else if (ui.feedItems.isNotEmpty()) {
                        Text(
                            text = "选择",
                            color = theme.accentPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable {
                                selectionMode = true
                                selectedIds = emptySet()
                            },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(theme.divider),
                )
            }

            Spacer(Modifier.height(10.dp))

            // 简洁数据概览条
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                cornerRadius = 12.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactMetricCell("累计记录", "${ui.feedItems.size}", theme.textPrimary, Modifier.weight(1f))
                    Box(Modifier.width(0.5.dp).height(26.dp).background(theme.divider))
                    CompactMetricCell(
                        label = "已转发通知 ›",
                        value = "${ui.notifStats.first}",
                        color = theme.accentPrimary,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenNotificationForwarding),
                    )
                    Box(Modifier.width(0.5.dp).height(26.dp).background(theme.divider))
                    CompactMetricCell(
                        label = "拦截验证码 ›",
                        value = "${ui.notifStats.second}",
                        color = theme.accentEmerald,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onOpenNotificationForwarding),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 分类筛选条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChipPill(
                    label = "全部",
                    selected = selectedFilter == null,
                    onClick = { selectedFilter = null },
                )
                val hasLegacyNotifItems = remember(ui.feedItems) {
                    ui.feedItems.any { it.category == FeedCategory.NOTIF }
                }
                FeedCategory.entries
                    .filter { it != FeedCategory.NOTIF || hasLegacyNotifItems }
                    .forEach { cat ->
                        FilterChipPill(
                            label = cat.label,
                            selected = selectedFilter == cat.name,
                            onClick = { selectedFilter = cat.name },
                        )
                    }
            }

            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                targetState = filtered,
                transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                label = "feedList",
                modifier = Modifier.weight(1f),
            ) { list ->
                if (list.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "暂无动态记录",
                                color = theme.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "通话、文件传输与 Muse 工具执行记录将自动归档在此；通知转发与拦截明细已统一归口至「设置 → 通知转发 → 转发记录」。",
                                color = theme.textSecondary,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = bottomBarInset + if (selectionMode) 68.dp else 18.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(list, key = { it.id }) { item ->
                            val isSelected = item.id in selectedIds
                            FeedEventCard(
                                item = item,
                                selectionMode = selectionMode,
                                selected = isSelected,
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                                    } else {
                                        copiedNotice = false
                                        detailItem = item
                                    }
                                },
                                onLongClick = {
                                    if (!selectionMode) {
                                        selectionMode = true
                                        selectedIds = setOf(item.id)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // 多选模式底部删除操作条
        AnimatedVisibility(
            visible = selectionMode,
            enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = bottomBarInset + 10.dp),
        ) {
            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 12.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (selectedIds.isEmpty()) "点击条目进行多选" else "已选择 ${selectedIds.size} 条记录",
                        color = theme.textSecondary,
                        fontSize = 13.sp,
                    )
                    val canDelete = selectedIds.isNotEmpty()
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (canDelete) theme.accentRed else theme.divider)
                            .bouncyClick(enabled = canDelete) {
                                actions.onDeleteFeedItems(selectedIds)
                                selectedIds = emptySet()
                                selectionMode = false
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除所选",
                            tint = if (canDelete) Color.White else theme.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "删除",
                            color = if (canDelete) Color.White else theme.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    // 单条动态详情底部弹窗
    val currentDetail = detailItem
    if (currentDetail != null) {
        ModalBottomSheet(
            onDismissRequest = { detailItem = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = theme.canvasElevated,
            contentColor = theme.textPrimary,
            scrimColor = Color.Black.copy(alpha = 0.45f),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = currentDetail.category.label,
                        color = Color(currentDetail.accentHex),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(currentDetail.accentHex).copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(
                        text = formatFullTimestamp(currentDetail.timestampMs),
                        color = theme.textMuted,
                        fontSize = 12.sp,
                    )
                }

                Text(
                    text = currentDetail.title,
                    color = theme.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(theme.canvas)
                        .padding(14.dp),
                ) {
                    Text(
                        text = currentDetail.detail.ifBlank { "无附加详情" },
                        color = theme.textPrimary,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }

                if (copiedNotice) {
                    Text("已复制到剪贴板", color = theme.accentEmerald, fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(theme.accentPrimary.copy(alpha = 0.12f))
                            .bouncyClick {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        "Nexus",
                                        "${currentDetail.title}\n${currentDetail.detail}",
                                    )
                                )
                                copiedNotice = true
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("复制内容", color = theme.accentPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(theme.accentRed.copy(alpha = 0.12f))
                            .bouncyClick {
                                actions.onDeleteFeedItems(setOf(currentDetail.id))
                                detailItem = null
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = theme.accentRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("删除此条", color = theme.accentRed, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactMetricCell(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(label, color = theme.textSecondary, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) theme.accentPrimary
                else theme.glassSurface.copy(alpha = if (theme.appearance.hasWallpaper) 0.70f else 1f)
            )
            .border(
                width = 0.6.dp,
                color = if (selected) theme.accentPrimary else theme.divider,
                shape = RoundedCornerShape(8.dp),
            )
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else theme.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeedEventCard(
    item: ActivityFeedItem,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val accent = Color(item.accentHex)
    val icon: ImageVector = when (item.category) {
        FeedCategory.CALL -> Icons.Rounded.Call
        FeedCategory.FILE -> Icons.Rounded.Description
        FeedCategory.NOTIF -> Icons.Rounded.MarkEmailRead
        FeedCategory.SKILL -> Icons.Rounded.AutoAwesome
    }

    LiquidGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        cornerRadius = 12.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            AnimatedVisibility(
                visible = selectionMode,
                enter = expandHorizontally(tween(180)) + fadeIn(tween(150)),
                exit = shrinkHorizontally(tween(150)) + fadeOut(tween(120)),
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) theme.accentPrimary else theme.textMuted,
                    modifier = Modifier.size(21.dp),
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.title,
                        color = theme.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatFeedTime(item.timestampMs),
                        color = theme.textMuted,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.detail,
                    color = theme.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatFeedTime(ts: Long): String {
    return runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}

private fun formatFullTimestamp(ts: Long): String {
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ts))
    }.getOrDefault("")
}
