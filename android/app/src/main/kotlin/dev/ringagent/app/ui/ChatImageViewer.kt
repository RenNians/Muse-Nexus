// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ChatImageSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 全屏图片查看器的纯缩放与边界夹紧计算，便于 JVM 单元测试覆盖。 */
object ChatImageViewerMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_ZOOM_SCALE = 2.5f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun nextDoubleTapScale(currentScale: Float): Float =
        if (currentScale > 1.15f) MIN_SCALE else DOUBLE_TAP_ZOOM_SCALE

    fun clampOffset(
        offsetX: Float,
        offsetY: Float,
        scale: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): Pair<Float, Float> {
        if (scale <= MIN_SCALE || viewportWidth <= 0f || viewportHeight <= 0f) {
            return 0f to 0f
        }
        val maxX = ((viewportWidth * scale) - viewportWidth) / 2f
        val maxY = ((viewportHeight * scale) - viewportHeight) / 2f
        return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
    }
}

/** 聊天图片全屏查看弹窗参数。 */
data class ChatImagePreviewRequest(
    val localPath: String,
    val mimeType: String? = null,
)

/**
 * 聊天图片全屏查看浮层：直接挂载在 Activity 根部边到边窗口上，彻底避开各 Android 版本
 * Dialog 窗口原点与状态栏偏移错位问题；支持双指缩放、拖拽平移、双击放大与一键保存到相册。
 */
@Composable
fun ChatImageViewerOverlay(
    request: ChatImagePreviewRequest,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember(request.localPath) { mutableStateOf<ImageBitmap?>(null) }
    var loadFailed by remember(request.localPath) { mutableStateOf(false) }

    var scale by remember(request.localPath) { mutableFloatStateOf(1f) }
    var offset by remember(request.localPath) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var chromeVisible by remember { mutableStateOf(true) }

    var saving by remember(request.localPath) { mutableStateOf(false) }
    var savedLabel by remember(request.localPath) { mutableStateOf<String?>(null) }
    var saveError by remember(request.localPath) { mutableStateOf<String?>(null) }

    LaunchedEffect(request.localPath) {
        val loaded = withContext(Dispatchers.IO) { decodeFullScreenImage(request.localPath) }
        bitmap = loaded
        loadFailed = loaded == null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF8000000))
            .onSizeChanged { viewportSize = it }
            .pointerInput(request.localPath) {
                detectTapGestures(
                    onTap = { chromeVisible = !chromeVisible },
                    onDoubleTap = {
                        val nextScale = ChatImageViewerMath.nextDoubleTapScale(scale)
                        scale = nextScale
                        if (nextScale <= ChatImageViewerMath.MIN_SCALE) {
                            offset = Offset.Zero
                        } else {
                            val (cx, cy) = ChatImageViewerMath.clampOffset(
                                offset.x,
                                offset.y,
                                nextScale,
                                viewportSize.width.toFloat(),
                                viewportSize.height.toFloat(),
                            )
                            offset = Offset(cx, cy)
                        }
                    },
                )
            }
            .pointerInput(request.localPath) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = ChatImageViewerMath.clampScale(scale * zoom)
                    val candidateX = if (nextScale > 1f) offset.x + pan.x else 0f
                    val candidateY = if (nextScale > 1f) offset.y + pan.y else 0f
                    val (clampedX, clampedY) = ChatImageViewerMath.clampOffset(
                        candidateX,
                        candidateY,
                        nextScale,
                        viewportSize.width.toFloat(),
                        viewportSize.height.toFloat(),
                    )
                    scale = nextScale
                    offset = Offset(clampedX, clampedY)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
            val loaded = bitmap
            when {
                loaded != null -> Image(
                    bitmap = loaded,
                    contentDescription = "查看大图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )

                loadFailed -> Text(
                    text = "图片文件已不可用",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 14.5.sp,
                )

                else -> CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.2.dp,
                    modifier = Modifier.size(28.dp),
                )
            }

            // 顶部关闭与缩放复原栏
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭大图",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (scale > 1.05f) {
                        Text(
                            text = "${String.format("%.1f", scale)}x · 点此复原",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.15f))
                                .clickable {
                                    scale = ChatImageViewerMath.MIN_SCALE
                                    offset = Offset.Zero
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // 底部保存到相册与反馈栏
            AnimatedVisibility(
                visible = chromeVisible && loaded != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!savedLabel.isNullOrBlank()) {
                        Text(
                            text = "已保存到 $savedLabel",
                            color = Color(0xFF7AF2A8),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xB3102819))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    } else if (!saveError.isNullOrBlank()) {
                        Text(
                            text = "保存失败：$saveError",
                            color = Color(0xFFFFA8A8),
                            fontSize = 12.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xB3331212))
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(22.dp))
                            .clickable(enabled = !saving) {
                                saving = true
                                saveError = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        ChatImageSaver.saveToGallery(context, request.localPath, request.mimeType)
                                    }
                                    saving = false
                                    result
                                        .onSuccess { saved -> savedLabel = saved.locationLabel }
                                        .onFailure { err -> saveError = err.message ?: "请检查存储权限或剩余空间" }
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        when {
                            saving -> CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 1.8.dp,
                                modifier = Modifier.size(16.dp),
                            )

                            savedLabel != null -> Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF7AF2A8),
                                modifier = Modifier.size(17.dp),
                            )

                            else -> Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Text(
                            text = when {
                                saving -> "正在保存…"
                                savedLabel != null -> "再次保存到相册"
                                else -> "保存到相册"
                            },
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
    }
}

/** 按 2560px 长边上限与 EXIF 方向解码高清大图，兼顾清晰度与大图内存安全。 */
private fun decodeFullScreenImage(path: String, maxEdgePx: Int = 2560): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxEdgePx || bounds.outHeight / sampleSize > maxEdgePx) {
        sampleSize *= 2
    }
    val raw = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleSize })
        ?: return@runCatching null
    val oriented = applyExifOrientationIfNeeded(raw, path)
    oriented.asImageBitmap()
}.getOrNull()

private fun applyExifOrientationIfNeeded(source: Bitmap, path: String): Bitmap {
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        else -> return source
    }
    return runCatching {
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (rotated !== source) source.recycle()
        rotated
    }.getOrDefault(source)
}
