// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlPolicyTest {

    private fun baseEnabledConfig(
        allowed: Set<String> = setOf("com.tencent.mm", "com.example.delivery", "com.example.browser"),
        confirmMode: PhoneControlConfirmMode = PhoneControlConfirmMode.HIGH_RISK_ONLY,
        screenshotEnabled: Boolean = false,
    ) = PhoneControlConfig(
        masterEnabled = true,
        riskAccepted = true,
        engineMode = PhoneControlEngineMode.AUTO,
        confirmMode = confirmMode,
        tapFeedbackEnabled = true,
        screenshotEnabled = screenshotEnabled,
        somOverlayEnabled = true,
        allowedPackages = allowed,
    )

    @Test
    fun masterSwitchOrRiskAcceptanceRequiredBeforeAnyControl() {
        val disabled = PhoneControlConfig(masterEnabled = false, riskAccepted = true, allowedPackages = setOf("com.example.app"))
        val d1 = PhoneControlPolicy.evaluateAction(
            config = disabled,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = "com.example.app",
        )
        assertTrue(d1 is PhoneControlDecision.Deny)
        assertEquals("experimental_control_disabled", (d1 as PhoneControlDecision.Deny).errorCode)

        val unaccepted = PhoneControlConfig(masterEnabled = true, riskAccepted = false, allowedPackages = setOf("com.example.app"))
        val d2 = PhoneControlPolicy.evaluateAction(
            config = unaccepted,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = "com.example.app",
        )
        assertTrue(d2 is PhoneControlDecision.Deny)
        assertEquals("experimental_control_disabled", (d2 as PhoneControlDecision.Deny).errorCode)
    }

    @Test
    fun emergencyStopAndLockscreenAlwaysHardBlock() {
        val cfg = baseEnabledConfig()
        val stopped = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_tap",
            actionType = PhoneControlActionType.TAP,
            foregroundPackage = "com.example.browser",
            emergencyStopped = true,
            targetLabel = "搜索",
        )
        assertEquals("USER_EMERGENCY_STOP", (stopped as PhoneControlDecision.Deny).errorCode)

        val locked = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = "com.example.browser",
            deviceLocked = true,
        )
        assertEquals("device_locked", (locked as PhoneControlDecision.Deny).errorCode)
    }

    @Test
    fun hardBlacklistCannotBeBypassedEvenIfInWhitelist() {
        val riskyPackages = listOf(
            "com.eg.android.AlipayGphone",
            "com.icbc",
            "com.unionpay",
            "com.android.settings",
            "com.android.packageinstaller",
            "com.topjohnwu.magisk",
            "me.weishu.kernelsu",
            "moe.shizuku.privileged.api",
            PhoneControlPolicy.SELF_PACKAGE,
        )
        val cfg = baseEnabledConfig(allowed = riskyPackages.toSet())
        riskyPackages.forEach { pkg ->
            assertTrue("$pkg 应命中不可豁免硬黑名单", PhoneControlPolicy.isHardBlacklistedPackage(pkg))
            val d = PhoneControlPolicy.evaluateAction(
                config = cfg,
                toolId = "nexus.ui_inspect",
                actionType = PhoneControlActionType.INSPECT,
                foregroundPackage = pkg,
            )
            assertTrue("$pkg 即使强行写入白名单也必须硬拒绝", d is PhoneControlDecision.Deny)
            assertEquals("hard_blacklisted_screen", (d as PhoneControlDecision.Deny).errorCode)
        }
    }

    @Test
    fun paymentCheckoutActivityInsideWhitelistedAppIsHardBlocked() {
        val cfg = baseEnabledConfig()
        val wechatPay = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_tap",
            actionType = PhoneControlActionType.TAP,
            foregroundPackage = "com.tencent.mm",
            foregroundActivity = "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            targetLabel = "确认",
        )
        assertTrue(wechatPay is PhoneControlDecision.Deny)
        assertEquals("hard_blacklisted_screen", (wechatPay as PhoneControlDecision.Deny).errorCode)

        val deliveryCashier = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = "com.example.delivery",
            foregroundActivity = "com.example.delivery.CashierActivity",
        )
        assertTrue(deliveryCashier is PhoneControlDecision.Deny)
    }

    @Test
    fun emptyWhitelistBlocksUnknownAppAndReportsPackageName() {
        val cfg = baseEnabledConfig(allowed = emptySet())
        val d = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = "com.example.notes",
        )
        val deny = d as PhoneControlDecision.Deny
        assertEquals("app_not_whitelisted", deny.errorCode)
        assertEquals("com.example.notes", deny.foregroundPackage)
    }

    @Test
    fun passwordAndSensitiveNodesAreAlwaysBlockedOnTapAndInput() {
        val cfg = baseEnabledConfig()
        val pwdNode = UiNodeElement(
            ref = 3,
            bounds = UiNodeBounds(10, 10, 200, 80),
            editable = true,
            password = true,
            sensitiveMasked = true,
        )
        val d = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_input",
            actionType = PhoneControlActionType.INPUT,
            foregroundPackage = "com.example.browser",
            targetNode = pwdNode,
            inputTextPreview = "abc",
        )
        assertEquals("sensitive_field_blocked", (d as PhoneControlDecision.Deny).errorCode)
    }

    @Test
    fun defaultHighRiskModeAllowsEverydaySendAndCheckoutButConfirmsPaymentAndUninstall() {
        val cfg = baseEnabledConfig(confirmMode = PhoneControlConfirmMode.HIGH_RISK_ONLY)

        // 日常聊天发送、外卖去结算、网页搜索确认直接放行不打断
        listOf("发送", "去结算", "加入购物车", "搜索", "确定", "提交").forEach { btn ->
            val d = PhoneControlPolicy.evaluateAction(
                config = cfg,
                toolId = "nexus.ui_tap",
                actionType = PhoneControlActionType.TAP,
                foregroundPackage = "com.tencent.mm",
                targetLabel = btn,
            )
            assertTrue("默认档不应弹窗打断「$btn」", d is PhoneControlDecision.Allow)
        }

        // 资金支付、转账、永久删除、卸载与系统提权必须强制弹窗确认
        listOf("立即支付", "确认付款", "转账", "卸载", "永久删除", "注销账号", "允许权限").forEach { risky ->
            val d = PhoneControlPolicy.evaluateAction(
                config = cfg,
                toolId = "nexus.ui_tap",
                actionType = PhoneControlActionType.TAP,
                foregroundPackage = "com.example.delivery",
                targetLabel = risky,
            )
            assertTrue("高危按钮「$risky」必须强制确认", d is PhoneControlDecision.RequireConfirmation)
        }
    }

    @Test
    fun sensitiveAndEveryStepModesEscalateConfirmationsProperly() {
        val sensitiveCfg = baseEnabledConfig(confirmMode = PhoneControlConfirmMode.SENSITIVE_INTERACTION)
        assertTrue(
            PhoneControlPolicy.evaluateAction(
                config = sensitiveCfg,
                toolId = "nexus.ui_tap",
                actionType = PhoneControlActionType.TAP,
                foregroundPackage = "com.tencent.mm",
                targetLabel = "发送",
            ) is PhoneControlDecision.RequireConfirmation,
        )
        assertTrue(
            PhoneControlPolicy.evaluateAction(
                config = sensitiveCfg,
                toolId = "nexus.ui_tap",
                actionType = PhoneControlActionType.TAP,
                foregroundPackage = "com.example.browser",
                targetLabel = "搜索",
            ) is PhoneControlDecision.Allow,
        )

        val strictCfg = baseEnabledConfig(confirmMode = PhoneControlConfirmMode.EVERY_STEP)
        assertTrue(
            PhoneControlPolicy.evaluateAction(
                config = strictCfg,
                toolId = "nexus.ui_swipe",
                actionType = PhoneControlActionType.SWIPE,
                foregroundPackage = "com.example.browser",
                targetLabel = "向上滑",
            ) is PhoneControlDecision.RequireConfirmation,
        )

        // 7C 复合输入 submit=true：审慎模式下必须弹窗确认，默认档放行日常提交。
        assertTrue(
            "审慎模式下 submit=true 必须触发确认",
            PhoneControlPolicy.evaluateAction(
                config = sensitiveCfg,
                toolId = "nexus.ui_input",
                actionType = PhoneControlActionType.INPUT,
                foregroundPackage = "com.tencent.mm",
                targetLabel = "输入框",
                inputTextPreview = "晚上见",
                submitAfterInput = true,
            ) is PhoneControlDecision.RequireConfirmation,
        )
        assertTrue(
            "默认档下普通搜索/聊天 submit=true 放行",
            PhoneControlPolicy.evaluateAction(
                config = baseEnabledConfig(confirmMode = PhoneControlConfirmMode.HIGH_RISK_ONLY),
                toolId = "nexus.ui_input",
                actionType = PhoneControlActionType.INPUT,
                foregroundPackage = "com.example.browser",
                targetLabel = "搜索框",
                inputTextPreview = "天气预报",
                submitAfterInput = true,
            ) is PhoneControlDecision.Allow,
        )
    }

    @Test
    fun stepCapAndScreenshotToggleAreStrictlyEnforced() {
        val cfg = baseEnabledConfig(screenshotEnabled = false)
        val shotBlocked = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = PhoneControlPolicy.SCREENSHOT_TOOL_ID,
            actionType = PhoneControlActionType.SCREENSHOT,
            foregroundPackage = "com.example.browser",
        )
        assertEquals("screenshot_disabled", (shotBlocked as PhoneControlDecision.Deny).errorCode)

        val capHit = PhoneControlPolicy.evaluateAction(
            config = cfg,
            toolId = "nexus.ui_tap",
            actionType = PhoneControlActionType.TAP,
            foregroundPackage = "com.example.browser",
            stepCount = cfg.maxStepsPerSession,
            targetLabel = "下一页",
        )
        assertEquals("step_limit_reached", (capHit as PhoneControlDecision.Deny).errorCode)

        // 用户关闭步数上限（maxStepsPerSession = 0）时，高步数写动作放行，但硬黑名单与高危确认仍不可绕过。
        val unlimitedCfg = cfg.copy(maxStepsPerSession = PhoneControlConfig.UNLIMITED_MAX_STEPS)
        assertFalse(unlimitedCfg.isStepLimitEnabled)
        assertTrue(
            PhoneControlPolicy.evaluateAction(
                config = unlimitedCfg,
                toolId = "nexus.ui_tap",
                actionType = PhoneControlActionType.TAP,
                foregroundPackage = "com.example.browser",
                stepCount = 999,
                targetLabel = "下一页",
            ) is PhoneControlDecision.Allow,
        )
        assertEquals(0, PhoneControlConfig.normalizeMaxSteps(-10))
        assertEquals(5, PhoneControlConfig.normalizeMaxSteps(1))
        assertEquals(500, PhoneControlConfig.normalizeMaxSteps(9999))
    }

    @Test
    fun engineResolutionRespectsAutoFallbackAndStrictModes() {
        val allReady = listOf(
            PhoneControlEngineStatus(PhoneControlEngineKind.ACCESSIBILITY, true, "ok"),
            PhoneControlEngineStatus(PhoneControlEngineKind.SHIZUKU, true, "ok"),
            PhoneControlEngineStatus(PhoneControlEngineKind.ROOT, true, "ok"),
        )
        assertEquals(PhoneControlEngineKind.ACCESSIBILITY, PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.AUTO, allReady))
        assertEquals(PhoneControlEngineKind.SHIZUKU, PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.SHIZUKU_ONLY, allReady))
        assertEquals(PhoneControlEngineKind.ROOT, PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.ROOT_ONLY, allReady))

        val shizukuAndRoot = listOf(
            PhoneControlEngineStatus(PhoneControlEngineKind.ACCESSIBILITY, false, "off"),
            PhoneControlEngineStatus(PhoneControlEngineKind.SHIZUKU, true, "ok"),
            PhoneControlEngineStatus(PhoneControlEngineKind.ROOT, true, "ok"),
        )
        assertEquals(PhoneControlEngineKind.SHIZUKU, PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.AUTO, shizukuAndRoot))
        assertNull(PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.ACCESSIBILITY_ONLY, shizukuAndRoot))

        val onlyRoot = listOf(
            PhoneControlEngineStatus(PhoneControlEngineKind.ACCESSIBILITY, false, "off"),
            PhoneControlEngineStatus(PhoneControlEngineKind.SHIZUKU, false, "off"),
            PhoneControlEngineStatus(PhoneControlEngineKind.ROOT, true, "ok"),
        )
        assertEquals(PhoneControlEngineKind.ROOT, PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.AUTO, onlyRoot))
        assertNull(PhoneControlPolicy.resolveEngine(PhoneControlEngineMode.SHIZUKU_ONLY, onlyRoot))
    }

    @Test
    fun coordinatesSwipeDirectionsAndSafeKeysAreValidated() {
        assertEquals(540 to 1188, PhoneControlPolicy.resolvePoint(0.5, 0.5, 1080, 2376))
        assertEquals(1079 to 1, PhoneControlPolicy.resolvePoint(9999.0, -50.0, 1080, 2376))
        assertNull(PhoneControlPolicy.resolvePoint(Double.NaN, 100.0, 1080, 2376))

        val up = PhoneControlPolicy.resolveDirectionSwipe("up", 1080, 2400)
        assertNotNull(up)
        assertTrue(up!![1] > up[3])
        assertNull(PhoneControlPolicy.resolveDirectionSwipe("diagonal", 1080, 2400))

        assertEquals(PhoneControlSafeKey.BACK, PhoneControlSafeKey.fromWire("back"))
        assertEquals(PhoneControlSafeKey.HOME, PhoneControlSafeKey.fromWire("HOME"))
        assertEquals(PhoneControlSafeKey.RECENTS, PhoneControlSafeKey.fromWire("recents"))
        assertNull(PhoneControlSafeKey.fromWire("power"))
        assertFalse(PhoneControlPolicy.clampSwipeDurationMs(10) < 120)
        assertFalse(PhoneControlPolicy.clampSwipeDurationMs(99_999) > 1_200)
    }
}
