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
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.DeviceStatusField
import dev.ringagent.app.DeviceStatusPermissions
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.app.MuseToolCatalog
import dev.ringagent.app.MuseToolPermissionsStore
import dev.ringagent.app.NotificationForwardingStore
import dev.ringagent.app.NexusForegroundService
import dev.ringagent.app.BuildConfig
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.app.WallpaperFeedbackTone
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.RingThemeMode
import dev.ringagent.call.bouncyClick
import dev.ringagent.call.rememberWallpaperBitmap
import dev.ringagent.root.RootGuardRule

private val VOICEPRINT_PROMPTS = listOf(
    "示例 1：「你好 Nexus，请帮我查看今天的日程安排」",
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
    val context = LocalContext.current
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    val allowedStatusFields by DeviceStatusPermissions.allowed.collectAsState()
    val phoneControlConfig by dev.ringagent.app.control.PhoneControlStore.config.collectAsState()
    val notifConfigRevision by NotificationForwardingStore.configRevision.collectAsState()
    val enabledNotifAppCount = remember(notifConfigRevision) {
        NotificationForwardingStore.getEnabledApps(context).size
    }
    var musePage by remember { mutableStateOf("") }
    if (musePage == "tools") {
        MuseToolGuideScreen(
            onBack = { musePage = "" },
            onOpenToolPermissions = {
                musePage = ""
                onOpenRoute(SettingsRoute.TOOL_PERMISSIONS)
            },
        )
        return
    }
    if (musePage == "status") {
        MuseDeviceStatusScreen(onBack = { musePage = "" })
        return
    }
    if (musePage == "profile") {
        MuseProfilePromptScreen(onBack = { musePage = "" })
        return
    }
    if (musePage == "about") {
        AboutNexusScreen(onBack = { musePage = "" })
        return
    }
    val museOnline = ui.museUi.connectedVmId != null
    val avatarState by MuseAvatarRepository.state.collectAsState()
    var showWidgetPickerDialog by remember { mutableStateOf(false) }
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
                    MuseAvatarBadge(
                        displayName = ui.museUi.museName ?: "M",
                        size = 48.dp,
                        shape = CircleShape,
                        cropToPortrait = true,
                        contentZoom = ui.appearance.chatAvatarContentZoom,
                        animate = true,
                        fallbackBgColor = theme.accentPrimary,
                        fallbackTextColor = Color.White,
                        fallbackFontSize = 19.sp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ui.museUi.museName?.ifBlank { "Nexus" } ?: "Nexus",
                            color = theme.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        val clipCount = avatarState.availableClipKinds.size
                        Text(
                            text = buildString {
                                append("Nexus v${BuildConfig.VERSION_NAME} · ")
                                append(
                                    when {
                                        museOnline -> "官方通道在线"
                                        !ui.museUi.wakeChipLabel.isNullOrBlank() -> ui.museUi.wakeChipLabel
                                        ui.museUi.isPaired -> "已配对"
                                        else -> "未配对"
                                    }
                                )
                                if (clipCount > 0) append(" · 已同步 $clipCount 组动态形象")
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
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Apps,
                            iconBg = Color(0xFF2563EB),
                            title = "添加桌面小组件",
                            trailing = "4×2 / 2×2",
                            onClick = { showWidgetPickerDialog = true },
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
                            trailing = "官方原声",
                            onClick = { onOpenRoute(SettingsRoute.VOICE_AND_WAKE) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.CloudDownload,
                            iconBg = Color(0xFF32ADE6),
                            title = "文件传输",
                            trailing = if (ui.fileSettings.autoDownloadMaxMb == 0) {
                                "手动确认"
                            } else {
                                "<= ${ui.fileSettings.autoDownloadMaxMb} MB"
                            },
                            onClick = { onOpenRoute(SettingsRoute.FILES) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.NotificationsActive,
                            iconBg = Color(0xFFAF52DE),
                            title = "通知转发",
                            trailing = if (ui.notifForwardEnabled) {
                                "已开 · ${enabledNotifAppCount} 应用"
                            } else {
                                "已关闭"
                            },
                            onClick = { onOpenRoute(SettingsRoute.NOTIFICATION_FORWARDING) },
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

            // 分组 3：Muse 管家（工具隐私授权、状态细分授权、手册与个性化提示词均只存本机）
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsGroupTitle("Muse 管家")
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsMenuRow(
                            icon = Icons.Rounded.Security,
                            iconBg = Color(0xFF30D158),
                            title = "工具隐私授权",
                            trailing = "已开启 ${enabledTools.size} / ${MuseToolCatalog.tools.size}",
                            onClick = { onOpenRoute(SettingsRoute.TOOL_PERMISSIONS) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.PanTool,
                            iconBg = Color(0xFFFF453A),
                            title = "实验性手机操控",
                            trailing = if (phoneControlConfig.masterEnabled) {
                                "已开 · ${phoneControlConfig.allowedPackages.size} 应用"
                            } else {
                                "默认关闭"
                            },
                            onClick = { onOpenRoute(SettingsRoute.PHONE_CONTROL) },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Tune,
                            iconBg = Color(0xFFFF9F0A),
                            title = "手机状态授权",
                            trailing = if (allowedStatusFields.isEmpty()) {
                                "默认全关"
                            } else {
                                "已选 ${allowedStatusFields.size} / ${DeviceStatusField.entries.size}"
                            },
                            onClick = { musePage = "status" },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Description,
                            iconBg = Color(0xFF5E5CE6),
                            title = "Muse 工具手册",
                            trailing = "${MuseToolCatalog.tools.size} 项能力",
                            onClick = { musePage = "tools" },
                        )
                        SettingsDivider()
                        SettingsMenuRow(
                            icon = Icons.Rounded.Key,
                            iconBg = Color(0xFF00C7BE),
                            title = "我的偏好与提示词",
                            trailing = "本机生成",
                            onClick = { musePage = "profile" },
                        )
                    }
                }
            }

            // 分组 4：引导与数据
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsGroupTitle("通用")
                LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsMenuRow(
                            icon = Icons.Rounded.Info,
                            iconBg = Color(0xFF8E8E93),
                            title = "关于 Nexus",
                            trailing = "v${BuildConfig.VERSION_NAME}",
                            onClick = { musePage = "about" },
                        )
                        SettingsDivider()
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

    if (showWidgetPickerDialog) {
        AlertDialog(
            onDismissRequest = { showWidgetPickerDialog = false },
            title = { Text("选择桌面小组件尺寸") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "两款小组件均自动跟随系统深浅色切换液态毛玻璃风格，并展示同步的 Muse 上半身特写头像。",
                        fontSize = 12.5.sp,
                        color = theme.textSecondary,
                        lineHeight = 18.sp,
                    )
                    Button(
                        onClick = {
                            showWidgetPickerDialog = false
                            val pinned = dev.ringagent.app.widget.NexusAppWidgetProvider
                                .requestPinToHomeScreen(context)
                            val tip = if (pinned) {
                                "已请求系统桌面添加「Nexus 伴侣卡片 (4×2)」"
                            } else {
                                "请在手机桌面长按空白处 → 添加小组件 → 选择「Nexus 伴侣卡片 (4×2)」"
                            }
                            android.widget.Toast.makeText(context, tip, android.widget.Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("伴侣宽卡 (4×2) · 对话 / 语音 / 视频")
                    }
                    OutlinedButton(
                        onClick = {
                            showWidgetPickerDialog = false
                            val pinned = dev.ringagent.app.widget.NexusCompactWidgetProvider
                                .requestPinToHomeScreen(context)
                            val tip = if (pinned) {
                                "已请求系统桌面添加「Nexus 迷你卡片 (2×2)」"
                            } else {
                                "请在手机桌面长按空白处 → 添加小组件 → 选择「Nexus 迷你卡片 (2×2)」"
                            }
                            android.widget.Toast.makeText(context, tip, android.widget.Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("迷你方卡 (2×2) · 特写头像 + 对话 / 视频")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showWidgetPickerDialog = false }) {
                    Text("关闭")
                }
            },
        )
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
    avatarPreviewOpen: Boolean = false,
    onOpenAvatarPreview: () -> Unit = {},
    onBack: () -> Unit,
    onReplayOnboarding: () -> Unit,
) {
    val theme = LocalRingTheme.current
    var showDeviceStatusSubPage by remember(route) { mutableStateOf(false) }
    var showPhoneControlSubPage by remember(route) { mutableStateOf(false) }
    var showToolPermissionsFromControl by remember(route) { mutableStateOf(false) }
    if (route == SettingsRoute.TOOL_PERMISSIONS && showDeviceStatusSubPage) {
        MuseDeviceStatusScreen(onBack = { showDeviceStatusSubPage = false })
        return
    }
    if (route == SettingsRoute.TOOL_PERMISSIONS && showPhoneControlSubPage) {
        SettingsSubPage(
            route = SettingsRoute.PHONE_CONTROL,
            ui = ui,
            actions = actions,
            avatarPreviewOpen = avatarPreviewOpen,
            onOpenAvatarPreview = onOpenAvatarPreview,
            onBack = { showPhoneControlSubPage = false },
            onReplayOnboarding = onReplayOnboarding,
        )
        return
    }
    if (route == SettingsRoute.PHONE_CONTROL && showToolPermissionsFromControl) {
        SettingsSubPage(
            route = SettingsRoute.TOOL_PERMISSIONS,
            ui = ui,
            actions = actions,
            avatarPreviewOpen = avatarPreviewOpen,
            onOpenAvatarPreview = onOpenAvatarPreview,
            onBack = { showToolPermissionsFromControl = false },
            onReplayOnboarding = onReplayOnboarding,
        )
        return
    }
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

        if (route == SettingsRoute.TOOL_PERMISSIONS) {
            MuseToolSyncStickyBar(
                ui = ui,
                onForceSyncNow = actions.onForceSyncToolPermissions,
            )
        }

        if (route == SettingsRoute.NOTIFICATION_FORWARDING) {
            NotificationForwardingScreen(
                ui = ui,
                actions = actions,
                modifier = Modifier.weight(1f),
            )
        } else if (route == SettingsRoute.PHONE_CONTROL) {
            PhoneControlSettingsScreen(
                onOpenToolPermissions = { showToolPermissionsFromControl = true },
                onFlushPendingSync = actions.onFlushToolPermissionSync,
                modifier = Modifier.weight(1f),
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (route) {
                    SettingsRoute.APPEARANCE -> AppearanceSubContent(
                        ui = ui,
                        actions = actions,
                        avatarPreviewOpen = avatarPreviewOpen,
                        onOpenAvatarPreview = onOpenAvatarPreview,
                    )
                    SettingsRoute.DYNAMIC_ISLAND -> DynamicIslandSubContent(ui, actions)
                    SettingsRoute.CONNECTION -> ConnectionSubContent(ui, actions)
                    SettingsRoute.VOICE_AND_WAKE -> VoiceAndWakeSubContent(ui, actions)
                    SettingsRoute.FILES -> FilesSubContent(ui, actions)
                    SettingsRoute.NOTIFICATION_FORWARDING -> Unit
                    SettingsRoute.PHONE_CONTROL -> Unit
                    SettingsRoute.TOOL_PERMISSIONS -> MuseToolPermissionsSubContent(
                        ui = ui,
                        onOpenDeviceStatusPermissions = { showDeviceStatusSubPage = true },
                        onOpenPhoneControlSettings = { showPhoneControlSubPage = true },
                        onFlushPendingSync = actions.onFlushToolPermissionSync,
                    )
                    SettingsRoute.ROOT_GUARD -> RootGuardSubContent(ui, actions, onReplayOnboarding)
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/** 二级页 1：外观、深浅主题、自定义壁纸与毛玻璃调教（全官方中性文案 + 真实壁纸底预览）。 */
@Composable
private fun AppearanceSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
    avatarPreviewOpen: Boolean = false,
    onOpenAvatarPreview: () -> Unit = {},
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
                val feedbackColor = when (ui.wallpaperFeedbackTone) {
                    WallpaperFeedbackTone.PROGRESS -> theme.accentPrimary
                    WallpaperFeedbackTone.ERROR -> theme.accentRed
                    WallpaperFeedbackTone.SUCCESS -> theme.accentEmerald
                    WallpaperFeedbackTone.IDLE -> theme.textSecondary
                }
                Text(
                    text = ui.wallpaperFeedback,
                    color = feedbackColor,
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

    // 聊天顶栏 Muse 形象显示与缩放调节（1:1 所见即所得实时预览台）
    val museDisplayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse"
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("顶部 Muse 形象微调", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenAvatarPreview,
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("大屏预览", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            actions.onUpdateAppearance {
                                it.copy(
                                    chatAvatarSizeDp = 72f,
                                    chatAvatarTopOffsetDp = 6f,
                                    chatAvatarContentZoom = 1.0f,
                                )
                            }
                        },
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("恢复默认", fontSize = 12.sp)
                    }
                }
            }

            ChatHeaderLivePreviewStage(
                displayName = museDisplayName,
                appearance = cfg,
                animate = !avatarPreviewOpen,
                darkBackdrop = theme.isDark,
                onAvatarClick = onOpenAvatarPreview,
                modifier = Modifier.fillMaxWidth(),
            )

            LabeledSlider(
                label = "头像圆圈大小",
                valueText = "${cfg.chatAvatarSizeDp.toInt()} dp",
                value = cfg.chatAvatarSizeDp,
                valueRange = 54f..96f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarSizeDp = v) } },
            )
            LabeledSlider(
                label = "顶部高度位置",
                valueText = "+${cfg.chatAvatarTopOffsetDp.toInt()} dp",
                value = cfg.chatAvatarTopOffsetDp,
                valueRange = 0f..28f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarTopOffsetDp = v) } },
            )
            LabeledSlider(
                label = "头像内 3D 形象缩放（同步应用于桌面小组件）",
                valueText = String.format("%.2fx", cfg.chatAvatarContentZoom),
                value = cfg.chatAvatarContentZoom,
                valueRange = 0.60f..1.80f,
                onValueChange = { v -> actions.onUpdateAppearance { it.copy(chatAvatarContentZoom = v) } },
            )
        }
    }
}

