package dev.ringagent.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import dev.ringagent.call.RingAppearanceConfig
import dev.ringagent.call.RingThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** 壁纸操作反馈的语义类型，界面据此选择颜色，不再靠文案关键字猜测成败。 */
enum class WallpaperFeedbackTone {
    IDLE,
    PROGRESS,
    SUCCESS,
    ERROR,
}

/**
 * 外观、自定义壁纸、毛玻璃参数与灵动岛偏好持久化中心。
 *
 * 壁纸导入使用 Android 9+ 原生 [ImageDecoder]（单次读取 ContentProvider，原生支持 HEIC/WebP/PNG/JPEG
 * 与 EXIF 旋转校正），彻底解决部分机型两次 openInputStream 失败导致选图无效的问题。
 */
object AppearanceStore {

    private const val TAG = "AppearanceStore"
    private const val PREFS_NAME = "ringagent_appearance_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_WALLPAPER_PATH = "wallpaper_path"
    private const val KEY_WALLPAPER_VER = "wallpaper_version"
    private const val KEY_WALLPAPER_BLUR = "wallpaper_blur_dp"
    private const val KEY_GLASS_OPACITY = "glass_opacity"
    private const val KEY_SCRIM_ALPHA = "scrim_alpha"
    private const val KEY_BORDER_GLOW = "border_glow"
    private const val KEY_ISLAND_PERSISTENT = "island_persistent_idle"
    private const val KEY_ISLAND_TOP_OFFSET = "island_top_offset_dp"
    private const val KEY_ISLAND_COMPACT_SCALE = "island_compact_scale"
    private const val KEY_ISLAND_PREFER_CUTOUT = "island_prefer_cutout_overlay"
    private const val KEY_ISLAND_MSG_PREVIEW_DETAILS = "island_msg_preview_details"
    private const val KEY_CHAT_AVATAR_SIZE_DP = "chat_avatar_size_dp"
    private const val KEY_CHAT_AVATAR_TOP_OFFSET_DP = "chat_avatar_top_offset_dp"
    private const val KEY_CHAT_AVATAR_CONTENT_ZOOM = "chat_avatar_content_zoom"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"

    private val _state = MutableStateFlow(RingAppearanceConfig())
    val state: StateFlow<RingAppearanceConfig> = _state.asStateFlow()

    private val _wallpaperFeedback = MutableStateFlow("")
    val wallpaperFeedback: StateFlow<String> = _wallpaperFeedback.asStateFlow()

    private val _wallpaperFeedbackTone = MutableStateFlow(WallpaperFeedbackTone.IDLE)
    val wallpaperFeedbackTone: StateFlow<WallpaperFeedbackTone> = _wallpaperFeedbackTone.asStateFlow()

    private fun updateWallpaperFeedback(text: String, tone: WallpaperFeedbackTone) {
        _wallpaperFeedback.value = text
        _wallpaperFeedbackTone.value = tone
    }

    @Volatile
    private var initialized = false

