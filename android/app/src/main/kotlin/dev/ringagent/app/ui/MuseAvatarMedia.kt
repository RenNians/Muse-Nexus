// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import android.util.LruCache
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ringagent.app.MuseAvatarClipKind
import dev.ringagent.app.MuseAvatarPolicy
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.app.NormalizedPortraitCrop
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 进程内共享的 Muse 静态肖像解码缓存，避免列表或顶栏重组时重复读取磁盘。
 */
internal object MuseAvatarBitmapCache {

    private val cache = LruCache<String, ImageBitmap>(12)

    fun loadOrDecode(
        path: String,
        crop: NormalizedPortraitCrop?,
        cropToPortrait: Boolean,
        targetPx: Int,
    ): ImageBitmap? {
        val cropKey = if (cropToPortrait && crop != null && crop.isValid) {
            "${(crop.left * 1000).roundToInt()}_${(crop.top * 1000).roundToInt()}_${(crop.width * 1000).roundToInt()}"
        } else {
            "full"
        }
        val key = "$path|$cropKey|$targetPx"
        cache.get(key)?.let { return it }

        val decoded = decodeAvatarBitmap(path, crop, cropToPortrait, targetPx) ?: return null
        val imageBitmap = decoded.asImageBitmap()
        cache.put(key, imageBitmap)
        return imageBitmap
    }

    fun decodeAvatarBitmap(
        path: String,
        crop: NormalizedPortraitCrop?,
        cropToPortrait: Boolean,
        targetPx: Int,
    ): Bitmap? = runCatching {
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 若需要放大裁切上半身，保留更高源图采样率，防止特写模糊
        val effectiveTarget = if (cropToPortrait && crop != null && crop.isValid) {
            (targetPx / crop.width.coerceAtLeast(0.35f)).roundToInt()
        } else {
            targetPx
        }
        var sample = 1
        while (bounds.outWidth / sample > effectiveTarget * 2 && bounds.outHeight / sample > effectiveTarget * 2) {
            sample *= 2
        }
        val raw = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null

        if (!cropToPortrait || crop == null || !crop.isValid) {
            return raw
        }

        val left = (crop.left * raw.width).roundToInt().coerceIn(0, (raw.width - 2).coerceAtLeast(0))
        val top = (crop.top * raw.height).roundToInt().coerceIn(0, (raw.height - 2).coerceAtLeast(0))
        val width = (crop.width * raw.width).roundToInt().coerceIn(1, raw.width - left)
        val height = (crop.height * raw.height).roundToInt().coerceIn(1, raw.height - top)
        if (left == 0 && top == 0 && width == raw.width && height == raw.height) {
            return raw
        }
        val cropped = Bitmap.createBitmap(raw, left, top, width, height)
        if (cropped !== raw) raw.recycle()
        cropped
    }.getOrNull()
}

/**
 * 硬件解码静音循环播放的官方 Muse 动态形象组件（基于 `TextureView` + `MediaPlayer`）。
 *
 * 核心特性：
 * - 自动根据 [desiredClip] 与当前深浅主题选中最佳本地 MP4（`idle` / `working` / `making_something` 等）；
 * - 复用 [NormalizedPortraitCrop] 计算 `TextureView` 变换矩阵，使全身动态短片在圆形头像内聚焦上半身特写；
 * - 绝不申请音频焦点且全程静音（volume=0），与实时语音/视频通话、蓝牙音乐 100% 和平共处；
 * - 播放前及切动作间隙由同构图静态立绘无缝托底，绝不闪黑；界面退后台或 [playbackEnabled] 为 false 时自动释放解码器。
 */
@Composable
fun MuseDynamicAvatarView(
    displayName: String,
    size: Dp,
    desiredClip: MuseAvatarClipKind = MuseAvatarClipKind.IDLE,
    shape: Shape = CircleShape,
    cropToPortrait: Boolean = true,
    contentZoom: Float = 1.0f,
    preferDark: Boolean? = null,
    playbackEnabled: Boolean = true,
    fallbackBgColor: Color? = null,
    fallbackTextColor: Color? = null,
    fallbackFontSize: TextUnit = 18.sp,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val avatarState by MuseAvatarRepository.state.collectAsState()
    val useDarkAsset = preferDark ?: theme.isDark
    val clipPath = avatarState.bestClipPath(desired = desiredClip, preferDark = useDarkAsset)
    val stillPath = avatarState.bestStillPath(preferDark = useDarkAsset)
    val effectiveCrop = remember(avatarState.portraitCrop, cropToPortrait, contentZoom) {
        if (cropToPortrait) {
            MuseAvatarPolicy.applyUserZoom(avatarState.portraitCrop, contentZoom)
        } else {
            null
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldPlayVideo = playbackEnabled && isResumed && !clipPath.isNullOrBlank()
    val stillKey = "${avatarState.revision}:${avatarState.stillVersion}:$stillPath:$cropToPortrait:$effectiveCrop"
    var stillBitmap by remember(stillKey) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(stillKey) {
        stillBitmap = if (stillPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                MuseAvatarBitmapCache.loadOrDecode(
                    path = stillPath,
                    crop = effectiveCrop,
                    cropToPortrait = cropToPortrait,
                    targetPx = 320,
                )
            }
        }
    }

    var videoReadyPath by remember { mutableStateOf<String?>(null) }
    val controller = remember { AvatarClipPlayerController() }

    LaunchedEffect(shouldPlayVideo, clipPath, effectiveCrop, cropToPortrait) {
        if (!shouldPlayVideo || clipPath.isNullOrBlank()) {
            videoReadyPath = null
            controller.stopAndRelease()
        } else {
            controller.setTarget(
                path = clipPath,
                crop = effectiveCrop,
                onRenderedPath = { readyPath -> videoReadyPath = readyPath },
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose { controller.destroy() }
    }

    val bg = fallbackBgColor ?: if (useDarkAsset) Color(0xFF141923) else Color(0xFFF4F6FA)
    val fg = fallbackTextColor ?: theme.accentPrimary

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        // 1. 静态同构图托底层（无视频、切动作或后台暂停时无缝保持清晰画面）
        val bmp = stillBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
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

        // 2. 硬件解码动态短片层（首帧渲染就绪后显示，避免 Surface 初始化瞬间的黑帧闪烁）
        if (shouldPlayVideo) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = false
                        surfaceTextureListener = controller.surfaceListener(this)
                    }
                },
                update = { view ->
                    controller.attachTextureView(view)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (videoReadyPath == clipPath) 1f else 0f),
            )
        }
    }
}