/** 二级页 2：灵动岛配置与互动体验台（已抽离至独立模块 [DynamicIslandSettingsContent]）。 */
@Composable
private fun DynamicIslandSubContent(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    DynamicIslandSettingsContent(ui = ui, actions = actions)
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
            val statusColor = when {
                museUi.connectedVmId != null -> theme.accentEmerald
                museUi.wakePhase == dev.ringagent.app.WakePhase.NETWORK_ERROR ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.AUTH_EXPIRED ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.VM_UNAVAILABLE -> theme.accentRed
                museUi.wakePhase == dev.ringagent.app.WakePhase.WAKING ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.CHECKING ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE ||
                    museUi.wakePhase == dev.ringagent.app.WakePhase.COOLDOWN -> theme.accentAmber
                else -> theme.accentPrimary
            }
            Text(
                text = "当前状态：${museUi.linkStatus}",
                color = statusColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (museUi.connectedVmId == null && museUi.wakeDiagnosticTrace.isNotBlank()) {
                Text(
                    text = "最近诊断：${museUi.wakeDiagnosticTrace}",
                    color = theme.textMuted,
                    fontSize = 11.sp,
                )
            }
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
                if (museUi.connectedVmId == null && museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE) {
                    Button(
                        onClick = actions.onOpenOfficialMuseApp,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accentAmber,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("去官方 Muse App 唤醒（醒后自动连上）", fontSize = 12.5.sp, maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (museUi.connectedVmId == null) {
                        val wakeBusy = museUi.wakePhase == dev.ringagent.app.WakePhase.CHECKING
                        val inCooldown = museUi.wakePhase == dev.ringagent.app.WakePhase.COOLDOWN && museUi.wakeCooldownSeconds > 0
                        val wakeBtnLabel = when {
                            wakeBusy -> "正在检测..."
                            inCooldown -> "排队冷却（${museUi.wakeCooldownSeconds}s）"
                            museUi.wakePhase == dev.ringagent.app.WakePhase.SLEEPING_MANUAL_WAKE -> "重新检测"
                            else -> "唤醒并重连"
                        }
                        Button(
                            onClick = actions.onForceReconnectMuse,
                            enabled = !wakeBusy && !inCooldown,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = RingPrimaryButtonColors(),
                        ) {
                            Text(wakeBtnLabel, fontSize = 12.5.sp, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = actions.onUnpairMuse,
                        modifier = if (museUi.connectedVmId == null) Modifier.weight(1f) else Modifier,
                        shape = RoundedCornerShape(10.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("解除设备配对", fontSize = 12.5.sp)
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
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("语音引擎模式", color = theme.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "已固定为 Muse 官方直连：Noise XX 加密，原生双向实时语音，低延迟直达云端实例。本地声纹锁会在你开口后先在手机上验证，通过后才把声音送往官方通话。",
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
                    placeholder = { Text("例如：你好奈克瑟斯，嘿小助手") },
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

/** 二级页 5：文件自动下载策略。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilesSubContent(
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
private fun RingPrimaryButtonColors() = ButtonDefaults.buttonColors(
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
private fun RingTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = LocalRingTheme.current.textPrimary,
    unfocusedTextColor = LocalRingTheme.current.textPrimary,
    focusedBorderColor = LocalRingTheme.current.accentPrimary,
    unfocusedBorderColor = if (LocalRingTheme.current.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8),
    focusedLabelColor = LocalRingTheme.current.accentPrimary,
    unfocusedLabelColor = LocalRingTheme.current.textSecondary,
    cursorColor = LocalRingTheme.current.accentPrimary,
)
