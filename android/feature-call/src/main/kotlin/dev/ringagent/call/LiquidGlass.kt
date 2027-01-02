package dev.ringagent.call

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 全局主题基调（深色 / 浅色），两套基调均支持叠加自定义壁纸与克制毛玻璃参数。
 */
enum class RingThemeMode {
    DARK,
    LIGHT,
}

/**
 * 外观与灵动岛个性化配置。
 *
 * - `islandCompactScale`：收拢态灵动岛缩放倍率（0.75f..1.25f，默认 1.0f 紧凑贴孔）；
 * - `islandPreferCutoutOverlay`：开启无障碍盖层权限后优先使用挖孔融合模式（盖在状态栏上方且不挡左右下拉）；
 * - `islandMessagePreviewDetails`：后台收到新回复时是否在灵动岛展开正文摘要（默认关闭，保护公共场景隐私）；
 * - `islandTopOffsetDp`：顶部位置微调偏移（dp）；
 * - `chatAvatarSizeDp`：聊天顶栏悬浮 Muse 头像直径（54f..96f dp，默认 72f）；
 * - `chatAvatarTopOffsetDp`：聊天顶栏悬浮头像顶部高度偏移（0f..28f dp，默认 6f）；
 * - `chatAvatarContentZoom`：头像内部 3D 形象画面缩放倍率（0.60f..1.80f，1.0f 为默认完整上半身）。
 */
@Immutable
data class RingAppearanceConfig(
    val themeMode: RingThemeMode = RingThemeMode.LIGHT,
    val wallpaperPath: String? = null,
    val wallpaperVersion: Long = 0L,
    val wallpaperBlurDp: Float = 6f,
    val glassOpacity: Float = 0.78f,
    val scrimAlpha: Float = 0.16f,
    val borderGlow: Float = 0.16f,
    val islandPersistentIdle: Boolean = false,
    val islandTopOffsetDp: Float = 0f,
    val islandCompactScale: Float = 1.0f,
    val islandPreferCutoutOverlay: Boolean = true,
    val islandMessagePreviewDetails: Boolean = false,
    val chatAvatarSizeDp: Float = 72f,
    val chatAvatarTopOffsetDp: Float = 6f,
    val chatAvatarContentZoom: Float = 1.0f,
    val onboardingCompleted: Boolean = false,
) {
    val isDark: Boolean get() = themeMode == RingThemeMode.DARK
    val hasWallpaper: Boolean get() = !wallpaperPath.isNullOrBlank()
}

/**
 * Apple 原生应用风格的克制高雅色板：
 * - 浅色模式参考 iOS Settings / Messages（#F2F2F7 画布 + #FFFFFF 分组块 + #007AFF 系统蓝）；
 * - 深色模式参考 iOS Dark Mode（#000000 纯黑底 + #1C1C1E 分组块 + #0A84FF 系统蓝）。
 */
@Immutable
data class RingThemePalette(
    val isDark: Boolean,
    val canvas: Color,
    val canvasElevated: Color,
    val glassSurface: Color,
    val glassHighlight: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val divider: Color,
    val bubbleUserStart: Color,
    val bubbleUserEnd: Color,
    val bubbleUserText: Color,
    val bubbleAssistantBg: Color,
    val navBarBg: Color,
    val inputBg: Color,
    val accentPrimary: Color,
    val accentSky: Color,
    val accentEmerald: Color,
    val accentAmber: Color,
    val accentRose: Color,
    val accentRed: Color,
    val appearance: RingAppearanceConfig,
)

/**
 * 供全屏来电界面与深色灵动岛胶囊复用的语义常量。
 */
