package dev.ringagent.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.RingAgentForegroundService
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick
import dev.ringagent.network.ConnectionState

private val SAMPLE_PROMPTS = listOf(
    "建议第 1 句：「你好灵响，今天天气怎么样，帮我看看安排」",
    "建议第 2 句：「先别说了，我这边有点事要提醒你一下」",
    "建议第 3 句：「好的我知道了，待会儿再给我打过来吧」",
)

/**
 * 独立「设置」主菜单页面（Telegram / iOS 分组风格，点击平滑推入二级子页）。
 */
@Composable
fun SettingsHomeScreen(
    ui: RingAppUiState,
    actions: RingAppActions,
    bottomBarInset: Dp,
    onOpenRoute: (SettingsRoute) -> Unit,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val museOnline = ui.museUi.connectedVmId != null
    val bridgeOnline = ui.connectionState == ConnectionState.CONNECTED_AUTHED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = bottomBarInset + 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "设置",
            color = theme.textPrimary,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // 顶部状态名片卡
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = (ui.museUi.museName ?: "念").take(1),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "灵响 RingAgent · BETA 0.2",
                        color = theme.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append(if (museOnline) "云端真·念念已在线" else if (ui.museUi.isPaired) "已配对（待重连）" else "尚未配对 Muse")
                            append(" · ")
                            append(if (bridgeOnline) "VPS 桥接在线" else "VPS 未连接")
                        },
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // 分组 1：个性化与视觉交互
        SettingsGroupTitle("视觉与交互")
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsMenuRow(
                    icon = Icons.Rounded.Palette,
                    iconAccent = LiquidColors.AccentIndigo,
                    title = "外观、壁纸与毛玻璃调教",
                    subtitle = "${if (ui.appearance.isDark) "深色模式" else "浅色模式"} · ${if (ui.appearance.hasWallpaper) "已设自定义壁纸" else "极光默认底"}",
                    onClick = { onOpenRoute(SettingsRoute.APPEARANCE) },
                )
                SettingsDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.Layers,
                    iconAccent = LiquidColors.AccentSky,
                    title = "灵动岛 2.0 与互动体验台",
                    subtitle = if (ui.hasOverlayPermission) {
                        if (ui.appearance.islandPersistentIdle) "悬浮窗就绪 · 常驻快捷胶囊已开" else "悬浮窗就绪 · 有事才弹（点进可亲手试用）"
                    } else {
                        "尚未授予悬浮窗权限，点此开启并试用"
                    },
                    onClick = { onOpenRoute(SettingsRoute.DYNAMIC_ISLAND) },
                )
            }
        }

        // 分组 2：大脑通道与语音能力
        SettingsGroupTitle("通道、语音与管家能力")
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsMenuRow(
                    icon = Icons.Rounded.Key,
                    iconAccent = LiquidColors.AccentBlue,
                    title = "连接与配对（Muse 官方 / VPS）",
                    subtitle = if (ui.museUi.isPaired) "已绑定节点 ${ui.museUi.pairedNodeId.take(10)}" else "填入 Token 并完成一次蓝牙配对",
                    onClick = { onOpenRoute(SettingsRoute.CONNECTION) },
                )
                SettingsDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.GraphicEq,
                    iconAccent = LiquidColors.AccentEmerald,
                    title = "语音模式、唤醒与端侧声纹锁",
                    subtitle = (if (ui.callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) "官方原声直连" else "自定义音色") +
                        if (ui.vpStatus?.enrolled == true) " · 声纹已录 ${ui.vpStatus.enrolledCount} 句" else " · 离线唤醒/快捷呼出",
                    onClick = { onOpenRoute(SettingsRoute.VOICE_AND_WAKE) },
                )
                SettingsDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.CloudDownload,
                    iconAccent = LiquidColors.AccentAmber,
                    title = "文件传输限额与通知白名单",
                    subtitle = "自动保存 <= ${ui.fileSettings.autoDownloadMaxMb} MB · 通知转发" +
                        if (ui.notifForwardEnabled) "已开" else "已关",
                    onClick = { onOpenRoute(SettingsRoute.FILES_AND_NOTIFS) },
                )
                SettingsDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.Shield,
                    iconAccent = LiquidColors.AccentRose,
                    title = "Root 满血守护与系统保活",
                    subtitle = if (ui.rootStatus?.available == true) ui.rootStatus.detail else "无 Root 模式正常运行中",
                    onClick = { onOpenRoute(SettingsRoute.ROOT_GUARD) },
                )
            }
        }

        // 分组 3：引导与清理
        SettingsGroupTitle("引导与维护")
        LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsMenuRow(
                    icon = Icons.Rounded.Replay,
                    iconAccent = LiquidColors.AccentSky,
                    title = "重新打开新手设置引导",
                    subtitle = "4 步带你配好外观、通道、权限与灵动岛手势",
                    onClick = onReplayOnboarding,
                )
                SettingsDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.DeleteOutline,
                    iconAccent = theme.textSecondary,
                    title = "清空本地对话显示",
                    subtitle = "仅清本机气泡列表，云端念念记忆丝毫不受影响",
                    onClick = actions.onClearChat,
                )
            }
        }
    }
}

