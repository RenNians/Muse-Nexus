// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ringagent.app.ui.onboarding.OnboardingConnectMuseStep
import dev.ringagent.app.ui.onboarding.OnboardingPermissionStep
import dev.ringagent.app.ui.onboarding.OnboardingPrivacyAndReadyStep
import dev.ringagent.app.ui.onboarding.OnboardingStep
import dev.ringagent.app.ui.onboarding.OnboardingVoiceWakeStep
import dev.ringagent.app.ui.onboarding.OnboardingWelcomeStep
import dev.ringagent.call.LocalRingTheme
import dev.ringagent.call.bouncyClick

/**
 * 阶段七重构后的 5 步首次初始化引导总壳：
 * 1. 欢迎与外观 -> 2. 官方 BLE 配对 -> 3. 权限分层与受限设置排查 -> 4. 离线唤醒与声纹锁 -> 5. 隐私边界、灵动岛与小组件指引。
 *
 * 宽屏与折叠屏自动居中限宽（<= 600dp），防止卡片在大屏下被过度拉伸。
 */
@Composable
fun OnboardingFlow(
    ui: RingAppUiState,
    actions: RingAppActions,
    onFinish: () -> Unit,
) {
    val theme = LocalRingTheme.current
    // stepIndex 必须声明在子说明页提前返回之前，防止从工具手册/偏好页返回时重置回第 1 步。
    val steps = OnboardingStep.entries
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    var musePage by rememberSaveable { mutableStateOf("") }

    if (musePage == "tools") {
        MuseToolGuideScreen(onBack = { musePage = "" })
        return
    }
    if (musePage == "profile") {
        MuseProfilePromptScreen(onBack = { musePage = "" })
        return
    }

    val safeIndex = stepIndex.coerceIn(0, steps.lastIndex)
    val currentStepMeta = steps[safeIndex]

    // 首次安装停留在第 1 步时放行系统默认返回退后台，避免误触侧滑直接永久跳过引导；
    // 处于后续步骤或设置页主动重播引导时拦截返回用于回退一步或退出重播。
    BackHandler(enabled = safeIndex > 0 || ui.appearance.onboardingCompleted) {
        if (safeIndex > 0) stepIndex = safeIndex - 1 else onFinish()
    }

    val progress by animateFloatAsState(
        targetValue = (safeIndex + 1f) / steps.size.toFloat(),
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "obProgress",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "初始化引导 · ${safeIndex + 1} / ${steps.size} · ${currentStepMeta.shortLabel}",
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

            Spacer(Modifier.height(18.dp))

            AnimatedContent(
                targetState = currentStepMeta,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(180))
                    val exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { if (forward) -it / 5 else it / 5 } + fadeOut(tween(140))
                    enter togetherWith exit
                },
                label = "obStep",
                modifier = Modifier.weight(1f),
            ) { step ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (step) {
                        OnboardingStep.WELCOME_THEME -> OnboardingWelcomeStep(ui, actions)
                        OnboardingStep.CONNECT_MUSE -> OnboardingConnectMuseStep(ui, actions)
                        OnboardingStep.PERMISSIONS -> OnboardingPermissionStep(ui, actions)
                        OnboardingStep.VOICE_AND_WAKE -> OnboardingVoiceWakeStep(ui, actions)
                        OnboardingStep.PRIVACY_AND_READY -> OnboardingPrivacyAndReadyStep(
                            ui = ui,
                            actions = actions,
                            onOpenToolGuide = { musePage = "tools" },
                            onOpenProfilePrompt = { musePage = "profile" },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (safeIndex > 0) {
                    OutlinedButton(
                        onClick = { stepIndex = safeIndex - 1 },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, if (theme.isDark) Color(0xFF48484A) else Color(0xFFC6C6C8)),
                        modifier = Modifier.height(46.dp),
                    ) {
                        Text("上一步", color = theme.textPrimary, fontSize = 14.sp)
                    }
                }
                Button(
                    onClick = {
                        if (safeIndex < steps.lastIndex) stepIndex = safeIndex + 1 else onFinish()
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
                        text = if (safeIndex < steps.lastIndex) "继续" else "完成并进入对话",
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}
