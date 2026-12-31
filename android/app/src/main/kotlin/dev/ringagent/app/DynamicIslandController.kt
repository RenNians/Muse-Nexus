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
 * 顶部全局灵动岛胶囊状态定义。
 * 空闲时严格保持 [Hidden] 并彻底卸载悬浮窗，零遮挡、零触摸拦截。
 */
sealed interface DynamicIslandState {
    data object Hidden : DynamicIslandState

    data class CallActive(
        val callId: String,
        val callerName: String,
        val subtitle: String,
        val isMuted: Boolean,
        val speaking: Boolean,
        val audioLevel: Float,
        val connectedAtMs: Long,
        val expanded: Boolean = false,
    ) : DynamicIslandState

    data class Alert(
        val id: String,
        val title: String,
        val message: String,
        val accentHex: Long = 0xFF38BDF8L,
        val actionLabel: String? = null,
    ) : DynamicIslandState

    data class FilePrompt(
        val transferId: String,
        val fileName: String,
        val sizeLabel: String,
        val statusText: String,
        val requiresConfirmation: Boolean,
        val progress: Float? = null,
    ) : DynamicIslandState
}

/**
 * 顶部全局灵动岛单一状态源控制器。
 *
 * 协调通话全屏界面与顶部悬浮胶囊之间的互斥展示：
 * - 通话进行中且全屏通话页在前台时，自动隐藏灵动岛；
 * - 通话切至后台或点击「灵动岛」收起时，立刻展示实时波形胶囊；
 * - 收到提醒/文件推送时短时弹出胶囊卡片，结束后自动回到空闲隐身或通话胶囊态。
 */
object DynamicIslandController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<DynamicIslandState>(DynamicIslandState.Hidden)
    val state: StateFlow<DynamicIslandState> = _state.asStateFlow()

    @Volatile
    private var activeCall: DynamicIslandState.CallActive? = null

    @Volatile
    private var callUiInForeground: Boolean = false

    private var transientAutoHideJob: Job? = null

    /** 记录通话已建立，准备在切后台时展示灵动岛。 */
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

    /** 更新当前通话的最新实时字幕。 */
    fun onCallSubtitle(subtitle: String) {
        val current = activeCall ?: return
        activeCall = current.copy(subtitle = subtitle)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    /** 更新当前通话的实时音量与说话状态（驱动灵动岛 5 柱波形）。 */
    fun onCallAudioLevel(level: Float, speaking: Boolean) {
        val current = activeCall ?: return
        activeCall = current.copy(audioLevel = level, speaking = speaking)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    /** 更新当前通话静音状态。 */
    fun onCallMutedChanged(muted: Boolean) {
        val current = activeCall ?: return
        activeCall = current.copy(isMuted = muted)
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = activeCall!!
        }
    }

    /** 全屏通话页进入前台或退到后台时调用。 */
    fun onCallUiVisibilityChanged(inForeground: Boolean) {
        callUiInForeground = inForeground
        if (inForeground) {
            // 回到全屏通话页时收起展开态并隐藏灵动岛
            activeCall = activeCall?.copy(expanded = false)
        }
        syncVisibleState()
    }

    /** 通话结束时清理通话胶囊并恢复空闲隐身。 */
    fun onCallEnded() {
        activeCall = null
        callUiInForeground = false
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = DynamicIslandState.Hidden
        }
    }

    /** 切换通话灵动岛紧凑胶囊 / 展开控制卡片状态。 */
    fun toggleExpanded() {
        val current = activeCall ?: return
        val next = current.copy(expanded = !current.expanded)
        activeCall = next
        if (_state.value is DynamicIslandState.CallActive) {
            _state.value = next
        }
    }

    /** 快捷唤醒直通灵动岛时直接以展开态弹出顶部通话胶囊。 */
    fun expandActiveCall() {
        val current = activeCall ?: return
        val next = current.copy(expanded = true)
        activeCall = next
        callUiInForeground = false
        _state.value = next
    }

    /** 在顶部灵动岛展示一条短时提醒胶囊，到期后自动隐身或退回通话胶囊。 */
    fun showAlert(
        title: String,
        message: String,
        accentHex: Long = 0xFF38BDF8L,
        actionLabel: String? = null,
        durationMs: Long = 5_000L,
    ) {
        transientAutoHideJob?.cancel()
        _state.value = DynamicIslandState.Alert(
            id = "alert-${System.currentTimeMillis()}",
            title = title,
            message = message,
            accentHex = accentHex,
            actionLabel = actionLabel,
        )
        transientAutoHideJob = scope.launch {
            delay(durationMs)
            syncVisibleState()
        }
    }

    /** 展示文件/图片传输确认或进度卡片（Block 2 接入）。 */
    fun showFilePrompt(prompt: DynamicIslandState.FilePrompt, autoHideAfterMs: Long? = null) {
        transientAutoHideJob?.cancel()
        _state.value = prompt
        if (autoHideAfterMs != null) {
            transientAutoHideJob = scope.launch {
                delay(autoHideAfterMs)
                syncVisibleState()
            }
        }
    }

    /** 手动关闭当前短时提醒或文件卡片。 */
    fun dismissTransient() {
        transientAutoHideJob?.cancel()
        syncVisibleState()
    }

    private fun syncVisibleState() {
        val call = activeCall
        _state.value = if (call != null && !callUiInForeground) {
            call
        } else {
            DynamicIslandState.Hidden
        }
    }
}
