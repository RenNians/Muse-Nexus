package dev.ringagent.app.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.RingAgentForegroundService
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick
import dev.ringagent.call.rememberWallpaperBitmap
import dev.ringagent.network.ConnectionState
import dev.ringagent.root.RootGuardRule

private val VOICEPRINT_PROMPTS = listOf(
    "示例 1：「你好灵响，请帮我查看今天的日程安排」",
    "示例 2：「先暂停一下，我有一件事需要记下来」",
    "示例 3：「好的，明白了，稍后再联系我」",
)

/**
 * 独立「设置」主页面（Apple Settings 分组列表风格，小圆角、高对比、克制留白）。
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
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.06f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部 Apple 风格清爽导航栏
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = barBgAlpha))
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "设置",
                    color = theme.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.divider),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = bottomBarInset + 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶部设备概览块
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(theme.accentPrimary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (ui.museUi.museName ?: "M").take(1).uppercase(),
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "灵响 RingAgent",
                            color = theme.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = buildString {
                                append("v0.6.0-beta · ")
                                append(if (museOnline) "官方通道在线" else if (ui.museUi.isPaired) "已配对" else "未配对")
                                if (bridgeOnline) append(" · 桥接在线")
                            },
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            // 分组 1：显示与交互
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsGroupTitle("显示与交互")
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsMenuRow(
                            icon = Icons.Rounded.Palette,
                            iconBg = Color(0xFF5856D6),
                            title = "外观与壁纸",
                            trailing = if (ui.appearance.isDark) "深色" else "浅色",
                            onClick = { onOpenRoute(SettingsRoute.APPEARANCE) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Layers,
                            iconBg = Color(0xFF007AFF),
                            title = "灵动岛与交互体验",
                            trailing = if (ui.hasOverlayPermission) "已就绪" else "需权限",
                            onClick = { onOpenRoute(SettingsRoute.DYNAMIC_ISLAND) },
                        )
                    }
                }
            }

            // 分组 2：通道、语音与能力
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsGroupTitle("通信与核心能力")
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsMenuRow(
                            icon = Icons.Rounded.Key,
                            iconBg = Color(0xFF34C759),
                            title = "连接与配对",
                            trailing = if (ui.museUi.isPaired) "已绑定" else "未配对",
                            onClick = { onOpenRoute(SettingsRoute.CONNECTION) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.GraphicEq,
                            iconBg = Color(0xFFFF9500),
                            title = "语音、唤醒与声纹锁",
                            trailing = if (ui.callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) "官方原声" else "自定义音色",
                            onClick = { onOpenRoute(SettingsRoute.VOICE_AND_WAKE) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.CloudDownload,
                            iconBg = Color(0xFF32ADE6),
                            title = "文件传输与通知白名单",
                            trailing = "<= ${ui.fileSettings.autoDownloadMaxMb} MB",
                            onClick = { onOpenRoute(SettingsRoute.FILES_AND_NOTIFS) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Shield,
                            iconBg = Color(0xFFFF3B30),
                            title = "系统保活与 Root 增强",
                            trailing = if (ui.rootStatus?.available == true) "已授权" else "标准模式",
                            onClick = { onOpenRoute(SettingsRoute.ROOT_GUARD) },
                        )
                    }
                }
            }

            // 分组 3：引导与数据
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsGroupTitle("通用")
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsMenuRow(
                            icon = Icons.Rounded.Replay,
                            iconBg = Color(0xFF007AFF),
                            title = "重新运行配置引导",
                            trailing = "",
                            onClick = onReplayOnboarding,
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.DeleteOutline,
                            iconBg = Color(0xFF8E8E93),
                            title = "清空本机对话显示",
                            trailing = "",
                            onClick = actions.onClearChat,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 独立设置二级页面宿主。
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
    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.06f).coerceIn(0.45f, 0.92f)
    } else {
        0.96f
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = barBgAlpha))
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = theme.accentPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("设置", color = theme.accentPrimary, fontSize = 15.sp)
                }
                Text(
                    text = route.title,
                    color = theme.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.divider),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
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
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** 二级页 1：外观、深浅主题、自定义壁纸与毛玻璃调教（全官方中性文案 + 真实壁纸底预览）。 */
@Composable
private fun AppearanceSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance
    val previewWallpaper = rememberWallpaperBitmap(cfg.wallpaperPath, cfg.wallpaperVersion)

    // 实时预览窗口：直接渲染当前主题与选定壁纸效果
    val previewShape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(previewShape)
            .background(theme.canvas)
            .border(0.6.dp, theme.divider, previewShape),
    ) {
        if (previewWallpaper != null) {
            val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cfg.wallpaperBlurDp > 0.5f) {
                Modifier.blur(cfg.wallpaperBlurDp.dp)
            } else {
                Modifier
            }
            Image(
                bitmap = previewWallpaper,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurMod),
            )
            val scrim = if (theme.isDark) Color.Black else Color(0xFFF2F2F7)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrim.copy(alpha = cfg.scrimAlpha.coerceIn(0f, 0.70f))),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "效果预览",
                color = theme.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 4.dp, bottomEnd = 14.dp)
                    val bubbleAlpha = if (cfg.hasWallpaper) (cfg.glassOpacity + 0.08f).coerceIn(0.36f, 0.94f) else 1f
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(theme.bubbleAssistantBg.copy(alpha = bubbleAlpha))
                            .border(0.6.dp, theme.divider, shape)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "端到端加密通道已就绪。",
                            color = theme.textPrimary,
                            fontSize = 13.sp,
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp))
                            .background(theme.bubbleUserStart)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "外观与毛玻璃参数已实时生效。",
                            color = Color.White,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }

    // 深色 / 浅色切换
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("色彩模式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeChoiceTile(
                    icon = Icons.Rounded.LightMode,
                    title = "浅色",
                    selected = cfg.themeMode == RingThemeMode.LIGHT,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.LIGHT) } },
                    modifier = Modifier.weight(1f),
                )
                ThemeChoiceTile(
                    icon = Icons.Rounded.DarkMode,
                    title = "深色",
                    selected = cfg.themeMode == RingThemeMode.DARK,
                    onClick = { actions.onUpdateAppearance { it.copy(themeMode = RingThemeMode.DARK) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // 自定义壁纸
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("自定义壁纸", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (cfg.hasWallpaper) "已启用相册壁纸，可在浅色与深色模式下叠加使用。" else "当前为默认纯净背景，可从相册选择任意图片作为背景壁纸。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            if (ui.wallpaperFeedback.isNotBlank()) {
                Text(
                    text = ui.wallpaperFeedback,
                    color = if (ui.wallpaperFeedback.contains("失败")) theme.accentRed else theme.accentEmerald,
                    fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onPickWallpaper,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cfg.hasWallpaper) "更换壁纸" else "选择相册图片", fontSize = 13.sp)
                }
                if (cfg.hasWallpaper) {
                    OutlinedButton(
                        onClick = actions.onClearWallpaper,
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("恢复默认", fontSize = 13.sp)
                    }
                }
            }
        }
    }

    // 毛玻璃参数滑块
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("毛玻璃与壁纸微调", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            LabeledSlider(
                label = "表面不透明度（启用壁纸时生效）",
                valueText = "${(cfg.glassOpacity * 100).toInt()}%",
                value = cfg.glassOpacity,
                valueRange = 0.28f..0.94f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(glassOpacity = v) } },
            )
            LabeledSlider(
                label = "壁纸高斯模糊（Android 12+）",
                valueText = "${cfg.wallpaperBlurDp.toInt()} dp",
                value = cfg.wallpaperBlurDp,
                valueRange = 0f..24f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(wallpaperBlurDp = v) } },
            )
            LabeledSlider(
                label = "背景可读性遮罩",
                valueText = "${(cfg.scrimAlpha * 100).toInt()}%",
                value = cfg.scrimAlpha,
                valueRange = 0f..0.68f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(scrimAlpha = v) } },
            )
        }
    }
}

