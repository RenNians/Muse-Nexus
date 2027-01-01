package dev.ringagent.app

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
 * 顶部全局灵动岛状态模型（全区域可点击展开，默认紧凑精致）。
 */
sealed interface DynamicIslandState {
    data object Hidden : DynamicIslandState

    data class Standby(
        val online: Boolean = true,
        val statusText: String = "云端通道在线",
        val expanded: Boolean = false,
    ) : DynamicIslandState

    data class CallActive(
        val callId: String,
        val callerName: String,
        val subtitle: String,
        val isMuted: Boolean,
        val speaking: Boolean,
        val audioLevel: Float,
        val connectedAtMs: Long,
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState

    data class Alert(
        val id: String,
        val title: String,
        val message: String,
        val accentHex: Long = 0xFF0A84FFL,
        val sourceLabel: String = "Nexus",
        val actionLabel: String? = "打开对话",
        val expanded: Boolean = false,
        val timestampMs: Long = System.currentTimeMillis(),
    ) : DynamicIslandState

    data class FilePrompt(
        val transferId: String,
        val fileName: String,
        val sizeLabel: String,
        val statusText: String,
        val requiresConfirmation: Boolean,
        val progress: Float? = null,
        val expanded: Boolean = false,
        val isDemo: Boolean = false,
    ) : DynamicIslandState
}

/**
 * 顶部全局灵动岛单一状态源控制器。
 */
object DynamicIslandController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DynamicIslandState>(DynamicIslandState.Hidden)
    val state: StateFlow<DynamicIslandState> = _state.asStateFlow()

    @Volatile
    private var activeCall: DynamicIslandState.CallActive? = null

    @Volatile
    private var callUiInForeground: Boolean = false

    @Volatile
    private var persistentIdleEnabled: Boolean = false

    @Volatile
    private var onlineStatus: Boolean = false

    /** 普通提醒与文件卡片属于低优先级状态：通话中先排队，不抢占正在显示的通话胶囊。 */
    @Volatile
    private var pendingAlert: DynamicIslandState.Alert? = null

    @Volatile
    private var pendingFilePrompt: DynamicIslandState.FilePrompt? = null

    /** 演示状态只用于“设置”页预览，不写入真实通话状态。 */
    @Volatile
    private var demoState: DynamicIslandState? = null

    private var transientAutoHideJob: Job? = null

    fun setPersistentIdleEnabled(enabled: Boolean) {
        persistentIdleEnabled = enabled
        syncVisibleState()
    }

    fun updateOnlineStatus(online: Boolean) {
        onlineStatus = online
        syncVisibleState()
    }

    fun onCallStarted(callId: String, callerName: String, connectedAtMs: Long, initialSubtitle: String = "") {
        demoState = null
        activeCall = DynamicIslandState.CallActive(
            callId = callId,
            callerName = callerName,
            subtitle = initialSubtitle,
            isMuted = false,
            speaking = false,
            audioLevel = 0f,
            connectedAtMs = connectedAtMs,
            expanded = false,
        )
        syncVisibleState()
    }

