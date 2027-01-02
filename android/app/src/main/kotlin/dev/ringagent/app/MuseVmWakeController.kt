// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.util.Log
import jp.nuits.muse.protocol.GadgetStateStore
import jp.nuits.muse.protocol.MuseApi
import jp.nuits.muse.protocol.SavedPairing
import jp.nuits.muse.protocol.ServerHosts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 可观测的云端 Muse 实例唤醒控制器。
 *
 * 职责边界：
 * - 仅调用官方 SDK v0.5.1 公开接口 `MuseApi.wakeVm(...)` 与并发安全的 `GadgetStateStore.refresh(pairing)`；
 * - 使用单飞互斥锁（[wakeMutex]）串行化唤醒/续期链路，防止与并发触发叠发多个 `/vm/wake`；
 * - 在 `401` 时自动通过 `store.refresh(pairing)` 换取新 `accessToken`，并重新 `store.loadPairing()` 后补发一次唤醒，
 *   彻底打破官方 SDK `WakeGate` 在「休眠 + Token 过期」场景下静默锁死 10–12.5 分钟的死循环；
 * - 绝不粗暴打断正在握手或已在线的连接，仅在 `ServiceEvent.Waiting` 长退避时按策略温和压缩等待时间。
 */
internal class MuseVmWakeController(
    private val store: GadgetStateStore,
    private val scope: CoroutineScope,
    private val isOnlineProvider: () -> Boolean,
    private val lastKnownVmIdProvider: () -> String?,
    private val isInWaitingBackoffProvider: () -> Boolean,
    private val onWakeStateChanged: (CloudVmWakeState) -> Unit,
    private val onRequestGentleReconnect: (reason: String) -> Unit,
    private val onWakeFeedbackToIsland: (title: String, message: String, isSuccess: Boolean) -> Unit,
) {
    private val wakeMutex = Mutex()
    private val _state = MutableStateFlow(CloudVmWakeState())
    val state: StateFlow<CloudVmWakeState> = _state.asStateFlow()

    private val _onlineSignal = MutableStateFlow(false)
    private var cooldownTickerJob: Job? = null
    private var accelerateJob: Job? = null

    /**
     * 请求对云端 Muse 执行一次可观测的按需唤醒。
     * 返回本次评估/执行后的最新状态快照，便于调用方（如离线发消息或手动按钮）立即决策。
     */
    suspend fun requestWake(trigger: WakeTrigger): CloudVmWakeState {
        if (isOnlineProvider()) {
            return _state.value
        }
        return wakeMutex.withLock {
            if (isOnlineProvider()) {
                return@withLock _state.value
            }
            val nowMs = System.currentTimeMillis()
            val current = _state.value
            val gate = MuseVmWakePolicy.evaluateTrigger(current, trigger, nowMs)
            when (gate) {
                WakeGateDecision.SKIP_COOLDOWN -> {
                    Log.i(TAG, "[Wake] skipped trigger=$trigger reason=cooldown remaining=${current.remainingCooldownSec(nowMs)}s")
                    publish(current)
                    return@withLock current
                }
                WakeGateDecision.SKIP_WAKING_IN_PROGRESS -> {
                    Log.i(TAG, "[Wake] skipped trigger=$trigger reason=already_waking")
                    return@withLock current
                }
                WakeGateDecision.SKIP_THROTTLED -> {
                    Log.i(TAG, "[Wake] skipped trigger=$trigger reason=throttled")
                    if (trigger == WakeTrigger.USER_MANUAL && current.phase == WakePhase.WAKING) {
                        publish(
                            current.copy(
                                message = "已发送过唤醒指令，云端 Muse 正在苏醒中（约 15–40 秒），请稍候...",
                            )
                        )
                    }
                    return@withLock _state.value
                }
                WakeGateDecision.PROCEED -> Unit
            }

            val pairing = store.loadPairing() ?: return@withLock resetInternal()
            val checking = MuseVmWakePolicy.markChecking(current, trigger, nowMs)
            publish(checking)

            val outcome = executeWakeWithTokenRecovery(pairing, trigger)
            publish(outcome)

            if (outcome.phase == WakePhase.WAKING) {
                // 苏醒窗口已确认启动：通知灵动岛轻提示，并在已进入长退避时温和拉回等待时间。
                val islandMsg = if (outcome.recoveredFromTokenExpiry) {
                    "已自动续期凭据并唤醒云端（约 15–40 秒）"
                } else {
                    "云端正在启动（约 15–40 秒），醒来自动连上"
                }
                onWakeFeedbackToIsland("正在唤醒云端 Muse", islandMsg, false)
            } else if (outcome.phase == WakePhase.COOLDOWN) {
                startCooldownTicker()
            }
            outcome
        }
    }

    /** 收到官方 `ServiceEvent.Waiting(delayMs)` 时介入判断：仅在苏醒期内温和拉回超长退避。 */
    fun onServiceWaiting(delayMs: Long) {
        val nowMs = System.currentTimeMillis()
        val current = _state.value
        val targetDelay = MuseVmWakePolicy.evaluateWaitingAcceleration(current, delayMs, nowMs) ?: return
        accelerateJob?.cancel()
        accelerateJob = scope.launch {
            Log.i(
                TAG,
                "[Wake] accelerating long backoff ${delayMs}ms -> ${targetDelay}ms (attempt=${current.acceleratedReconnectCount + 1})",
            )
            delay(targetDelay)
            val latest = _state.value
            if (!isOnlineProvider() &&
                isInWaitingBackoffProvider() &&
                latest.isWakingActive(System.currentTimeMillis())
            ) {
                publish(MuseVmWakePolicy.recordAcceleratedReconnect(latest))
                onRequestGentleReconnect("wake_cold_start_probe")
            }
        }
    }

    /** 收到 `ServiceEvent.Registered`：通道已正式连上，停止一切苏醒调度并按需弹一次完成轻提示。 */
    fun onServiceRegistered() {
        val wasWaking = _state.value.phase == WakePhase.WAKING || _state.value.phase == WakePhase.CHECKING
        _onlineSignal.value = true
        resetInternal()
        if (wasWaking) {
            onWakeFeedbackToIsland("云端 Muse 已苏醒", "官方加密通道已自动重连就绪", true)
        }
    }

    /** 收到 `ServiceEvent.Disconnected` 时仅更新在线信号，保留唤醒诊断态供 UI 与后续判断使用。 */
    fun onServiceDisconnected() {
        _onlineSignal.value = false
    }

    /**
     * 离线发消息时调用：若当前处于苏醒冷启动窗口，则挂起等待通道上线（上限 [timeoutMs]），
     * 一旦上线立刻放行，避免消息还没等云端开机就先报红叹号失败；
     * 若明确判定网络故障/凭据失效/限流，则立即返回可读失败原因。
     */
    suspend fun awaitReadyIfWaking(timeoutMs: Long = MuseVmWakePolicy.WAKING_WINDOW_MS): WakeWaitOutcome {
        if (isOnlineProvider()) return WakeWaitOutcome.Online
        val current = _state.value
        val nowMs = System.currentTimeMillis()
        when (current.phase) {
            WakePhase.NETWORK_ERROR,
            WakePhase.AUTH_EXPIRED,
            WakePhase.VM_UNAVAILABLE,
            -> return WakeWaitOutcome.Failed(current.formatStatusMessage(nowMs))
            WakePhase.COOLDOWN -> {
                if (current.remainingCooldownSec(nowMs) > 0) {
                    return WakeWaitOutcome.Failed(current.formatStatusMessage(nowMs))
                }
            }
            WakePhase.IDLE, WakePhase.CHECKING, WakePhase.WAKING -> Unit
        }
        val remaining = if (current.isWakingActive(nowMs)) {
            (current.wakingUntilMs - nowMs).coerceIn(5_000L, timeoutMs)
        } else {
            minOf(15_000L, timeoutMs)
        }
        val outcome = withTimeoutOrNull(remaining) {
            combine(_onlineSignal, _state) { online, wakeState ->
                when {
                    online && isOnlineProvider() -> WakeWaitOutcome.Online
                    wakeState.phase == WakePhase.NETWORK_ERROR ||
                        wakeState.phase == WakePhase.AUTH_EXPIRED ||
                        wakeState.phase == WakePhase.VM_UNAVAILABLE ->
                        WakeWaitOutcome.Failed(wakeState.formatStatusMessage(System.currentTimeMillis()))
                    wakeState.phase == WakePhase.COOLDOWN && wakeState.remainingCooldownSec(System.currentTimeMillis()) > 0 ->
                        WakeWaitOutcome.Failed(wakeState.formatStatusMessage(System.currentTimeMillis()))
                    else -> null
                }
            }.first { it != null }
        }
        if (outcome != null) return outcome
        if (isOnlineProvider()) return WakeWaitOutcome.Online
        val after = _state.value
        val afterNow = System.currentTimeMillis()
        return when (after.phase) {
            WakePhase.NETWORK_ERROR,
            WakePhase.AUTH_EXPIRED,
            WakePhase.VM_UNAVAILABLE,
            WakePhase.COOLDOWN,
            -> WakeWaitOutcome.Failed(after.formatStatusMessage(afterNow))
            else -> WakeWaitOutcome.TimedOut
        }
    }

    /** 解绑或显式停止连接时彻底重置状态并取消定时器。 */
    fun reset() {
        _onlineSignal.value = false
        resetInternal()
    }

    private suspend fun executeWakeWithTokenRecovery(
        initialPairing: SavedPairing,
        trigger: WakeTrigger,
    ): CloudVmWakeState = withContext(Dispatchers.IO) {
        var activePairing = initialPairing
        var recoveredFromTokenExpiry = false

        // 1. 解析目标 VM ID（优先复用上次在线 vmId 与 preferredVmId，仅缺失时查官方列表；查列表 401 同步刷票自愈）。
        val vmResolution = resolveVmIdForWake(activePairing)
        when (vmResolution) {
            is VmResolution.Found -> {
                activePairing = vmResolution.pairing
                recoveredFromTokenExpiry = vmResolution.refreshed
            }
            is VmResolution.Failure -> {
                return@withContext MuseVmWakePolicy.applyWakeAction(
                    action = vmResolution.action,
                    status = vmResolution.status,
                    retryAfterSeconds = null,
                    trigger = trigger,
                    nowMs = System.currentTimeMillis(),
                )
            }
        }

        val vmId = vmResolution.vmId
        val apiRoot = ServerHosts.apiRoot(activePairing.apiUrlV2)

        // 2. 调用官方公开 MuseApi.wakeVm 发起唤醒，并读取真实 HTTP 返回码。
        val firstAnswer = safeCallWakeVm(activePairing.accessToken, vmId, apiRoot)
        Log.i(
            TAG,
            "[Wake] wakeVm#1 trigger=$trigger status=${firstAnswer.status} retryAfter=${firstAnswer.retryAfterSeconds}",
        )
        val firstAction = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = firstAnswer.status,
            retryAfterSeconds = firstAnswer.retryAfterSeconds,
            alreadyRetriedAfterRefresh = recoveredFromTokenExpiry,
        )

        if (firstAction != WakeHttpAction.REFRESH_AND_RETRY) {
            return@withContext MuseVmWakePolicy.applyWakeAction(
                action = firstAction,
                status = firstAnswer.status,
                retryAfterSeconds = firstAnswer.retryAfterSeconds,
                trigger = trigger,
                nowMs = System.currentTimeMillis(),
                recoveredFromTokenExpiry = recoveredFromTokenExpiry,
            )
        }

        // 3. 命中 401 死锁根因：调用官方并发安全的 store.refresh(pairing)，成功后重新 loadPairing 拿新票补发一次。
        publish(
            MuseVmWakePolicy.applyWakeAction(
                action = WakeHttpAction.REFRESH_AND_RETRY,
                status = 401,
                retryAfterSeconds = null,
                trigger = trigger,
                nowMs = System.currentTimeMillis(),
            )
        )
        val (refreshedOk, refreshStatus) = runCatching { store.refresh(activePairing) }
            .onFailure { err ->
                if (err is CancellationException) throw err
                Log.w(TAG, "[Wake] store.refresh threw ${err.javaClass.simpleName}")
            }
            .getOrElse { Pair(false, null) }
        Log.i(TAG, "[Wake] store.refresh ok=$refreshedOk status=$refreshStatus")

        if (!refreshedOk) {
            val refreshFailAction = when (refreshStatus) {
                401, 403 -> WakeHttpAction.AUTH_PERMANENTLY_FAILED
                null -> WakeHttpAction.NETWORK_UNREACHABLE
                else -> WakeHttpAction.SERVER_ERROR
            }
            return@withContext MuseVmWakePolicy.applyWakeAction(
                action = refreshFailAction,
                status = refreshStatus,
                retryAfterSeconds = null,
                trigger = trigger,
                nowMs = System.currentTimeMillis(),
            )
        }

        val freshPairing = store.loadPairing()
            ?: return@withContext MuseVmWakePolicy.applyWakeAction(
                action = WakeHttpAction.AUTH_PERMANENTLY_FAILED,
                status = 401,
                retryAfterSeconds = null,
                trigger = trigger,
                nowMs = System.currentTimeMillis(),
            )
        val freshApiRoot = ServerHosts.apiRoot(freshPairing.apiUrlV2)
        val secondAnswer = safeCallWakeVm(freshPairing.accessToken, vmId, freshApiRoot)
        Log.i(
            TAG,
            "[Wake] wakeVm#2 trigger=$trigger status=${secondAnswer.status} retryAfter=${secondAnswer.retryAfterSeconds}",
        )
        val secondAction = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = secondAnswer.status,
            retryAfterSeconds = secondAnswer.retryAfterSeconds,
            alreadyRetriedAfterRefresh = true,
        )
        MuseVmWakePolicy.applyWakeAction(
            action = secondAction,
            status = secondAnswer.status,
            retryAfterSeconds = secondAnswer.retryAfterSeconds,
            trigger = trigger,
            nowMs = System.currentTimeMillis(),
            recoveredFromTokenExpiry = secondAction == WakeHttpAction.WAKE_ACCEPTED,
        )
    }

    private suspend fun resolveVmIdForWake(initialPairing: SavedPairing): VmResolution {
        val known = lastKnownVmIdProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: initialPairing.preferredVmId?.trim()?.takeIf { it.isNotEmpty() }
        if (known != null) {
            return VmResolution.Found(vmId = known, pairing = initialPairing, refreshed = false)
        }

        var pairing = initialPairing
        var refreshed = false
        for (attempt in 0..1) {
            val apiRoot = ServerHosts.apiRoot(pairing.apiUrlV2)
            val (vms, status) = runCatching {
                MuseApi.fetchVmsWithStatus(pairing.accessToken, apiRoot)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Log.w(TAG, "[Wake] fetchVmsWithStatus threw ${err.javaClass.simpleName}")
            }.getOrElse { Pair(emptyList(), null) }

            if (status == 200) {
                val selected = MuseApi.selectVm(vms, pairing.preferredVmId)
                return if (selected != null) {
                    VmResolution.Found(
                        vmId = MuseApi.vmSessionId(selected),
                        pairing = pairing,
                        refreshed = refreshed,
                    )
                } else {
                    VmResolution.Failure(WakeHttpAction.VM_UNAVAILABLE, 404)
                }
            }
            if (status == 401 && attempt == 0) {
                val (ok, refreshStatus) = runCatching { store.refresh(pairing) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrElse { Pair(false, null) }
                if (!ok) {
                    val failAction = when (refreshStatus) {
                        401, 403 -> WakeHttpAction.AUTH_PERMANENTLY_FAILED
                        null -> WakeHttpAction.NETWORK_UNREACHABLE
                        else -> WakeHttpAction.SERVER_ERROR
                    }
                    return VmResolution.Failure(failAction, refreshStatus)
                }
                pairing = store.loadPairing()
                    ?: return VmResolution.Failure(WakeHttpAction.AUTH_PERMANENTLY_FAILED, 401)
                refreshed = true
                continue
            }
            val action = when (status) {
                null -> WakeHttpAction.NETWORK_UNREACHABLE
                401 -> WakeHttpAction.AUTH_PERMANENTLY_FAILED
                403, 404 -> WakeHttpAction.VM_UNAVAILABLE
                429 -> WakeHttpAction.RATE_LIMITED
                else -> WakeHttpAction.SERVER_ERROR
            }
            return VmResolution.Failure(action, status)
        }
        return VmResolution.Failure(WakeHttpAction.AUTH_PERMANENTLY_FAILED, 401)
    }

    private fun safeCallWakeVm(
        accessToken: String,
        vmId: String,
        apiRoot: String,
    ): jp.nuits.muse.protocol.WakeVmAnswer = runCatching {
        MuseApi.wakeVm(accessToken, vmId, apiRoot)
    }.onFailure { err ->
        if (err is CancellationException) throw err
        Log.w(TAG, "[Wake] MuseApi.wakeVm failed: ${err.javaClass.simpleName}")
    }.getOrElse {
        jp.nuits.muse.protocol.WakeVmAnswer(status = null, retryAfterSeconds = null)
    }

    private fun startCooldownTicker() {
        cooldownTickerJob?.cancel()
        cooldownTickerJob = scope.launch {
            while (true) {
                val current = _state.value
                val now = System.currentTimeMillis()
                if (current.phase != WakePhase.COOLDOWN) break
                val remain = current.remainingCooldownSec(now)
                if (remain <= 0) {
                    publish(current)
                    if (!isOnlineProvider() && isInWaitingBackoffProvider()) {
                        onRequestGentleReconnect("wake_cooldown_elapsed")
                    }
                    break
                }
                onWakeStateChanged(current)
                delay(1_000L)
            }
        }
    }

    private fun publish(next: CloudVmWakeState) {
        if (next.phase != WakePhase.COOLDOWN) {
            cooldownTickerJob?.cancel()
            cooldownTickerJob = null
        }
        if (next.phase != WakePhase.WAKING) {
            accelerateJob?.cancel()
            accelerateJob = null
        }
        _state.value = next
        onWakeStateChanged(next)
    }

    private fun resetInternal(): CloudVmWakeState {
        cooldownTickerJob?.cancel()
        cooldownTickerJob = null
        accelerateJob?.cancel()
        accelerateJob = null
        val clean = MuseVmWakePolicy.reset()
        _state.value = clean
        onWakeStateChanged(clean)
        return clean
    }

    private sealed interface VmResolution {
        data class Found(val vmId: String, val pairing: SavedPairing, val refreshed: Boolean) : VmResolution
        data class Failure(val action: WakeHttpAction, val status: Int?) : VmResolution
    }

    sealed interface WakeWaitOutcome {
        data object Online : WakeWaitOutcome
        data object TimedOut : WakeWaitOutcome
        data class Failed(val reason: String) : WakeWaitOutcome
    }

    companion object {
        private const val TAG = "MuseVmWake"
    }
}
