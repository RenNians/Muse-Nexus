// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import dev.ringagent.app.control.PhoneControlActionPhase
import dev.ringagent.app.control.PhoneControlTimelineEntry
import dev.ringagent.app.island.DynamicIslandState
import dev.ringagent.app.island.DynamicIslandStateMachine
import dev.ringagent.app.island.IslandAlertKind
import dev.ringagent.app.island.IslandAutoHideDirective
import dev.ringagent.app.island.IslandFileEntry
import dev.ringagent.app.island.IslandFileStatus
import dev.ringagent.app.island.IslandPresentationSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 顶部全局灵动岛单一状态源控制器（薄门面层）。
 *
 * 所有状态优先级、前后台差异与多文件批处理规则均委托给纯领域状态机 [DynamicIslandStateMachine]，
 * 本控制器仅负责线程安全同步、协程自动收起计时（支持触碰暂停/松手续计）以及向外暴露只读 StateFlow。
 */
object DynamicIslandController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Any()
    private val machine = DynamicIslandStateMachine()

    private val _snapshot = MutableStateFlow(IslandPresentationSnapshot())
    val snapshot: StateFlow<IslandPresentationSnapshot> = _snapshot.asStateFlow()

    private val _state = MutableStateFlow<DynamicIslandState>(DynamicIslandState.Hidden)
    val state: StateFlow<DynamicIslandState> = _state.asStateFlow()

    private var activeAutoHideJob: Job? = null
    private var pendingAutoHide: IslandAutoHideDirective? = null

    fun onAppForegroundChanged(inForeground: Boolean) = mutate {
        machine.setAppInForeground(inForeground)
    }

    fun setPersistentIdleEnabled(enabled: Boolean) = mutate {
        machine.setPersistentIdleEnabled(enabled)
    }

    fun updateOnlineStatus(online: Boolean) = mutate {
        machine.setOnlineStatus(online)
    }

    fun updatePhoneControlQuickState(
        riskAccepted: Boolean,
        masterEnabled: Boolean,
        emergencyStopped: Boolean = false,
        engineLabel: String? = null,
        ocrBadge: String? = null,
        maxSteps: Int? = null,
    ) = mutate {
        machine.setPhoneControlQuickState(
            riskAccepted = riskAccepted,
            masterEnabled = masterEnabled,
            emergencyStopped = emergencyStopped,
            engineLabel = engineLabel,
            ocrBadge = ocrBadge,
            maxSteps = maxSteps,
        )
    }

    fun syncPhoneControlStepMeta(stepCount: Int, maxSteps: Int) = mutate {
        machine.syncPhoneControlStepMeta(stepCount = stepCount, maxSteps = maxSteps)
    }

    fun setPhoneControlQuickScanBusy(busy: Boolean) = mutate {
        machine.setPhoneControlQuickScanBusy(busy)
    }

    fun setCaptureSuppressed(suppressed: Boolean) = mutate {
        machine.setCaptureSuppressed(suppressed)
    }

    fun setUserInteracting(interacting: Boolean) {
        val resumeDirective: IslandAutoHideDirective?
        synchronized(lock) {
            machine.setUserInteracting(interacting)
            if (interacting) {
                activeAutoHideJob?.cancel()
                resumeDirective = null
            } else {
                resumeDirective = pendingAutoHide
            }
        }
        if (resumeDirective != null) {
            armAutoHideTimer(resumeDirective)
        }
    }

    // region 语音通话

    fun onCallStarted(
        callId: String,
        callerName: String,
        connectedAtMs: Long,
        initialSubtitle: String = "",
        speakerOn: Boolean = true,
        bluetoothAvailable: Boolean = false,
        audioRouteWireValue: String = "speaker",
    ) = mutate {
        machine.onCallStarted(
            callId = callId,
            callerName = callerName,
            connectedAtMs = connectedAtMs,
            initialSubtitle = initialSubtitle,
            speakerOn = speakerOn,
            bluetoothAvailable = bluetoothAvailable,
            audioRouteWireValue = audioRouteWireValue,
        )
    }

    fun onCallSubtitle(subtitle: String) = mutate {
        machine.onCallSubtitle(subtitle)
    }

    fun onCallAudioLevel(level: Float, speaking: Boolean) = mutate {
        machine.onCallAudioLevel(level, speaking)
    }

    fun onCallMutedChanged(muted: Boolean) = mutate {
        machine.onCallMutedChanged(muted)
    }

    fun onCallAudioRouteChanged(
        speakerOn: Boolean,
        bluetoothAvailable: Boolean,
        audioRouteWireValue: String,
    ) = mutate {
        machine.onCallAudioRouteChanged(speakerOn, bluetoothAvailable, audioRouteWireValue)
    }

    fun onCallUiVisibilityChanged(inForeground: Boolean) = mutate {
        machine.setCallUiInForeground(inForeground)
    }

    fun expandActiveCall() = mutate {
        machine.expandActiveCall()
    }

    fun onCallEnded() = mutate {
        machine.onCallEnded()
    }

    // endregion

    // region 6B 实验性受控手机操控监控与演示

    fun updatePhoneControl(
        engineLabel: String,
        targetAppLabel: String,
        actionSummary: String,
        stepCount: Int,
        maxSteps: Int,
        actionSeq: Long = 0L,
        phase: PhoneControlActionPhase = PhoneControlActionPhase.READING,
        recentSteps: List<PhoneControlTimelineEntry>? = null,
        awaitingConfirmation: Boolean = false,
        confirmationRiskLabel: String = "",
        confirmationReason: String = "",
    ) = mutate {
        machine.updatePhoneControl(
            engineLabel = engineLabel,
            targetAppLabel = targetAppLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = maxSteps,
            actionSeq = actionSeq,
            phase = phase,
            recentSteps = recentSteps,
            awaitingConfirmation = awaitingConfirmation,
            confirmationRiskLabel = confirmationRiskLabel,
            confirmationReason = confirmationReason,
        )
    }

    fun clearPhoneControl() = mutate {
        machine.clearPhoneControl()
    }

    fun clearPhoneControlIfSeqMatches(expectedSeq: Long) = mutate {
        machine.clearPhoneControlIfSeqMatches(expectedSeq)
    }

    fun clearPhoneControlTimeline() = mutate {
        machine.clearPhoneControlTimeline()
    }

    fun showDemoPhoneControl(awaitingConfirmation: Boolean = true) = mutate {
        machine.showDemo(
            DynamicIslandState.PhoneControlActive(
                engineLabel = "无障碍",
                targetAppLabel = "演示应用",
                actionSummary = if (awaitingConfirmation) "点击「确认付款」" else "正在点击「搜索」",
                stepCount = 3,
                maxSteps = 20,
                actionSeq = 999L,
                phase = if (awaitingConfirmation) PhoneControlActionPhase.CONFIRMING else PhoneControlActionPhase.TAPPING,
                ocrBadge = "OCR 智能",
                recentSteps = listOf(
                    PhoneControlTimelineEntry(1L, "已读取 26 项元素", PhoneControlActionPhase.READING, completed = true),
                    PhoneControlTimelineEntry(2L, "已点击「订单列表」", PhoneControlActionPhase.TAPPING, completed = true),
                    PhoneControlTimelineEntry(3L, if (awaitingConfirmation) "等待确认「确认付款」" else "正在点击「搜索」", PhoneControlActionPhase.TAPPING, completed = false),
                ),
                awaitingConfirmation = awaitingConfirmation,
                confirmationRiskLabel = if (awaitingConfirmation) "资金/高危确认" else "",
                confirmationReason = if (awaitingConfirmation) "命中高危关键词「付款」，需要你手动点头才会继续执行。" else "",
                expanded = awaitingConfirmation,
                isDemo = true,
            ),
            durationMs = 15_000L,
        )
    }

    // endregion

    // region 云端思考与后台新回复

    fun onCloudTurnStateChanged(turnState: MuseTurnState) = mutate {
        machine.onCloudTurnStateChanged(
            active = turnState.active,
            label = turnState.label,
            activityCode = turnState.activityCode,
        )
    }

    /**
     * 后台收到 Muse 新回复时展示展开 5 秒的卡片（操控期间也可透出不被吞掉）；
     * 默认隐藏正文保护隐私，用户在设置开启摘要预览后才展示正文节选。
     */
    fun showBackgroundReply(
        senderName: String,
        rawReplyText: String,
        showDetails: Boolean,
    ) {
        val cleanName = senderName.trim().ifBlank { "Muse" }
        val snippet = rawReplyText.trim().replace(Regex("""\s+"""), " ").take(90)
        val body = if (showDetails && snippet.isNotBlank()) {
            snippet
        } else {
            "收到一条新回复，点击进入对话查看详情"
        }
        mutate {
            // 仅在开启详情预览且存在操控会话时才暂存摘要；隐私模式下绝不向操控卡写入固定占位词。
            machine.setLatestReplySnippet(if (showDetails) snippet else "")
        }
        showAlert(
            title = "$cleanName 发来新消息",
            message = body,
            kind = IslandAlertKind.MESSAGE,
            accentHex = 0xFF0A84FFL,
            actionLabel = "查看回复",
            sourceLabel = if (showDetails) "后台消息预览" else "隐私保护模式",
            startExpanded = true,
            durationMs = DynamicIslandStateMachine.MESSAGE_ALERT_DURATION_MS,
        )
    }

    fun showWakeupListening(sourceLabel: String = "语音唤醒") {
        showAlert(
            title = "正在聆听…",
            message = "正在接通 Muse 实时语音通道",
            kind = IslandAlertKind.WAKEUP,
            accentHex = 0xFF34D399L,
            actionLabel = null,
            sourceLabel = sourceLabel,
            startExpanded = false,
            durationMs = 2_400L,
        )
    }

    // endregion

    // region 入站文件中心（支持单文件、多文件汇总与快捷打开）

    fun upsertFileTransfer(entry: IslandFileEntry) = mutate {
        machine.upsertFileEntry(entry)
    }

    fun updateFileProgress(transferId: String, progress: Float?, statusText: String) = mutate {
        machine.updateFileProgress(transferId, progress, statusText)
    }

    fun removeFileTransfer(transferId: String) = mutate {
        machine.removeFileEntry(transferId)
    }

    fun pendingConfirmationFileIds(): List<String> = synchronized(lock) {
        machine.pendingConfirmationIds()
    }

    // endregion

    // region 通用提醒与管家技能

    fun showAlert(
        title: String,
        message: String,
        kind: IslandAlertKind = IslandAlertKind.INFO,
        accentHex: Long = 0xFF0A84FFL,
        actionLabel: String? = "打开对话",
        sourceLabel: String = "Nexus",
        transferId: String? = null,
        startExpanded: Boolean = false,
        durationMs: Long = DynamicIslandStateMachine.DEFAULT_ALERT_DURATION_MS,
    ) = mutate {
        machine.showAlert(
            title = title,
            message = message,
            kind = kind,
            accentHex = accentHex,
            actionLabel = actionLabel,
            sourceLabel = sourceLabel,
            transferId = transferId,
            startExpanded = startExpanded,
            durationMs = durationMs,
        )
    }

    // endregion

    // region 手势与用户操作

    fun toggleExpanded() = mutate { machine.toggleExpanded() }

    fun collapseCurrent() = mutate { machine.collapseCurrent() }

    fun dismissTransient() = mutate { machine.dismissTransient() }

    // endregion

    // region 设置页全场景互动演示

    fun showDemoMessage() = mutate {
        machine.showDemo(
            DynamicIslandState.Alert(
                id = "demo-msg-${System.currentTimeMillis()}",
                kind = IslandAlertKind.MESSAGE,
                title = "Muse 发来新消息",
                message = "点击紧凑胶囊可弹开查看详情，上滑收起，左右横滑关闭临时提醒。",
                accentHex = 0xFF0A84FFL,
                sourceLabel = "交互演示",
                actionLabel = "打开对话",
                expanded = false,
                timestampMs = System.currentTimeMillis(),
                isDemo = true,
            ),
        )
    }

    fun showDemoCall() = mutate {
        machine.showDemo(
            DynamicIslandState.CallActive(
                callId = "demo-call",
                callerName = "Muse",
                subtitle = "支持后台实时字幕、音频出口切换、静音与一键返回全屏通话。",
                isMuted = false,
                speakerOn = true,
                audioRouteWireValue = "speaker",
                speaking = true,
                audioLevel = 0.72f,
                connectedAtMs = System.currentTimeMillis() - 42_000L,
                expanded = false,
                isDemo = true,
            ),
        )
    }

    fun toggleDemoMute() = mutate {
        val cur = machine.snapshot.primary as? DynamicIslandState.CallActive
        if (cur != null && cur.isDemo) {
            machine.showDemo(cur.copy(isMuted = !cur.isMuted))
        } else {
            machine.snapshot
        }
    }

    fun toggleDemoSpeaker() = mutate {
        val cur = machine.snapshot.primary as? DynamicIslandState.CallActive
        if (cur != null && cur.isDemo) {
            val nextSpeaker = !cur.speakerOn
            machine.showDemo(
                cur.copy(
                    speakerOn = nextSpeaker,
                    audioRouteWireValue = if (nextSpeaker) "speaker" else "earpiece",
                ),
            )
        } else {
            machine.snapshot
        }
    }

    fun showDemoFile() = mutate {
        val entry = IslandFileEntry(
            transferId = "demo-file-single",
            fileName = "quarterly_report.pdf",
            sizeLabel = "14.6 MB",
            mimeType = "application/pdf",
            status = IslandFileStatus.AWAITING_CONFIRMATION,
            statusDetail = "超过自动下载体积上限，需要手动确认",
            requiresConfirmation = true,
            updatedAtMs = System.currentTimeMillis(),
        )
        machine.showDemo(
            DynamicIslandState.FileHub(
                entries = listOf(entry),
                summaryTitle = entry.fileName,
                summarySubtitle = "${entry.sizeLabel} · ${entry.statusDetail}",
                primaryStatus = IslandFileStatus.AWAITING_CONFIRMATION,
                expanded = true,
                isDemo = true,
            ),
        )
    }

    fun showDemoMultiFile() = mutate {
        val now = System.currentTimeMillis()
        val entries = listOf(
            IslandFileEntry(
                transferId = "demo-batch-1",
                fileName = "design_notes.md",
                sizeLabel = "28 KB",
                mimeType = "text/markdown",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
                updatedAtMs = now,
            ),
            IslandFileEntry(
                transferId = "demo-batch-2",
                fileName = "budget_2027.xlsx",
                sizeLabel = "640 KB",
                mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                status = IslandFileStatus.COMPLETED,
                savedLocationLabel = "下载/Nexus",
                updatedAtMs = now - 200L,
            ),
            IslandFileEntry(
                transferId = "demo-batch-3",
                fileName = "archive_bundle.zip",
                sizeLabel = "12.4 MB",
                mimeType = "application/zip",
                status = IslandFileStatus.AWAITING_CONFIRMATION,
                statusDetail = "等待确认下载",
                requiresConfirmation = true,
                updatedAtMs = now - 400L,
            ),
        )
        machine.showDemo(
            DynamicIslandState.FileHub(
                entries = entries,
                summaryTitle = "3 个入站文件",
                summarySubtitle = "2 个已保存到 下载/Nexus · 1 个等待确认",
                primaryStatus = IslandFileStatus.AWAITING_CONFIRMATION,
                expanded = true,
                isDemo = true,
            ),
        )
    }

    fun completeDemoFile(transferId: String) = mutate {
        val cur = machine.snapshot.primary as? DynamicIslandState.FileHub
        if (cur != null && cur.isDemo) {
            val updated = cur.entries.map { item ->
                if (item.transferId == transferId) {
                    item.copy(
                        status = IslandFileStatus.COMPLETED,
                        progress = 1f,
                        savedLocationLabel = "下载/Nexus",
                        statusDetail = "已保存到 下载/Nexus",
                        requiresConfirmation = false,
                    )
                } else {
                    item
                }
            }
            val single = updated.size == 1
            machine.showDemo(
                cur.copy(
                    entries = updated,
                    summaryTitle = if (single) "已保存 · ${updated.first().fileName}" else "已保存 ${updated.size} 个文件",
                    summarySubtitle = "保存位置：下载/Nexus · 3 秒后自动收起",
                    primaryStatus = IslandFileStatus.COMPLETED,
                    expanded = true,
                ),
                durationMs = DynamicIslandStateMachine.POST_DOWNLOAD_AUTO_HIDE_MS,
            )
        } else {
            machine.snapshot
        }
    }

    fun completeAllDemoFiles() = mutate {
        val cur = machine.snapshot.primary as? DynamicIslandState.FileHub
        if (cur != null && cur.isDemo) {
            val updated = cur.entries.map {
                it.copy(
                    status = IslandFileStatus.COMPLETED,
                    progress = 1f,
                    savedLocationLabel = "下载/Nexus",
                    requiresConfirmation = false,
                )
            }
            machine.showDemo(
                cur.copy(
                    entries = updated,
                    summaryTitle = "已保存 ${updated.size} 个文件",
                    summarySubtitle = "保存位置：下载/Nexus · 3 秒后自动收起",
                    primaryStatus = IslandFileStatus.COMPLETED,
                    expanded = true,
                ),
                durationMs = DynamicIslandStateMachine.POST_DOWNLOAD_AUTO_HIDE_MS,
            )
        } else {
            machine.snapshot
        }
    }

    fun showDemoThinking() = mutate {
        machine.showDemo(
            DynamicIslandState.Thinking(
                label = "正在查资料",
                activityCode = "researching",
                expanded = false,
                isDemo = true,
            ),
            durationMs = 15_000L,
        )
    }

    fun showDemoWakeup() {
        showWakeupListening(sourceLabel = "离线唤醒演示")
    }

    // endregion

    private fun mutate(block: () -> IslandPresentationSnapshot) {
        val next: IslandPresentationSnapshot
        val directive: IslandAutoHideDirective?
        synchronized(lock) {
            next = block()
            directive = machine.consumeAutoHideDirective()
            if (directive != null) {
                pendingAutoHide = directive
            } else {
                // 若当前已不存在与 pendingAutoHide 匹配的临时卡片（例如已被用户划走回落到通话/操控/待命），立即取消僵尸计时器。
                val pending = pendingAutoHide
                val targetStillVisible = when (pending?.target) {
                    IslandAutoHideDirective.Target.ALERT -> next.primary is DynamicIslandState.Alert
                    IslandAutoHideDirective.Target.DEMO -> when (val p = next.primary) {
                        is DynamicIslandState.Alert -> p.isDemo
                        is DynamicIslandState.CallActive -> p.isDemo
                        is DynamicIslandState.FileHub -> p.isDemo
                        is DynamicIslandState.PhoneControlActive -> p.isDemo
                        is DynamicIslandState.Thinking -> p.isDemo
                        else -> false
                    }
                    IslandAutoHideDirective.Target.FILE_HUB ->
                        next.primary is DynamicIslandState.FileHub &&
                            !(next.primary as DynamicIslandState.FileHub).hasActiveDownloads &&
                            !(next.primary as DynamicIslandState.FileHub).hasPendingConfirmations
                    null -> false
                }
                if (!targetStillVisible) {
                    pendingAutoHide = null
                    activeAutoHideJob?.cancel()
                }
            }
        }
        _snapshot.value = next
        _state.value = next.primary
        if (directive != null) {
            armAutoHideTimer(directive)
        }
    }

    private fun armAutoHideTimer(directive: IslandAutoHideDirective) {
        activeAutoHideJob?.cancel()
        activeAutoHideJob = scope.launch {
            delay(directive.delayMs)
            val updated: IslandPresentationSnapshot? = synchronized(lock) {
                if (pendingAutoHide?.token != directive.token || machine.isUserInteracting()) {
                    null
                } else {
                    pendingAutoHide = null
                    machine.onAutoHideTimeout(directive.target)
                }
            }
            if (updated != null) {
                _snapshot.value = updated
                _state.value = updated.primary
            }
        }
    }
}