    fun init(context: Context): RingAppearanceConfig {
        if (initialized) return _state.value
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPath = prefs.getString(KEY_WALLPAPER_PATH, null)?.takeIf { File(it).exists() && File(it).length() > 0L }
        val mode = when (prefs.getString(KEY_THEME_MODE, RingThemeMode.LIGHT.name)) {
            RingThemeMode.DARK.name -> RingThemeMode.DARK
            else -> RingThemeMode.LIGHT
        }
        val loaded = RingAppearanceConfig(
            themeMode = mode,
            wallpaperPath = savedPath,
            wallpaperVersion = prefs.getLong(KEY_WALLPAPER_VER, if (savedPath != null) 1L else 0L),
            wallpaperBlurDp = prefs.getFloat(KEY_WALLPAPER_BLUR, 6f).coerceIn(0f, 24f),
            glassOpacity = prefs.getFloat(KEY_GLASS_OPACITY, 0.78f).coerceIn(0.28f, 0.94f),
            scrimAlpha = prefs.getFloat(KEY_SCRIM_ALPHA, 0.16f).coerceIn(0f, 0.70f),
            borderGlow = prefs.getFloat(KEY_BORDER_GLOW, 0.16f).coerceIn(0.06f, 0.35f),
            islandPersistentIdle = prefs.getBoolean(KEY_ISLAND_PERSISTENT, false),
            islandTopOffsetDp = prefs.getFloat(KEY_ISLAND_TOP_OFFSET, 0f).coerceIn(-24f, 56f),
            islandCompactScale = prefs.getFloat(KEY_ISLAND_COMPACT_SCALE, 1.0f).coerceIn(0.75f, 1.25f),
            islandPreferCutoutOverlay = prefs.getBoolean(KEY_ISLAND_PREFER_CUTOUT, true),
            islandMessagePreviewDetails = prefs.getBoolean(KEY_ISLAND_MSG_PREVIEW_DETAILS, false),
            chatAvatarSizeDp = prefs.getFloat(KEY_CHAT_AVATAR_SIZE_DP, 72f).coerceIn(54f, 96f),
            chatAvatarTopOffsetDp = prefs.getFloat(KEY_CHAT_AVATAR_TOP_OFFSET_DP, 6f).coerceIn(0f, 28f),
            chatAvatarContentZoom = prefs.getFloat(KEY_CHAT_AVATAR_CONTENT_ZOOM, 1.0f).coerceIn(0.60f, 1.80f),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
        )
        _state.value = loaded
        initialized = true
        DynamicIslandController.setPersistentIdleEnabled(loaded.islandPersistentIdle)
        return loaded
    }

    fun update(context: Context, transform: (RingAppearanceConfig) -> RingAppearanceConfig) {
        val prev = _state.value
        val rawNext = transform(prev)
        val next = rawNext.copy(
            chatAvatarSizeDp = rawNext.chatAvatarSizeDp.coerceIn(54f, 96f),
            chatAvatarTopOffsetDp = rawNext.chatAvatarTopOffsetDp.coerceIn(0f, 28f),
            chatAvatarContentZoom = rawNext.chatAvatarContentZoom.coerceIn(0.60f, 1.80f),
        )
        _state.value = next
        persist(context.applicationContext, next)
        DynamicIslandController.setPersistentIdleEnabled(next.islandPersistentIdle)
        if (prev.chatAvatarContentZoom != next.chatAvatarContentZoom || prev.themeMode != next.themeMode) {
            dev.ringagent.app.widget.NexusAppWidgetProvider.requestRefresh(context.applicationContext)
        }
    }

    fun markOnboardingCompleted(context: Context, completed: Boolean = true) {
        update(context) { it.copy(onboardingCompleted = completed) }
    }