    fun onCallSubtitle(subtitle: String) {
        val current = activeCall ?: return
        activeCall = current.copy(subtitle = subtitle)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    fun onCallAudioLevel(level: Float, speaking: Boolean) {
        val current = activeCall ?: return
        activeCall = current.copy(audioLevel = level, speaking = speaking)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    fun onCallMutedChanged(muted: Boolean) {
        val current = activeCall ?: return
        activeCall = current.copy(isMuted = muted)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    fun onCallUiVisibilityChanged(inForeground: Boolean) {
        callUiInForeground = inForeground
        if (inForeground) {
            activeCall = activeCall?.copy(expanded = false)
        }
        syncVisibleState()
    }

    fun onCallEnded() {
        activeCall = null
        callUiInForeground = false
        if (_state.value is DynamicIslandState.CallActive) {
            syncVisibleState()
        }
    }

    /** 任意状态单击全区域即可在紧凑胶囊与完整信息面板之间平滑切换。 */
    fun toggleExpanded() {
        when (val cur = _state.value) {
            is DynamicIslandState.CallActive -> {
                val next = cur.copy(expanded = !cur.expanded)
                if (!cur.isDemo) {
                    activeCall = next
                }
                _state.value = next
            }
            is DynamicIslandState.Alert -> {
                val nextExpanded = !cur.expanded
                val next = cur.copy(expanded = nextExpanded)
                pendingAlert = next
                _state.value = next
                transientAutoHideJob?.cancel()
                if (!nextExpanded) {
                    scheduleAlertAutoHide(next.id, 3_000L)
                }
            }
            is DynamicIslandState.FilePrompt -> {
                val next = cur.copy(expanded = !cur.expanded)
                if (!cur.isDemo) pendingFilePrompt = next
                _state.value = next
            }
            is DynamicIslandState.Standby -> {
                _state.value = cur.copy(expanded = !cur.expanded)
            }
            is DynamicIslandState.Hidden -> Unit
        }
    }

    fun expandActiveCall() {
        val current = activeCall ?: return
        val next = current.copy(expanded = true)
        activeCall = next
        callUiInForeground = false
        _state.value = next
    }

    fun showAlert(
        title: String,
        message: String,
        accentHex: Long = 0xFF0A84FFL,
        actionLabel: String? = "打开对话",
        sourceLabel: String = "Nexus",
        startExpanded: Boolean = false,
        durationMs: Long = 7_000L,
    ) {
        transientAutoHideJob?.cancel()
        demoState = null
        val alert = DynamicIslandState.Alert(
            id = "alert-${System.currentTimeMillis()}",
            title = title,
            message = message,
            accentHex = accentHex,
            sourceLabel = sourceLabel,
            actionLabel = actionLabel,
            expanded = startExpanded,
        )
        pendingAlert = alert
        syncVisibleState()
        if (!startExpanded) {
            scheduleAlertAutoHide(alert.id, durationMs)
        }
    }

    fun showFilePrompt(prompt: DynamicIslandState.FilePrompt, autoHideAfterMs: Long? = null) {
        transientAutoHideJob?.cancel()
        demoState = null
        pendingFilePrompt = prompt
        syncVisibleState()
        if (autoHideAfterMs != null) {
            scheduleFileAutoHide(prompt.transferId, autoHideAfterMs)
        }
    }

    /**
     * 只更新仍在传输中的同一张文件卡片，不重新弹出、不抢走其它提醒。
     * progress 为 0..1；总大小未知时可传 null，由 statusText 展示已接收字节数。
     */
    fun updateFileProgress(transferId: String, progress: Float?, statusText: String) {
        val current = pendingFilePrompt ?: return
        if (current.isDemo || current.requiresConfirmation || current.transferId != transferId) return
        val next = current.copy(
            progress = progress?.coerceIn(0f, 1f),
            statusText = statusText,
        )
        pendingFilePrompt = next
        val visible = _state.value
        if (visible is DynamicIslandState.FilePrompt && !visible.isDemo && visible.transferId == transferId) {
            _state.value = next
        }
    }

    fun showDemoMessage() {
        showAlert(
            title = "收到新消息",
            message = "点击顶部胶囊任意位置即可展开查看完整内容，再次点击或按收起按钮即可恢复紧凑状态。",
            accentHex = 0xFF0A84FFL,
            actionLabel = "打开对话",
            sourceLabel = "交互演示",
            startExpanded = false,
            durationMs = 15_000L,
        )
    }

    fun showDemoCall() {
        transientAutoHideJob?.cancel()
        demoState = DynamicIslandState.CallActive(
            callId = "demo-call",
            callerName = "Muse",
            subtitle = "通话切至后台后将自动转入灵动岛，点击即可查看实时字幕、静音或返回全屏通话。",
            isMuted = false,
            speaking = true,
            audioLevel = 0.72f,
            connectedAtMs = System.currentTimeMillis() - 36_000L,
            expanded = false,
            isDemo = true,
        )
        syncVisibleState()
        scheduleDemoAutoHide(20_000L)
    }

    fun showDemoFile() {
        transientAutoHideJob?.cancel()
        demoState = DynamicIslandState.FilePrompt(
            transferId = "demo-file",
            fileName = "report_preview.pdf",
            sizeLabel = "14.6 MB",
            statusText = "超过 10 MB 自动下载上限，需要手动确认",
            requiresConfirmation = true,
            expanded = false,
            isDemo = true,
        )
        syncVisibleState()
        scheduleDemoAutoHide(20_000L)
    }

    fun dismissTransient() {
        transientAutoHideJob?.cancel()
        val cur = _state.value
        when (cur) {
            is DynamicIslandState.Alert -> pendingAlert = null
            is DynamicIslandState.FilePrompt -> if (cur.isDemo) demoState = null else pendingFilePrompt = null
            is DynamicIslandState.Standby -> if (cur.expanded) {
                _state.value = cur.copy(expanded = false)
                return
            }
            else -> Unit
        }
        syncVisibleState()
    }

    private fun scheduleAlertAutoHide(alertId: String, durationMs: Long) {
        transientAutoHideJob?.cancel()
        transientAutoHideJob = scope.launch {
            delay(durationMs)
            if (pendingAlert?.id == alertId) pendingAlert = null
            syncVisibleState()
        }
    }

    private fun scheduleFileAutoHide(transferId: String, durationMs: Long) {
        transientAutoHideJob?.cancel()
        transientAutoHideJob = scope.launch {
            delay(durationMs)
            if (pendingFilePrompt?.transferId == transferId) pendingFilePrompt = null
            syncVisibleState()
        }
    }

    private fun scheduleDemoAutoHide(durationMs: Long) {
        transientAutoHideJob?.cancel()
        transientAutoHideJob = scope.launch {
            delay(durationMs)
            demoState = null
            syncVisibleState()
        }
    }

    /**
     * 显示优先级：演示 > 正在进行的后台通话 > 文件确认 > 普通提醒 > 常驻待命。
     * 前台全屏通话时允许低优先级卡片展示，退出全屏后通话胶囊立即回到最上层。
     */
    private fun syncVisibleState() {
        val call = activeCall
        _state.value = when {
            demoState != null -> demoState!!
            call != null && !callUiInForeground -> call
            pendingFilePrompt != null -> pendingFilePrompt!!
            pendingAlert != null -> pendingAlert!!
            persistentIdleEnabled -> DynamicIslandState.Standby(
                online = onlineStatus,
                statusText = if (onlineStatus) "云端通道在线" else "等待连接云端实例",
                expanded = false,
            )
            else -> DynamicIslandState.Hidden
        }
    }
}