object LiquidColors {
    val CanvasDeep = Color(0xFF0B0C10)
    val CanvasElevated = Color(0xFF1C1C1E)
    val CanvasLight = Color(0xFFF2F2F7)
    val IslandBlack = Color(0xFF0A0A0C)

    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFF98989F)
    val TextMuted = Color(0xFF636366)

    val AccentSky = Color(0xFF0A84FF)
    val AccentBlue = Color(0xFF007AFF)
    val AccentIndigo = Color(0xFF5E5CE6)
    val AccentEmerald = Color(0xFF30D158)
    val AccentAmber = Color(0xFFFF9F0A)
    val AccentRose = Color(0xFFFF375F)
    val AccentRed = Color(0xFFFF453A)

    val GlassBase = Color(0xFF1C1C1E)
    val GlassBaseLight = Color(0xFFFFFFFF)
}

private fun appleDarkPalette(appearance: RingAppearanceConfig = RingAppearanceConfig(themeMode = RingThemeMode.DARK)): RingThemePalette =
    RingThemePalette(
        isDark = true,
        canvas = Color(0xFF000000),
        canvasElevated = Color(0xFF1C1C1E),
        glassSurface = Color(0xFF1C1C1E),
        glassHighlight = Color.White.copy(alpha = 0.04f),
        glassBorderTop = Color.White.copy(alpha = appearance.borderGlow.coerceIn(0.06f, 0.32f)),
        glassBorderBottom = Color.White.copy(alpha = 0.05f),
        textPrimary = Color(0xFFF5F5F7),
        textSecondary = Color(0xFF98989F),
        textMuted = Color(0xFF636366),
        divider = Color(0xFF38383A).copy(alpha = 0.72f),
        bubbleUserStart = Color(0xFF0A84FF),
        bubbleUserEnd = Color(0xFF0A84FF),
        bubbleUserText = Color.White,
        bubbleAssistantBg = Color(0xFF1C1C1E),
        navBarBg = Color(0xFF141416),
        inputBg = Color(0xFF1C1C1E),
        accentPrimary = Color(0xFF0A84FF),
        accentSky = Color(0xFF64D2FF),
        accentEmerald = Color(0xFF30D158),
        accentAmber = Color(0xFFFF9F0A),
        accentRose = Color(0xFFFF375F),
        accentRed = Color(0xFFFF453A),
        appearance = appearance,
    )

private fun appleLightPalette(appearance: RingAppearanceConfig): RingThemePalette =
    RingThemePalette(
        isDark = false,
        canvas = Color(0xFFF2F2F7),
        canvasElevated = Color(0xFFFFFFFF),
        glassSurface = Color(0xFFFFFFFF),
        glassHighlight = Color.White.copy(alpha = 0.35f),
        glassBorderTop = Color(0xFF000000).copy(alpha = (appearance.borderGlow * 0.42f).coerceIn(0.05f, 0.16f)),
        glassBorderBottom = Color(0xFF000000).copy(alpha = 0.05f),
        textPrimary = Color(0xFF1C1C1E),
        textSecondary = Color(0xFF6C6C70),
        textMuted = Color(0xFF8E8E93),
        divider = Color(0xFFC6C6C8).copy(alpha = 0.65f),
        bubbleUserStart = Color(0xFF007AFF),
        bubbleUserEnd = Color(0xFF007AFF),
        bubbleUserText = Color.White,
        bubbleAssistantBg = Color(0xFFFFFFFF),
        navBarBg = Color(0xFFF9F9FB),
        inputBg = Color(0xFFFFFFFF),
        accentPrimary = Color(0xFF007AFF),
        accentSky = Color(0xFF007AFF),
        accentEmerald = Color(0xFF34C759),
        accentAmber = Color(0xFFFF9500),
        accentRose = Color(0xFFFF2D55),
        accentRed = Color(0xFFFF3B30),
        appearance = appearance,
    )

val LocalRingTheme = staticCompositionLocalOf { appleLightPalette(RingAppearanceConfig()) }

/**
 * 全局外观宿主：提供平滑过渡的 Apple 风格深浅双色板与实时壁纸/毛玻璃参数。
 */