    /**
     * 安全导入相册图片到本地私有目录并立即应用为壁纸。
     * 先单次读取并按最大边 1920px 缩放，防止超大图 OOM，同时兼容 HEIC/WebP/PNG/JPG。
     */
    suspend fun importWallpaperFromUri(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        updateWallpaperFeedback("正在处理所选图片...", WallpaperFeedbackTone.PROGRESS)
        runCatching {
            val appCtx = context.applicationContext
            val bitmap = decodeUriSafely(appCtx, uri)
                ?: throw IllegalStateException("图片解码失败，请更换 JPG 或 PNG 图片重试")

            val dir = File(appCtx.filesDir, "wallpapers").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
            val version = System.currentTimeMillis()
            val targetFile = File(dir, "wallpaper_$version.jpg")
            FileOutputStream(targetFile).use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                if (!ok) throw IllegalStateException("壁纸写入失败")
            }
            bitmap.recycle()

            if (!targetFile.exists() || targetFile.length() <= 0L) {
                throw IllegalStateException("壁纸文件校验失败")
            }

            val path = targetFile.absolutePath
            update(appCtx) { cur ->
                cur.copy(
                    wallpaperPath = path,
                    wallpaperVersion = version,
                    // 首次从无壁纸切入有壁纸时自动设置清晰通透的默认参数，确保立竿见影
                    glassOpacity = if (!cur.hasWallpaper) 0.76f else cur.glassOpacity,
                    scrimAlpha = if (!cur.hasWallpaper) 0.14f else cur.scrimAlpha,
                )
            }
            updateWallpaperFeedback(
                "壁纸已应用（${targetFile.length() / 1024} KB）",
                WallpaperFeedbackTone.SUCCESS,
            )
            Log.i(TAG, "Wallpaper applied: $path (${targetFile.length()} bytes)")
            path
        }.onFailure { err ->
            Log.e(TAG, "Import wallpaper failed: ${err.message}", err)
            updateWallpaperFeedback(
                "壁纸设置失败：${err.message ?: "无法读取所选文件"}",
                WallpaperFeedbackTone.ERROR,
            )
        }
    }

    private fun decodeUriSafely(context: Context, uri: Uri): Bitmap? {
        // 优先使用 Android 9+ 原生 ImageDecoder（单次打开、自动处理方向和 HEIC）
        val decoded = runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width.coerceAtLeast(1)
                val h = info.size.height.coerceAtLeast(1)
                val maxEdge = maxOf(w, h)
                if (maxEdge > 1920) {
                    val scale = 1920f / maxEdge.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrNull()
        if (decoded != null) return decoded

        // 回退方案：先一次性读入字节再解码，避免重复 openInputStream 失败
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching null
            if (bytes.isEmpty()) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1920) sample *= 2
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull()
    }

    fun clearWallpaper(context: Context) {
        val appCtx = context.applicationContext
        val dir = File(appCtx.filesDir, "wallpapers")
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        update(appCtx) { it.copy(wallpaperPath = null, wallpaperVersion = System.currentTimeMillis()) }
        updateWallpaperFeedback("已恢复默认纯色背景", WallpaperFeedbackTone.SUCCESS)
    }

    private fun persist(context: Context, config: RingAppearanceConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_MODE, config.themeMode.name)
            .putString(KEY_WALLPAPER_PATH, config.wallpaperPath)
            .putLong(KEY_WALLPAPER_VER, config.wallpaperVersion)
            .putFloat(KEY_WALLPAPER_BLUR, config.wallpaperBlurDp)
            .putFloat(KEY_GLASS_OPACITY, config.glassOpacity)
            .putFloat(KEY_SCRIM_ALPHA, config.scrimAlpha)
            .putFloat(KEY_BORDER_GLOW, config.borderGlow)
            .putBoolean(KEY_ISLAND_PERSISTENT, config.islandPersistentIdle)
            .putFloat(KEY_ISLAND_TOP_OFFSET, config.islandTopOffsetDp)
            .putFloat(KEY_ISLAND_COMPACT_SCALE, config.islandCompactScale.coerceIn(0.75f, 1.25f))
            .putBoolean(KEY_ISLAND_PREFER_CUTOUT, config.islandPreferCutoutOverlay)
            .putBoolean(KEY_ISLAND_MSG_PREVIEW_DETAILS, config.islandMessagePreviewDetails)
            .putFloat(KEY_CHAT_AVATAR_SIZE_DP, config.chatAvatarSizeDp.coerceIn(54f, 96f))
            .putFloat(KEY_CHAT_AVATAR_TOP_OFFSET_DP, config.chatAvatarTopOffsetDp.coerceIn(0f, 28f))
            .putFloat(KEY_CHAT_AVATAR_CONTENT_ZOOM, config.chatAvatarContentZoom.coerceIn(0.60f, 1.80f))
            .putBoolean(KEY_ONBOARDING_DONE, config.onboardingCompleted)
            .apply()
    }
}
