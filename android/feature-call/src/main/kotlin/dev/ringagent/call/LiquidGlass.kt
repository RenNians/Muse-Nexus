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
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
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
 * 灵响全局主题基调（深色曜石 / 浅色晨雾），两套基调均支持叠加自定义壁纸与毛玻璃调教。
 */
enum class RingThemeMode {
    DARK,
    LIGHT,
}

/**
 * 外观与灵动岛个性化参数配置（实时驱动全应用视觉与悬浮岛偏移）。
 */
@Immutable
data class RingAppearanceConfig(
    val themeMode: RingThemeMode = RingThemeMode.DARK,
    val wallpaperPath: String? = null,
    val wallpaperBlurDp: Float = 10f,
    val glassOpacity: Float = 0.66f,
    val scrimAlpha: Float = 0.34f,
    val borderGlow: Float = 0.26f,
    val islandPersistentIdle: Boolean = false,
    val islandTopOffsetDp: Float = 10f,
    val onboardingCompleted: Boolean = false,
) {
    val isDark: Boolean get() = themeMode == RingThemeMode.DARK
    val hasWallpaper: Boolean get() = !wallpaperPath.isNullOrBlank()
}

/**
 * 动态主题色板（随深浅模式平滑渐变）。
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
 * 保留静态色值常量供全屏来电、深色灵动岛胶囊及工具模块使用。
 */
object LiquidColors {
    val CanvasDeep = Color(0xFF060911)
    val CanvasElevated = Color(0xFF0C1220)
    val CanvasLight = Color(0xFFF2F5FA)
    val IslandBlack = Color(0xFF05070B)

    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    val AccentSky = Color(0xFF38BDF8)
    val AccentBlue = Color(0xFF3B82F6)
    val AccentIndigo = Color(0xFF6366F1)
    val AccentEmerald = Color(0xFF34D399)
    val AccentAmber = Color(0xFFFBBF24)
    val AccentRose = Color(0xFFFB7185)
    val AccentRed = Color(0xFFEF4444)

    val GlassBase = Color(0xFF121A2B)
    val GlassBaseLight = Color(0xFFFFFFFF)
}

private fun defaultDarkPalette(appearance: RingAppearanceConfig = RingAppearanceConfig()): RingThemePalette =
    RingThemePalette(
        isDark = true,
        canvas = Color(0xFF070B14),
        canvasElevated = Color(0xFF0F172A),
        glassSurface = Color(0xFF131C2E),
        glassHighlight = Color.White.copy(alpha = 0.12f),
        glassBorderTop = Color.White.copy(alpha = appearance.borderGlow.coerceIn(0.08f, 0.55f)),
        glassBorderBottom = Color.White.copy(alpha = 0.06f),
        textPrimary = Color(0xFFF8FAFC),
        textSecondary = Color(0xFFA3B3C9),
        textMuted = Color(0xFF6E7F99),
        divider = Color.White.copy(alpha = 0.09f),
        bubbleUserStart = Color(0xFF4F46E5),
        bubbleUserEnd = Color(0xFF2563EB),
        bubbleUserText = Color.White,
        bubbleAssistantBg = Color(0xFF172236),
        navBarBg = Color(0xFF0D1424),
        inputBg = Color(0xFF121B2D),
        accentPrimary = Color(0xFF4F8CFF),
        accentSky = Color(0xFF38BDF8),
        accentEmerald = Color(0xFF34D399),
        accentAmber = Color(0xFFFBBF24),
        accentRose = Color(0xFFFB7185),
        accentRed = Color(0xFFEF4444),
        appearance = appearance,
    )

