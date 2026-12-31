package dev.ringagent.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import dev.ringagent.call.bouncyClick

/**
 * 灵响 RingAgent BETA 0.2 主容器（方案 B：微信式底部三标签导航 + 独立设置二级推入 + 首次引导层）。
 */
@Composable
fun RingAppShell(
    ui: RingAppUiState,
    actions: RingAppActions,
) {
    var activeTab by rememberSaveable { mutableStateOf(RingMainTab.CHAT) }
    var activeSettingsRoute by rememberSaveable { mutableStateOf<SettingsRoute?>(null) }
    var showOnboarding by rememberSaveable(ui.appearance.onboardingCompleted) {
        mutableStateOf(!ui.appearance.onboardingCompleted)
    }

    // 在设置二级页面按系统返回键时平滑退回设置主菜单
    BackHandler(enabled = !showOnboarding && activeSettingsRoute != null) {
        activeSettingsRoute = null
    }

    ProvideRingTheme(appearance = ui.appearance) {
        LiquidGlassBackground {
            AnimatedContent(
                targetState = showOnboarding to activeSettingsRoute,
                transitionSpec = {
                    val (fromOb, fromRoute) = initialState
                    val (toOb, toRoute) = targetState
                    when {
                        // 从主界面推入二级设置页：经典 iOS/Telegram 右侧推入
                        !fromOb && !toOb && fromRoute == null && toRoute != null -> {
                            (slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(220))) togetherWith
                                (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 4 } + fadeOut(tween(180)))
                        }
                        // 从二级设置页退回设置主菜单：左侧回弹
                        !fromOb && !toOb && fromRoute != null && toRoute == null -> {
                            (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { -it / 4 } + fadeIn(tween(220))) togetherWith
                                (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(180)))
                        }
                        else -> {
                            (fadeIn(tween(260)) + scaleIn(initialScale = 0.97f, animationSpec = tween(260))) togetherWith
                                fadeOut(tween(180))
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
                            onBack = { activeSettingsRoute = null },
                            onReplayOnboarding = {
                                activeSettingsRoute = null
                                showOnboarding = true
                            },
                        )
                    }
                    else -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            val bottomBarReserve = 78.dp
                            AnimatedContent(
                                targetState = activeTab,
                                transitionSpec = {
                                    fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                                        fadeOut(tween(140, easing = FastOutSlowInEasing))
                                },
                                label = "mainTabContent",
                                modifier = Modifier.fillMaxSize(),
                            ) { tab ->
                                when (tab) {
                                    RingMainTab.CHAT -> ChatScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = bottomBarReserve,
                                        onJumpToConnectionSettings = {
                                            activeTab = RingMainTab.SETTINGS
                                            activeSettingsRoute = SettingsRoute.CONNECTION
                                        },
                                    )
                                    RingMainTab.FEED -> FeedScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = bottomBarReserve,
                                    )
                                    RingMainTab.SETTINGS -> SettingsHomeScreen(
                                        ui = ui,
                                        actions = actions,
                                        bottomBarInset = bottomBarReserve,
                                        onOpenRoute = { route -> activeSettingsRoute = route },
                                        onReplayOnboarding = { showOnboarding = true },
                                    )
                                }
                            }

                            // 底部微信式三标签悬浮毛玻璃导航栏
                            FloatingGlassBottomBar(
                                activeTab = activeTab,
                                feedBadgeCount = ui.feedItems.size,
                                onSelectTab = { activeTab = it },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingGlassBottomBar(
    activeTab: RingMainTab,
    feedBadgeCount: Int,
    onSelectTab: (RingMainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val shape = RoundedCornerShape(28.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(shape)
            .background(
                theme.navBarBg.copy(
                    alpha = (theme.appearance.glassOpacity + 0.20f).coerceIn(0.68f, 0.96f)
                )
            )
            .border(1.dp, theme.glassBorderTop, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BottomTabItem(
            tab = RingMainTab.CHAT,
            selected = activeTab == RingMainTab.CHAT,
            icon = if (activeTab == RingMainTab.CHAT) Icons.Rounded.ChatBubble else Icons.Rounded.ChatBubbleOutline,
            badgeText = null,
            onClick = { onSelectTab(RingMainTab.CHAT) },
            modifier = Modifier.weight(1f),
        )
        BottomTabItem(
            tab = RingMainTab.FEED,
            selected = activeTab == RingMainTab.FEED,
            icon = Icons.Rounded.DynamicFeed,
            badgeText = if (feedBadgeCount > 0) feedBadgeCount.coerceAtMost(99).toString() else null,
            onClick = { onSelectTab(RingMainTab.FEED) },
            modifier = Modifier.weight(1f),
        )
        BottomTabItem(
            tab = RingMainTab.SETTINGS,
            selected = activeTab == RingMainTab.SETTINGS,
            icon = Icons.Rounded.Settings,
            badgeText = null,
            onClick = { onSelectTab(RingMainTab.SETTINGS) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BottomTabItem(
    tab: RingMainTab,
    selected: Boolean,
    icon: ImageVector,
    badgeText: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val pillRadius by animateDpAsState(
        targetValue = if (selected) 22.dp else 16.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "tabPill",
    )

    Row(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(pillRadius))
            .background(
                if (selected) theme.accentPrimary.copy(alpha = if (theme.isDark) 0.24f else 0.14f)
                else Color.Transparent
            )
            .bouncyClick(scaleDown = 0.94f, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = tab.title,
            tint = if (selected) theme.accentPrimary else theme.textSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = tab.title,
            color = if (selected) theme.accentPrimary else theme.textSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(start = 6.dp),
        )
        if (!badgeText.isNullOrBlank() && !selected) {
            Box(
                modifier = Modifier
                    .padding(start = 5.dp)
                    .clip(CircleShape)
                    .background(theme.accentPrimary.copy(alpha = 0.22f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = badgeText,
                    color = theme.accentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
