// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.island

import dev.ringagent.app.control.PhoneControlActionPhase
import dev.ringagent.app.control.PhoneControlTimelineEntry

/**
 * 灵动岛文件条目状态，映射入站文件总账本的实时阶段。
 */
enum class IslandFileStatus {
    AWAITING_CONFIRMATION,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/**
 * 灵动岛提醒的业务语义分类，用于区分图标、强调色与交互策略。
 */
enum class IslandAlertKind {
    MESSAGE,
    ALARM,
    CLIPBOARD,
    OPEN_APP,
    REMINDER,
    WAKEUP,
    INFO,
    ERROR,
}

/**
 * 灵动岛文件汇总区域中的单个文件项。
 */
data class IslandFileEntry(
    val transferId: String,
    val fileName: String,
    val sizeLabel: String,
    val mimeType: String? = null,
    val status: IslandFileStatus,
    val progress: Float? = null,
    val statusDetail: String = "",
    val savedLocationLabel: String? = null,
    val requiresConfirmation: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    val isActiveTask: Boolean
        get() = status == IslandFileStatus.AWAITING_CONFIRMATION || status == IslandFileStatus.DOWNLOADING
}

/**
 * 灵动岛可展示的主场景状态模型（纯 Kotlin，便于跨模块共享与 JVM 单元测试）。
 */
sealed interface DynamicIslandState {
    data object Hidden : DynamicIslandState

    data class Standby(
        val online: Boolean = true,
        val statusText: String = "云端通道在线",
        val expanded: Boolean = false,
        val phoneControlReady: Boolean = false,
        val phoneControlEnabled: Boolean = false,
        val phoneControlEmergencyStopped: Boolean = false,
        val phoneControlEngineLabel: String = "",
        val phoneControlOcrBadge: String = "",
        val phoneControlStepCount: Int = 0,
        val phoneControlMaxSteps: Int = 20,
        val phoneControlRecentSteps: List<PhoneControlTimelineEntry> = emptyList(),
        val phoneControlQuickScanBusy: Boolean = false,
    ) : DynamicIslandState

    /** 应用在后台时，Muse 正在思考、查资料或执行任务的轻量态。 */
    data class Thinking(
        val label: String,
        val activityCode: String? = null,
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState

    /** 后台或最小化后的实时语音通话态。 */
    data class CallActive(
        val callId: String,
        val callerName: String,
        val subtitle: String,
        val isMuted: Boolean,
        val speakerOn: Boolean = true,
        val bluetoothAvailable: Boolean = false,
        val audioRouteWireValue: String = "speaker",
        val speaking: Boolean,
        val audioLevel: Float,
        val connectedAtMs: Long,
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState

    /** 支持单文件与多文件并发汇总的文件中心态。 */
    data class FileHub(
        val entries: List<IslandFileEntry>,
        val summaryTitle: String,
        val summarySubtitle: String,
        val primaryStatus: IslandFileStatus,
        val aggregateProgress: Float? = null,
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState {
        val primaryEntry: IslandFileEntry? get() = entries.firstOrNull()
        val hasActiveDownloads: Boolean get() = entries.any { it.status == IslandFileStatus.DOWNLOADING }
        val hasPendingConfirmations: Boolean get() = entries.any { it.status == IslandFileStatus.AWAITING_CONFIRMATION }
    }

    /** 6B 实验性受控手机操控实时监控与高危确认态（支持动作版本号防串台、柔和配色与一键帮扫）。 */
    data class PhoneControlActive(
        val engineLabel: String,
        val targetAppLabel: String,
        val actionSummary: String,
        val stepCount: Int,
        val maxSteps: Int,
        val actionSeq: Long = 0L,
        val phase: PhoneControlActionPhase = PhoneControlActionPhase.READING,
        val ocrBadge: String = "",
        val recentSteps: List<PhoneControlTimelineEntry> = emptyList(),
        val quickScanBusy: Boolean = false,
        val awaitingConfirmation: Boolean = false,
        val confirmationRiskLabel: String = "",
        val confirmationReason: String = "",
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState

    /** 一次性提醒、后台回复摘要、离线唤醒或技能执行回执。 */
    data class Alert(
        val id: String,
        val kind: IslandAlertKind = IslandAlertKind.INFO,
        val title: String,
        val message: String,
        val accentHex: Long = 0xFF0A84FFL,
        val sourceLabel: String = "Nexus",
        val actionLabel: String? = "打开对话",
        val transferId: String? = null,
        val expanded: Boolean = false,
        val timestampMs: Long = 0L,
        val isDemo: Boolean = false,
    ) : DynamicIslandState
}

/**
 * 灵动岛对外发布的完整视图快照，除主状态外还携带后台并存活动计数，
 * 便于在多任务并存时给出微妙的副状态提示，并在临时卡片收起后无缝切回后台任务。
 */
data class IslandPresentationSnapshot(
    val primary: DynamicIslandState = DynamicIslandState.Hidden,
    val backgroundActivityCount: Int = 0,
    val hasActiveCallInBackground: Boolean = false,
    val hasActivePhoneControlInBackground: Boolean = false,
    val backgroundCallSubtitle: String = "",
    val backgroundCallMuted: Boolean = false,
    val backgroundCallSpeaking: Boolean = false,
    val backgroundCallAudioLevel: Float = 0f,
    val phoneControlQuickReady: Boolean = false,
    val phoneControlQuickEnabled: Boolean = false,
    val phoneControlEmergencyStopped: Boolean = false,
    val latestReplySnippet: String = "",
    val captureSuppressed: Boolean = false,
)

/**
 * 状态机对外下发的定时自动收起/隐藏指令。
 */
data class IslandAutoHideDirective(
    val token: String,
    val delayMs: Long,
    val target: Target,
) {
    enum class Target {
        ALERT,
        FILE_HUB,
        DEMO,
    }
}
