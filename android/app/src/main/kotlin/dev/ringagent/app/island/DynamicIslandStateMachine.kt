// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import dev.ringagent.app.control.PhoneControlActionPhase
import dev.ringagent.app.control.PhoneControlTimelineEntry

/**
 * 灵动岛纯领域状态机（零 Android 依赖、确定性时钟注入，供 JVM 单元测试全覆盖）。
 *
 * 核心职责：
 * 1. 多业务优先级调度：演示 > 文件活跃/终态提示 > 临时高优提醒 > 后台通话 > 后台云端思考 > 常驻待命 > 隐藏；
 * 2. 后台通话共存保护：当通话中收到文件或提醒时，临时胶囊展示结束后自动平滑切回通话态，绝不顶死通话；
 * 3. 前后台差异化文件交互：
 *    - 应用在前台（用户正在看聊天页）：下载/完成/待确认一律保持轻量紧凑胶囊，不遮挡聊天区；
 *    - 应用在后台：待确认文件主动展开等待操作；下载完成自动展开 3 秒展示保存路径与快捷打开；失败展开 4 秒支持重试；
 * 4. 多文件自动汇总：并发或短时间内连续到达多个文件时合并展示在同一 FileHub 列表内，不互相覆盖。
 */
class DynamicIslandStateMachine(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private var appInForeground: Boolean = false
    private var callUiInForeground: Boolean = false
    private var persistentIdleEnabled: Boolean = false
    private var onlineStatus: Boolean = false
    private var userInteracting: Boolean = false
    private var phoneControlRiskAccepted: Boolean = false
    private var phoneControlMasterEnabled: Boolean = false
    private var phoneControlEmergencyStopped: Boolean = false
    private var phoneControlEngineLabel: String = ""
    private var phoneControlOcrBadge: String = ""
    private var phoneControlLastStepCount: Int = 0
    private var phoneControlLastMaxSteps: Int = 20
    private var phoneControlRecentSteps: List<PhoneControlTimelineEntry> = emptyList()
    private var phoneControlQuickScanBusy: Boolean = false
    private var captureSuppressed: Boolean = false
    private var latestReplySnippet: String = ""

    private var activeCall: DynamicIslandState.CallActive? = null
    private var phoneControlState: DynamicIslandState.PhoneControlActive? = null
    private var thinkingState: DynamicIslandState.Thinking? = null
    private var pendingAlert: DynamicIslandState.Alert? = null
    private var demoState: DynamicIslandState? = null
    private var standbyExpanded: Boolean = false

    private val fileEntries = LinkedHashMap<String, IslandFileEntry>()
    private var fileHubExpanded: Boolean = false
    private var fileHubVisible: Boolean = false

    private var latestAutoHide: IslandAutoHideDirective? = null
    private var tokenSeq: Long = 0L

    var snapshot: IslandPresentationSnapshot = IslandPresentationSnapshot()
        private set

    fun consumeAutoHideDirective(): IslandAutoHideDirective? {
        val directive = latestAutoHide
        latestAutoHide = null
        return directive
    }

    fun setAppInForeground(inForeground: Boolean): IslandPresentationSnapshot {
        appInForeground = inForeground
        if (inForeground) {
            // 回到应用前台时，后台云端思考胶囊不再需要悬浮打扰，且清空后台回复预览防止残留至下次操控。
            thinkingState = thinkingState?.copy(expanded = false)
            latestReplySnippet = ""
        }
        return recompute()
    }

    fun setCallUiInForeground(inForeground: Boolean): IslandPresentationSnapshot {
        callUiInForeground = inForeground
        if (inForeground) {
            activeCall = activeCall?.copy(expanded = false)
        }
        return recompute()
    }

    fun setPersistentIdleEnabled(enabled: Boolean): IslandPresentationSnapshot {
        persistentIdleEnabled = enabled
        if (!enabled) standbyExpanded = false
        return recompute()
    }

    fun setOnlineStatus(online: Boolean): IslandPresentationSnapshot {
        onlineStatus = online
        return recompute()
    }

    /**
     * 同步 6B 受控手机操控总开关状态：
     * 开启总开关后直接复用现有 Standby 胶囊自动亮起，便于在任意应用中快捷开关或急停。
     */
    fun setPhoneControlQuickState(
        riskAccepted: Boolean,
        masterEnabled: Boolean,
        emergencyStopped: Boolean = false,
        engineLabel: String? = null,
        ocrBadge: String? = null,
        maxSteps: Int? = null,
    ): IslandPresentationSnapshot {
        phoneControlRiskAccepted = riskAccepted
        phoneControlMasterEnabled = riskAccepted && masterEnabled
        phoneControlEmergencyStopped = emergencyStopped
        if (engineLabel != null) phoneControlEngineLabel = engineLabel
        if (ocrBadge != null) phoneControlOcrBadge = ocrBadge
        if (maxSteps != null) phoneControlLastMaxSteps = maxSteps
        if (!persistentIdleEnabled && !phoneControlMasterEnabled) {
            standbyExpanded = false
        }
        phoneControlState = phoneControlState?.copy(
            ocrBadge = phoneControlOcrBadge,
            maxSteps = phoneControlLastMaxSteps,
        )
        return recompute()
    }

    /** 同步当前步数与单轮步数上限（如用户手动清零、发新消息清零或修改上限档位时即时更新）。 */
    fun syncPhoneControlStepMeta(stepCount: Int, maxSteps: Int): IslandPresentationSnapshot {
        phoneControlLastStepCount = stepCount.coerceAtLeast(0)
        phoneControlLastMaxSteps = maxSteps
        phoneControlState = phoneControlState?.copy(
            stepCount = phoneControlLastStepCount,
            maxSteps = phoneControlLastMaxSteps,
        )
        return recompute()
    }

    fun setPhoneControlQuickScanBusy(busy: Boolean): IslandPresentationSnapshot {
        phoneControlQuickScanBusy = busy
        phoneControlState = phoneControlState?.copy(quickScanBusy = busy)
        return recompute()
    }

    /** 截屏或一键帮扫瞬间短暂隐身悬浮窗，避免灵动岛遮挡或被截进屏幕画面。 */
    fun setCaptureSuppressed(suppressed: Boolean): IslandPresentationSnapshot {
        captureSuppressed = suppressed
        return recompute()
    }

    fun setLatestReplySnippet(snippet: String): IslandPresentationSnapshot {
        // 仅在存在活跃操控会话时记录后台回复摘要，且传空时立即清理。
        latestReplySnippet = if (phoneControlState != null) snippet.trim().take(90) else ""
        return recompute()
    }

    fun setUserInteracting(interacting: Boolean) {
        userInteracting = interacting
    }

    fun isUserInteracting(): Boolean = userInteracting

    // region 语音通话

    fun onCallStarted(
        callId: String,
        callerName: String,
        connectedAtMs: Long,
        initialSubtitle: String = "",
        speakerOn: Boolean = true,
        bluetoothAvailable: Boolean = false,
        audioRouteWireValue: String = "speaker",
    ): IslandPresentationSnapshot {
        demoState = null
        activeCall = DynamicIslandState.CallActive(
            callId = callId,
            callerName = callerName,
            subtitle = initialSubtitle,
            isMuted = false,
            speakerOn = speakerOn,
            bluetoothAvailable = bluetoothAvailable,
            audioRouteWireValue = audioRouteWireValue,
            speaking = false,
            audioLevel = 0f,
            connectedAtMs = connectedAtMs,
            expanded = false,
        )
        return recompute()
    }

    fun onCallSubtitle(subtitle: String): IslandPresentationSnapshot {
        val cur = activeCall ?: return snapshot
        activeCall = cur.copy(subtitle = subtitle)
        return recompute()
    }

    fun onCallAudioLevel(level: Float, speaking: Boolean): IslandPresentationSnapshot {
        val cur = activeCall ?: return snapshot
        activeCall = cur.copy(audioLevel = level.coerceIn(0f, 1f), speaking = speaking)
        return recompute()
    }

    fun onCallMutedChanged(muted: Boolean): IslandPresentationSnapshot {
        val cur = activeCall ?: return snapshot
        activeCall = cur.copy(isMuted = muted)
        return recompute()
    }

    fun onCallAudioRouteChanged(
        speakerOn: Boolean,
        bluetoothAvailable: Boolean,
        audioRouteWireValue: String,
    ): IslandPresentationSnapshot {
        val cur = activeCall ?: return snapshot
        activeCall = cur.copy(
            speakerOn = speakerOn,
            bluetoothAvailable = bluetoothAvailable,
            audioRouteWireValue = audioRouteWireValue,
        )
        return recompute()
    }

    fun expandActiveCall(): IslandPresentationSnapshot {
        val cur = activeCall ?: return snapshot
        demoState = null
        callUiInForeground = false
        activeCall = cur.copy(expanded = true)
        return recompute()
    }

    fun onCallEnded(): IslandPresentationSnapshot {
        activeCall = null
        callUiInForeground = false
        return recompute()
    }

    // endregion

    // region 6B 实验性受控手机操控监控台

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
    ): IslandPresentationSnapshot {
        // 严格按单调递增序号防状态串台：迟到的旧动作回调绝不允许覆盖新动作。
        val existing = phoneControlState
        if (actionSeq > 0L && existing != null && existing.actionSeq > 0L && actionSeq < existing.actionSeq) {
            return snapshot
        }
        demoState = null
        phoneControlEngineLabel = engineLabel
        phoneControlLastStepCount = stepCount
        phoneControlLastMaxSteps = maxSteps
        if (recentSteps != null) {
            phoneControlRecentSteps = recentSteps.takeLast(3)
        }
        val prevExpanded = existing?.expanded ?: standbyExpanded
        phoneControlState = DynamicIslandState.PhoneControlActive(
            engineLabel = engineLabel,
            targetAppLabel = targetAppLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = maxSteps,
            actionSeq = if (actionSeq > 0L) actionSeq else (existing?.actionSeq ?: 0L),
            phase = if (awaitingConfirmation) PhoneControlActionPhase.CONFIRMING else phase,
            ocrBadge = phoneControlOcrBadge,
            recentSteps = phoneControlRecentSteps,
            quickScanBusy = phoneControlQuickScanBusy,
            awaitingConfirmation = awaitingConfirmation,
            confirmationRiskLabel = confirmationRiskLabel,
            confirmationReason = confirmationReason,
            expanded = awaitingConfirmation || prevExpanded,
            isDemo = false,
        )
        return recompute()
    }

    fun clearPhoneControl(): IslandPresentationSnapshot {
        val wasExpanded = phoneControlState?.expanded == true && phoneControlState?.awaitingConfirmation != true
        phoneControlState = null
        latestReplySnippet = ""
        if (phoneControlMasterEnabled && !phoneControlEmergencyStopped) {
            standbyExpanded = wasExpanded
        } else {
            standbyExpanded = false
        }
        return recompute()
    }

    /** 仅当灵动岛当前仍停留在 [expectedSeq] 对应动作时才执行超时退场，防止误清已切入的新动作。 */
    fun clearPhoneControlIfSeqMatches(expectedSeq: Long): IslandPresentationSnapshot {
        val cur = phoneControlState ?: return snapshot
        if (expectedSeq > 0L && cur.actionSeq > 0L && cur.actionSeq != expectedSeq) {
            return snapshot
        }
        return clearPhoneControl()
    }

    fun clearPhoneControlTimeline(): IslandPresentationSnapshot {
        phoneControlRecentSteps = emptyList()
        phoneControlLastStepCount = 0
        phoneControlState = phoneControlState?.copy(recentSteps = emptyList(), stepCount = 0)
        return recompute()
    }

    // endregion

    // region Muse 云端思考态

    fun onCloudTurnStateChanged(active: Boolean, label: String?, activityCode: String?): IslandPresentationSnapshot {
        if (!active) {
            thinkingState = null
        } else {
            val cleanLabel = label?.trim().orEmpty().ifBlank { "正在思考" }
            val wasExpanded = thinkingState?.expanded == true && !appInForeground
            thinkingState = DynamicIslandState.Thinking(
                label = cleanLabel,
                activityCode = activityCode,
                expanded = wasExpanded,
            )
        }
        return recompute()
    }

    // endregion

    // region 文件中心（单文件 + 多文件汇总 + 前后台差异 + 3s 停留）

    fun upsertFileEntry(entry: IslandFileEntry): IslandPresentationSnapshot {
        demoState = null
        val stamped = if (entry.updatedAtMs > 0L) entry else entry.copy(updatedAtMs = nowMs())
        fileEntries[stamped.transferId] = stamped
        trimOldTerminalEntries()
        fileHubVisible = fileEntries.isNotEmpty()

        val hasActive = fileEntries.values.any { it.isActiveTask }
        when (stamped.status) {
            IslandFileStatus.AWAITING_CONFIRMATION -> {
                // 后台收到需确认文件时主动展开；前台看聊天页时保持轻量紧凑胶囊不打断阅读。
                if (!appInForeground) {
                    fileHubExpanded = true
                }
                latestAutoHide = null
            }
            IslandFileStatus.DOWNLOADING -> {
                // 下载中默认紧凑态（进度环）；若用户已主动展开卡片则保持展开。
                latestAutoHide = null
            }
            IslandFileStatus.COMPLETED -> {
                if (!hasActive) {
                    // 核心产品规则：后台下载完成展开停留 3 秒（展示保存路径与快捷打开）；前台轻量提示 3 秒。
                    fileHubExpanded = !appInForeground
                    scheduleAutoHide(IslandAutoHideDirective.Target.FILE_HUB, POST_DOWNLOAD_AUTO_HIDE_MS)
                } else {
                    latestAutoHide = null
                }
            }
            IslandFileStatus.FAILED -> {
                if (!hasActive) {
                    fileHubExpanded = !appInForeground
                    scheduleAutoHide(IslandAutoHideDirective.Target.FILE_HUB, FILE_FAILURE_AUTO_HIDE_MS)
                } else {
                    latestAutoHide = null
                }
            }
            IslandFileStatus.CANCELLED -> {
                // 取消仅更新条目状态或移除已完成静默态；若已无其他活跃任务则 2.2 秒后轻柔收起。
                if (!hasActive) {
                    fileHubExpanded = false
                    scheduleAutoHide(IslandAutoHideDirective.Target.FILE_HUB, FILE_CANCEL_AUTO_HIDE_MS)
                }
            }
        }
        return recompute()
    }

    fun updateFileProgress(
        transferId: String,
        progress: Float?,
        statusDetail: String,
    ): IslandPresentationSnapshot {
        val existing = fileEntries[transferId] ?: return snapshot
        if (existing.status != IslandFileStatus.DOWNLOADING) return snapshot
        fileEntries[transferId] = existing.copy(
            progress = progress?.coerceIn(0f, 1f),
            statusDetail = statusDetail,
            updatedAtMs = nowMs(),
        )
        return recompute()
    }

    fun removeFileEntry(transferId: String): IslandPresentationSnapshot {
        fileEntries.remove(transferId)
        if (fileEntries.isEmpty()) {
            fileHubVisible = false
            fileHubExpanded = false
        }
        return recompute()
    }

    fun pendingConfirmationIds(): List<String> =
        fileEntries.values
            .filter { it.status == IslandFileStatus.AWAITING_CONFIRMATION }
            .map { it.transferId }

    // endregion

    // region 提醒 / 后台新消息 / 管家技能 / 唤醒

    fun showAlert(
        title: String,
        message: String,
        kind: IslandAlertKind = IslandAlertKind.INFO,
        accentHex: Long = 0xFF0A84FFL,
        actionLabel: String? = "打开对话",
        sourceLabel: String = "Nexus",
        transferId: String? = null,
        startExpanded: Boolean = false,
        durationMs: Long = DEFAULT_ALERT_DURATION_MS,
    ): IslandPresentationSnapshot {
        demoState = null
        val alert = DynamicIslandState.Alert(
            id = "alert-${nowMs()}-${++tokenSeq}",
            kind = kind,
            title = title,
            message = message,
            accentHex = accentHex,
            sourceLabel = sourceLabel,
            actionLabel = actionLabel,
            transferId = transferId,
            expanded = startExpanded,
            timestampMs = nowMs(),
        )
        pendingAlert = alert
        if (durationMs > 0L) {
            scheduleAutoHide(IslandAutoHideDirective.Target.ALERT, durationMs)
        }
        return recompute()
    }

    // endregion

    // region 设置页全场景互动演示

    fun showDemo(state: DynamicIslandState, durationMs: Long = DEMO_AUTO_HIDE_MS): IslandPresentationSnapshot {
        demoState = state
        scheduleAutoHide(IslandAutoHideDirective.Target.DEMO, durationMs)
        return recompute()
    }

    fun clearDemo(): IslandPresentationSnapshot {
        demoState = null
        return recompute()
    }

    // endregion

    // region 用户手势交互（展开 / 收起 / 划走关闭 / 定时到期）

    fun toggleExpanded(): IslandPresentationSnapshot {
        when (val primary = snapshot.primary) {
            is DynamicIslandState.Hidden -> Unit
            is DynamicIslandState.Standby -> {
                standbyExpanded = !primary.expanded
            }
            is DynamicIslandState.Thinking -> {
                if (primary.isDemo) {
                    demoState = primary.copy(expanded = !primary.expanded)
                } else {
                    thinkingState = primary.copy(expanded = !primary.expanded)
                }
            }
            is DynamicIslandState.CallActive -> {
                val next = primary.copy(expanded = !primary.expanded)
                if (primary.isDemo) demoState = next else activeCall = next
            }
            is DynamicIslandState.PhoneControlActive -> {
                val nextExpanded = if (primary.awaitingConfirmation) true else !primary.expanded
                val next = primary.copy(expanded = nextExpanded)
                if (primary.isDemo) demoState = next else phoneControlState = next
            }
            is DynamicIslandState.FileHub -> {
                val nextExpanded = !primary.expanded
                if (primary.isDemo) {
                    demoState = primary.copy(expanded = nextExpanded)
                } else {
                    fileHubExpanded = nextExpanded
                    if (!nextExpanded && !primary.hasActiveDownloads && !primary.hasPendingConfirmations) {
                        scheduleAutoHide(IslandAutoHideDirective.Target.FILE_HUB, POST_COLLAPSE_HIDE_MS)
                    }
                }
            }
            is DynamicIslandState.Alert -> {
                val nextExpanded = !primary.expanded
                val next = primary.copy(expanded = nextExpanded)
                if (primary.isDemo) {
                    demoState = next
                } else {
                    pendingAlert = next
                    if (!nextExpanded) {
                        scheduleAutoHide(IslandAutoHideDirective.Target.ALERT, POST_COLLAPSE_HIDE_MS)
                    }
                }
            }
        }
        return recompute()
    }

    fun collapseCurrent(): IslandPresentationSnapshot {
        when (val primary = snapshot.primary) {
            is DynamicIslandState.Hidden -> Unit
            is DynamicIslandState.Standby -> standbyExpanded = false
            is DynamicIslandState.Thinking -> {
                if (primary.isDemo) demoState = primary.copy(expanded = false)
                else thinkingState = primary.copy(expanded = false)
            }
            is DynamicIslandState.CallActive -> {
                val next = primary.copy(expanded = false)
                if (primary.isDemo) demoState = next else activeCall = next
            }
            is DynamicIslandState.PhoneControlActive -> {
                if (!primary.awaitingConfirmation) {
                    val next = primary.copy(expanded = false)
                    if (primary.isDemo) demoState = next else phoneControlState = next
                }
            }
            is DynamicIslandState.FileHub -> {
                if (primary.isDemo) demoState = primary.copy(expanded = false)
                else {
                    fileHubExpanded = false
                    if (!primary.hasActiveDownloads && !primary.hasPendingConfirmations) {
                        scheduleAutoHide(IslandAutoHideDirective.Target.FILE_HUB, POST_COLLAPSE_HIDE_MS)
                    }
                }
            }
            is DynamicIslandState.Alert -> {
                val next = primary.copy(expanded = false)
                if (primary.isDemo) demoState = next
                else {
                    pendingAlert = next
                    scheduleAutoHide(IslandAutoHideDirective.Target.ALERT, POST_COLLAPSE_HIDE_MS)
                }
            }
        }
        return recompute()
    }

    /**
     * 划走/关闭临时卡片：
     * - 通话与正在下载的文件任务绝不被误杀，只温和收起；
     * - 演示、提醒、已完成/已取消文件、思考态则会安全隐藏，若后台有通话立刻丝滑切回通话胶囊。
     */
    fun dismissTransient(): IslandPresentationSnapshot {
        when (val primary = snapshot.primary) {
            is DynamicIslandState.Hidden -> Unit
            is DynamicIslandState.Standby -> standbyExpanded = false
            is DynamicIslandState.CallActive -> {
                if (primary.isDemo) demoState = null
                else activeCall = primary.copy(expanded = false)
            }
            is DynamicIslandState.PhoneControlActive -> {
                if (primary.isDemo) {
                    demoState = null
                } else if (!primary.awaitingConfirmation) {
                    // 真实操控会话划走仅收起，防止误隐藏急停入口；需中止时使用红色急停按钮。
                    phoneControlState = primary.copy(expanded = false)
                }
            }
            is DynamicIslandState.Thinking -> {
                if (primary.isDemo) demoState = null
                else thinkingState = null
            }
            is DynamicIslandState.Alert -> {
                if (primary.isDemo) demoState = null
                else pendingAlert = null
            }
            is DynamicIslandState.FileHub -> {
                if (primary.isDemo) {
                    demoState = null
                } else if (primary.hasActiveDownloads) {
                    // 下载中的文件划走仅收起成紧凑进度环，防止用户误中断传输。
                    fileHubExpanded = false
                } else {
                    fileHubVisible = false
                    fileHubExpanded = false
                    fileEntries.entries.removeAll { !it.value.isActiveTask }
                }
            }
        }
        return recompute()
    }

    /** 定时自动收起/隐藏触发；若用户正在触碰操作则忽略此次到期，等松手后重新计时。 */
    fun onAutoHideTimeout(target: IslandAutoHideDirective.Target): IslandPresentationSnapshot {
        if (userInteracting) return snapshot
        when (target) {
            IslandAutoHideDirective.Target.DEMO -> {
                demoState = null
            }
            IslandAutoHideDirective.Target.ALERT -> {
                pendingAlert = null
            }
            IslandAutoHideDirective.Target.FILE_HUB -> {
                val hasActive = fileEntries.values.any { it.isActiveTask }
                if (!hasActive) {
                    fileHubExpanded = false
                    fileHubVisible = false
                    fileEntries.clear()
                }
            }
        }
        return recompute()
    }

    // endregion

    private fun scheduleAutoHide(target: IslandAutoHideDirective.Target, delayMs: Long) {
        latestAutoHide = IslandAutoHideDirective(
            token = "${target.name}-${++tokenSeq}",
            delayMs = delayMs.coerceAtLeast(500L),
            target = target,
        )
    }

    private fun trimOldTerminalEntries() {
        if (fileEntries.size <= MAX_FILE_HUB_ENTRIES) return
        val removable = fileEntries.values
            .filter { !it.isActiveTask }
            .sortedBy { it.updatedAtMs }
        for (entry in removable) {
            if (fileEntries.size <= MAX_FILE_HUB_ENTRIES) break
            fileEntries.remove(entry.transferId)
        }
    }

    private fun buildFileHubState(): DynamicIslandState.FileHub? {
        if (!fileHubVisible || fileEntries.isEmpty()) return null
        // 排序权重：待确认 > 下载中 > 失败 > 已完成 > 已取消；同级别按最近更新时间倒序。
        val sorted = fileEntries.values.sortedWith(
            compareBy<IslandFileEntry> { statusSortRank(it.status) }
                .thenByDescending { it.updatedAtMs }
        )
        val awaiting = sorted.count { it.status == IslandFileStatus.AWAITING_CONFIRMATION }
        val downloading = sorted.count { it.status == IslandFileStatus.DOWNLOADING }
        val completed = sorted.count { it.status == IslandFileStatus.COMPLETED }
        val failed = sorted.count { it.status == IslandFileStatus.FAILED }
        val first = sorted.first()

        val primaryStatus = when {
            awaiting > 0 -> IslandFileStatus.AWAITING_CONFIRMATION
            downloading > 0 -> IslandFileStatus.DOWNLOADING
            failed > 0 -> IslandFileStatus.FAILED
            completed > 0 -> IslandFileStatus.COMPLETED
            else -> IslandFileStatus.CANCELLED
        }

        val (title, subtitle) = if (sorted.size == 1) {
            when (first.status) {
                IslandFileStatus.AWAITING_CONFIRMATION ->
                    first.fileName to "${first.sizeLabel} · ${first.statusDetail.ifBlank { "等待确认下载" }}"
                IslandFileStatus.DOWNLOADING ->
                    first.fileName to "${first.sizeLabel} · ${first.statusDetail.ifBlank { "正在接收..." }}"
                IslandFileStatus.COMPLETED -> {
                    val loc = first.savedLocationLabel?.ifBlank { null } ?: "下载/Nexus"
                    "已保存 · ${first.fileName}" to "保存位置：$loc"
                }
                IslandFileStatus.FAILED ->
                    "接收失败 · ${first.fileName}" to first.statusDetail.ifBlank { "点击重试" }
                IslandFileStatus.CANCELLED ->
                    "已取消 · ${first.fileName}" to "可在对话中重新下载"
            }
        } else {
            val multiTitle = when {
                awaiting > 0 && downloading > 0 -> "正在接收 ${awaiting + downloading} 个文件"
                awaiting > 0 -> "$awaiting 个文件等待确认"
                downloading > 0 -> "正在下载 $downloading 个文件"
                failed > 0 && completed > 0 -> "已保存 $completed 个 · $failed 个失败"
                failed > 0 -> "$failed 个文件接收失败"
                completed > 0 -> "已保存 $completed 个文件"
                else -> "已取消 ${sorted.size} 个文件"
            }
            val latestLocation = sorted
                .firstOrNull { it.status == IslandFileStatus.COMPLETED }
                ?.savedLocationLabel
                ?.ifBlank { null }
            val multiSubtitle = when {
                latestLocation != null && awaiting == 0 && downloading == 0 ->
                    "已保存到 $latestLocation · 点击快捷打开"
                awaiting > 0 ->
                    "展开可逐个操作或全部下载"
                downloading > 0 ->
                    "最新：${first.fileName}"
                else ->
                    first.fileName
            }
            multiTitle to multiSubtitle
        }

        val progressValues = sorted
            .filter { it.status == IslandFileStatus.DOWNLOADING }
            .mapNotNull { it.progress }
        val aggregateProgress = if (progressValues.isNotEmpty()) {
            progressValues.average().toFloat().coerceIn(0f, 1f)
        } else {
            null
        }

        return DynamicIslandState.FileHub(
            entries = sorted,
            summaryTitle = title,
            summarySubtitle = subtitle,
            primaryStatus = primaryStatus,
            aggregateProgress = aggregateProgress,
            expanded = fileHubExpanded,
            isDemo = false,
        )
    }

    private fun statusSortRank(status: IslandFileStatus): Int = when (status) {
        IslandFileStatus.AWAITING_CONFIRMATION -> 0
        IslandFileStatus.DOWNLOADING -> 1
        IslandFileStatus.FAILED -> 2
        IslandFileStatus.COMPLETED -> 3
        IslandFileStatus.CANCELLED -> 4
    }

    private fun recompute(): IslandPresentationSnapshot {
        val fileHub = buildFileHubState()
        val call = activeCall?.takeIf { !callUiInForeground }
        val pc = phoneControlState
        val alert = pendingAlert
        val thinking = thinkingState?.takeIf { !appInForeground }
        val showStandbyByPhoneControl = phoneControlRiskAccepted && phoneControlMasterEnabled
        val standbyStatusText = when {
            phoneControlEmergencyStopped && showStandbyByPhoneControl -> "手机操控已急停锁定"
            showStandbyByPhoneControl && onlineStatus -> "操控待命 · 云端在线"
            showStandbyByPhoneControl -> "操控待命 · 等待连线"
            onlineStatus -> "云端通道在线"
            else -> "等待连接云端实例"
        }

        val primary: DynamicIslandState = when {
            demoState != null -> demoState!!
            // 1. 6B 等待资金/高危确认时绝对置顶，绝不被其他提示打断。
            pc != null && pc.awaitingConfirmation -> pc
            // 2. 操控期间（非等待确认）收到 Muse 新回复或安全告警时允许短暂浮现，
            //    同时通过 hasActivePhoneControlInBackground 保留红色「急停」快捷键，收起后无缝切回操控。
            alert != null && (alert.kind == IslandAlertKind.MESSAGE || alert.kind == IslandAlertKind.ERROR) -> alert
            // 3. 常规受控手机操控实时监控态
            pc != null -> pc
            // 4. 正在展开的文件中心或有待确认/刚完成的提示优先短暂浮现，结束后自动回归后台通话。
            fileHub != null -> fileHub
            // 5. 其他常规提醒（唤醒、技能回执等）
            alert != null -> alert
            call != null -> call
            thinking != null -> thinking
            persistentIdleEnabled || showStandbyByPhoneControl -> DynamicIslandState.Standby(
                online = onlineStatus,
                statusText = standbyStatusText,
                expanded = standbyExpanded,
                phoneControlReady = phoneControlRiskAccepted,
                phoneControlEnabled = phoneControlMasterEnabled,
                phoneControlEmergencyStopped = phoneControlEmergencyStopped,
                phoneControlEngineLabel = phoneControlEngineLabel,
                phoneControlOcrBadge = phoneControlOcrBadge,
                phoneControlStepCount = phoneControlLastStepCount,
                phoneControlMaxSteps = phoneControlLastMaxSteps,
                phoneControlRecentSteps = phoneControlRecentSteps,
                phoneControlQuickScanBusy = phoneControlQuickScanBusy,
            )
            else -> DynamicIslandState.Hidden
        }

        val hasBackgroundCall = call != null && primary !is DynamicIslandState.CallActive
        val hasBackgroundPc = pc != null && primary !is DynamicIslandState.PhoneControlActive
        var bgCount = 0
        if (hasBackgroundCall) bgCount++
        if (hasBackgroundPc) bgCount++
        if (thinking != null && primary !is DynamicIslandState.Thinking) bgCount++
        if (fileHub != null && primary !is DynamicIslandState.FileHub) bgCount++

        snapshot = IslandPresentationSnapshot(
            primary = primary,
            backgroundActivityCount = bgCount,
            hasActiveCallInBackground = hasBackgroundCall,
            hasActivePhoneControlInBackground = hasBackgroundPc,
            backgroundCallSubtitle = call?.subtitle.orEmpty(),
            backgroundCallMuted = call?.isMuted == true,
            backgroundCallSpeaking = call?.speaking == true,
            backgroundCallAudioLevel = call?.audioLevel ?: 0f,
            phoneControlQuickReady = phoneControlRiskAccepted,
            phoneControlQuickEnabled = phoneControlMasterEnabled,
            phoneControlEmergencyStopped = phoneControlEmergencyStopped,
            latestReplySnippet = latestReplySnippet,
            captureSuppressed = captureSuppressed,
        )
        return snapshot
    }

    companion object {
        const val POST_DOWNLOAD_AUTO_HIDE_MS = 3_000L
        const val FILE_FAILURE_AUTO_HIDE_MS = 4_500L
        const val FILE_CANCEL_AUTO_HIDE_MS = 2_200L
        const val DEFAULT_ALERT_DURATION_MS = 3_000L
        const val MESSAGE_ALERT_DURATION_MS = 5_000L
        const val POST_COLLAPSE_HIDE_MS = 2_500L
        const val DEMO_AUTO_HIDE_MS = 20_000L
        private const val MAX_FILE_HUB_ENTRIES = 8
    }
}
