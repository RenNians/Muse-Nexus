package dev.ringagent.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import dev.ringagent.call.LiquidGlassBackground
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.ProvideRingTheme

/**
 * Nexus 主框架（方案 B：贴底 Apple / 微信式三标签原生磨砂底栏 + 二级页面平滑推入）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RingAppShell(
    ui: RingAppUiState,
    actions: RingAppActions,
    requestedSettingsRoute: SettingsRoute? = null,
    onConsumeRequestedSettingsRoute: () -> Unit = {},
) {
    var activeTab by rememberSaveable { mutableStateOf(RingMainTab.CHAT) }
    var activeSettingsRoute by rememberSaveable { mutableStateOf<SettingsRoute?>(null) }
    var activeImagePreview by remember { mutableStateOf<ChatImagePreviewRequest?>(null) }
    var showAvatarPreview by remember { mutableStateOf(false) }
    var showOnboarding by rememberSaveable(ui.appearance.onboardingCompleted) {
        mutableStateOf(!ui.appearance.onboardingCompleted)
    }
    LaunchedEffect(requestedSettingsRoute) {
        if (requestedSettingsRoute != null) {
            showOnboarding = false
            activeTab = RingMainTab.SETTINGS
            activeSettingsRoute = requestedSettingsRoute
            onConsumeRequestedSettingsRoute()
        }
    }
    val imeVisible = WindowInsets.isImeVisible

    BackHandler(
        enabled = !showOnboarding &&
            activeSettingsRoute != null &&
            activeImagePreview == null &&
            !showAvatarPreview,
    ) {
        activeSettingsRoute = null
    }

    ProvideRingTheme(appearance = ui.appearance) {
        LiquidGlassBackground {
            Box(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = showOnboarding to activeSettingsRoute,
                transitionSpec = {
                    val (fromOb, fromRoute) = initialState
                    val (toOb, toRoute) = targetState
                    when {
                        !fromOb && !toOb && fromRoute == null && toRoute != null -> {
                            (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 4 } + fadeOut(tween(160)))
                        }
                        !fromOb && !toOb && fromRoute != null && toRoute == null -> {
                            (slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 4 } + fadeIn(tween(180))) togetherWith
                                (slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(160)))
                        }
                        else -> {
                            fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                        }
                    }
                },
                label = "rootNav",
            ) { (isOnboarding, settingsRoute) ->
                when {
                    isOnboarding -> {
                        OnboardingFlow(
                            ui = ui,
                            actions = actions,
                            onFinish = {
                                showOnboarding = false
                                actions.onCompleteOnboarding()
                            },
                        )
                    }
                    settingsRoute != null -> {
                        SettingsSubPage(
                            route = settingsRoute,
                            ui = ui,
                            actions = actions,
                            avatarPreviewOpen = showAvatarPreview,
                            onOpenAvatarPreview = { showAvatarPreview = true },
                            onBack = { activeSettingsRoute = null },
                            onReplayOnboarding = {
                                activeSettingsRoute = null
                                showOnboarding = true
                            },
                        )
                    }
                    else -> {
                        // 统一由最外层单次消费 imePadding，且键盘弹起时隐藏底部导航栏，彻底消除输入框与键盘之间的黑空隙
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding(),
                        ) {
                            AnimatedContent(
                                targetState = activeTab,
                                transitionSpec = {
                                    fadeIn(tween(160, easing = FastOutSlowInEasing)) togetherWith
                                        fadeOut(tween(110, easing = FastOutSlowInEasing))
                                },
                                label = "mainTabContent",
                                modifier = Modifier.weight(1f),
                            ) { tab ->
                                when (tab) {
                                    RingMainTab.CHAT -> ChatScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = 0.dp,
                                        avatarPreviewOpen = showAvatarPreview,
                                        onOpenAvatarPreview = { showAvatarPreview = true },
                                        onJumpToConnectionSettings = {
                                            activeTab = RingMainTab.SETTINGS
                                            activeSettingsRoute = SettingsRoute.CONNECTION
                                        },
                                        onOpenImagePreview = { activeImagePreview = it },
                                    )
                                    RingMainTab.FEED -> FeedScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = 0.dp,
                                        onOpenNotificationForwarding = {
                                            activeTab = RingMainTab.SETTINGS
                                            activeSettingsRoute = SettingsRoute.NOTIFICATION_FORWARDING
                                        },
                                    )
                                    RingMainTab.SETTINGS -> SettingsHomeScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = 0.dp,
                                        onOpenRoute = { route -> activeSettingsRoute = route },
                                        onReplayOnboarding = { showOnboarding = true },
                                    )
                                }
                            }

                            // 仅在软键盘未弹起时显示底部三标签栏，确保聊天输入框紧贴键盘上沿
                            if (!imeVisible) {
                                NativeStyleBottomBar(
                                    activeTab = activeTab,
                                    feedBadgeCount = ui.feedItems.size,
                                    onSelectTab = { activeTab = it },
                                )
                            }
                        }
                    }
                }
            }

            activeImagePreview?.let { request ->
                ChatImageViewerOverlay(
                    request = request,
                    onDismiss = { activeImagePreview = null },
                )
            }

            if (showAvatarPreview) {
                MuseAvatarPreviewOverlay(
                    displayName = ui.museUi.museName?.ifBlank { "Muse" } ?: "Muse",
                    turnState = ui.cloudTurnState,
                    appearance = ui.appearance,
                    onUpdateAppearance = actions.onUpdateAppearance,
                    onOpenConnectionSettings = {
                        activeTab = RingMainTab.SETTINGS
                        activeSettingsRoute = SettingsRoute.CONNECTION
                    },
                    onDismiss = { showAvatarPreview = false },
                )
            }
            }
        }
    }
}

@Composable
private fun NativeStyleBottomBar(
    activeTab: RingMainTab,
    feedBadgeCount: Int,
    onSelectTab: (RingMainTab) -> Unit,
) {
    val theme = LocalRingTheme.current
    val bgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.08f).coerceIn(0.50f, 0.94f)
    } else {
        0.97f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.navBarBg.copy(alpha = bgAlpha))
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomTabItem(
                label = RingMainTab.CHAT.title,
                selected = activeTab == RingMainTab.CHAT,
                selectedIcon = Icons.Rounded.ChatBubble,
                unselectedIcon = Icons.Outlined.ChatBubbleOutline,
                badgeCount = 0,
                onClick = { onSelectTab(RingMainTab.CHAT) },
                modifier = Modifier.weight(1f),
            )
            BottomTabItem(
                label = RingMainTab.FEED.title,
                selected = activeTab == RingMainTab.FEED,
                selectedIcon = Icons.Rounded.DynamicFeed,
                unselectedIcon = Icons.Outlined.DynamicFeed,
                badgeCount = if (activeTab == RingMainTab.FEED) 0 else feedBadgeCount,
                onClick = { onSelectTab(RingMainTab.FEED) },
                modifier = Modifier.weight(1f),
            )
            BottomTabItem(
                label = RingMainTab.SETTINGS.title,
                selected = activeTab == RingMainTab.SETTINGS,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                badgeCount = 0,
                onClick = { onSelectTab(RingMainTab.SETTINGS) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomTabItem(
    label: String,
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val tint = if (selected) theme.accentPrimary else theme.textMuted

    Column(
        modifier = modifier
            .height(54.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            Icon(
                imageVector = if (selected) selectedIcon else unselectedIcon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(start = 14.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(theme.accentRed),
                )
            }
        }
        Text(
            text = label,
            color = tint,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
