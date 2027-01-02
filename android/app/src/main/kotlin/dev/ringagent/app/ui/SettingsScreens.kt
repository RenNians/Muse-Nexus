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
import androidx.compose.foundation.layout.widthIn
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
import dev.ringagent.app.ui.onboarding.OnboardingContentCatalog
import dev.ringagent.app.ui.onboarding.VoiceprintEnrollmentCard
import dev.ringagent.call.bouncyClick
import dev.ringagent.call.rememberWallpaperBitmap
import dev.ringagent.root.RootGuardRule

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

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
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
                            title = "桌面小组件添加指引",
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
    }

    if (showWidgetPickerDialog) {
        AlertDialog(
            onDismissRequest = { showWidgetPickerDialog = false },
            title = { Text("如何添加 Nexus 桌面小组件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Nexus 提供「伴侣宽卡 (4×2)」与「迷你方卡 (2×2)」两款自动适配深浅色的毛玻璃桌面卡片。为兼容各品牌安卓桌面，请按以下三步手动添加：",
                        fontSize = 12.5.sp,
                        color = theme.textSecondary,
                        lineHeight = 18.sp,
                    )
                    OnboardingContentCatalog.manualWidgetSteps.forEach { step ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${step.index}. ${step.title}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.textPrimary,
                            )
                            Text(
                                text = step.detail,
                                fontSize = 12.sp,
                                color = theme.textSecondary,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showWidgetPickerDialog = false }) {
                    Text("我知道了")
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
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp)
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
                        SettingsRoute.DYNAMIC_ISLAND -> DynamicIslandSettingsContent(ui = ui, actions = actions)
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
}
