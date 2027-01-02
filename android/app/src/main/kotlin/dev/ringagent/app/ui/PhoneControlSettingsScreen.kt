// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.ringagent.app.DynamicIslandController
import dev.ringagent.app.MuseToolPermissionsStore
import dev.ringagent.app.NexusForegroundService
import dev.ringagent.app.control.PhoneControlAccessibilityService
import dev.ringagent.app.control.PhoneControlCoordinator
import dev.ringagent.app.control.PhoneControlEngineKind
import dev.ringagent.app.control.PhoneControlEngineStatus
import dev.ringagent.app.control.PhoneControlPolicy
import dev.ringagent.app.control.PhoneControlStore
import dev.ringagent.app.control.TapFeedbackOverlay
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LocalRingTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

private enum class PhoneControlTab(val label: String) {
    OVERVIEW("总控与引擎"),
    WHITELIST("应用白名单"),
    AUDIT("操控记录"),
}

/**
 * 6B 实验性受控手机操控专属二级设置页（三标签分段：总控与引擎 / 应用白名单 / 操控记录）。
 */
@Composable
fun PhoneControlSettingsScreen(
    onOpenToolPermissions: () -> Unit,
    onFlushPendingSync: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    var activeTab by rememberSaveable { mutableStateOf(PhoneControlTab.OVERVIEW) }
    val auditLogs by PhoneControlStore.auditLogs.collectAsState()
    val config by PhoneControlStore.config.collectAsState()

    DisposableEffect(Unit) {
        onDispose { onFlushPendingSync() }
    }

    val barBgAlpha = if (theme.appearance.hasWallpaper) {
        (theme.appearance.glassOpacity + 0.04f).coerceIn(0.45f, 0.90f)
    } else {
        0.95f
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.navBarBg.copy(alpha = barBgAlpha))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(theme.divider.copy(alpha = if (theme.isDark) 0.28f else 0.35f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                PhoneControlTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    val title = when (tab) {
                        PhoneControlTab.WHITELIST ->
                            if (config.allowedPackages.isNotEmpty()) "${tab.label} (${config.allowedPackages.size})" else tab.label
                        PhoneControlTab.AUDIT ->
                            if (auditLogs.isNotEmpty()) "${tab.label} (${auditLogs.size})" else tab.label
                        PhoneControlTab.OVERVIEW -> tab.label
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) theme.canvasElevated else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            color = if (selected) theme.textPrimary else theme.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(theme.divider),
        )

        when (activeTab) {
            PhoneControlTab.OVERVIEW -> PhoneControlOverviewTab(
                onJumpToWhitelist = { activeTab = PhoneControlTab.WHITELIST },
                onOpenToolPermissions = onOpenToolPermissions,
                modifier = Modifier.weight(1f),
            )
            PhoneControlTab.WHITELIST -> PhoneControlWhitelistTab(
                modifier = Modifier.weight(1f),
            )
            PhoneControlTab.AUDIT -> PhoneControlAuditTab(
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PhoneControlOverviewTab(
    onJumpToWhitelist: () -> Unit,
    onOpenToolPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalRingTheme.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val coordinator = remember { PhoneControlCoordinator.getInstance(context) }
    val config by PhoneControlStore.config.collectAsState()
    val liveState by coordinator.liveState.collectAsState()
    val enabledTools by MuseToolPermissionsStore.enabledTools.collectAsState()
    val activeA11yService by PhoneControlAccessibilityService.activeService.collectAsState()

    var engineStatuses by remember { mutableStateOf<List<PhoneControlEngineStatus>>(emptyList()) }
    var probingEngines by remember { mutableStateOf(false) }
    var probeTick by remember { mutableIntStateOf(0) }
    var showRiskDialog by remember { mutableStateOf(false) }
    var riskChecked by remember { mutableStateOf(false) }

    // 1. 从系统无障碍/Shizuku 授权页返回前景时自动清缓存重探活，彻底修复授权后仍显示「去开启」。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coordinator.invalidateEngineCache()
                probeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 2. 监听 Shizuku 授权弹窗结果回调，授权通过当场自动变绿。
    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ ->
            coordinator.invalidateEngineCache()
            probeTick++
        }
        runCatching { Shizuku.addRequestPermissionResultListener(listener) }
        onDispose { runCatching { Shizuku.removeRequestPermissionResultListener(listener) } }
    }

    // 3. 实时响应无障碍服务连接/断开流 + 手动/返回触发探活。
    LaunchedEffect(probeTick, activeA11yService) {
        probingEngines = true
        engineStatuses = coordinator.probeEngineStatuses(forceRefresh = true)
        probingEngines = false
    }

    val activeEngineKind = remember(config.engineMode, engineStatuses) {
        PhoneControlPolicy.resolveEngine(config.engineMode, engineStatuses)
    }
    val enabledControlToolCount = remember(enabledTools) {
        enabledTools.count { PhoneControlPolicy.isControlTool(it) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (liveState.emergencyStopped) {
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 12.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(theme.accentRed.copy(alpha = 0.12f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("当前处于安全急停锁定状态", color = theme.accentRed, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = liveState.emergencyReason.ifBlank { "用户已触发急停，所有云端手机操控请求都会被拒绝。" },
                        color = theme.textPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                    Button(
                        onClick = { coordinator.clearEmergencyStop() },
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accentRed, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("解除急停锁定并重置步数", fontSize = 13.sp)
                    }
                }
            }
        }

        // 卡片 1：总开关与快捷操作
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("实验性受控手机操控总开关", color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (config.masterEnabled) {
                                "已开启 · 白名单 ${config.allowedPackages.size} 应用 · 已开操控工具 $enabledControlToolCount/6"
                            } else {
                                "默认关闭 · 关闭时协议层彻底隐藏全部 ${PhoneControlPolicy.controlToolIds.size} 项操控工具"
                            },
                            color = if (config.masterEnabled) theme.accentEmerald else theme.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = config.masterEnabled,
                        onCheckedChange = { wantOn ->
                            if (wantOn && !config.riskAccepted) {
                                riskChecked = false
                                showRiskDialog = true
                            } else {
                                PhoneControlStore.setMasterEnabled(context, enabled = wantOn)
                                if (wantOn) {
                                    runCatching {
                                        ContextCompat.startForegroundService(
                                            context,
                                            Intent(context, NexusForegroundService::class.java).apply {
                                                action = NexusForegroundService.ACTION_ENSURE_CORE
                                            },
                                        )
                                    }
                                }
                            }
                        },
                        colors = RingSwitchColors(),
                    )
                }

                Text(
                    text = "锁屏/息屏、支付宝与银行/钱包、微信支付收银台、系统无障碍/权限/安装器、Root/Shizuku 管理器、密码框及 Nexus 自身均在不可绕过的硬黑名单内。",
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp,
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onJumpToWhitelist,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("管理白名单 (${config.allowedPackages.size})", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onOpenToolPermissions,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("工具细项 ($enabledControlToolCount/${PhoneControlPolicy.controlToolIds.size})", fontSize = 12.sp)
                    }
                }

                val basicControlIds = remember {
                    PhoneControlPolicy.controlToolIds.filterNot { it == PhoneControlPolicy.SCREENSHOT_TOOL_ID }
                }
                val missingBasicCount = basicControlIds.count { it !in enabledTools }
                if (config.masterEnabled && missingBasicCount > 0) {
                    Button(
                        onClick = {
                            basicControlIds.forEach { MuseToolPermissionsStore.setEnabled(context, it, true) }
                            Toast.makeText(context, "已一键开启全部 ${basicControlIds.size} 项基础操控工具（截屏保持独立开关）", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accentPrimary, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (enabledControlToolCount == 0) {
                                "一键开启 ${basicControlIds.size} 项基础操控工具（不含截屏）"
                            } else {
                                "一键补齐新增基础操控工具（缺 $missingBasicCount 项，含连续动作）"
                            },
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }
        }

        // 卡片 2：无障碍 + ADB (Shizuku) + Root 三引擎切换与实时状态
        PhoneControlEngineSelectorCard(
            selectedMode = config.engineMode,
            activeEngineKind = activeEngineKind,
            statuses = engineStatuses,
            probing = probingEngines,
            onSelectMode = {
                PhoneControlStore.setEngineMode(context, it)
                coordinator.invalidateEngineCache()
                probeTick++
            },
            onRefresh = {
                coordinator.invalidateEngineCache()
                probeTick++
            },
            onEngineAction = { kind ->
                when (kind) {
                    PhoneControlEngineKind.ACCESSIBILITY ->
                        runCatching { context.startActivity(PhoneControlAccessibilityService.buildAccessibilitySettingsIntent()) }
                    PhoneControlEngineKind.SHIZUKU -> {
                        val ok = coordinator.requestShizukuPermission()
                        val tip = if (ok) "已请求 Shizuku 授权，确认后点击上方「刷新状态」"
                        else "请先安装并启动 Shizuku（无线调试激活），再返回点击授权"
                        Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
                        scope.launch {
                            delay(1_200L)
                            probeTick++
                        }
                    }
                    PhoneControlEngineKind.ROOT -> probeTick++
                }
            },
        )

        // 卡片 3：三档操作确认节奏
        PhoneControlConfirmModeCard(
            selectedMode = config.confirmMode,
            onSelectMode = { PhoneControlStore.setConfirmMode(context, it) },
        )

        // 卡片 3.2：单轮连续步数上限（支持 20/40/80 或直接关闭上限，含手动清零）
        PhoneControlStepLimitCard(
            selectedMaxSteps = config.maxStepsPerSession,
            currentStepCount = liveState.stepCount,
            onSelectMaxSteps = { PhoneControlStore.setMaxStepsPerSession(context, it) },
            onResetSteps = { coordinator.resetSessionSteps("用户在设置页手动清零步数") },
        )

        // 卡片 3.5：端侧离线 PP-OCRv5 按需下载与补盲策略
        PhoneControlOcrCard(
            selectedMode = config.ocrMode,
            forcedPackageCount = config.ocrForcedPackages.size,
            onSelectMode = { PhoneControlStore.setOcrMode(context, it) },
        )

        // 卡片 4：落点光圈、高风险截屏子开关与快捷交互自测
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("点击/滑动落点光圈", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("执行点击或滑动时短暂闪现 0.6s 非拦截水波纹与轨迹，直观看到操作落点。", color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                    }
                    Switch(
                        checked = config.tapFeedbackEnabled,
                        onCheckedChange = { PhoneControlStore.setTapFeedbackEnabled(context, it) },
                        colors = RingSwitchColors(),
                    )
                }

                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(theme.divider))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("受控截屏子开关", color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "高风险 · 默认关",
                                color = theme.accentAmber,
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(theme.accentAmber.copy(alpha = 0.14f))
                                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
                            )
                        }
                        Text(
                            text = "开启后允许 nexus.ui_screenshot 对白名单非隐私页采集自适应高清图（<=68 KB，空树自动叠加坐标网格，支持 region 半屏放大），遇 FLAG_SECURE 或黑名单始终硬拒绝。",
                            color = theme.textSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
                            Text(
                                text = "兼容提示：当前系统低于 Android 11，无障碍引擎不支持系统截屏；如需截屏请切换至 ADB (Shizuku) 或 Root 引擎。",
                                color = theme.accentAmber,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                    Switch(
                        checked = config.screenshotEnabled,
                        onCheckedChange = { enabled ->
                            PhoneControlStore.setScreenshotEnabled(context, enabled)
                            MuseToolPermissionsStore.setEnabled(context, PhoneControlPolicy.SCREENSHOT_TOOL_ID, enabled)
                        },
                        colors = RingSwitchColors(),
                    )
                }

                if (config.screenshotEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("截图叠加 SoM 控件编号框", color = theme.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Text("在受控截屏上为可交互元素叠画 #ref 编号框（自动跳过密码框），提高纯图标界面点击准确率。", color = theme.textSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
                        }
                        Switch(
                            checked = config.somOverlayEnabled,
                            onCheckedChange = { PhoneControlStore.setSomOverlayEnabled(context, it) },
                            colors = RingSwitchColors(),
                        )
                    }
                }

                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(theme.divider))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { DynamicIslandController.showDemoPhoneControl(awaitingConfirmation = true) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("灵动岛急停演示", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            val dm = context.resources.displayMetrics
                            TapFeedbackOverlay(context).showTapRipple(dm.widthPixels / 2, dm.heightPixels / 2)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(9.dp),
                        border = RingOutlinedButtonBorder(),
                        colors = OutlinedButtonDefaultsColor(),
                    ) {
                        Text("测试落点光圈", fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    if (showRiskDialog) {
        PhoneControlRiskConfirmDialog(
            checked = riskChecked,
            onCheckedChange = { riskChecked = it },
            onConfirm = {
                showRiskDialog = false
                PhoneControlStore.setMasterEnabled(context, enabled = true, riskAcceptedNow = true)
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, NexusForegroundService::class.java).apply {
                            action = NexusForegroundService.ACTION_ENSURE_CORE
                        },
                    )
                }
            },
            onDismiss = { showRiskDialog = false },
        )
    }
}
