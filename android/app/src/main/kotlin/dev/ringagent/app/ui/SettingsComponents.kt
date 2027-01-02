// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick

/**
 * 设置中心通用原子 UI 控件与主题色彩令牌（供设置主页与各独立二级子页共享）。
 */
@Composable
internal fun SettingsGroupTitle(text: String) {
    val theme = LocalRingTheme.current
    Text(
        text = text,
        color = theme.textMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
internal fun SettingsMenuRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    trailing: String,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Apple Settings 经典 28dp 小圆角实色图标徽章
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
        Text(
            text = title,
            color = theme.textPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing.isNotBlank()) {
            Text(
                text = trailing,
                color = theme.textMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = theme.textMuted.copy(alpha = 0.7f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun SettingsDivider() {
    val theme = LocalRingTheme.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 54.dp)
            .height(0.5.dp)
            .background(theme.divider),
    )
}

@Composable
internal fun ThemeChoiceTile(
    icon: ImageVector,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) theme.accentPrimary.copy(alpha = if (theme.isDark) 0.22f else 0.12f)
                else theme.divider.copy(alpha = 0.35f)
            )
            .border(
                width = if (selected) 1.2.dp else 0.6.dp,
                color = if (selected) theme.accentPrimary else theme.divider,
                shape = shape,
            )
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) theme.accentPrimary else theme.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            color = theme.textPrimary,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun ModeSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) theme.canvasElevated else Color.Transparent)
            .bouncyClick(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) theme.textPrimary else theme.textSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
internal fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val theme = LocalRingTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = theme.textSecondary, fontSize = 12.5.sp)
            Text(valueText, color = theme.accentPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = theme.accentPrimary,
                activeTrackColor = theme.accentPrimary,
                inactiveTrackColor = theme.divider,
            ),
        )
    }
}

@Composable
internal fun RingSwitchColors(): androidx.compose.material3.SwitchColors {
    val theme = LocalRingTheme.current
    return SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = theme.accentEmerald,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = Color.White,
        uncheckedTrackColor = if (theme.isDark) Color(0xFF39393D) else Color(0xFFD1D1D6),
        uncheckedBorderColor = Color.Transparent,
        disabledCheckedThumbColor = Color.White.copy(alpha = 0.7f),
        disabledCheckedTrackColor = theme.accentEmerald.copy(alpha = 0.35f),
        disabledUncheckedThumbColor = Color.White.copy(alpha = 0.7f),
        disabledUncheckedTrackColor = if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA),
        disabledUncheckedBorderColor = Color.Transparent,
    )
}

@Composable
internal fun RingPrimaryButtonColors() = ButtonDefaults.buttonColors(
    containerColor = LocalRingTheme.current.accentPrimary,
    contentColor = Color.White,
    disabledContainerColor = LocalRingTheme.current.divider.copy(alpha = 0.55f),
    disabledContentColor = LocalRingTheme.current.textMuted,
)

@Composable
internal fun RingOutlinedButtonBorder(): BorderStroke = BorderStroke(
    width = 0.8.dp,
    color = if (LocalRingTheme.current.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
)

@Composable
internal fun OutlinedButtonDefaultsColor() = ButtonDefaults.outlinedButtonColors(
    contentColor = LocalRingTheme.current.textPrimary,
    disabledContentColor = LocalRingTheme.current.textMuted,
)

@Composable
internal fun RingTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LocalRingTheme.current.textPrimary,
    unfocusedTextColor = LocalRingTheme.current.textPrimary,
    focusedBorderColor = LocalRingTheme.current.accentPrimary,
    unfocusedBorderColor = if (LocalRingTheme.current.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
    focusedLabelColor = LocalRingTheme.current.accentPrimary,
    unfocusedLabelColor = LocalRingTheme.current.textSecondary,
    cursorColor = LocalRingTheme.current.accentPrimary,
)
