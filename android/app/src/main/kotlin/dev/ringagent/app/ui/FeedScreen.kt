package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
 * 「动态」页面：聚合展示通话记录、念念传来的文件/图片、通知转发记录与管家技能执行历史。
 */
@Composable
fun FeedScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    bottomBarInset: Dp,
) {
    val theme = LocalRingTheme.current
    var selectedFilter by rememberSaveable { mutableStateOf<String?>(null) }

    val filtered = if (selectedFilter == null) {
        ui.feedItems
    } else {
        ui.feedItems.filter { it.category.name == selectedFilter }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // 顶部清爽标题行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "管家动态",
                    color = theme.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "通话记录、文件接收、通知转发与技能执行时间线",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                )
            }
            if (ui.feedItems.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(theme.glassSurface.copy(alpha = 0.65f))
                        .border(1.dp, theme.glassBorderTop, CircleShape)
                        .bouncyClick(onClick = actions.onClearFeed),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "清空动态",
                        tint = theme.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // 快捷概览数据条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FeedStatCard(
                label = "已转发通知",
                value = "${ui.notifStats.first}",
                accent = theme.accentSky,
                modifier = Modifier.weight(1f),
            )
            FeedStatCard(
                label = "本地拦截验证码",
                value = "${ui.notifStats.second}",
                accent = theme.accentEmerald,
                modifier = Modifier.weight(1f),
            )
            FeedStatCard(
                label = "累计事件",
                value = "${ui.feedItems.size}",
                accent = theme.accentPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        // 分类筛选胶囊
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
            FeedCategory.entries.forEach { cat ->
                FilterChipPill(
                    label = cat.label,
                    selected = selectedFilter == cat.name,
                    onClick = { selectedFilter = cat.name },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        AnimatedContent(
            targetState = filtered,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "feedList",
            modifier = Modifier.weight(1f),
        ) { list ->
            if (list.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 24.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = theme.accentSky,
                                modifier = Modifier.size(34.dp),
                            )
                            Text(
                                text = "还没有记录",
                                color = theme.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "之后跟念念打电话、接收她发来的图片文件、或者她帮你定闹钟和打开应用，都会自动记在这里。",
                                color = theme.textSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = bottomBarInset + 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(list, key = { it.id }) { item ->
                        FeedEventCard(item = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedStatCard(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    LiquidGlassCard(modifier = modifier, cornerRadius = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = value,
                color = accent,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                color = theme.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
            .clip(CircleShape)
            .background(
                if (selected) theme.accentPrimary else theme.glassSurface.copy(alpha = 0.56f)
            )
            .border(
                width = 1.dp,
                color = if (selected) theme.accentPrimary else theme.glassBorderTop,
                shape = CircleShape,
            )
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else theme.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun FeedEventCard(item: ActivityFeedItem) {
    val theme = LocalRingTheme.current
    val accent = Color(item.accentHex)
    val icon: ImageVector = when (item.category) {
        FeedCategory.CALL -> Icons.Rounded.Call
        FeedCategory.FILE -> Icons.Rounded.Description
        FeedCategory.NOTIF -> Icons.Rounded.MarkEmailRead
        FeedCategory.SKILL -> Icons.Rounded.AutoAwesome
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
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
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatFeedTime(item.timestampMs),
                        color = theme.textMuted,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.detail,
                    color = theme.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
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