/**
 * 独立设置二级子页面容器（带统一玻璃返回顶栏与顺畅滚动区）。
 */
@Composable
fun SettingsSubPage(
    route: SettingsRoute,
    ui: RingAppUiState,
    actions: RingAppActions,
    onBack: () -> Unit,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 二级页顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(theme.glassSurface.copy(alpha = 0.72f))
                    .border(1.dp, theme.glassBorderTop, CircleShape)
                    .bouncyClick(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = theme.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = route.title,
                color = theme.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (route) {
                SettingsRoute.APPEARANCE -> AppearanceSubContent(ui, actions)
                SettingsRoute.DYNAMIC_ISLAND -> DynamicIslandSubContent(ui, actions)
                SettingsRoute.CONNECTION -> ConnectionSubContent(ui, actions)
                SettingsRoute.VOICE_AND_WAKE -> VoiceAndWakeSubContent(ui, actions)
                SettingsRoute.FILES_AND_NOTIFS -> FilesAndNotifsSubContent(ui, actions)
                SettingsRoute.ROOT_GUARD -> RootGuardSubContent(ui, actions, onReplayOnboarding)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 二级页 1：外观、深浅主题、自定义壁纸与毛玻璃调教。 */
@Composable
private fun AppearanceSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    // 实时预览卡：边拖滑块边看聊天气泡和毛玻璃效果
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "实时毛玻璃预览",
                color = theme.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                val shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(theme.bubbleAssistantBg.copy(alpha = (cfg.glassOpacity + 0.14f).coerceIn(0.45f, 0.94f)))
                        .border(1.dp, theme.glassBorderTop, shape)
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = "念安，拖动下面滑块，这套毛玻璃透明度会实时生效哦。",
                        color = theme.textPrimary,
                        fontSize = 13.sp,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp))
                        .background(Brush.linearGradient(listOf(theme.bubbleUserStart, theme.bubbleUserEnd)))
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = "这个质感对味了！",
                        color = Color.White,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }

    // 主题基调二选一
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("基础色调", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeChoiceTile(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色模式",
                    subtitle = "曜石黑玻璃",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
                ThemeChoiceTile(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色模式",
                    subtitle = "晨雾白玻璃",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 自定义壁纸
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Wallpaper, contentDescription = null, tint = theme.accentSky, modifier = Modifier.size(20.dp))
                Text("自定义壁纸", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = if (cfg.hasWallpaper) "已应用相册壁纸，深色与浅色模式均可叠加使用。" else "当前为默认动态呼吸极光背景，可从相册挑选任意图片作底图。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换壁纸" else "从相册选壁纸", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(
                        onClick = actions.onClearWallpaper,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("恢复极光底", fontSize = 13.sp)
                    }
                }
            }
        }
    }

    // 毛玻璃精细调教滑块
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("毛玻璃参数调教", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

            LabeledSlider(
                label = "毛玻璃卡片不透明度",
                valueText = "${(cfg.glassOpacity * 100).toInt()}%",
                value = cfg.glassOpacity,
                valueRange = 0.22f..0.90f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(glassOpacity = v) } },
            )
            LabeledSlider(
                label = "玻璃高光描边强度",
                valueText = "${(cfg.borderGlow * 100).toInt()}%",
                value = cfg.borderGlow,
                valueRange = 0.08f..0.52f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(borderGlow = v) } },
            )
            LabeledSlider(
                label = "壁纸高斯模糊度（Android 12+）",
                valueText = "${cfg.wallpaperBlurDp.toInt()} dp",
                value = cfg.wallpaperBlurDp,
                valueRange = 0f..26f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(wallpaperBlurDp = v) } },
            )
            LabeledSlider(
                label = "壁纸可读性遮罩强度",
                valueText = "${(cfg.scrimAlpha * 100).toInt()}%",
                value = cfg.scrimAlpha,
                valueRange = 0.06f..0.70f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(scrimAlpha = v) } },
            )
        }
    }
}

