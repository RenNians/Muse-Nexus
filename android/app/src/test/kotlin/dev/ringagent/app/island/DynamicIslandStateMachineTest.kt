// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import dev.ringagent.app.control.PhoneControlActionPhase
import dev.ringagent.app.control.PhoneControlTimelineEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicIslandStateMachineTest {

    @Test
    fun backgroundDownloadCompleteAutoExpandsForThreeSecondsWithSaveLocation() {
        var now = 1_000L
        val sm = DynamicIslandStateMachine(nowMs = { now })
        sm.setAppInForeground(false)

        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "t1",
                fileName = "summary.pdf",
                sizeLabel = "1.2 MB",
                status = IslandFileStatus.DOWNLOADING,
                progress = 0.4f,
                statusDetail = "正在下载",
            )
        )
        val downloading = sm.snapshot.primary as DynamicIslandState.FileHub
        assertFalse("下载中默认紧凑胶囊，不强制挡屏", downloading.expanded)

        now += 1_000L
        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "t1",
                fileName = "summary.pdf",
                sizeLabel = "1.2 MB",
                status = IslandFileStatus.COMPLETED,
                progress = 1f,
                savedLocationLabel = "下载/Nexus",
            )
        )
        val done = sm.snapshot.primary as DynamicIslandState.FileHub
        assertTrue("后台自动下载完成应自动展开", done.expanded)
        assertTrue("必须展示实际保存位置", done.summarySubtitle.contains("下载/Nexus"))

        val directive = sm.consumeAutoHideDirective()
        assertNotNull(directive)
        assertEquals(DynamicIslandStateMachine.POST_DOWNLOAD_AUTO_HIDE_MS, directive!!.delayMs)
        assertEquals(IslandAutoHideDirective.Target.FILE_HUB, directive.target)

        // 用户正在操作时到期不应直接收起。
        sm.setUserInteracting(true)
        sm.onAutoHideTimeout(IslandAutoHideDirective.Target.FILE_HUB)
        assertTrue(sm.snapshot.primary is DynamicIslandState.FileHub)

        // 松手后到期自动隐藏。
        sm.setUserInteracting(false)
        sm.onAutoHideTimeout(IslandAutoHideDirective.Target.FILE_HUB)
        assertEquals(DynamicIslandState.Hidden, sm.snapshot.primary)
    }

    @Test
    fun foregroundDownloadCompleteStaysCompactLightPill() {
        val sm = DynamicIslandStateMachine(nowMs = { 2_000L })
        sm.setAppInForeground(true)

        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "t2",
                fileName = "notes.md",
                sizeLabel = "4 KB",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
            )
        )
        val done = sm.snapshot.primary as DynamicIslandState.FileHub
        assertFalse("应用在前台时只展示紧凑轻提示，不遮挡聊天界面", done.expanded)
        assertTrue(done.summarySubtitle.contains("下载/Nexus"))
    }

    @Test
    fun multipleFilesBatchIntoSingleSummaryWithoutOverwriting() {
        var now = 5_000L
        val sm = DynamicIslandStateMachine(nowMs = { now })
        sm.setAppInForeground(false)

        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "f1",
                fileName = "a.pdf",
                sizeLabel = "2 MB",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
            )
        )
        now += 500L
        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "f2",
                fileName = "b.xlsx",
                sizeLabel = "800 KB",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
            )
        )
        now += 500L
        sm.upsertFileEntry(
            IslandFileEntry(
                transferId = "f3",
                fileName = "c.zip",
                sizeLabel = "4 MB",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
            )
        )

        val hub = sm.snapshot.primary as DynamicIslandState.FileHub
        assertEquals(3, hub.entries.size)
        assertEquals("已保存 3 个文件", hub.summaryTitle)
        assertTrue(hub.summarySubtitle.contains("下载/Nexus"))
    }

    @Test
    fun transientFileOrAlertRestoresBackgroundCallAfterDismiss() {
        val sm = DynamicIslandStateMachine(nowMs = { 10_000L })
        sm.setAppInForeground(false)
        sm.onCallStarted(callId = "c1", callerName = "Muse", connectedAtMs = 9_000L)
        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)

        sm.showAlert(
            title = "已写入剪贴板",
            message = "摘要内容",
            kind = IslandAlertKind.CLIPBOARD,
            durationMs = 3_000L,
        )
        assertTrue(sm.snapshot.primary is DynamicIslandState.Alert)
        assertTrue("临时卡片浮现期间保留后台通话标记", sm.snapshot.hasActiveCallInBackground)

        sm.onAutoHideTimeout(IslandAutoHideDirective.Target.ALERT)
        assertTrue("临时提醒消失后自动无缝切回后台通话", sm.snapshot.primary is DynamicIslandState.CallActive)
        assertFalse(sm.snapshot.hasActiveCallInBackground)
    }

    @Test
    fun thinkingStateOnlySurfacesWhenAppIsInBackground() {
        val sm = DynamicIslandStateMachine(nowMs = { 12_000L })
        sm.setAppInForeground(true)
        sm.onCloudTurnStateChanged(active = true, label = "正在查资料", activityCode = "researching")
        assertEquals(DynamicIslandState.Hidden, sm.snapshot.primary)

        sm.setAppInForeground(false)
        val thinking = sm.snapshot.primary as DynamicIslandState.Thinking
        assertEquals("正在查资料", thinking.label)

        sm.onCloudTurnStateChanged(active = false, label = null, activityCode = null)
        assertEquals(DynamicIslandState.Hidden, sm.snapshot.primary)
    }

    @Test
    fun geometryAdaptsAcrossCutoutTypesAndCapsHeightAt40Percent() {
        // 居中挖孔 + 无障碍盖层：启用双翼分列并包裹挖孔，展开高度 <= 40%。
        val centerPhone = DisplayCutoutMetrics(
            screenWidthDp = 361f,
            screenHeightDp = 794f,
            statusBarHeightDp = 40f,
            cutoutCenterXFraction = 0.50f,
            cutoutWidthDp = 22f,
            cutoutTopDp = 0f,
            cutoutBottomDp = 40f,
            isLandscape = false,
        )
        val a11yCenter = DynamicIslandGeometry.computePlacement(
            metrics = centerPhone,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
        )
        assertEquals(CutoutAlignment.CENTER, a11yCenter.cutoutAlignment)
        assertTrue(a11yCenter.useCutoutSplitWings)
        assertTrue(a11yCenter.centerCutoutGapDp >= 22f)
        assertTrue(a11yCenter.maxExpandedHeightDp <= centerPhone.screenHeightDp * 0.40f + 0.01f)

        // 收拢态缩放调节应平滑联动紧凑胶囊宽高且受安全上下限保护。
        val compactSmall = DynamicIslandGeometry.computePlacement(
            metrics = centerPhone,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
            compactScale = 0.80f,
        )
        val compactLarge = DynamicIslandGeometry.computePlacement(
            metrics = centerPhone,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
            compactScale = 1.20f,
        )
        assertTrue(compactSmall.compactPillHeightDp < a11yCenter.compactPillHeightDp)
        assertTrue(compactLarge.compactPillHeightDp > a11yCenter.compactPillHeightDp)
        assertTrue(compactSmall.compactWindowWidthDp < compactLarge.compactWindowWidthDp)

        // 标准悬浮窗降级模式：即使传入负偏移 -24dp，锚点也必须安全落在状态栏之下，防止被状态栏吞噬点击。
        val stdCenter = DynamicIslandGeometry.computePlacement(
            metrics = centerPhone,
            usingAccessibilityOverlay = false,
            userOffsetDp = -24f,
        )
        assertFalse(stdCenter.useCutoutSplitWings)
        assertTrue(stdCenter.anchorTopDp >= centerPhone.statusBarHeightDp + 6f)

        // 左上角挖孔机型：即使开启无障碍模式也不强行在中间留空洞。
        val leftCutoutPhone = centerPhone.copy(cutoutCenterXFraction = 0.12f)
        val a11yLeft = DynamicIslandGeometry.computePlacement(
            metrics = leftCutoutPhone,
            usingAccessibilityOverlay = true,
            userOffsetDp = 0f,
        )
        assertEquals(CutoutAlignment.LEFT, a11yLeft.cutoutAlignment)
        assertFalse(a11yLeft.useCutoutSplitWings)
        assertEquals(0f, a11yLeft.centerCutoutGapDp, 0.01f)
    }

    @Test
    fun phoneControlTakesPriorityAutoExpandsOnConfirmationAndRestoresCallOnClear() {
        val sm = DynamicIslandStateMachine(nowMs = { 20_000L })
        sm.setAppInForeground(false)
        sm.onCallStarted(callId = "c2", callerName = "Muse", connectedAtMs = 19_000L)
        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)

        sm.updatePhoneControl(
            engineLabel = "无障碍",
            targetAppLabel = "演示应用",
            actionSummary = "正在点击「搜索」",
            stepCount = 2,
            maxSteps = 20,
            awaitingConfirmation = false,
        )
        val running = sm.snapshot.primary as DynamicIslandState.PhoneControlActive
        assertFalse(running.expanded)
        assertTrue(sm.snapshot.hasActiveCallInBackground)

        // 命中高危确认自动展开，划走操作不能私自关闭监控台。
        sm.updatePhoneControl(
            engineLabel = "无障碍",
            targetAppLabel = "演示应用",
            actionSummary = "点击「确认付款」",
            stepCount = 3,
            maxSteps = 20,
            awaitingConfirmation = true,
            confirmationRiskLabel = "资金/高危确认",
            confirmationReason = "命中高危关键词",
        )
        val confirm = sm.snapshot.primary as DynamicIslandState.PhoneControlActive
        assertTrue(confirm.expanded)
        sm.dismissTransient()
        assertTrue(sm.snapshot.primary is DynamicIslandState.PhoneControlActive)

        // 急停或结束后清空操控态，后台通话自动恢复显示。
        sm.clearPhoneControl()
        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)
    }

    @Test
    fun messageSurfacesDuringActivePhoneControlWithEmergencyStopButNeverOverridesConfirmation() {
        val sm = DynamicIslandStateMachine(nowMs = { 30_000L })
        sm.setAppInForeground(false)
        sm.updatePhoneControl(
            engineLabel = "Root",
            targetAppLabel = "演示应用",
            actionSummary = "已完成点击「搜索」",
            stepCount = 2,
            maxSteps = 20,
            awaitingConfirmation = false,
        )
        assertTrue(sm.snapshot.primary is DynamicIslandState.PhoneControlActive)

        // 普通操控间隙收到 Muse 新消息，允许消息浮现，同时保留后台操控急停标记。
        sm.showAlert(
            title = "Muse 发来新消息",
            message = "已经帮你选好商品了，看看满意吗？",
            kind = IslandAlertKind.MESSAGE,
            startExpanded = true,
            durationMs = DynamicIslandStateMachine.MESSAGE_ALERT_DURATION_MS,
        )
        assertTrue("操控间隙新消息应浮现给用户看到", sm.snapshot.primary is DynamicIslandState.Alert)
        assertTrue("浮现消息时必须保留操控急停入口", sm.snapshot.hasActivePhoneControlInBackground)

        // 消息 5 秒后自动收起，无缝切回操控胶囊。
        sm.onAutoHideTimeout(IslandAutoHideDirective.Target.ALERT)
        assertTrue(sm.snapshot.primary is DynamicIslandState.PhoneControlActive)
        assertFalse(sm.snapshot.hasActivePhoneControlInBackground)

        // 若正在等待高危资金确认，任何消息绝不能把确认卡片顶掉。
        sm.updatePhoneControl(
            engineLabel = "Root",
            targetAppLabel = "演示应用",
            actionSummary = "点击「立即支付」",
            stepCount = 3,
            maxSteps = 20,
            awaitingConfirmation = true,
            confirmationRiskLabel = "资金/高危确认",
        )
        sm.showAlert(
            title = "Muse 发来新消息",
            message = "测试消息",
            kind = IslandAlertKind.MESSAGE,
        )
        assertTrue("等待高危确认时确认卡必须绝对置顶", sm.snapshot.primary is DynamicIslandState.PhoneControlActive)
    }

    @Test
    fun phoneControlMasterSwitchReusesStandbyPillEvenWithoutPersistentIdle() {
        val sm = DynamicIslandStateMachine(nowMs = { 40_000L })
        sm.setPersistentIdleEnabled(false)
        sm.setOnlineStatus(true)
        assertEquals(DynamicIslandState.Hidden, sm.snapshot.primary)

        // 开启 6B 总开关后直接复用 Standby 胶囊自动亮起。
        sm.setPhoneControlQuickState(riskAccepted = true, masterEnabled = true, emergencyStopped = false)
        val standby = sm.snapshot.primary as DynamicIslandState.Standby
        assertTrue(standby.phoneControlReady)
        assertTrue(standby.phoneControlEnabled)
        assertTrue(standby.statusText.contains("操控待命"))

        // 关闭总开关后恢复隐藏。
        sm.setPhoneControlQuickState(riskAccepted = true, masterEnabled = false, emergencyStopped = false)
        assertEquals(DynamicIslandState.Hidden, sm.snapshot.primary)
    }

    @Test
    fun latestReplySnippetClearsOnForegroundAndPhoneControlEndAndIgnoresIdle() {
        val sm = DynamicIslandStateMachine(nowMs = { 50_000L })
        sm.setAppInForeground(false)

        // 空闲无操控会话时不应持久化写入后台回复摘要。
        sm.setLatestReplySnippet("空闲阶段消息")
        assertEquals("", sm.snapshot.latestReplySnippet)

        // 活跃操控会话期间记录摘要，切回前台或结束操控时立即清空。
        sm.updatePhoneControl(
            engineLabel = "Root",
            targetAppLabel = "演示应用",
            actionSummary = "正在查找按钮",
            stepCount = 1,
            maxSteps = 20,
            awaitingConfirmation = false,
        )
        sm.setLatestReplySnippet("已经找到目标页面")
        assertEquals("已经找到目标页面", sm.snapshot.latestReplySnippet)

        sm.setAppInForeground(true)
        assertEquals("", sm.snapshot.latestReplySnippet)

        sm.setAppInForeground(false)
        sm.setLatestReplySnippet("准备执行下一步")
        assertEquals("准备执行下一步", sm.snapshot.latestReplySnippet)

        sm.clearPhoneControl()
        assertEquals("", sm.snapshot.latestReplySnippet)
    }

    @Test
    fun callActiveExposesPhoneControlEmergencyStoppedAndCancelsStaleAlertTimer() {
        val sm = DynamicIslandStateMachine(nowMs = { 60_000L })
        sm.setAppInForeground(false)
        sm.onCallStarted(callId = "c9", callerName = "Muse", connectedAtMs = 59_000L)
        sm.setPhoneControlQuickState(riskAccepted = true, masterEnabled = false, emergencyStopped = true)

        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)
        assertTrue(
            "通话卡片必须能感知急停锁定状态以渲染解锁按钮",
            sm.snapshot.phoneControlEmergencyStopped,
        )

        // 弹出临时提醒后提前手动关闭，原自动隐藏指令应同步清理而不误伤后台通话。
        sm.showAlert(
            title = "提示",
            message = "测试提醒",
            kind = IslandAlertKind.INFO,
            durationMs = 3_000L,
        )
        assertNotNull(sm.consumeAutoHideDirective())
        sm.dismissTransient()
        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)
        sm.onAutoHideTimeout(IslandAutoHideDirective.Target.ALERT)
        assertTrue(sm.snapshot.primary is DynamicIslandState.CallActive)
    }

    @Test
    fun phoneControlActionSeqPreventsStaleOverwriteAndGuardedClearPreservesNewAction() {
        val sm = DynamicIslandStateMachine(nowMs = { 70_000L })
        sm.setPhoneControlQuickState(
            riskAccepted = true,
            masterEnabled = true,
            emergencyStopped = false,
            engineLabel = "Root",
            ocrBadge = "OCR 智能",
        )

        // 先进入第 5 号点击动作
        sm.updatePhoneControl(
            engineLabel = "Root",
            targetAppLabel = "示例应用",
            actionSummary = "正在点击「发现」",
            stepCount = 2,
            maxSteps = 20,
            actionSeq = 5L,
            phase = PhoneControlActionPhase.TAPPING,
            recentSteps = listOf(
                PhoneControlTimelineEntry(5L, "正在点击「发现」", PhoneControlActionPhase.TAPPING, completed = false),
            ),
        )
        val active5 = sm.snapshot.primary as DynamicIslandState.PhoneControlActive
        assertEquals(5L, active5.actionSeq)
        assertEquals(PhoneControlActionPhase.TAPPING, active5.phase)

        // 迟到的第 4 号旧读屏回调必须被直接丢弃，绝不能把「点击」覆盖回「读屏」
        sm.updatePhoneControl(
            engineLabel = "Root",
            targetAppLabel = "示例应用",
            actionSummary = "已读取 12 个元素",
            stepCount = 1,
            maxSteps = 20,
            actionSeq = 4L,
            phase = PhoneControlActionPhase.READING,
        )
        val still5 = sm.snapshot.primary as DynamicIslandState.PhoneControlActive
        assertEquals(5L, still5.actionSeq)
        assertEquals(PhoneControlActionPhase.TAPPING, still5.phase)
        assertEquals("正在点击「发现」", still5.actionSummary)

        // 旧动作 4 的延迟退场定时器绝不能清掉当前动作 5
        sm.clearPhoneControlIfSeqMatches(expectedSeq = 4L)
        assertTrue(sm.snapshot.primary is DynamicIslandState.PhoneControlActive)

        // 匹配当前动作 5 才平滑回落至待命控制台，并保留最近时间线与 OCR 药丸
        sm.clearPhoneControlIfSeqMatches(expectedSeq = 5L)
        val standby = sm.snapshot.primary as DynamicIslandState.Standby
        assertEquals("OCR 智能", standby.phoneControlOcrBadge)
        assertEquals(1, standby.phoneControlRecentSteps.size)

        // 截屏隐身标志透传至快照
        sm.setCaptureSuppressed(true)
        assertTrue(sm.snapshot.captureSuppressed)
        sm.setCaptureSuppressed(false)
        assertFalse(sm.snapshot.captureSuppressed)

        // 手动清零步数与切换关闭上限（maxSteps=0）即时同步至待命台
        sm.syncPhoneControlStepMeta(stepCount = 0, maxSteps = 0)
        val updatedStandby = sm.snapshot.primary as DynamicIslandState.Standby
        assertEquals(0, updatedStandby.phoneControlStepCount)
        assertEquals(0, updatedStandby.phoneControlMaxSteps)
    }
}