/** 二级页 2：灵动岛配置与互动体验台。 */
@Composable
private fun DynamicIslandSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val cfg = ui.appearance

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("使用说明", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "• 默认在空闲时隐藏，不遮挡屏幕。\n" +
                    "• 应用内发起通话默认进入全屏界面；最小化或关闭全屏后自动转入灵动岛。\n" +
                    "• 灵动岛默认定位在系统状态栏正下方，点击胶囊任意位置即可展开查看详情。",
                color = theme.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("所需系统权限", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (ui.hasOverlayPermission) "悬浮窗已授权" else "待开启",
                    color = if (ui.hasOverlayPermission) theme.accentEmerald else theme.accentAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onOpenOverlayPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.hasOverlayPermission) theme.accentEmerald.copy(alpha = 0.16f) else theme.accentPrimary,
                        contentColor = if (ui.hasOverlayPermission) theme.accentEmerald else Color.White,
                    ),
                ) {
                    Text(if (ui.hasOverlayPermission) "悬浮窗已就绪" else "开启悬浮窗", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onOpenFullScreenPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("全屏来电权限", fontSize = 12.5.sp)
                }
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("互动体验台", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "点击下方按钮弹出测试胶囊，然后直接轻触顶部胶囊体验平滑展开与收起：",
                color = theme.textSecondary,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DemoIslandButton(
                    icon = Icons.Rounded.NotificationsActive,
                    label = "新消息",
                    accent = theme.accentPrimary,
                    onClick = actions.onDemoIslandMessage,
                    modifier = Modifier.weight(1f),
                )
                DemoIslandButton(
                    icon = Icons.Rounded.Call,
                    label = "后台通话",
                    accent = theme.accentEmerald,
                    onClick = actions.onDemoIslandCall,
                    modifier = Modifier.weight(1f),
                )
                DemoIslandButton(
                    icon = Icons.Rounded.Description,
                    label = "文件确认",
                    accent = theme.accentAmber,
                    onClick = actions.onDemoIslandFile,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("空闲常驻快捷胶囊", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("关闭状态下平时完全隐藏；开启后顶部常驻极简小药丸。", color = theme.textSecondary, fontSize = 12.sp)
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
                label = "顶部位置微调（向上负值更贴挖孔，向下正值下移）",
                valueText = "${cfg.islandTopOffsetDp.toInt()} dp",
                value = cfg.islandTopOffsetDp,
                valueRange = -24f..56f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(islandTopOffsetDp = v) } },
            )
        }
    }
}

