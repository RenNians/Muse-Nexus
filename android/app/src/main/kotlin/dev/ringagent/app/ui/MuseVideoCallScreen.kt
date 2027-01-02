// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.graphics.BitmapFactory
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.ringagent.app.MuseAvatarClipKind
import dev.ringagent.app.MuseVideoCallBridge
import dev.ringagent.app.MuseVideoCallUiState
import dev.ringagent.call.IncomingCallActivity
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.bouncyClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** 待确认发送的通话内拍摄/选取照片。 */
data class PendingCallPhoto(
    val localPath: String,
    val fromCamera: Boolean,
)

/**
 * 官方实时视频通话全屏界面（H.264 硬件渲染 + 同步形象等待态 + 通话内「拍一张发给 Muse」）。
 */
@Composable
fun MuseVideoCallScreen(
    state: MuseVideoCallUiState,
    pendingPhoto: PendingCallPhoto?,
    onMinimize: () -> Unit,
    onToggleMute: () -> Unit,
    onCycleAudioRoute: () -> Unit,
    onCapturePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onHangup: () -> Unit,
    onConfirmSendPhoto: (caption: String) -> Unit,
    onRetakePhoto: () -> Unit,
    onDismissPhoto: () -> Unit,
) {
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.active, state.connectedAtMs) {
        if (!state.active || state.connectedAtMs <= 0L) {
            elapsedMs = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedMs = (System.currentTimeMillis() - state.connectedAtMs).coerceAtLeast(0L)
            delay(500L)
        }
    }

    val aspectRatio = remember(state.videoWidth, state.videoHeight) {
        if (state.videoWidth > 0 && state.videoHeight > 0) {
            (state.videoWidth.toFloat() / state.videoHeight.toFloat()).coerceIn(0.45f, 2.2f)
        } else {
            1f
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0A0D14), Color(0xFF101726), Color(0xFF07090F)),
                )
            ),
    ) {
        // 1. 硬件 H.264 实时画面容器（画面未到达前保持在底层预热 Surface，到达后立即平滑呈现）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 140.dp),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                MuseVideoCallBridge.attachSurface(holder.surface)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                MuseVideoCallBridge.attachSurface(holder.surface)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                MuseVideoCallBridge.attachSurface(null)
                            }
                        })
                    }
                },
                modifier = if (state.hasVideoFrame) {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                        .clip(RoundedCornerShape(24.dp))
                } else {
                    Modifier.size(2.dp)
                },
            )
        }

        DisposableEffect(Unit) {
            onDispose { MuseVideoCallBridge.attachSurface(null) }
        }

        // 2. 等待视频首帧时的官方同步形象展示层
        AnimatedVisibility(
            visible = !state.hasVideoFrame,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 120.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                val haloScale = 1f + (state.audioLevel * 0.14f)
                Box(
                    modifier = Modifier
                        .size((168f * haloScale).dp)
                        .clip(CircleShape)
                        .background(
                            (if (state.aiSpeaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky)
                                .copy(alpha = 0.18f)
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MuseAvatarBadge(
                        displayName = state.callerName,
                        size = 148.dp,
                        shape = CircleShape,
                        cropToPortrait = true,
                        animate = true,
                        desiredClip = if (state.transport.isBlank()) MuseAvatarClipKind.WAKING else MuseAvatarClipKind.IDLE,
                        preferDark = true,
                        playbackEnabled = !state.hasVideoFrame,
                        fallbackBgColor = Color(0xFF1D2942),
                        fallbackTextColor = Color.White,
                        fallbackFontSize = 46.sp,
                        modifier = Modifier.border(
                            width = 2.dp,
                            color = Color.White.copy(alpha = 0.28f),
                            shape = CircleShape,
                        ),
                    )
                }
                Text(
                    text = if (state.transport.isBlank()) "正在建立官方实时视频通道..." else "视频通道已连接，正在缓冲画面...",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 13.5.sp,
                )
            }
        }

        // 3. 顶部浮层导航栏（深色半透明磨砂胶囊衬底，白底视频画面上也能清晰可读）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.56f),
                        0.65f to Color.Black.copy(alpha = 0.18f),
                        1f to Color.Transparent,
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB8111827))
                    .border(0.8.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .clickable(onClick = onMinimize)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "缩入灵动岛",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text("灵动岛", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB8111827))
                    .border(0.8.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (state.hasVideoFrame) LiquidColors.AccentEmerald else LiquidColors.AccentSky),
                    )
                    Text(
                        text = state.callerName,
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val sec = (elapsedMs / 1000L)
                val timer = String.format("%02d:%02d", sec / 60L, sec % 60L)
                val badge = buildString {
                    append("实时视频 · $timer")
                    if (state.transport.isNotBlank()) append(" · ${state.transport.uppercase()}")
                }
                Text(
                    text = badge,
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
        }

        // 4. 底部字幕、拍照发送提示与核心控制栏
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f), Color.Black.copy(alpha = 0.92f)),
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.photoStatusBanner.isNotBlank() || state.isSendingPhoto) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF10B981).copy(alpha = 0.22f))
                        .border(1.dp, Color(0xFF34D399).copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.isSendingPhoto) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF34D399),
                        )
                    }
                    Text(
                        text = state.photoStatusBanner.ifBlank { "正在压缩并发送照片给 Muse..." },
                        color = Color(0xFFA7F3D0),
                        fontSize = 12.sp,
                    )
                }
            }

            if (state.subtitle.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.11f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = state.subtitle,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VideoCallControlButton(
                    icon = if (state.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    label = if (state.isMuted) "已静音" else "静音",
                    active = state.isMuted,
                    activeBg = Color.White,
                    activeTint = Color(0xFF111827),
                    onClick = onToggleMute,
                )

                val (routeIcon, routeLabel) = when (state.audioRoute) {
                    IncomingCallActivity.ROUTE_BLUETOOTH -> Icons.Rounded.BluetoothAudio to "蓝牙"
                    IncomingCallActivity.ROUTE_EARPIECE -> Icons.Rounded.Hearing to "听筒"
                    else -> Icons.AutoMirrored.Rounded.VolumeUp to "免提"
                }
                VideoCallControlButton(
                    icon = routeIcon,
                    label = routeLabel,
                    active = state.audioRoute != IncomingCallActivity.ROUTE_EARPIECE,
                    activeBg = Color(0xFF38BDF8).copy(alpha = 0.28f),
                    activeTint = Color.White,
                    onClick = onCycleAudioRoute,
                )

                VideoCallControlButton(
                    icon = Icons.Rounded.CameraAlt,
                    label = "拍一张",
                    active = true,
                    activeBg = Color(0xFF2563EB),
                    activeTint = Color.White,
                    onClick = onCapturePhoto,
                )

                VideoCallControlButton(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = "发相册",
                    active = false,
                    activeBg = Color.White.copy(alpha = 0.16f),
                    activeTint = Color.White,
                    onClick = onPickPhoto,
                )

                VideoCallControlButton(
                    icon = Icons.Rounded.CallEnd,
                    label = "挂断",
                    active = true,
                    activeBg = Color(0xFFEF4444),
                    activeTint = Color.White,
                    onClick = onHangup,
                )
            }
        }
    }

    if (pendingPhoto != null) {
        CallPhotoConfirmDialog(
            photo = pendingPhoto,
            onConfirm = onConfirmSendPhoto,
            onRetake = onRetakePhoto,
            onDismiss = onDismissPhoto,
        )
    }
}

