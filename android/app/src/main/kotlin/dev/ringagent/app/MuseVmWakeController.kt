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
 * 可观测的云端 Muse 实例诊断与按需唤醒控制器。
 *
 * 两步真相探针链路：
 * 1. 先查官方 `GET /fetch_vms` 验证 `accessToken` 健康度并读取权威 `vm_state == SUSPENDED`：
 *    - 若 `/fetch_vms` 返回 401，调用官方并发安全的 `GadgetStateStore.refresh(pairing)` 自动续期并复查；
 *    - 只有 `/fetch_vms` 刷新后仍 401 或 `store.refresh` 被 401 拒绝时，才判定配对凭据失效；
 * 2. 在 `accessToken` 已证实有效的前提下调用 `POST /vm/wake`：
 *    - 若服务端返回 200/202/204，进入苏醒态并温和压缩长退避；
 *    - 若服务端返回 401/403，精确归类为 `SLEEPING_MANUAL_WAKE`（服务端暂限设备直醒，引导一键打开官方 Muse App），
 *      彻底杜绝「配对凭据已失效」误报；
 * 3. 全程记录脱敏 HTTP 状态码轨迹供连接页排查，绝不包含 Token、账号或私密正文。
 */
internal class MuseVmWakeController(
    private val store: GadgetStateStore,
    private val scope: CoroutineScope,
    private val isOnlineProvider: () -> Boolean,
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
     * 请求对云端 Muse 执行一次可观测的诊断与按需唤醒。
     * 返回评估/执行后的最新状态快照，便于调用方（如离线发消息或手动按钮）立即决策。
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
                    Log.i(TAG, "[Wake] skipped trigger=$trigger reason=throttled phase=${current.phase}")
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

            val outcome = executeProbeAndWake(pairing, trigger)
            publish(outcome)

            if (outcome.phase == WakePhase.WAKING) {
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
        val wasWaitingForWake = _state.value.phase == WakePhase.WAKING ||
            _state.value.phase == WakePhase.CHECKING ||
            _state.value.phase == WakePhase.SLEEPING_MANUAL_WAKE
        _onlineSignal.value = true
        resetInternal()
        if (wasWaitingForWake) {
            onWakeFeedbackToIsland("云端 Muse 已苏醒", "官方加密通道已自动重连就绪", true)
        }
    }

    /** 收到 `ServiceEvent.Disconnected` 时更新在线信号，保留诊断态供 UI 展示。 */
    fun onServiceDisconnected() {
        _onlineSignal.value = false
    }

    /**
     * 离线发消息时调用：若当前处于苏醒冷启动窗口，挂起等待通道上线（上限 [timeoutMs]）；
     * 若明确判定需要官方 App 手动唤醒、网络故障、凭据失效或限流冷却，立刻返回可读原因不傻等。
     */
    suspend fun awaitReadyIfWaking(timeoutMs: Long = MuseVmWakePolicy.WAKING_WINDOW_MS): WakeWaitOutcome {
        if (isOnlineProvider()) return WakeWaitOutcome.Online
        val current = _state.value
        val nowMs = System.currentTimeMillis()
        when (current.phase) {
            WakePhase.SLEEPING_MANUAL_WAKE,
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
                    wakeState.phase == WakePhase.SLEEPING_MANUAL_WAKE ||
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
            WakePhase.SLEEPING_MANUAL_WAKE,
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

    private suspend fun executeProbeAndWake(
        initialPairing: SavedPairing,
        trigger: WakeTrigger,
    ): CloudVmWakeState = withContext(Dispatchers.IO) {
        val traceSteps = mutableListOf<String>()

        // 第一步：先查官方 /fetch_vms 验证凭据健康度并获取权威 vmId 与真实 SUSPENDED 标志。
        val probe = probeVmViaFetchVms(initialPairing, trigger, traceSteps)
        val verified = when (probe) {
            is VmProbeResult.Ready -> probe
            is VmProbeResult.Failure -> {
                val traceText = traceSteps.joinToString(" → ")
                Log.i(TAG, "[Wake] probe failed trigger=$trigger trace=$traceText")
                return@withContext MuseVmWakePolicy.applyWakeAction(
                    action = probe.action,
                    status = probe.status,
                    retryAfterSeconds = null,
                    trigger = trigger,
                    nowMs = System.currentTimeMillis(),
                    diagnosticTrace = traceText,
                )
            }
        }

        // 第二步：凭据已由 /fetch_vms=200 验真，调用官方 POST /vm/wake 尝试云端自动唤醒。
        val apiRoot = ServerHosts.apiRoot(verified.pairing.apiUrlV2)
        val answer = safeCallWakeVm(verified.pairing.accessToken, verified.vmId, apiRoot)
        val wakeStep = buildString {
            append("wake=")
            append(answer.status?.toString() ?: "net_err")
            answer.retryAfterSeconds?.takeIf { it.isFinite() && it > 0.0 }?.let { ra ->
                append("(ra=${ra.toInt()}s)")
            }
        }
        traceSteps += wakeStep
        val traceText = traceSteps.joinToString(" → ")
        Log.i(TAG, "[Wake] completed trigger=$trigger suspended=${verified.vmSuspended} trace=$traceText")

        val action = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = answer.status,
            retryAfterSeconds = answer.retryAfterSeconds,
            tokenVerifiedByFetchVms = true,
            alreadyRetriedAfterRefresh = verified.refreshed,
        )
        MuseVmWakePolicy.applyWakeAction(
            action = action,
            status = answer.status,
            retryAfterSeconds = answer.retryAfterSeconds,
            trigger = trigger,
            nowMs = System.currentTimeMillis(),
            recoveredFromTokenExpiry = verified.refreshed && action == WakeHttpAction.WAKE_ACCEPTED,
            vmSuspended = verified.vmSuspended,
            diagnosticTrace = traceText,
        )
    }

    private suspend fun probeVmViaFetchVms(
        initialPairing: SavedPairing,
        trigger: WakeTrigger,
        traceSteps: MutableList<String>,
    ): VmProbeResult {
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

            val stepPrefix = if (attempt == 0) "vms" else "vms2"
            if (status == 200) {
                val selected = MuseApi.selectVm(vms, pairing.preferredVmId)
                if (selected == null) {
                    traceSteps += "$stepPrefix=200(empty)"
                    return VmProbeResult.Failure(WakeHttpAction.VM_UNAVAILABLE, 404)
                }
                val vmStateLabel = if (selected.suspended) "SUSPENDED" else "ACTIVE"
                traceSteps += "$stepPrefix=200($vmStateLabel)"
                val vmId = MuseApi.vmSessionId(selected)
                if (vmId.isBlank()) {
                    return VmProbeResult.Failure(WakeHttpAction.VM_UNAVAILABLE, 404)
                }
                return VmProbeResult.Ready(
                    pairing = pairing,
                    vmId = vmId,
                    vmSuspended = selected.suspended,
                    refreshed = refreshed,
                )
            }

            traceSteps += "$stepPrefix=${status ?: "net_err"}"
            if (status == 401 && attempt == 0) {
                publish(
                    MuseVmWakePolicy.applyWakeAction(
                        action = WakeHttpAction.REFRESH_AND_RETRY,
                        status = 401,
                        retryAfterSeconds = null,
                        trigger = trigger,
                        nowMs = System.currentTimeMillis(),
                        diagnosticTrace = traceSteps.joinToString(" → "),
                    )
                )
                val (ok, refreshStatus) = runCatching { store.refresh(pairing) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrElse { Pair(false, null) }
                traceSteps += "refresh=${if (ok) "200" else (refreshStatus?.toString() ?: "net_err")}"
                if (!ok) {
                    // 仅当 /device_token/refresh 明确 401（官方 SDK 同时写 reject 标记）才判配对失效。
                    val failAction = when (refreshStatus) {
                        401 -> WakeHttpAction.AUTH_PERMANENTLY_FAILED
                        null -> WakeHttpAction.NETWORK_UNREACHABLE
                        else -> WakeHttpAction.SERVER_ERROR
                    }
                    return VmProbeResult.Failure(failAction, refreshStatus)
                }
                pairing = store.loadPairing()
                    ?: return VmProbeResult.Failure(WakeHttpAction.AUTH_PERMANENTLY_FAILED, 401)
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
            return VmProbeResult.Failure(action, status)
        }
        return VmProbeResult.Failure(WakeHttpAction.AUTH_PERMANENTLY_FAILED, 401)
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

    private sealed interface VmProbeResult {
        data class Ready(
            val pairing: SavedPairing,
            val vmId: String,
            val vmSuspended: Boolean,
            val refreshed: Boolean,
        ) : VmProbeResult

        data class Failure(val action: WakeHttpAction, val status: Int?) : VmProbeResult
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