@Composable
fun ProvideRingTheme(
    appearance: RingAppearanceConfig,
    content: @Composable () -> Unit,
) {
    val target = remember(appearance) {
        if (appearance.isDark) appleDarkPalette(appearance) else appleLightPalette(appearance)
    }
    val animSpec = tween<Color>(durationMillis = 240, easing = FastOutSlowInEasing)

    val canvas by animateColorAsState(target.canvas, animSpec, label = "t_canvas")
    val canvasElevated by animateColorAsState(target.canvasElevated, animSpec, label = "t_elev")
    val glassSurface by animateColorAsState(target.glassSurface, animSpec, label = "t_glass")
    val textPrimary by animateColorAsState(target.textPrimary, animSpec, label = "t_tp")
    val textSecondary by animateColorAsState(target.textSecondary, animSpec, label = "t_ts")
    val textMuted by animateColorAsState(target.textMuted, animSpec, label = "t_tm")
    val assistantBg by animateColorAsState(target.bubbleAssistantBg, animSpec, label = "t_abg")
    val navBarBg by animateColorAsState(target.navBarBg, animSpec, label = "t_nav")
    val inputBg by animateColorAsState(target.inputBg, animSpec, label = "t_inp")

    val animated = target.copy(
        canvas = canvas,
        canvasElevated = canvasElevated,
        glassSurface = glassSurface,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        textMuted = textMuted,
        bubbleAssistantBg = assistantBg,
        navBarBg = navBarBg,
        inputBg = inputBg,
    )

    CompositionLocalProvider(LocalRingTheme provides animated) {
        content()
    }
}

/**
 * 克制的弹性按压反馈（0.975 临界微缩，干净利落不发飘）。
 */
fun Modifier.bouncyClick(
    enabled: Boolean = true,
    scaleDown: Float = 0.975f,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(
            dampingRatio = 0.85f,
            stiffness = 520f,
        ),
        label = "tapScale",
    )
    this
        .scale(scale)
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
}

/**
 * 异步加载本地自定义壁纸的共享 Composable，支持 [wallpaperVersion] 变更后立即刷新。
 */
@Composable
fun rememberWallpaperBitmap(path: String?, version: Long): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path, key2 = version) {
        value = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(path)
                    if (!file.exists() || file.length() <= 0L) return@runCatching null
                    BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    return bitmap
}

/**
 * 全局克制背景层：
 * - 未设壁纸时采用纯净高雅的 Apple 级单色画布（无花哨霓虹光球）；
 * - 设置壁纸后全屏铺满壁纸，叠加实时高斯模糊（Android 12+）与细腻可读性遮罩。
 */
@Composable
fun LiquidGlassBackground(
    modifier: Modifier = Modifier,
    warmAccent: Boolean = false,
    forceDark: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val theme = LocalRingTheme.current
    val isDark = forceDark || theme.isDark
    val appearance = theme.appearance

    val wallpaperBitmap = if (forceDark) {
        null
    } else {
        rememberWallpaperBitmap(appearance.wallpaperPath, appearance.wallpaperVersion)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                if (forceDark) {
                    if (warmAccent) Color(0xFF151010) else LiquidColors.CanvasDeep
                } else {
                    theme.canvas
                }
            ),
    ) {
        if (wallpaperBitmap != null) {
            val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && appearance.wallpaperBlurDp > 0.5f) {
                Modifier.blur(appearance.wallpaperBlurDp.dp)
            } else {
                Modifier
            }
            Image(
                bitmap = wallpaperBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurModifier),
            )
            // 克制遮罩：既保留清晰壁纸质感，又确保深浅主题下文字清晰可读
            val scrimColor = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F7)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = appearance.scrimAlpha.coerceIn(0f, 0.70f))),
            )
        } else if (forceDark) {
            // 全屏来电页保留低调沉稳的微渐变底色
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (warmAccent) {
                                listOf(Color(0xFF1E1412), Color(0xFF0D0B0C))
                            } else {
                                listOf(Color(0xFF111622), Color(0xFF080A0F))
                            }
                        )
                    ),
            )
        }
        content()
    }
}