private fun defaultLightPalette(appearance: RingAppearanceConfig): RingThemePalette =
    RingThemePalette(
        isDark = false,
        canvas = Color(0xFFEEF3FA),
        canvasElevated = Color(0xFFFFFFFF),
        glassSurface = Color(0xFFFFFFFF),
        glassHighlight = Color.White.copy(alpha = 0.65f),
        glassBorderTop = Color.White.copy(alpha = (appearance.borderGlow + 0.42f).coerceIn(0.45f, 0.92f)),
        glassBorderBottom = Color(0xFFCBD5E1).copy(alpha = 0.48f),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF475569),
        textMuted = Color(0xFF7B8AA0),
        divider = Color(0xFF0F172A).copy(alpha = 0.08f),
        bubbleUserStart = Color(0xFF3B82F6),
        bubbleUserEnd = Color(0xFF6366F1),
        bubbleUserText = Color.White,
        bubbleAssistantBg = Color(0xFFFFFFFF),
        navBarBg = Color(0xFFF8FAFC),
        inputBg = Color(0xFFFFFFFF),
        accentPrimary = Color(0xFF2563EB),
        accentSky = Color(0xFF0284C7),
        accentEmerald = Color(0xFF059669),
        accentAmber = Color(0xFFD97706),
        accentRose = Color(0xFFE11D48),
        accentRed = Color(0xFFDC2626),
        appearance = appearance,
    )

val LocalRingTheme = staticCompositionLocalOf { defaultDarkPalette() }

/**
 * 灵响全局外观宿主：为子树提供实时过渡的深浅主题色板与毛玻璃参数。
 */
@Composable
fun ProvideRingTheme(
    appearance: RingAppearanceConfig,
    content: @Composable () -> Unit,
) {
    val target = remember(appearance) {
        if (appearance.isDark) defaultDarkPalette(appearance) else defaultLightPalette(appearance)
    }
    val animSpec = tween<Color>(durationMillis = 320, easing = FastOutSlowInEasing)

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
 * 弹性按压修饰符：按下轻微缩小至 0.965 并以 Q 弹弹簧回弹，让全应用交互更有触感。
 */
fun Modifier.bouncyClick(
    enabled: Boolean = true,
    scaleDown: Float = 0.965f,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "bouncyScale",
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
 * 全局动态背景：支持深色极光、浅色晨雾极光，以及用户自定义相册壁纸（含实时高斯模糊与蒙层调节）。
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

    // 异步从本地文件解码自定义壁纸，避免主线程卡顿
    val wallpaperBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = appearance.wallpaperPath, key2 = forceDark) {
        value = if (forceDark || appearance.wallpaperPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(appearance.wallpaperPath)
                    if (!file.exists()) return@runCatching null
                    BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    val transition = rememberInfiniteTransition(label = "aurora")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "auroraDrift",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isDark) LiquidColors.CanvasDeep else theme.canvas),
    ) {
        if (wallpaperBitmap != null) {
            // 自定义壁纸层：Android 12+ 支持原生实时高斯模糊，低版本退化为柔和蒙层保持流畅
            val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && appearance.wallpaperBlurDp > 0.5f) {
                Modifier.blur(appearance.wallpaperBlurDp.dp)
            } else {
                Modifier
            }
            Image(
                bitmap = wallpaperBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurModifier),
            )
            // 自适应可读性蒙层：深色压暗、浅色提亮雾化，保证上层气泡与文字永远清晰
            val scrimColor = if (isDark) Color(0xFF060912) else Color(0xFFF5F8FF)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor.copy(alpha = appearance.scrimAlpha.coerceIn(0.05f, 0.78f))),
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val primaryAlpha = if (isDark) 0.24f else 0.16f
                val secondaryAlpha = if (isDark) 0.18f else 0.14f
                val bottomAlpha = if (isDark) 0.16f else 0.12f

                // 顶部极光主光晕（随呼吸缓慢漂移）
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (warmAccent) LiquidColors.AccentAmber else LiquidColors.AccentBlue).copy(alpha = primaryAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(w * (0.20f + 0.15f * drift), h * 0.12f),
                        radius = w * 0.82f,
                    ),
                    radius = w * 0.82f,
                    center = Offset(w * (0.20f + 0.15f * drift), h * 0.12f),
                )

                // 右中青色折射光晕
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            (if (warmAccent) LiquidColors.AccentRose else LiquidColors.AccentSky).copy(alpha = secondaryAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(w * (0.86f - 0.12f * drift), h * 0.34f),
                        radius = w * 0.74f,
                    ),
                    radius = w * 0.74f,
                    center = Offset(w * (0.86f - 0.12f * drift), h * 0.34f),
                )

                // 底部靛蓝深层衬光
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            LiquidColors.AccentIndigo.copy(alpha = bottomAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(w * 0.45f, h * 0.88f),
                        radius = w * 0.88f,
                    ),
                    radius = w * 0.88f,
                    center = Offset(w * 0.45f, h * 0.88f),
                )
            }
        }
        content()
    }
}