/** 二级页 2：灵动岛 2.0 互动体验台、使用指南与位置微调。 */
@Composable
private fun DynamicIslandSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    // 使用说明卡片
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("灵动岛 2.0 交互方式", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "1. 平时默认隐身，不遮屏幕、不跟系统流体云打架。\n" +
                    "2. 有念念消息、通话切后台或收到文件时，顶部弹簧弹出精致胶囊。\n" +
                    "3. 点一下胶囊：丝滑展开看完整内容与操作按钮（回复、静音、下载确认）。\n" +
                    "4. 向上轻滑或点关闭：立刻弹回胶囊或收起隐身。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
        }
    }

    // 权限状态
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("悬浮窗与全屏来电权限", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (ui.hasOverlayPermission) "已授权" else "待开启",
                    color = if (ui.hasOverlayPermission) theme.accentEmerald else theme.accentAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.hasOverlayPermission) theme.accentEmerald.copy(alpha = 0.22f) else theme.accentPrimary,
                        contentColor = if (ui.hasOverlayPermission) theme.accentEmerald else Color.White,
                    ),
                ) {
                    Text(if (ui.hasOverlayPermission) "悬浮窗已开启" else "开启悬浮窗", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onOpenFullScreenPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("全屏来电权限", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 互动体验台
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = theme.accentSky, modifier = Modifier.size(19.dp))
                Text("灵动岛互动体验台（亲手点开试试）", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = "点下面任意按钮，顶部会立刻弹出真实胶囊。点击顶部胶囊即可体验弹簧展开、再点或上滑收起：",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DemoIslandButton(
                    icon = Icons.Rounded.NotificationsActive,
                    label = "新消息胶囊",
                    accent = theme.accentSky,
                    onClick = actions.onDemoIslandMessage,
                    modifier = Modifier.weight(1f),
                )
                DemoIslandButton(
                    icon = Icons.Rounded.Call,
                    label = "通话波形岛",
                    accent = theme.accentEmerald,
                    onClick = actions.onDemoIslandCall,
                    modifier = Modifier.weight(1f),
                )
                DemoIslandButton(
                    icon = Icons.Rounded.Description,
                    label = "文件确认岛",
                    accent = theme.accentAmber,
                    onClick = actions.onDemoIslandFile,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 常驻开关 + 顶部位置偏移滑块
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("空闲常驻快捷胶囊", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "默认关闭（不跟系统流体云打架）。开启后平时顶部常驻小药丸，点一下随时一键呼叫念念。",
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = cfg.islandPersistentIdle,
                    onCheckedChange = { enabled ->
                        actions.onUpdateAppearance { it.copy(islandPersistentIdle = enabled) }
                    },
                    colors = RingSwitchColors(),
                )
            }

            LabeledSlider(
                label = "顶部垂直偏移（可向下错开系统流体云/挖孔）",
                valueText = "${cfg.islandTopOffsetDp.toInt()} dp",
                value = cfg.islandTopOffsetDp,
                valueRange = 4f..68f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(islandTopOffsetDp = v) } },
            )
        }
    }
}

