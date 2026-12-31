package dev.ringagent.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dev.ringagent.call.RingAppearanceConfig
import dev.ringagent.call.RingThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 外观、自定义壁纸、毛玻璃参数与灵动岛偏好持久化中心。
 *
 * 任何设置页滑块调整都会立刻同步至 [state]，让主界面、设置预览卡与顶层悬浮灵动岛零延迟联动。
 */
object AppearanceStore {

    private const val PREFS_NAME = "ringagent_appearance_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_WALLPAPER_PATH = "wallpaper_path"
    private const val KEY_WALLPAPER_BLUR = "wallpaper_blur_dp"
    private const val KEY_GLASS_OPACITY = "glass_opacity"
    private const val KEY_SCRIM_ALPHA = "scrim_alpha"
    private const val KEY_BORDER_GLOW = "border_glow"
    private const val KEY_ISLAND_PERSISTENT = "island_persistent_idle"
    private const val KEY_ISLAND_TOP_OFFSET = "island_top_offset_dp"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"

    private val _state = MutableStateFlow(RingAppearanceConfig())
    val state: StateFlow<RingAppearanceConfig> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context): RingAppearanceConfig {
        if (initialized) return _state.value
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPath = prefs.getString(KEY_WALLPAPER_PATH, null)?.takeIf { File(it).exists() }
        val mode = when (prefs.getString(KEY_THEME_MODE, RingThemeMode.DARK.name)) {
            RingThemeMode.LIGHT.name -> RingThemeMode.LIGHT
            else -> RingThemeMode.DARK
        }
        val loaded = RingAppearanceConfig(
            themeMode = mode,
            wallpaperPath = savedPath,
            wallpaperBlurDp = prefs.getFloat(KEY_WALLPAPER_BLUR, 10f).coerceIn(0f, 28f),
            glassOpacity = prefs.getFloat(KEY_GLASS_OPACITY, 0.66f).coerceIn(0.20f, 0.92f),
            scrimAlpha = prefs.getFloat(KEY_SCRIM_ALPHA, 0.34f).coerceIn(0.05f, 0.72f),
            borderGlow = prefs.getFloat(KEY_BORDER_GLOW, 0.26f).coerceIn(0.08f, 0.55f),
            islandPersistentIdle = prefs.getBoolean(KEY_ISLAND_PERSISTENT, false),
            islandTopOffsetDp = prefs.getFloat(KEY_ISLAND_TOP_OFFSET, 10f).coerceIn(4f, 72f),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
        )
        _state.value = loaded
        initialized = true
        DynamicIslandController.setPersistentIdleEnabled(loaded.islandPersistentIdle)
        return loaded
    }

    fun update(context: Context, transform: (RingAppearanceConfig) -> RingAppearanceConfig) {
        val next = transform(_state.value)
        _state.value = next
        persist(context.applicationContext, next)
        DynamicIslandController.setPersistentIdleEnabled(next.islandPersistentIdle)
    }

    fun markOnboardingCompleted(context: Context, completed: Boolean = true) {
        update(context) { it.copy(onboardingCompleted = completed) }
    }

    /**
     * 将用户从系统相册挑选的壁纸安全采样压缩后拷贝到应用私有目录，防止权限失效或大图 OOM。
     */
    suspend fun importWallpaperFromUri(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val appCtx = context.applicationContext
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            } ?: throw IllegalStateException("无法读取所选壁纸")

            // 将长边控制在 1920px 以内，既保证 1.5K/2K 屏清晰度又大幅节省内存
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1920) {
                sample *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = appCtx.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            } ?: throw IllegalStateException("图片解码失败")

            // 每次保存使用新时间戳文件名，确保 Compose produceState 立即刷新预览
            val dir = File(appCtx.filesDir, "wallpapers").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
            val targetFile = File(dir, "wallpaper_${System.currentTimeMillis()}.jpg")
            FileOutputStream(targetFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            bitmap.recycle()

            val path = targetFile.absolutePath
            update(appCtx) { it.copy(wallpaperPath = path) }
            path
        }
    }

    fun clearWallpaper(context: Context) {
        val appCtx = context.applicationContext
        val dir = File(appCtx.filesDir, "wallpapers")
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        update(appCtx) { it.copy(wallpaperPath = null) }
    }

    private fun persist(context: Context, config: RingAppearanceConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_MODE, config.themeMode.name)
            .putString(KEY_WALLPAPER_PATH, config.wallpaperPath)
            .putFloat(KEY_WALLPAPER_BLUR, config.wallpaperBlurDp)
            .putFloat(KEY_GLASS_OPACITY, config.glassOpacity)
            .putFloat(KEY_SCRIM_ALPHA, config.scrimAlpha)
            .putFloat(KEY_BORDER_GLOW, config.borderGlow)
            .putBoolean(KEY_ISLAND_PERSISTENT, config.islandPersistentIdle)
            .putFloat(KEY_ISLAND_TOP_OFFSET, config.islandTopOffsetDp)
            .putBoolean(KEY_ONBOARDING_DONE, config.onboardingCompleted)
            .apply()
    }
}
