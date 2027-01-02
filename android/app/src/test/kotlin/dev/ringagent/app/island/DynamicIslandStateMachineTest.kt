// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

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
}
