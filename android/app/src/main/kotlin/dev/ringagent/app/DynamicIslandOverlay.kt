// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import dev.ringagent.app.island.DynamicIslandWindowHost

/**
 * 灵动岛悬浮窗兼容入口：
 * 原 1193 行单体实现已按职责拆分为 `dev.ringagent.app.island` 子包
 *（模型、几何适配、状态机、无障碍服务、窗口宿主、双皮肤与分场景卡片）。
 */
class DynamicIslandOverlay(
    context: Context,
    onReturnToCall: () -> Unit,
    onToggleSpeaker: () -> Unit = {},
    onToggleMute: () -> Unit,
    onHangup: () -> Unit,
    onConfirmFile: (transferId: String) -> Unit = {},
    onConfirmAllFiles: () -> Unit = {},
    onRejectFile: (transferId: String) -> Unit = {},
    onOpenFile: (transferId: String, forceChooser: Boolean) -> Unit = { _, _ -> },
    onOpenAppChat: () -> Unit = {},
    onQuickCall: () -> Unit = {},
    onPhoneControlEmergencyStop: () -> Unit = {},
    onPhoneControlConfirm: (Boolean) -> Unit = {},
    onTogglePhoneControlMaster: () -> Unit = {},
    onOpenPhoneControlSettings: () -> Unit = {},
    onPhoneControlQuickScan: () -> Unit = {},
    onPhoneControlHighResShare: () -> Unit = {},
    onCyclePhoneControlOcrMode: () -> Unit = {},
    onResetPhoneControlSteps: () -> Unit = {},
) {
    private val host = DynamicIslandWindowHost(
        appContext = context.applicationContext,
        onReturnToCall = onReturnToCall,
        onToggleSpeaker = onToggleSpeaker,
        onToggleMute = onToggleMute,
        onHangup = onHangup,
        onConfirmFile = onConfirmFile,
        onConfirmAllFiles = onConfirmAllFiles,
        onRejectFile = onRejectFile,
        onOpenFile = onOpenFile,
        onOpenAppChat = onOpenAppChat,
        onQuickCall = onQuickCall,
        onPhoneControlEmergencyStop = onPhoneControlEmergencyStop,
        onPhoneControlConfirm = onPhoneControlConfirm,
        onTogglePhoneControlMaster = onTogglePhoneControlMaster,
        onOpenPhoneControlSettings = onOpenPhoneControlSettings,
        onPhoneControlQuickScan = onPhoneControlQuickScan,
        onPhoneControlHighResShare = onPhoneControlHighResShare,
        onCyclePhoneControlOcrMode = onCyclePhoneControlOcrMode,
        onResetPhoneControlSteps = onResetPhoneControlSteps,
    )

    fun start() = host.start()

    fun refreshAttachmentIfNeeded() = host.refreshAttachmentIfNeeded()

    fun destroy() = host.destroy()
}