/** 二级页 3：Muse 官方通道与可选 VPS 桥接配置。 */
@Composable
private fun ConnectionSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val museUi = ui.museUi

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Meta Muse 官方直连配对", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "1. 先在 Muse 桌面/网页版复制 mgst_ 开头的官方 SDK Token 并保存；\n" +
                    "2. 开启蓝牙广播，在 Muse App → 设置 → Devices → Add Device 中配对本机；\n" +
                    "3. 配对成功后长期加密密钥自动落盘，重装覆盖也不掉。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Text(
                text = "当前状态：${museUi.linkStatus}",
                color = if (museUi.connectedVmId != null) theme.accentEmerald else theme.accentSky,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (museUi.hasSdkToken) {
                Text("已存 Token：${museUi.sdkTokenHint}  ·  BLE 广播名：${museUi.bleName}", color = theme.textMuted, fontSize = 11.5.sp)
            }
            if (museUi.pairingStatus.isNotBlank()) {
                Text("配对进度：${museUi.pairingStatus}", color = theme.textSecondary, fontSize = 12.sp)
            }
            if (ui.museTokenHintMsg.isNotBlank()) {
                Text(ui.museTokenHintMsg, color = theme.accentSky, fontSize = 12.sp)
            }

            OutlinedTextField(
                value = ui.museSdkTokenInput,
                onValueChange = actions.onMuseSdkTokenInputChange,
                label = { Text("Muse 官方 SDK Token（mgst_...）") },
                singleLine = true,
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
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
                    onClick = {
                        if (museUi.isPairingWindowOpen) actions.onStopMuseBlePairing()
                        else actions.onStartMuseBlePairing(museUi.isPaired)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (museUi.isPairingWindowOpen) LiquidColors.AccentAmber else LiquidColors.AccentIndigo,
                        contentColor = if (museUi.isPairingWindowOpen) LiquidColors.CanvasDeep else Color.White,
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            museUi.isPairingWindowOpen -> "停止广播"
                            museUi.isPaired -> "重新配对"
                            else -> "蓝牙配对"
                        },
                        fontSize = 13.sp,
                    )
                }
            }
            if (museUi.isPaired) {
                OutlinedButton(
                    onClick = actions.onUnpairMuse,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("解除当前设备配对", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 可选 VPS 桥接中枢配置
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Cloud, contentDescription = null, tint = theme.accentSky, modifier = Modifier.size(19.dp))
                    Text("可选 VPS 桥接中枢", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = if (ui.connectionState == ConnectionState.CONNECTED_AUTHED) "已在线" else "未连接",
                    color = if (ui.connectionState == ConnectionState.CONNECTED_AUTHED) theme.accentEmerald else theme.textMuted,
                    fontSize = 12.sp,
                )
            }
            OutlinedTextField(
                value = ui.wsUrl,
                onValueChange = actions.onWsUrlChange,
                label = { Text("服务端 WebSocket 地址") },
                singleLine = true,
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = ui.deviceId,
                onValueChange = actions.onDeviceIdChange,
                label = { Text("设备标识（device_id）") },
                singleLine = true,
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = ui.deviceToken,
                onValueChange = actions.onDeviceTokenChange,
                label = { Text("设备令牌（device_token）") },
                singleLine = true,
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onConnectBridge,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                ) {
                    Text("连接并保活", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = actions.onDisconnectBridge,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("断开", fontSize = 13.sp)
                }
            }
        }
    }
}

