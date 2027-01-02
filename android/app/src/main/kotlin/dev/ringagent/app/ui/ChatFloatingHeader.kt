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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.MuseAvatarPolicy
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.app.MuseTurnState
import dev.ringagent.app.WakePhase
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick

/**
 * 聊天页居中悬浮动态形象顶栏。
 *
 * 布局对标极简沉浸式视觉：
 * - 正中央悬浮展示正圆形上半身特写动态官方形象，底部微叠半透明磨砂胶囊名牌，
 *   并订阅云端实时 `agent.status` 与本机回合态自动在待机/工作/创作/协作等动作短片间切换；
 * - 右上角合并为一颗液态毛玻璃双键胶囊（实时视频通话 + 语音通话）；
 * - 聊天消息列表从顶栏下方平滑穿行，顶部加极轻渐隐过渡确保状态栏与胶囊始终清晰。
 */
@Composable
fun ChatFloatingHeader(
    name: String,
    museOnline: Boolean,
    isPaired: Boolean,
    callActive: Boolean,
    turnState: MuseTurnState,
    pendingCount: Int,
    wakePhase: WakePhase = WakePhase.IDLE,
    wakeChipLabel: String? = null,
    playbackEnabled: Boolean = true,
    onCallClick: () -> Unit,
    onVideoCallClick: () -> Unit,
    onAvatarClick: () -> Unit,
    onStatusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val liveActivity by MuseAvatarRepository.liveActivity.collectAsState()
    val avatarSize = theme.appearance.chatAvatarSizeDp.coerceIn(54f, 96f).dp
    val topOffset = theme.appearance.chatAvatarTopOffsetDp.coerceIn(0f, 28f).dp
    val contentZoom = theme.appearance.chatAvatarContentZoom.coerceIn(0.60f, 1.80f)

    val effectiveActivityCode = turnState.activityCode ?: liveActivity.activityCode
    val effectiveActivityText = turnState.label ?: liveActivity.activityText
    val isBusy = turnState.active || liveActivity.isBusy
    val desiredClip = MuseAvatarPolicy.resolveDesiredClipKind(
        activityCode = effectiveActivityCode,
        activityText = effectiveActivityText,
        isTurnActive = isBusy,
        isWaking = liveActivity.isWaking,
    )

    val pillText = when {
        callActive -> "通话中"
        turnState.active -> turnState.label?.take(8) ?: "处理中"
        liveActivity.isBusy -> desiredClip.displayLabel
        else -> name
    }
    val isWakeError = !museOnline && (
        wakePhase == WakePhase.NETWORK_ERROR ||
            wakePhase == WakePhase.AUTH_EXPIRED ||
            wakePhase == WakePhase.VM_UNAVAILABLE
        )
    val dotColor = when {
        callActive || (museOnline && !isBusy) -> theme.accentEmerald
        isWakeError -> theme.accentRed
        isBusy || isPaired || pendingCount > 0 -> theme.accentAmber
        else -> theme.textMuted
    }

    // 磨砂胶囊底色：有壁纸或深色模式时采用通透液态玻璃，浅色纯背景时保持轻盈立体感
    val pillBg = if (theme.isDark) {
        Color(0xCC1E2430)
    } else if (theme.appearance.hasWallpaper) {
        Color(0xD6FFFFFF)
    } else {
        Color(0xE8F3F5F9)
    }
    val pillBorder = if (theme.isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }
    val pillTextColor = if (theme.isDark) Color(0xFFF3F4F6) else Color(0xFF111827)

    val topFadeColor = if (theme.appearance.hasWallpaper) {
        (if (theme.isDark) Color.Black else Color.White).copy(alpha = 0.34f)
    } else {
        theme.navBarBg.copy(alpha = 0.92f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to topFadeColor,
                    0.68f to topFadeColor.copy(alpha = topFadeColor.alpha * 0.45f),
                    1f to Color.Transparent,
                )
            )
            .statusBarsPadding()
            .padding(top = topOffset, bottom = 10.dp),
    ) {
        // 左侧按需微型状态提示（仅在未配对/苏醒/诊断异常/重连/发送中出现，在线空闲时保持极致留白）
        val leftHint = when {
            !isPaired -> "未配对"
            !museOnline && !wakeChipLabel.isNullOrBlank() && pendingCount > 0 -> "$wakeChipLabel · 待发 $pendingCount"
            !museOnline && !wakeChipLabel.isNullOrBlank() -> wakeChipLabel
            pendingCount > 0 -> "发送中"
            !museOnline -> "连接中"
            else -> null
        }
        if (leftHint != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBg)
                    .border(0.7.dp, pillBorder, RoundedCornerShape(999.dp))
                    .clickable(onClick = onStatusClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = leftHint,
                    color = pillTextColor.copy(alpha = 0.86f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        // 正中央：悬浮大圆动态官方形象（点击展开全屏 3D 动态预览）+ 下方留白分离的胶囊铭牌
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .clickable(onClick = onAvatarClick),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .shadow(
                        elevation = if (theme.isDark) 10.dp else 8.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.25f),
                        spotColor = Color.Black.copy(alpha = 0.25f),
                    )
                    .clip(CircleShape)
                    .border(
                        width = 1.6.dp,
                        color = if (theme.isDark) Color.White.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.92f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                MuseDynamicAvatarView(
                    displayName = name,
                    size = avatarSize,
                    desiredClip = desiredClip,
                    shape = CircleShape,
                    cropToPortrait = true,
                    contentZoom = contentZoom,
                    playbackEnabled = playbackEnabled && !callActive,
                    fallbackFontSize = 24.sp,
                )
            }

            Spacer(Modifier.height(5.dp))

            Row(
                modifier = Modifier
                    .shadow(4.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBg)
                    .border(0.7.dp, pillBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 3.dp)
                    .widthIn(max = 126.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = pillText,
                    color = pillTextColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 右上角：一体化液态玻璃双键胶囊（实时视频 + 语音通话）
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 14.dp, top = 12.dp)
                .shadow(
                    elevation = if (theme.isDark) 8.dp else 5.dp,
                    shape = RoundedCornerShape(999.dp),
                )
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .border(0.8.dp, pillBorder, RoundedCornerShape(999.dp))
                .height(40.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .bouncyClick(onClick = onVideoCallClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = "发起实时视频通话",
                    tint = if (callActive) theme.accentEmerald else pillTextColor,
                    modifier = Modifier.size(20.dp),
                )
            }

            Box(
                modifier = Modifier
                    .width(0.7.dp)
                    .height(17.dp)
                    .background(pillBorder),
            )

            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .bouncyClick(onClick = onCallClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (callActive) Icons.Rounded.GraphicEq else Icons.Rounded.Call,
                    contentDescription = "发起语音通话",
                    tint = if (callActive) theme.accentEmerald else pillTextColor,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}
