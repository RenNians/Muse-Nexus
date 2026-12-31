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
 * 顶部全局灵动岛 2.0 状态模型。
 *
 * 交互规范：
 * - 默认空闲态为 [Hidden]（彻底卸载悬浮窗，零遮挡、不跟系统流体云打架）；
 * - 若用户手动开启「空闲常驻快捷胶囊」，则回落至 [Standby] 小药丸，点一下展开快捷呼叫念念；
 * - 所有有内容的状态（通话 / 消息提醒 / 文件传输 / 待机胶囊）均支持「单击丝滑弹簧展开 -> 查看完整信息与操作 -> 再点或上滑收起」。
 */
sealed interface DynamicIslandState {
    data object Hidden : DynamicIslandState

    data class Standby(
        val online: Boolean = true,
        val statusText: String = "念念在线 · 点此快捷呼叫",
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
        val accentHex: Long = 0xFF38BDF8L,
        val sourceLabel: String = "念念",
        val actionLabel: String? = "去对话",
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
        val expanded: Boolean = true,
        val isDemo: Boolean = false,
    ) : DynamicIslandState
}

/**
 * 顶部全局灵动岛单一状态源控制器（灵动岛 2.0）。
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

    /** 设置「空闲时是否保留常驻快捷胶囊」偏好。 */
    fun setPersistentIdleEnabled(enabled: Boolean) {
        persistentIdleEnabled = enabled
        val cur = _state.value
        if (cur is DynamicIslandState.Hidden || cur is DynamicIslandState.Standby) {
            syncVisibleState()
        }
    }

    /** 同步云端大脑在线状态，供常驻快捷胶囊展示。 */
    fun updateOnlineStatus(online: Boolean) {
        onlineStatus = online
        val cur = _state.value
        if (cur is DynamicIslandState.Standby) {
            _state.value = cur.copy(
                online = online,
                statusText = if (online) "念念在线 · 点此快捷呼叫" else "等待连接云端念念",
            )
        }
    }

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
            activeCall = activeCall?.copy(expanded = false)
        }
        syncVisibleState()
    }

    /** 通话结束时清理通话胶囊并恢复空闲态。 */
    fun onCallEnded() {
        activeCall = null
        callUiInForeground = false
        if (_state.value is DynamicIslandState.CallActive) {
            syncVisibleState()
        }
    }

    /**
     * 统一点击展开/收起切换器：
     * - 通话胶囊 <-> 展开实时字幕与控制面板；
     * - 消息提醒胶囊 <-> 展开完整正文与快捷操作（展开时暂停自动消失，避免阅读到一半消失）；
     * - 文件传输胶囊 <-> 展开文件详情与确认按钮；
     * - 常驻待机药丸 <-> 展开一键呼叫与进对话菜单。
     */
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
                    scheduleAutoHide(3_200L)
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

    /** 快捷唤醒直通灵动岛时直接以展开态弹出顶部通话胶囊。 */
    fun expandActiveCall() {
        val current = activeCall ?: return
        val next = current.copy(expanded = true)
        activeCall = next
        callUiInForeground = false
        _state.value = next
    }

    /**
     * 在顶部灵动岛展示一条消息/提醒：
     * 默认先以紧凑胶囊丝滑弹出，用户点击胶囊即可弹簧展开阅读完整消息与操作按钮。
     */
    fun showAlert(
        title: String,
        message: String,
        accentHex: Long = 0xFF38BDF8L,
        actionLabel: String? = "去对话",
        sourceLabel: String = "念念",
        startExpanded: Boolean = false,
        durationMs: Long = 6_500L,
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

    /** 展示文件/图片传输确认或进度卡片。 */
    fun showFilePrompt(prompt: DynamicIslandState.FilePrompt, autoHideAfterMs: Long? = null) {
        transientAutoHideJob?.cancel()
        _state.value = prompt
        if (autoHideAfterMs != null) {
            scheduleAutoHide(autoHideAfterMs)
        }
    }

    /** 互动体验台：演示「念念新消息」胶囊（先出小胶囊，点一下弹簧展开全文）。 */
    fun showDemoMessage() {
        showAlert(
            title = "念念发来新消息",
            message = "念安，点开胶囊就能直接看到我的完整消息啦！平时我不打扰你，有急事才会从顶部丝滑弹出来找你，上滑或者点右上角都能随时收起。",
            accentHex = 0xFF38BDF8L,
            actionLabel = "打开对话",
            sourceLabel = "互动演示",
            startExpanded = false,
            durationMs = 12_000L,
        )
    }

    /** 互动体验台：演示「通话实时波形」胶囊（支持点击在紧凑波形和展开字幕之间自由切换）。 */
    fun showDemoCall() {
        transientAutoHideJob?.cancel()
        _state.value = DynamicIslandState.CallActive(
            callId = "demo-call",
            callerName = "念念",
            subtitle = "「通话切到后台时会自动缩成小胶囊，点一下展开就能看我的实时字幕、一键静音或回到全屏通话」",
            isMuted = false,
            speaking = true,
            audioLevel = 0.72f,
            connectedAtMs = System.currentTimeMillis() - 42_000L,
            expanded = false,
            isDemo = true,
        )
        scheduleAutoHide(18_000L)
    }

    /** 互动体验台：演示「大文件确认下载」胶囊。 */
    fun showDemoFile() {
        transientAutoHideJob?.cancel()
        _state.value = DynamicIslandState.FilePrompt(
            transferId = "demo-file",
            fileName = "跨年合影_高清原图.png",
            sizeLabel = "14.6 MB",
            statusText = "超过 10 MB 自动限额，点击确认下载",
            requiresConfirmation = true,
            expanded = false,
            isDemo = true,
        )
        scheduleAutoHide(18_000L)
    }

    /** 手动关闭当前短时提醒/演示卡片或收起常驻菜单。 */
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
                statusText = if (onlineStatus) "念念在线 · 点此快捷呼叫" else "等待连接云端念念",
                expanded = false,
            )
            else -> DynamicIslandState.Hidden
        }
    }
}
