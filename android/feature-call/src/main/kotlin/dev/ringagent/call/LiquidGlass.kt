package dev.ringagent.call

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 灵响 iOS Liquid Glass 液态玻璃设计系统（深邃曜石底色 + 柔和极光光晕 + 高光折射玻璃边）。
 */
object LiquidColors {
    val CanvasDeep = Color(0xFF060911)
    val CanvasElevated = Color(0xFF0C1220)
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
}

/**
 * 全局深色液态玻璃极光背景，为上层半透明毛玻璃卡片提供通透层次感。
 */
@Composable
fun LiquidGlassBackground(
    modifier: Modifier = Modifier,
    warmAccent: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "aurora")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "auroraDrift",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LiquidColors.CanvasDeep),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // 顶部极光主光晕（随呼吸缓慢漂移）
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        (if (warmAccent) LiquidColors.AccentAmber else LiquidColors.AccentBlue).copy(alpha = 0.24f),
                        Color.Transparent,
                    ),
                    center = Offset(w * (0.22f + 0.14f * drift), h * 0.14f),
                    radius = w * 0.78f,
                ),
                radius = w * 0.78f,
                center = Offset(w * (0.22f + 0.14f * drift), h * 0.14f),
            )

            // 右中青色折射光晕
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        (if (warmAccent) LiquidColors.AccentRose else LiquidColors.AccentSky).copy(alpha = 0.18f),
                        Color.Transparent,
                    ),
                    center = Offset(w * (0.86f - 0.10f * drift), h * 0.34f),
                    radius = w * 0.70f,
                ),
                radius = w * 0.70f,
                center = Offset(w * (0.86f - 0.10f * drift), h * 0.34f),
            )

            // 底部靛蓝深层衬光
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        LiquidColors.AccentIndigo.copy(alpha = 0.16f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.45f, h * 0.88f),
                    radius = w * 0.85f,
                ),
                radius = w * 0.85f,
                center = Offset(w * 0.45f, h * 0.88f),
            )
        }
        content()
    }
}

/**
 * iOS Liquid Glass 磨砂液态玻璃卡片：顶部高光描边 + 细腻半透明层级填充。
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    tintColor: Color = LiquidColors.GlassBase,
    borderAlpha: Float = 0.24f,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(tintColor.copy(alpha = 0.62f))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.03f),
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = borderAlpha),
                        Color.White.copy(alpha = 0.05f),
                    )
                ),
                shape = shape,
            ),
        content = content,
    )
}

/**
 * 紧凑型毛玻璃状态胶囊（带发光状态点）。
 */
@Composable
fun LiquidStatusPill(
    text: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = text,
            color = LiquidColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 仿 iOS 圆形毛玻璃通话控制按钮（圆形图标容器 + 底部轻量文字）。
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
        modifier = Modifier.clickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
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

    // 当 AI 正在回复或麦克风收到有效音量时，抬升基础能量使波形灵动跳动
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
