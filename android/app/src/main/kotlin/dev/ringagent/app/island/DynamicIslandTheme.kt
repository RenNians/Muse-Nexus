// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ringagent.call.bouncyClick

/**
 * 灵动岛黑曜石果冻视觉令牌（纯黑深邃基底与摄像头挖孔自然融合，配极细顶部高光描边）。
 */
@Immutable
data class IslandSkinTokens(
    val backgroundBrush: Brush,
    val borderBrush: Brush,
    val innerSurface: Color,
    val secondaryButtonBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val shadowAlpha: Float,
)

object DynamicIslandTheme {

    fun obsidian(accent: Color, expanded: Boolean): IslandSkinTokens {
        return IslandSkinTokens(
            backgroundBrush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF050507),
                    Color(0xFF000000),
                ),
            ),
            borderBrush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (expanded) 0.19f else 0.13f),
                    accent.copy(alpha = if (expanded) 0.24f else 0.14f),
                ),
            ),
            innerSurface = Color.White.copy(alpha = 0.08f),
            secondaryButtonBg = Color.White.copy(alpha = 0.13f),
            textPrimary = Color(0xFFF5F7FA),
            textSecondary = Color(0xFF9EA6B8),
            shadowAlpha = if (expanded) 0.56f else 0.36f,
        )
    }
}

/**
 * 挖孔自适应紧凑胶囊横栏：
 * - 当启用居中挖孔双翼模式时，在左右两翼中间精准留出前摄挖孔间隙，避免图标或文字被摄像头遮挡；
 * - 在左侧/右侧/无挖孔或标准悬浮窗降级模式下，呈现紧凑精致的单排胶囊。
 */
@Composable
fun CutoutWingCompactBar(
    placement: IslandWindowPlacement,
    compactWidthDp: Float,
    leftContent: @Composable RowScope.() -> Unit,
    rightContent: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .width(compactWidthDp.dp)
            .height(placement.compactPillHeightDp.dp)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = leftContent,
        )
        if (placement.useCutoutSplitWings && placement.centerCutoutGapDp > 0f) {
            Spacer(modifier = Modifier.width(placement.centerCutoutGapDp.dp))
        } else {
            Spacer(modifier = Modifier.width(8.dp))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            content = rightContent,
        )
    }
}

/** 灵动岛紧凑态环形进度条（支持确定进度与不确定旋转加载态）。 */
@Composable
fun IslandCircularProgressRing(
    progress: Float?,
    accent: Color,
    size: Dp = 18.dp,
) {
    val infinite = rememberInfiniteTransition(label = "islandRing")
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ringSpin",
    )

    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = Color.White.copy(alpha = 0.16f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            style = stroke,
        )
        if (progress != null) {
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = (progress.coerceIn(0.06f, 1f) * 360f),
                useCenter = false,
                style = stroke,
            )
        } else {
            drawArc(
                color = accent,
                startAngle = spinAngle - 90f,
                sweepAngle = 110f,
                useCenter = false,
                style = stroke,
            )
        }
    }
}

/** 轻柔呼吸状态圆点（用于云端思考、在线状态与待确认脉冲）。 */
@Composable
fun IslandPulsingDot(
    color: Color,
    size: Dp = 7.dp,
) {
    val infinite = rememberInfiniteTransition(label = "islandPulse")
    val alpha by infinite.animateFloat(
        initialValue = 0.42f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha)),
    )
}

@Composable
fun IslandClosePill(
    tokens: IslandSkinTokens,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(tokens.secondaryButtonBg)
            .bouncyClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "关闭",
            tint = tokens.textSecondary,
            modifier = Modifier.size(13.dp),
        )
    }
}