/** 二级页 3：连接与配对。 */
@Composable
private fun ConnectionSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val museUi = ui.museUi

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Muse 官方通道配对", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "当前状态：${museUi.linkStatus}",
                color = if (museUi.connectedVmId != null) theme.accentEmerald else theme.accentPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (museUi.hasSdkToken) {
                Text("已保存 Token：${museUi.sdkTokenHint}  ·  BLE：${museUi.bleName}", color = theme.textMuted, fontSize = 11.5.sp)
            }
            if (museUi.pairingStatus.isNotBlank()) {
                Text(museUi.pairingStatus, color = theme.textSecondary, fontSize = 12.sp)
            }
            if (ui.museTokenHintMsg.isNotBlank()) {
                Text(ui.museTokenHintMsg, color = theme.accentPrimary, fontSize = 12.sp)
            }

            OutlinedTextField(
                value = ui.museSdkTokenInput,
                onValueChange = actions.onMuseSdkTokenInputChange,
                label = { Text("Muse SDK Token（mgst_...）") },
                singleLine = true,
                colors = RingTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onSaveMuseSdkToken,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Text("保存 Token", fontSize = 13.sp)
                }
                Button(
                    onClick = {
                        if (museUi.isPairingWindowOpen) actions.onStopMuseBlePairing()
                        else actions.onStartMuseBlePairing(museUi.isPaired)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (museUi.isPairingWindowOpen) theme.accentAmber else Color(0xFF5856D6),
                        contentColor = Color.White,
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
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("解除设备配对", fontSize = 12.5.sp)
                }
            }
        }
    }

    var showAdvancedBridge by remember { mutableStateOf(ui.connectionState == ConnectionState.CONNECTED_AUTHED) }
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvancedBridge = !showAdvancedBridge },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(Icons.Rounded.Cloud, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                    Column {
                        Text("高级：自建桥接服务端（无需开启）", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (ui.connectionState == ConnectionState.CONNECTED_AUTHED) "已连接自建桥接" else "日常直连 Muse 官方通道，零 VPS 即可使用全部功能",
                            color = if (ui.connectionState == ConnectionState.CONNECTED_AUTHED) theme.accentEmerald else theme.textSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                }
                Icon(
                    imageVector = if (showAdvancedBridge) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = theme.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
            AnimatedVisibility(visible = showAdvancedBridge) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "仅当你打算接入第三方克隆音色（如自定义 TTS）或自建非 Muse 智能体时才需要配置此项。",
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    OutlinedTextField(
                        value = ui.wsUrl,
                        onValueChange = actions.onWsUrlChange,
                        label = { Text("WebSocket 地址") },
                        singleLine = true,
                        colors = RingTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.deviceId,
                        onValueChange = actions.onDeviceIdChange,
                        label = { Text("设备标识（device_id）") },
                        singleLine = true,
                        colors = RingTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.deviceToken,
                        onValueChange = actions.onDeviceTokenChange,
                        label = { Text("设备令牌（device_token）") },
                        singleLine = true,
                        colors = RingTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = actions.onConnectBridge,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = RingPrimaryButtonColors(),
                        ) {
                            Text("连接桥接", fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = actions.onDisconnectBridge,
                            shape = RoundedCornerShape(10.dp),
                            border = RingOutlinedButtonBorder(),
                            colors = OutlinedButtonDefaultsColor(),
                        ) {
                            Text("断开桥接", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/** 二级页 4：语音模式、唤醒与声纹锁。 */
@Composable
private fun VoiceAndWakeSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val isOfficial = ui.callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("语音引擎模式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                    "使用官方 Noise XX 原生双向 Opus 实时语音，低延迟直连云端实例。"
                } else {
                    "使用自定义 TTS 桥接轨道，支持配合端侧声纹锁与外部音色模型。"
                },
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }

    var customPhrasesDraft by remember(ui.kwsCustomPhrases) { mutableStateOf(ui.kwsCustomPhrases) }
    var customPhrasesSavedHint by remember { mutableStateOf("") }
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("离线唤醒与快捷方式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = ui.kwsLiveStatus,
                    color = if (ui.kwsLiveStatus.startsWith("监听中")) theme.accentEmerald else theme.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "• 离线唤醒：本地跑极轻模型不联网不花钱，喊出唤醒词即震动弹出灵动岛接通 Muse 语音。\n" +
                    "• 快捷方式：设为「默认数字助理」后可长按电源键 / 蓝牙耳机键 0 耗电唤醒；下拉控制中心可添加「呼叫 Muse」磁贴。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("启用离线语音唤醒", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(checked = ui.kwsEnabled, onCheckedChange = actions.onToggleKws, colors = RingSwitchColors())
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("仅亮屏时监听（息屏释放麦克风省电）", color = theme.textSecondary, fontSize = 13.sp)
                Switch(
                    checked = ui.kwsScreenOnOnly,
                    onCheckedChange = actions.onToggleKwsScreenOnOnly,
                    enabled = ui.kwsEnabled,
                    colors = RingSwitchColors(),
                )
            }

            // 双唤醒引擎切换：官方 Hey Muse / 自定义中文离线唤醒词
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (theme.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ModeSegmentChip(
                    label = WakeEngineMode.OFFICIAL_HEY_MUSE.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.OFFICIAL_HEY_MUSE,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.OFFICIAL_HEY_MUSE) },
                    modifier = Modifier.weight(1f),
                )
                ModeSegmentChip(
                    label = WakeEngineMode.CUSTOM_CHINESE_KWS.label,
                    selected = ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS,
                    onClick = { actions.onChangeKwsEngineMode(WakeEngineMode.CUSTOM_CHINESE_KWS) },
                    modifier = Modifier.weight(1f),
                )
            }

            if (ui.kwsEngineMode == WakeEngineMode.CUSTOM_CHINESE_KWS) {
                OutlinedTextField(
                    value = customPhrasesDraft,
                    onValueChange = {
                        customPhrasesDraft = it
                        customPhrasesSavedHint = ""
                    },
                    label = { Text("自定义中文唤醒词（逗号分隔，建议 3~4 字）") },
                    placeholder = { Text("例如：你好灵响, 嘿小助手") },
                    singleLine = false,
                    maxLines = 2,
                    colors = RingTextFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            actions.onSaveKwsCustomPhrases(customPhrasesDraft)
                            customPhrasesSavedHint = "已保存并重启离线唤醒词监听"
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = RingPrimaryButtonColors(),
                    ) {
                        Text("保存并生效", fontSize = 12.5.sp)
                    }
                    if (customPhrasesSavedHint.isNotBlank()) {
                        Text(customPhrasesSavedHint, color = theme.accentEmerald, fontSize = 11.5.sp)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onStartMuseDirectCall,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                ) {
                    Text("发起语音通话", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = actions.onOpenDefaultAssistantSettings,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("默认数字助理", fontSize = 12.5.sp)
                }
            }
        }
    }

    val vpStatus = ui.vpStatus
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = theme.accentEmerald, modifier = Modifier.size(18.dp))
                    Text("端侧声纹锁（CAM++）", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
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
                val hintIndex = (vpStatus?.enrolledCount ?: 0).coerceIn(0, VOICEPRINT_PROMPTS.lastIndex)
                Text(VOICEPRINT_PROMPTS[hintIndex], color = theme.accentPrimary, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onToggleVoiceprintRecord,
                    enabled = !ui.isProcessingVp && (vpStatus?.ready == true),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.isRecordingVp) theme.accentRed else theme.accentPrimary,
                        contentColor = Color.White,
                        disabledContainerColor = theme.divider.copy(alpha = 0.55f),
                        disabledContentColor = theme.textMuted,
                    ),
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            ui.isProcessingVp -> "提取中..."
                            ui.isRecordingVp -> String.format("停止（%.1fs）", ui.recordingSec)
                            else -> "录制声纹"
                        },
                        fontSize = 13.sp,
                    )
                }
                OutlinedButton(
                    onClick = actions.onRefreshVoiceprint,
                    enabled = !ui.isRecordingVp && !ui.isProcessingVp,
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("刷新", fontSize = 12.5.sp)
                }
                if (vpStatus?.enrolled == true) {
                    OutlinedButton(
                        onClick = actions.onClearVoiceprint,
                        enabled = !ui.isRecordingVp && !ui.isProcessingVp,
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("清空", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

/** 二级页 5：文件与通知白名单。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilesAndNotifsSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    val theme = LocalRingTheme.current
    val fileSettings = ui.fileSettings
    val capOptions = listOf(0, 5, 10, 25, 50)

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("文件自动下载策略", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "满足体积上限与网络条件时自动保存，超限时通过灵动岛弹窗请求手动确认。",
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
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) theme.accentPrimary else theme.divider.copy(alpha = 0.5f))
                            .bouncyClick { actions.onFileSettingsChange(fileSettings.copy(autoDownloadMaxMb = cap)) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = if (cap == 0) "全部手动确认" else "<= $cap MB",
                            color = if (selected) Color.White else theme.textSecondary,
                            fontSize = 12.sp,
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
                Text("图片自动保存至相册", color = theme.textPrimary, fontSize = 13.5.sp)
                Switch(
                    checked = fileSettings.saveImagesToGallery,
                    onCheckedChange = { actions.onFileSettingsChange(fileSettings.copy(saveImagesToGallery = it)) },
                    colors = RingSwitchColors(),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(Icons.Rounded.MarkEmailRead, contentDescription = null, tint = theme.accentPrimary, modifier = Modifier.size(18.dp))
                    Text("通知与短信白名单转发", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(
                    checked = ui.notifForwardEnabled,
                    onCheckedChange = actions.onToggleNotifForward,
                    colors = RingSwitchColors(),
                )
            }
            Text(
                text = "仅转发勾选应用的通知与快递取件码；登录、支付与银行验证码在本地直接拦截，不离开设备。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Text(
                text = "已转发 ${ui.notifStats.first} 条 · 本地拦截验证码 ${ui.notifStats.second} 条",
                color = theme.accentEmerald,
                fontSize = 12.sp,
            )
            Button(
                onClick = actions.onOpenNotifListenerSettings,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald.copy(alpha = 0.16f) else theme.accentPrimary,
                    contentColor = if (ui.hasNotificationListenerPermission) theme.accentEmerald else Color.White,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (ui.hasNotificationListenerPermission) "通知使用权已开启" else "前往系统设置开启通知使用权",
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
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (checked) theme.accentPrimary else theme.divider.copy(alpha = 0.5f))
                            .bouncyClick { actions.onToggleNotifPreset(preset, !checked) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = preset.label,
                            color = if (checked) Color.White else theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

/** 二级页 6：系统保活与透明 Root 增强独立开关。 */
@Composable
private fun RootGuardSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current
    val rootAvailable = ui.rootStatus?.available == true

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (rootAvailable) (ui.rootStatus?.detail ?: "已获取 Root 权限") else "标准无 Root 模式",
                color = if (rootAvailable) theme.accentEmerald else theme.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "所有 Root 操作均独立隔离于 feature-root 并完全透明。下方每一项均可单独开启或撤销，开关状态实时读取自当前系统配置。",
                color = theme.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = actions.onApplyRootGuard,
                    enabled = rootAvailable && !ui.rootRunning,
                    shape = RoundedCornerShape(10.dp),
                    colors = RingPrimaryButtonColors(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (ui.rootRunning) "正在执行..." else "一键全部开启", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = actions.onRefreshRootRules,
                    enabled = !ui.rootRunning,
                    shape = RoundedCornerShape(10.dp),
                    border = RingOutlinedButtonBorder(),
                    colors = OutlinedButtonDefaultsColor(),
                ) {
                    Text("刷新状态", fontSize = 13.sp)
                }
            }
            if (ui.rootActionMsg.isNotBlank()) {
                Text(ui.rootActionMsg, color = theme.accentPrimary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }

    // 7 项系统保活与权限独立开关 + 1 项强力叫醒音量开关
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Root 细粒度能力开关（实时系统状态）",
                color = theme.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            RootGuardRule.entries.forEachIndexed { idx, rule ->
                val checked = ui.rootRuleStates[rule] == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.title, color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(rule.description, color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                        Text(rule.commandHint, color = theme.textMuted, fontSize = 10.5.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = checked,
                        onCheckedChange = { next -> actions.onToggleRootRule(rule, next) },
                        enabled = rootAvailable && !ui.rootRunning,
                        colors = RingSwitchColors(),
                    )
                }
                if (idx < RootGuardRule.entries.lastIndex) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(theme.divider),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(theme.divider),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("强力叫醒自动拉高铃声音量", color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text("仅在 alarm_wakeup 叫醒模式下生效，自动将闹钟音量拉至 75%。", color = theme.textSecondary, fontSize = 11.5.sp)
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = ui.rootForceUnmute,
                    onCheckedChange = actions.onToggleRootForceUnmute,
                    enabled = rootAvailable,
                    colors = RingSwitchColors(),
                )
            }
        }
    }

    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("配置向导", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            OutlinedButton(
                onClick = onReplayOnboarding,
                shape = RoundedCornerShape(10.dp),
                border = RingOutlinedButtonBorder(),
                colors = OutlinedButtonDefaultsColor(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("重新启动初始化引导", fontSize = 13.sp)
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
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
private fun SettingsMenuRow(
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
private fun SettingsDivider() {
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
private fun ThemeChoiceTile(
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
private fun DemoIslandButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = if (theme.isDark) 0.16f else 0.10f))
            .border(0.6.dp, accent.copy(alpha = 0.30f), shape)
            .bouncyClick(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(label, color = theme.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
private fun LabeledSlider(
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
private fun RingSwitchColors(): androidx.compose.material3.SwitchColors {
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
private fun RingPrimaryButtonColors() = ButtonDefaults.buttonColors(
    containerColor = LocalRingTheme.current.accentPrimary,
    contentColor = Color.White,
    disabledContainerColor = LocalRingTheme.current.divider.copy(alpha = 0.55f),
    disabledContentColor = LocalRingTheme.current.textMuted,
)

@Composable
private fun RingOutlinedButtonBorder(): BorderStroke = BorderStroke(
    width = 0.8.dp,
    color = if (LocalRingTheme.current.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
)

@Composable
private fun OutlinedButtonDefaultsColor() = ButtonDefaults.outlinedButtonColors(
    contentColor = LocalRingTheme.current.textPrimary,
    disabledContentColor = LocalRingTheme.current.textMuted,
)

@Composable
private fun RingTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LocalRingTheme.current.textPrimary,
    unfocusedTextColor = LocalRingTheme.current.textPrimary,
    focusedBorderColor = LocalRingTheme.current.accentPrimary,
    unfocusedBorderColor = if (LocalRingTheme.current.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
    focusedLabelColor = LocalRingTheme.current.accentPrimary,
    unfocusedLabelColor = LocalRingTheme.current.textSecondary,
    cursorColor = LocalRingTheme.current.accentPrimary,
)
