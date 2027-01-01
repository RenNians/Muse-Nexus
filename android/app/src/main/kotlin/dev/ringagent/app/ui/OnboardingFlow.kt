package dev.ringagent.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.WallpaperFeedbackTone
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick

/**
 * 简洁官方风格的 4 步初始化引导：
 * 1. 外观与壁纸 -> 2. 云端通道配对 -> 3. 系统权限检查 -> 4. 灵动岛交互体验。
 */
@Composable
fun OnboardingFlow(
    ui: RingAppUiState,
    actions: RingAppActions,
    onFinish: () -> Unit,
) {
    val theme = LocalRingTheme.current
    // 工具手册和生活档案作为引导内的全屏子页，返回后仍停留在当前步骤。
    var musePage by remember { mutableStateOf("") }
    if (musePage == "tools") {
        MuseToolGuideScreen(onBack = { musePage = "" })
        return
    }
    if (musePage == "profile") {
        MuseProfilePromptScreen(onBack = { musePage = "" })
        return
    }
    var step by rememberSaveable { mutableIntStateOf(0) }
    // 根步骤尚未开始时返回交给系统；进入后续步骤后返回上一步，最后回到开始前一步而不是直接退到桌面。
    BackHandler {
        if (step > 0) step-- else onFinish()
    }
    val totalSteps = 5
    val progress by animateFloatAsState(
        targetValue = (step + 1f) / totalSteps.toFloat(),
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "obProgress",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "初始化引导 · ${step + 1} / $totalSteps",
                color = theme.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "跳过",
                color = theme.accentPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .bouncyClick(onClick = onFinish)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
                .clip(CircleShape)
                .background(theme.divider),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(theme.accentPrimary),
            )
        }

        Spacer(Modifier.height(20.dp))

        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = targetState > initialState
                val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(180))
                val exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { if (forward) -it / 5 else it / 5 } + fadeOut(tween(140))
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
                    3 -> StepTryDynamicIsland(ui, actions)
                    else -> MuseOnboardingIntro(
                        onOpenGuide = { musePage = "tools" },
                        onOpenProfile = { musePage = "profile" },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (step > 0) {
                OutlinedButton(
                    onClick = { step -= 1 },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    modifier = Modifier.height(46.dp),
                ) {
                    Text("上一步", color = theme.textPrimary, fontSize = 14.sp)
                }
            }
            Button(
                onClick = {
                    if (step < totalSteps - 1) step += 1 else onFinish()
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accentPrimary,
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp),
            ) {
                Text(
                    text = if (step < totalSteps - 1) "继续" else "完成并进入应用",
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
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

    Text("欢迎使用 Nexus", color = theme.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    Text(
        text = "请选择偏好的界面外观。浅色与深色模式均支持叠加自定义相册壁纸与毛玻璃微调。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OnboardingThemeChip(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色模式",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
                OnboardingThemeChip(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色模式",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentPrimary,
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换相册壁纸" else "选择自定义壁纸", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(
                        onClick = actions.onClearWallpaper,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                    ) {
                        Text("恢复默认", color = theme.textPrimary, fontSize = 13.sp)
                    }
                }
            }
            if (ui.wallpaperFeedback.isNotBlank()) {
                val feedbackColor = when (ui.wallpaperFeedbackTone) {
                    WallpaperFeedbackTone.PROGRESS -> theme.accentPrimary
                    WallpaperFeedbackTone.ERROR -> theme.accentRed
                    WallpaperFeedbackTone.SUCCESS -> theme.accentEmerald
                    WallpaperFeedbackTone.IDLE -> theme.textSecondary
                }
                Text(ui.wallpaperFeedback, color = feedbackColor, fontSize = 12.sp)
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

    Text("连接云端 Muse 实例", color = theme.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    Text(
        text = "通过官方加密协议与云端实例配对后，实时语音通话和文字会话将直接与云端保持同步。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (museUi.isPaired) "检测到当前设备已完成配对（${museUi.pairedNodeId.take(10)}），可直接点击继续。" else "粘贴 mgst_ 官方 SDK Token 并开启蓝牙配对：",
                color = if (museUi.isPaired) theme.accentEmerald else theme.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!museUi.isPaired) {
                OutlinedTextField(
                    value = ui.museSdkTokenInput,
                    onValueChange = actions.onMuseSdkTokenInputChange,
                    label = { Text("Muse SDK Token（mgst_...）") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = theme.textPrimary,
                        unfocusedTextColor = theme.textPrimary,
                        focusedBorderColor = theme.accentPrimary,
                        unfocusedBorderColor = if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
                        focusedLabelColor = theme.accentPrimary,
                        unfocusedLabelColor = theme.textSecondary,
                        cursorColor = theme.accentPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = actions.onSaveMuseSdkToken,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentPrimary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("保存 Token", fontSize = 13.sp)
                    }
                    Button(
                        onClick = { actions.onStartMuseBlePairing(false) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF5856D6),
                            contentColor = Color.White,
                        ),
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

    Text("系统权限检查", color = theme.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    Text(
        text = "按需授予悬浮窗、全屏来电与通知监听权限。标准无 Root 设备亦可完整使用。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PermissionCheckRow(
                title = "悬浮窗权限（用于灵动岛显示）",
                granted = ui.hasOverlayPermission,
                actionText = "去开启",
                onClick = actions.onOpenOverlayPermission,
            )
            PermissionCheckRow(
                title = "全屏来电权限（锁屏呼入提醒）",
                granted = ui.hasFullScreenPermission,
                actionText = "去检查",
                onClick = actions.onOpenFullScreenPermission,
            )
            PermissionCheckRow(
                title = "通知使用权（白名单转发）",
                granted = ui.hasNotificationListenerPermission,
                actionText = "去开启",
                onClick = actions.onOpenNotifListenerSettings,
            )
            if (ui.rootStatus?.available == true) {
                Button(
                    onClick = actions.onApplyRootGuard,
                    enabled = !ui.rootRunning,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentEmerald),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (ui.rootRunning) "正在应用权限规则..." else "已检测到 Root · 一键配置保活与权限",
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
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

    Text("灵动岛交互体验", color = theme.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    Text(
        text = "灵动岛默认位于系统状态栏正下方，点击胶囊任意位置即可展开查看详情，再次点击或按收起按钮恢复紧凑状态。",
        color = theme.textSecondary,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    )

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!ui.hasOverlayPermission) {
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accentAmber,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("请先授予悬浮窗权限")
                }
            }

            Button(
                onClick = actions.onDemoIslandMessage,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accentPrimary,
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("测试消息胶囊（点顶部展开）", fontSize = 13.5.sp)
            }
            OutlinedButton(
                onClick = actions.onDemoIslandCall,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
            ) {
                Icon(Icons.Rounded.Layers, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("测试后台通话胶囊", color = theme.textPrimary, fontSize = 13.5.sp)
            }
            Text(
                text = "可在「设置 → 灵动岛」中微调状态栏下方的垂直偏移量。",
                color = theme.textMuted,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun OnboardingThemeChip(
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
            .background(if (selected) theme.accentPrimary.copy(alpha = 0.14f) else theme.divider.copy(alpha = 0.35f))
            .border(if (selected) 1.2.dp else 0.6.dp, if (selected) theme.accentPrimary else theme.divider, shape)
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) theme.accentPrimary else theme.textSecondary, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (granted) theme.accentEmerald else theme.textMuted,
                modifier = Modifier.size(19.dp),
            )
            Text(title, color = theme.textPrimary, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (granted) "已就绪" else actionText,
            color = if (granted) theme.accentEmerald else theme.accentPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background((if (granted) theme.accentEmerald else theme.accentPrimary).copy(alpha = 0.12f))
                .bouncyClick(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
