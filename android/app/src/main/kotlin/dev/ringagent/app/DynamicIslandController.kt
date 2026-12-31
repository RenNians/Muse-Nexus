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
        val sourceLabel: String = "RingAgent",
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

    private var transientAutoHideJob: Job? = null

    fun setPersistentIdleEnabled(enabled: Boolean) {
        persistentIdleEnabled = enabled
        val cur = _state.value
        if (cur is DynamicIslandState.Hidden || cur is DynamicIslandState.Standby) {
            syncVisibleState()
        }
    }

    fun updateOnlineStatus(online: Boolean) {
        onlineStatus = online
        val cur = _state.value
        if (cur is DynamicIslandState.Standby) {
            _state.value = cur.copy(
                online = online,
                statusText = if (online) "云端通道在线" else "等待连接云端实例",
            )
        }
    }

    fun onCallStarted(callId: String, callerName: String, connectedAtMs: Long, initialSubtitle: String = "") {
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
                _state.value = cur.copy(expanded = nextExpanded)
                transientAutoHideJob?.cancel()
                if (!nextExpanded) {
                    scheduleAutoHide(3_000L)
                }
            }
            is DynamicIslandState.FilePrompt -> {
                _state.value = cur.copy(expanded = !cur.expanded)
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
        sourceLabel: String = "RingAgent",
        startExpanded: Boolean = false,
        durationMs: Long = 7_000L,
    ) {
        transientAutoHideJob?.cancel()
        _state.value = DynamicIslandState.Alert(
            id = "alert-${System.currentTimeMillis()}",
            title = title,
            message = message,
            accentHex = accentHex,
            sourceLabel = sourceLabel,
            actionLabel = actionLabel,
            expanded = startExpanded,
        )
        if (!startExpanded) {
            scheduleAutoHide(durationMs)
        }
    }

    fun showFilePrompt(prompt: DynamicIslandState.FilePrompt, autoHideAfterMs: Long? = null) {
        transientAutoHideJob?.cancel()
        _state.value = prompt
        if (autoHideAfterMs != null) {
            scheduleAutoHide(autoHideAfterMs)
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
        _state.value = DynamicIslandState.CallActive(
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
        scheduleAutoHide(20_000L)
    }

    fun showDemoFile() {
        transientAutoHideJob?.cancel()
        _state.value = DynamicIslandState.FilePrompt(
            transferId = "demo-file",
            fileName = "report_preview.pdf",
            sizeLabel = "14.6 MB",
            statusText = "超过 10 MB 自动下载上限，需要手动确认",
            requiresConfirmation = true,
            expanded = false,
            isDemo = true,
        )
        scheduleAutoHide(20_000L)
    }

    fun dismissTransient() {
        transientAutoHideJob?.cancel()
        val cur = _state.value
        if (cur is DynamicIslandState.Standby && cur.expanded) {
            _state.value = cur.copy(expanded = false)
            return
        }
        syncVisibleState()
    }

    private fun scheduleAutoHide(durationMs: Long) {
        transientAutoHideJob?.cancel()
        transientAutoHideJob = scope.launch {
            delay(durationMs)
            syncVisibleState()
        }
    }

    private fun syncVisibleState() {
        val call = activeCall
        _state.value = when {
            call != null && !callUiInForeground -> call
            persistentIdleEnabled -> DynamicIslandState.Standby(
                online = onlineStatus,
                statusText = if (onlineStatus) "云端通道在线" else "等待连接云端实例",
                expanded = false,
            )
            else -> DynamicIslandState.Hidden
        }
    }
}