/**
 * 单个动态头像实例的 MediaPlayer 生命周期与肖像裁切矩阵控制器。
 */
private class AvatarClipPlayerController {

    private var textureView: TextureView? = null
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var activePath: String? = null
    private var targetPath: String? = null
    private var targetCrop: NormalizedPortraitCrop? = null
    private var onRenderedCallback: ((String) -> Unit)? = null
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0

    fun attachTextureView(view: TextureView) {
        if (textureView !== view) {
            textureView = view
            if (view.isAvailable && surface == null) {
                view.surfaceTexture?.let { st ->
                    surface = Surface(st)
                    startIfPossible()
                }
            }
        }
        applyTransformMatrix()
    }

    fun surfaceListener(view: TextureView): TextureView.SurfaceTextureListener =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                textureView = view
                surface?.release()
                surface = Surface(st)
                startIfPossible()
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                applyTransformMatrix()
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stopAndRelease()
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }

    fun setTarget(
        path: String,
        crop: NormalizedPortraitCrop?,
        onRenderedPath: (String) -> Unit,
    ) {
        val pathChanged = targetPath != path
        targetPath = path
        targetCrop = crop
        onRenderedCallback = onRenderedPath
        if (!pathChanged && player != null && activePath == path) {
            applyTransformMatrix()
            return
        }
        startIfPossible()
    }

    fun stopAndRelease() {
        val current = player
        player = null
        activePath = null
        if (current != null) {
            runCatching {
                current.setOnPreparedListener(null)
                current.setOnInfoListener(null)
                current.setOnErrorListener(null)
                current.setOnVideoSizeChangedListener(null)
                if (current.isPlaying) current.stop()
                current.release()
            }
        }
    }

    fun destroy() {
        stopAndRelease()
        surface?.release()
        surface = null
        textureView = null
        targetPath = null
        onRenderedCallback = null
    }

    private fun startIfPossible() {
        val path = targetPath ?: return
        val outSurface = surface ?: return
        if (!outSurface.isValid) return
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return

        stopAndRelease()
        activePath = path
        val mp = MediaPlayer()
        player = mp
        runCatching {
            // 全程静音且不申请音频焦点，避免与通话/音乐/音效产生任何冲突
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            mp.setVolume(0f, 0f)
            mp.isLooping = true
            mp.setSurface(outSurface)
            mp.setDataSource(file.absolutePath)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoWidth = w
                videoHeight = h
                applyTransformMatrix()
            }
            mp.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && activePath == path) {
                    applyTransformMatrix()
                    onRenderedCallback?.invoke(path)
                }
                false
            }
            mp.setOnPreparedListener { ready ->
                if (player !== ready || activePath != path) {
                    runCatching { ready.release() }
                    return@setOnPreparedListener
                }
                videoWidth = ready.videoWidth
                videoHeight = ready.videoHeight
                ready.setVolume(0f, 0f)
                applyTransformMatrix()
                ready.start()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAndRelease()
                true
            }
            mp.prepareAsync()
        }.onFailure { err ->
            Log.w("MuseDynamicAvatar", "start video clip failed: ${err.message}")
            stopAndRelease()
        }
    }

    /**
     * 将 [NormalizedPortraitCrop] 映射到 `TextureView` 变换矩阵，使全身 MP4 在视图内无损放大聚焦上半身。
     */
    private fun applyTransformMatrix() {
        val view = textureView ?: return
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val matrix = Matrix()
        val crop = targetCrop?.takeIf { it.isValid }
        if (crop != null) {
            // TextureView 默认把视频帧拉伸填满 (0..vw, 0..vh)，
            // 通过平移和放大将归一化的 [left..left+width, top..top+height] 区域精准铺满整个圆形视口。
            val sx = 1f / crop.width
            val sy = 1f / crop.height
            val scale = maxOf(sx, sy)
            val tx = -crop.left * vw * scale
            val ty = -crop.top * vh * scale
            matrix.setScale(scale, scale)
            matrix.postTranslate(tx, ty)
        } else if (videoWidth > 0 && videoHeight > 0) {
            val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
            val viewAspect = vw / vh
            if (videoAspect > viewAspect) {
                val scaleX = videoAspect / viewAspect
                matrix.setScale(scaleX, 1f, vw / 2f, vh / 2f)
            } else {
                val scaleY = viewAspect / videoAspect
                matrix.setScale(1f, scaleY, vw / 2f, vh / 2f)
            }
        }
        view.setTransform(matrix)
    }
}