/**
 * 克制小圆角分组表面容器（默认 12.dp，像 iOS 设置与 Apple 原生应用卡片）。
 * - 未设壁纸时呈现干净利落的实体分组卡片；
 * - 设置壁纸后自动切换为可调透明度的精致毛玻璃表面，清晰透出壁纸纹理。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    tintColor: Color? = null,
    borderAlpha: Float? = null,
    opacityOverride: Float? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val theme = LocalRingTheme.current
    val appearance = theme.appearance
    val effectiveTint = tintColor ?: theme.glassSurface
    val effectiveOpacity = when {
        opacityOverride != null -> opacityOverride
        appearance.hasWallpaper -> appearance.glassOpacity.coerceIn(0.28f, 0.94f)
        else -> 1f
    }
    val borderColor = if (borderAlpha != null) {
        Color.White.copy(alpha = borderAlpha)
    } else if (appearance.hasWallpaper) {
        theme.glassBorderTop
    } else {
        theme.divider.copy(alpha = if (theme.isDark) 0.45f else 0.55f)
    }

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(effectiveTint.copy(alpha = effectiveOpacity))
            .border(width = 0.6.dp, color = borderColor, shape = shape),
        content = content,
    )
}

/**
 * 紧凑型状态胶囊（细边框、小尺寸）。
 */
@Composable
fun LiquidStatusPill(
    text: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(theme.glassSurface.copy(alpha = if (theme.appearance.hasWallpaper) 0.72f else 0.95f))
            .border(0.6.dp, theme.divider, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = text,
            color = theme.textPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 全屏通话圆形控制按钮（iOS Phone 风格）。
 */
@Composable
fun LiquidCircleAction(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 64.dp,
    activeBg: Color = Color.White,
    activeIconTint: Color = LiquidColors.CanvasDeep,
    inactiveBg: Color = Color.White.copy(alpha = 0.14f),
    inactiveIconTint: Color = LiquidColors.TextPrimary,
    onClick: () -> Unit,
) {
    val bgColor = when {
        !enabled -> Color.White.copy(alpha = 0.06f)
        active -> activeBg
        else -> inactiveBg
    }
    val iconTint = when {
        !enabled -> LiquidColors.TextMuted
        active -> activeIconTint
        else -> inactiveIconTint
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.bouncyClick(enabled = enabled, scaleDown = 0.94f, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(size * 0.42f),
            )
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = label,
            color = if (enabled) LiquidColors.TextPrimary.copy(alpha = 0.9f) else LiquidColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 实时多柱语音波形指示器（通话界面与灵动岛共用）。
 */
@Composable
fun LiveAudioWaveform(
    level: Float,
    speaking: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = LiquidColors.AccentEmerald,
    barCount: Int = 4,
    barWidth: Dp = 2.5.dp,
    minBarHeight: Dp = 4.dp,
    maxBarHeight: Dp = 14.dp,
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val energy = when {
        speaking -> maxOf(level, 0.56f)
        level > 0.05f -> level
        else -> 0.14f
    }.coerceIn(0.1f, 1f)

    Row(
        modifier = modifier.height(maxBarHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
    ) {
        for (i in 0 until barCount) {
            val weight = if (i == 0 || i == barCount - 1) 0.65f else 1.0f
            val waveOsc = ((kotlin.math.sin(phase + i * 1.25f) + 1f) * 0.5f)
            val fraction = (0.24f + energy * weight * (0.42f + 0.58f * waveOsc)).coerceIn(0.20f, 1f)
            val targetHeight = minBarHeight + (maxBarHeight - minBarHeight) * fraction
            val animatedHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = spring(stiffness = 620f, dampingRatio = 0.80f),
                label = "bar_$i",
            )
            Box(
                modifier = Modifier
                    .width(barWidth)
                    .height(animatedHeight)
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
    }
}

/** 格式化通话时长（MM:SS）。 */
fun formatCallDuration(elapsedMs: Long): String {
    val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format("%02d:%02d", mins, secs)
}
