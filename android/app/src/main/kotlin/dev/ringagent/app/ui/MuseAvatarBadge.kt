// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.MuseAvatarClipKind
import dev.ringagent.app.MuseAvatarPolicy
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 统一的 Muse 专属官方形象头像徽章组件。
 *
 * - 当 [animate] 为 true 且本机存在对应动作短片时，自动委托给 [MuseDynamicAvatarView] 循环播放；
 * - 否则展示经 [MuseAvatarBitmapCache] 缓存的高清静态肖像（默认自适应上半身特写构图）；
 * - 未配对或尚未同步时优雅降级为柔和的首字母徽章。
 */
@Composable
fun MuseAvatarBadge(
    displayName: String,
    size: Dp = 36.dp,
    shape: Shape = CircleShape,
    cropToPortrait: Boolean = true,
    contentZoom: Float = 1.0f,
    animate: Boolean = false,
    desiredClip: MuseAvatarClipKind = MuseAvatarClipKind.IDLE,
    preferDark: Boolean? = null,
    playbackEnabled: Boolean = true,
    fallbackBgColor: Color? = null,
    fallbackTextColor: Color? = null,
    fallbackFontSize: TextUnit = 15.sp,
    modifier: Modifier = Modifier,
) {
    if (animate) {
        MuseDynamicAvatarView(
            displayName = displayName,
            size = size,
            desiredClip = desiredClip,
            shape = shape,
            cropToPortrait = cropToPortrait,
            contentZoom = contentZoom,
            preferDark = preferDark,
            playbackEnabled = playbackEnabled,
            fallbackBgColor = fallbackBgColor,
            fallbackTextColor = fallbackTextColor,
            fallbackFontSize = fallbackFontSize,
            modifier = modifier,
        )
        return
    }

    val theme = LocalRingTheme.current
    val useDarkAsset = preferDark ?: theme.isDark
    val avatarState by MuseAvatarRepository.state.collectAsState()
    val stillPath = avatarState.bestStillPath(preferDark = useDarkAsset)
    val effectiveCrop = if (cropToPortrait) {
        MuseAvatarPolicy.applyUserZoom(avatarState.portraitCrop, contentZoom)
    } else {
        null
    }
    val versionKey = "${avatarState.revision}:${avatarState.stillVersion}:$stillPath:$cropToPortrait:$effectiveCrop"

    var decodedBitmap by remember(versionKey) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(versionKey) {
        decodedBitmap = if (stillPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                MuseAvatarBitmapCache.loadOrDecode(
                    path = stillPath,
                    crop = effectiveCrop,
                    cropToPortrait = cropToPortrait,
                    targetPx = 256,
                )
            }
        }
    }

    val bg = fallbackBgColor ?: theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)
    val fg = fallbackTextColor ?: theme.accentPrimary

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = decodedBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "$displayName 专属形象",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = displayName.take(1).ifBlank { "M" }.uppercase(),
                color = fg,
                fontSize = fallbackFontSize,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
