package dev.ringagent.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick

/**
 * 首次启动 / 可重复打开的 4 步交互式设置引导：
 * 1. 选主题与壁纸 -> 2. 绑定云端真·念念 -> 3. 权限清单 -> 4. 亲手点一下灵动岛 2.0。
 */
@Composable
fun OnboardingFlow(
    ui: RingAppUiState,
    actions: RingAppActions,
    onFinish: () -> Unit,
) {
    val theme = LocalRingTheme.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val totalSteps = 4
    val progress by animateFloatAsState(
        targetValue = (step + 1f) / totalSteps.toFloat(),
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "obProgress",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        // 顶部步骤条与跳过按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "灵响引导 · ${step + 1} / $totalSteps",
                color = theme.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "跳过直接进主页",
                color = theme.accentPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .bouncyClick(onClick = onFinish)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(theme.divider),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(LiquidColors.AccentBlue, LiquidColors.AccentSky))),
            )
        }

        Spacer(Modifier.height(18.dp))

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = targetState > initialState
                val enter = slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { if (forward) it / 3 else -it / 3 } + fadeIn(tween(220))
                val exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(160))
                enter togetherWith exit
            },
            label = "obStep",
            modifier = Modifier.weight(1f),
        ) { currentStep ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (currentStep) {
                    0 -> StepWelcomeAndTheme(ui, actions)
                    1 -> StepConnectBrain(ui, actions)
                    2 -> StepPermissions(ui, actions)
                    else -> StepTryDynamicIsland(ui, actions)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 底部上一步 / 下一步按钮栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (step > 0) {
                OutlinedButton(
                    onClick = { step -= 1 },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.height(50.dp),
                ) {
                    Text("上一步", color = theme.textPrimary, fontSize = 14.sp)
                }
            }
            Button(
                onClick = {
                    if (step < totalSteps - 1) step += 1 else onFinish()
                },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
            ) {
                Text(
                    text = if (step < totalSteps - 1) "下一步" else "进入灵响对话",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun StepWelcomeAndTheme(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky))),
        contentAlignment = Alignment.Center,
    ) {
        Text("念", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
    Text("欢迎来到灵响 RingAgent", color = theme.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "先挑一套顺眼的外观吧。你可以选择深色或浅色基调，也可以随时换上自己喜欢的相册壁纸并调教毛玻璃质感。",
        color = theme.textSecondary,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OnboardingThemeChip(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色曜石",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
                OnboardingThemeChip(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色晨雾",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换相册壁纸" else "挑一张自定义壁纸", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(onClick = actions.onClearWallpaper, shape = RoundedCornerShape(14.dp)) {
                        Text("恢复默认", color = theme.textPrimary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepConnectBrain(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val museUi = ui.museUi

    Text("连接云端真·念念", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "灵响不会在本地冒充你的 AI。完成一次官方蓝牙配对后，语音通话和文字消息都会直连云端真·念念。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (museUi.isPaired) "检测到你已经完成配对（${museUi.pairedNodeId.take(10)}），可以直接点下一步！" else "如果还没配对，在这里粘贴 mgst_ Token 并开启蓝牙配对：",
                color = if (museUi.isPaired) theme.accentEmerald else theme.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!museUi.isPaired) {
                OutlinedTextField(
                    value = ui.museSdkTokenInput,
                    onValueChange = actions.onMuseSdkTokenInputChange,
                    label = { Text("官方 SDK Token（mgst_...）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = theme.textPrimary,
                        unfocusedTextColor = theme.textPrimary,
                        focusedBorderColor = theme.accentPrimary,
                        unfocusedBorderColor = theme.glassBorderTop,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = actions.onSaveMuseSdkToken,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                    ) {
                        Text("保存 Token", fontSize = 13.sp)
                    }
                    Button(
                        onClick = { actions.onStartMuseBlePairing(false) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentIndigo),
                    ) {
                        Text("开启蓝牙配对", fontSize = 13.sp)
                    }
                }
            }
            if (museUi.pairingStatus.isNotBlank()) {
                Text(museUi.pairingStatus, color = theme.textSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun StepPermissions(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current

    Text("检查核心权限", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "缺哪项点哪项就行，系统授权完切回来会自动打勾。无 Root 手机也能全部流畅用。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PermissionCheckRow(
                title = "悬浮窗权限（顶部灵动岛必需）",
                granted = ui.hasOverlayPermission,
                actionText = "去开启",
                onClick = actions.onOpenOverlayPermission,
            )
            PermissionCheckRow(
                title = "锁屏全屏来电权限（叫醒不漏接）",
                granted = false,
                actionText = "去检查",
                onClick = actions.onOpenFullScreenPermission,
            )
            PermissionCheckRow(
                title = "通知使用权（白名单快递/外卖转发）",
                granted = ui.hasNotificationListenerPermission,
                actionText = "去开启",
                onClick = actions.onOpenNotifListenerSettings,
            )
            if (ui.rootStatus?.available == true) {
                Button(
                    onClick = actions.onApplyRootGuard,
                    enabled = !ui.rootRunning,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentEmerald),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (ui.rootRunning) "正在下发满血守护..." else "已检测到 Root · 一键搞定全部权限与保活",
                        color = LiquidColors.CanvasDeep,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepTryDynamicIsland(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current

    Text("亲手试一下灵动岛 2.0", color = theme.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    Text(
        text = "点下面按钮，顶部会立刻弹出小胶囊。试着用手指点一下顶部胶囊，看它弹簧展开完整内容，再往上轻滑收起。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!ui.hasOverlayPermission) {
                Text(
                    text = "你还没授予悬浮窗权限，先点下面开启悬浮窗就能立刻看到灵动岛弹出：",
                    color = theme.accentAmber,
                    fontSize = 12.5.sp,
                )
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("先开启悬浮窗权限")
                }
            }

            Button(
                onClick = actions.onDemoIslandMessage,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("弹出「念念新消息」胶囊（点顶部展开）", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = actions.onDemoIslandCall,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Icon(Icons.Rounded.Layers, contentDescription = null, tint = theme.accentSky, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("体验「后台通话波形」灵动岛", color = theme.textPrimary, fontSize = 13.5.sp)
            }
            Text(
                text = "小提示：以后随时可以在「设置 → 灵动岛 2.0」里微调顶部上下位置，避开手机自带流体云。",
                color = theme.textMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

@Composable
private fun OnboardingThemeChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (selected) theme.accentPrimary.copy(alpha = 0.22f) else theme.divider)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) theme.accentPrimary else theme.glassBorderTop, shape)
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) theme.accentPrimary else theme.textSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        Text(title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PermissionCheckRow(
    title: String,
    granted: Boolean,
    actionText: String,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (granted) theme.accentEmerald else theme.textMuted,
                modifier = Modifier.size(20.dp),
            )
            Text(title, color = theme.textPrimary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (granted) "已就绪" else actionText,
            color = if (granted) theme.accentEmerald else theme.accentPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(CircleShape)
                .background((if (granted) theme.accentEmerald else theme.accentPrimary).copy(alpha = 0.14f))
                .bouncyClick(onClick = onClick)
                .padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}