@Composable
private fun VideoCallControlButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeBg: Color,
    activeTint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(if (active) activeBg else Color.White.copy(alpha = 0.15f))
                .bouncyClick(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) activeTint else Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun CallPhotoConfirmDialog(
    photo: PendingCallPhoto,
    onConfirm: (caption: String) -> Unit,
    onRetake: () -> Unit,
    onDismiss: () -> Unit,
) {
    var caption by remember(photo.localPath) { mutableStateOf("") }
    var preview by remember(photo.localPath) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(photo.localPath) {
        preview = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(photo.localPath)
                if (!file.isFile) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 960 && bounds.outHeight / sample > 960) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发送这张照片给 Muse？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF111827)),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = preview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "待发送照片预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                }
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it.take(120) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("可选备注，例如：帮我看看这个", fontSize = 13.sp) },
                    shape = RoundedCornerShape(10.dp),
                )
                Text(
                    text = "照片会经本机压缩后通过官方加密通道发送，并保留在对话记录中；视频通话不会中断。",
                    fontSize = 11.5.sp,
                    color = Color(0xFF9CA3AF),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(caption.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
            ) {
                Text("发送给 Muse")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (photo.fromCamera) {
                    OutlinedButton(onClick = onRetake) {
                        Text("重拍")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        },
    )
}