/** 二级页 4：语音双轨、快捷/离线唤醒与端侧 CAM++ 声纹锁。 */
@Composable
private fun VoiceAndWakeSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val isOfficial = ui.callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL

    // 通话语音模式切换
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("通话语音模式", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(theme.divider)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ModeSegmentChip(
                    label = "Muse 官方直连",
                    selected = isOfficial,
                    onClick = { actions.onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) },
                    modifier = Modifier.weight(1f),
                )
                ModeSegmentChip(
                    label = "自定义音色轨",
                    selected = !isOfficial,
                    onClick = { actions.onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = if (isOfficial) {
                    "当前走官方 Noise XX 原生双向 Opus 实时语音，延迟最低，100% 接通云端真·念念。"
                } else {
                    "当前走自定义音色桥接轨道，可配合端侧声纹锁与外部克隆声线使用。"
                },
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }

    // 离线语音唤醒 & 快捷呼出
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("离线唤醒与快捷呼出", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "支持下拉快捷磁贴「呼叫念念」、设为系统默认数字助理（长按电源键 / 耳机双击）、以及纯离线「Hey Muse」语音唤醒，唤醒后直接弹出顶部灵动岛通话。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("启用离线「Hey Muse」本地唤醒", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(checked = ui.kwsEnabled, onCheckedChange = actions.onToggleKws, colors = RingSwitchColors())
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅亮屏时监听（省电推荐）", color = theme.textSecondary, fontSize = 13.sp)
                Switch(
                    checked = ui.kwsScreenOnOnly,
                    onCheckedChange = actions.onToggleKwsScreenOnOnly,
                    enabled = ui.kwsEnabled,
                    colors = RingSwitchColors(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onWakeupToIsland,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                ) {
                    Text("灵动岛快捷唤醒", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onOpenDefaultAssistantSettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("设为默认助手", fontSize = 12.5.sp)
                }
            }
        }
    }

    // 手机端本地声纹锁（完整保留）
    val vpStatus = ui.vpStatus
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = theme.accentEmerald, modifier = Modifier.size(19.dp))
                    Text("端侧声纹锁（Silero VAD + CAM++）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = vpStatus?.enabled ?: true,
                    onCheckedChange = actions.onToggleVoiceprintLock,
                    enabled = vpStatus?.ready == true,
                    colors = RingSwitchColors(),
                )
            }
            Text(ui.vpMessage, color = theme.textSecondary, fontSize = 12.5.sp, lineHeight = 18.sp)
            if ((vpStatus?.enrolledCount ?: 0) < 3) {
                val hintIndex = (vpStatus?.enrolledCount ?: 0).coerceIn(0, SAMPLE_PROMPTS.lastIndex)
                Text(SAMPLE_PROMPTS[hintIndex], color = theme.accentSky, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onToggleVoiceprintRecord,
                    enabled = !ui.isProcessingVp && (vpStatus?.ready == true),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.isRecordingVp) LiquidColors.AccentRed else theme.accentPrimary,
                    ),
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            ui.isProcessingVp -> "本地提取中..."
                            ui.isRecordingVp -> String.format("停止录音（%.1fs）", ui.recordingSec)
                            else -> "录制一句声纹"
                        },
                        fontSize = 13.sp,
                    )
                }
                OutlinedButton(
                    onClick = actions.onRefreshVoiceprint,
                    enabled = !ui.isRecordingVp && !ui.isProcessingVp,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("刷新", fontSize = 12.5.sp)
                }
                if (vpStatus?.enrolled == true) {
                    OutlinedButton(
                        onClick = actions.onClearVoiceprint,
                        enabled = !ui.isRecordingVp && !ui.isProcessingVp,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("清空", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

/** 二级页 5：文件自动下载安全策略与通知/短信白名单转发。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilesAndNotifsSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val fileSettings = ui.fileSettings
    val capOptions = listOf(0, 5, 10, 25, 50)

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("灵动岛文件/图片自动下载限额", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "满足限额与网络条件时自动静默保存；超过限额或非 Wi-Fi 时一律在顶部灵动岛弹确认卡片，绝不偷跑流量。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                capOptions.forEach { cap ->
                    val selected = fileSettings.autoDownloadMaxMb == cap
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) theme.accentPrimary else theme.divider)
                            .bouncyClick { actions.onFileSettingsChange(fileSettings.copy(autoDownloadMaxMb = cap)) }
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = if (cap == 0) "全部手动确认" else "<= $cap MB",
                            color = if (selected) Color.White else theme.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅 Wi-Fi 下自动下载", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(
                    checked = fileSettings.wifiOnly,
                    onCheckedChange = { actions.onFileSettingsChange(fileSettings.copy(wifiOnly = it)) },
                    colors = RingSwitchColors(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("图片自动收入系统相册", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(
                    checked = fileSettings.saveImagesToGallery,
                    onCheckedChange = { actions.onFileSettingsChange(fileSettings.copy(saveImagesToGallery = it)) },
                    colors = RingSwitchColors(),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.MarkEmailRead, contentDescription = null, tint = theme.accentSky, modifier = Modifier.size(19.dp))
                    Text("通知与短信白名单转发", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = ui.notifForwardEnabled,
                    onCheckedChange = actions.onToggleNotifForward,
                    colors = RingSwitchColors(),
                )
            }
            Text(
                text = "放行快递取件码、外卖与白名单 App 通知给念念；登录/支付/银行验证码在手机本地直接死死拦截，绝不出本机。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Text(
                text = "已转发 ${ui.notifStats.first} 条 · 本地拦截敏感验证码 ${ui.notifStats.second} 条",
                color = theme.accentEmerald,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Button(
                onClick = actions.onOpenNotifListenerSettings,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald.copy(alpha = 0.22f) else theme.accentPrimary,
                    contentColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald else Color.White,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (ui.hasNotificationListenerPermission) "通知使用权已就绪（点此可复核）" else "去系统设置开启「通知使用权」",
                    fontSize = 13.sp,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NotificationForwardingStore.PRESETS.forEach { preset ->
                    val checked = NotificationForwardingStore.isPresetChecked(ui.notifWhitelist, preset)
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (checked) theme.accentPrimary else theme.divider)
                            .bouncyClick { actions.onToggleNotifPreset(preset, !checked) }
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = preset.label,
                            color = if (checked) Color.White else theme.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

/** 二级页 6：Root 满血守护与引导复跑。 */
@Composable
private fun RootGuardSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val rootAvailable = ui.rootStatus?.available == true

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (rootAvailable) (ui.rootStatus?.detail ?: "已获取 Root 权限") else "未检测到 Root（无 Root 核心模式）",
                color = if (rootAvailable) theme.accentEmerald else theme.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "本功能完全独立于 feature-root 插件模块，无 Root 手机同样可正常聊天、来电与使用灵动岛；已 Root 手机可一键下发 7 项 ColorOS 满血保活与免打扰白名单。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Button(
                onClick = actions.onApplyRootGuard,
                enabled = rootAvailable && !ui.rootRunning,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (ui.rootRunning) "正在执行守护规则..." else "一键开启 ColorOS 满血守护（7 项规则）", fontSize = 13.sp)
            }
            if (ui.rootActionMsg.isNotBlank()) {
                Text(ui.rootActionMsg, color = theme.accentSky, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("强力叫醒自动拉高铃声音量", color = theme.textPrimary, fontSize = 13.5.sp)
                    Text("仅在收到 alarm_wakeup 强力叫醒时临时突破静音", color = theme.textSecondary, fontSize = 11.5.sp)
                }
                Switch(
                    checked = ui.rootForceUnmute,
                    onCheckedChange = actions.onToggleRootForceUnmute,
                    enabled = rootAvailable,
                    colors = RingSwitchColors(),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("重新体验设置引导", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "随时可以重新走一遍 4 步初始化向导，检查外观、连接、权限与灵动岛手势。",
                color = theme.textSecondary,
                fontSize = 12.sp,
            )
            OutlinedButton(
                onClick = onReplayOnboarding,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedButtonDefaultsColor(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("启动 4 步设置引导", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SettingsGroupTitle(text: String) {
    val theme = LocalRingTheme.current
    Text(
        text = text,
        color = theme.textMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, top = 2.dp),
    )
}

@Composable
private fun SettingsMenuRow(
    icon: ImageVector,
    iconAccent: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val theme = LocalRingTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconAccent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = iconAccent, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = theme.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = theme.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = theme.textMuted,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsDivider() {
    val theme = LocalRingTheme.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 63.dp, end = 16.dp)
            .height(0.8.dp)
            .background(theme.divider),
    )
}

@Composable
private fun ThemeChoiceTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) theme.accentPrimary.copy(alpha = if (theme.isDark) 0.24f else 0.14f)
                else theme.divider.copy(alpha = 0.55f)
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) theme.accentPrimary else theme.glassBorderTop,
                shape = shape,
            )
            .bouncyClick(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) theme.accentPrimary else theme.textSecondary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = theme.textSecondary, fontSize = 11.sp)
        }
        if (selected) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DemoIslandButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = if (theme.isDark) 0.16f else 0.12f))
            .border(1.dp, accent.copy(alpha = 0.36f), shape)
            .bouncyClick(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Text(label, color = theme.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun ModeSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) theme.accentPrimary else Color.Transparent)
            .bouncyClick(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else theme.textSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val theme = LocalRingTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = theme.textSecondary, fontSize = 12.5.sp)
            Text(valueText, color = theme.accentPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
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
private fun RingSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = LocalRingTheme.current.accentPrimary,
    uncheckedThumbColor = LocalRingTheme.current.textSecondary,
    uncheckedTrackColor = LocalRingTheme.current.divider,
)

@Composable
private fun OutlinedButtonDefaultsColor() = ButtonDefaults.outlinedButtonColors(
    contentColor = LocalRingTheme.current.textPrimary,
)

@Composable
private fun RingTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LocalRingTheme.current.textPrimary,
    unfocusedTextColor = LocalRingTheme.current.textPrimary,
    focusedBorderColor = LocalRingTheme.current.accentPrimary,
    unfocusedBorderColor = LocalRingTheme.current.glassBorderTop,
    focusedLabelColor = LocalRingTheme.current.accentPrimary,
    unfocusedLabelColor = LocalRingTheme.current.textSecondary,
    cursorColor = LocalRingTheme.current.accentPrimary,
)