/**
 * 灵响液态毛玻璃卡片：自动跟随深色/浅色主题与用户自定义的毛玻璃透明度、描边高光参数。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tintColor: Color? = null,
    borderAlpha: Float? = null,
    opacityOverride: Float? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val theme = LocalRingTheme.current
    val appearance = theme.appearance
    val effectiveTint = tintColor ?: theme.glassSurface
    val effectiveOpacity = (opacityOverride ?: appearance.glassOpacity).coerceIn(0.18f, 0.94f)
    val effectiveTopBorder = if (borderAlpha != null) {
        Color.White.copy(alpha = borderAlpha)
    } else {
        theme.glassBorderTop
    }

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(effectiveTint.copy(alpha = effectiveOpacity))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        theme.glassHighlight,
                        Color.Transparent,
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        effectiveTopBorder,
                        theme.glassBorderBottom,
                    )
                ),
                shape = shape,
            ),
        content = content,
    )
}

/**
 * 紧凑型毛玻璃状态胶囊（带发光状态点，自动适配深浅主题）。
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
            .background(theme.glassSurface.copy(alpha = if (theme.isDark) 0.52f else 0.72f))
            .border(1.dp, theme.glassBorderTop, CircleShape)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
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
 * 仿 iOS 圆形毛玻璃通话控制按钮（带弹簧按压缩放反馈）。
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
    inactiveBg: Color = Color.White.copy(alpha = 0.13f),
    inactiveIconTint: Color = LiquidColors.TextPrimary,
    onClick: () -> Unit,
) {
    val bgColor = when {
        !enabled -> Color.White.copy(alpha = 0.05f)
        active -> activeBg
        else -> inactiveBg
    }
    val iconTint = when {
        !enabled -> LiquidColors.TextMuted
        active -> activeIconTint
        else -> inactiveIconTint
    }
    val borderColor = when {
        !enabled -> Color.White.copy(alpha = 0.06f)
        active -> activeBg.copy(alpha = 0.65f)
        else -> Color.White.copy(alpha = 0.22f)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.bouncyClick(enabled = enabled, scaleDown = 0.92f, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .border(1.dp, borderColor, CircleShape),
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
 * 实时 5 柱语音波形指示器（通话全屏界面与顶部灵动岛胶囊共用）。
 */
@Composable
fun LiveAudioWaveform(
    level: Float,
    speaking: Boolean,
    modifier: Modifier = Modifier,
    barColor: Color = LiquidColors.AccentSky,
    barCount: Int = 5,
    barWidth: Dp = 3.5.dp,
    minBarHeight: Dp = 5.dp,
    maxBarHeight: Dp = 22.dp,
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val energy = when {
        speaking -> maxOf(level, 0.58f)
        level > 0.05f -> level
        else -> 0.14f
    }.coerceIn(0.1f, 1f)

    Row(
        modifier = modifier.height(maxBarHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (i in 0 until barCount) {
            val weight = when (i) {
                0, barCount - 1 -> 0.55f
                1, barCount - 2 -> 0.85f
                else -> 1.0f
            }
            val waveOsc = ((kotlin.math.sin(phase + i * 1.15f) + 1f) * 0.5f)
            val fraction = (0.22f + energy * weight * (0.45f + 0.55f * waveOsc)).coerceIn(0.18f, 1f)
            val targetHeight = minBarHeight + (maxBarHeight - minBarHeight) * fraction
            val animatedHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = spring(stiffness = 650f, dampingRatio = 0.72f),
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
