// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import kotlin.math.ceil

/** 触发云端 Muse 实例唤醒的业务来源。 */
enum class WakeTrigger {
    /** 官方通道断开并回报 UNREACHABLE（502/503/504）时自动诊断介入。 */
    AUTO_UNREACHABLE,

    /** 用户在「设置 → 连接与配对」主动点击唤醒 / 立即重连按钮。 */
    USER_MANUAL,

    /** 离线状态下用户在聊天页提交消息时顺手发起唤醒。 */
    OFFLINE_SEND,
}

/** 云端实例唤醒流程对外可观测的状态阶段。 */
enum class WakePhase {
    IDLE,
    CHECKING,
    WAKING,
    COOLDOWN,
    NETWORK_ERROR,
    AUTH_EXPIRED,
    VM_UNAVAILABLE,
}

/** 发起一次唤醒前的节流与门控裁决。 */
enum class WakeGateDecision {
    PROCEED,
    SKIP_COOLDOWN,
    SKIP_THROTTLED,
    SKIP_WAKING_IN_PROGRESS,
}

/** 对官方 `MuseApi.wakeVm(...)` HTTP 响应结果的语义归类。 */
enum class WakeHttpAction {
    WAKE_ACCEPTED,
    REFRESH_AND_RETRY,
    RATE_LIMITED,
    AUTH_PERMANENTLY_FAILED,
    VM_UNAVAILABLE,
    NETWORK_UNREACHABLE,
    SERVER_ERROR,
}

/**
 * 云端 Muse 实例唤醒状态快照（纯不可变值对象，供控制器与 UI 共享）。
 */
data class CloudVmWakeState(
    val phase: WakePhase = WakePhase.IDLE,
    val message: String = "",
    val shortChipLabel: String? = null,
    val retryAfterUntilMs: Long = 0L,
    val wakingUntilMs: Long = 0L,
    val lastWakeAttemptMs: Long = 0L,
    val acceleratedReconnectCount: Int = 0,
    val lastHttpStatus: Int? = null,
    val trigger: WakeTrigger? = null,
    val recoveredFromTokenExpiry: Boolean = false,
) {
    /** 当前距离服务端限流冷却结束还剩多少秒（向上取整，无冷却时为 0）。 */
    fun remainingCooldownSec(nowMs: Long): Int {
        if (phase != WakePhase.COOLDOWN || retryAfterUntilMs <= nowMs) return 0
        return ceil((retryAfterUntilMs - nowMs) / 1000.0).toInt().coerceAtLeast(1)
    }

    /** 当前是否仍处于冷启动苏醒观察窗口内。 */
    fun isWakingActive(nowMs: Long): Boolean =
        phase == WakePhase.WAKING && nowMs < wakingUntilMs

    /** 生成面向连接设置页的实时状态文案（冷却态会随剩余秒数动态更新）。 */
    fun formatStatusMessage(nowMs: Long): String {
        if (phase == WakePhase.COOLDOWN) {
            val sec = remainingCooldownSec(nowMs)
            return if (sec > 0) {
                "云端唤醒排队中，${sec} 秒后重试"
            } else {
                "云端唤醒冷却已结束，正在重试连接..."
            }
        }
        return message
    }

    /** 生成面向聊天顶栏微胶囊的精简状态标签。 */
    fun formatShortChip(nowMs: Long): String? {
        if (phase == WakePhase.COOLDOWN) {
            val sec = remainingCooldownSec(nowMs)
            return if (sec > 0) "排队 ${sec}s" else "重连中"
        }
        return shortChipLabel
    }
}

/**
 * 云端 Muse 实例唤醒策略与状态机（纯 Kotlin，不依赖 Android Framework）。
 *
 * 设计目标：
 * 1. 打破官方 SDK 在「云端休眠 + accessToken 过期」并发时的 401 静默锁死（10–12.5 分钟）；
 * 2. 严格遵守服务端 `Retry-After` 与 30 秒常规节流，绝不暴力刷接口；
 * 3. 在 15–40 秒冷启动窗口内温和压缩超长退避（>8s 拉回至 8s，上限 3 次），不粗暴打断正在建立的连接；
 * 4. 把云端苏醒、排队冷却、凭据失效、实例异常与本地网络/代理故障彻底区分开。
 */
object MuseVmWakePolicy {
    /** 自动与重复触发的常规节流间隔（30 秒）。 */
    const val THROTTLE_MS: Long = 30_000L

    /** 用户手动重复点击时的最短防抖保护间隔（10 秒，网络异常重试除外）。 */
    const val MANUAL_RETRY_MIN_INTERVAL_MS: Long = 10_000L

    /** 云端 VM 冷启动观察窗口（官方实测约 15–40 秒，预留 5 秒裕度）。 */
    const val WAKING_WINDOW_MS: Long = 45_000L

    /** 苏醒窗口内温和拉回长退避的目标间隔（8 秒）。 */
    const val FAST_RECONNECT_TARGET_MS: Long = 8_000L

    /** 单轮苏醒窗口内允许拉回长退避的最大次数。 */
    const val MAX_ACCELERATED_RECONNECTS: Int = 3

    /** 服务端返回 429 但未携带 Retry-After 时的默认冷却秒数。 */
    const val DEFAULT_RATE_LIMIT_SEC: Int = 30

    /** 单次冷却倒计时的合理上限（10 分钟），防止异常报文把 UI 永久锁死。 */
    const val MAX_RATE_LIMIT_SEC: Int = 600

    /** 评估当前时刻是否允许发起新一轮云端唤醒请求。 */
    fun evaluateTrigger(
        state: CloudVmWakeState,
        trigger: WakeTrigger,
        nowMs: Long,
    ): WakeGateDecision {
        // 1. 服务端明确限流冷却期内，所有来源一律严格遵守 Retry-After。
        if (state.phase == WakePhase.COOLDOWN && nowMs < state.retryAfterUntilMs) {
            return WakeGateDecision.SKIP_COOLDOWN
        }

        // 2. 正在检查中直接复用单飞结果，避免重复入队。
        if (state.phase == WakePhase.CHECKING) {
            return WakeGateDecision.SKIP_WAKING_IN_PROGRESS
        }

        // 3. 已确认进入苏醒冷启动窗口：自动来源不再重复敲门；用户手动在 30 秒内温和节流。
        if (state.isWakingActive(nowMs)) {
            return if (trigger == WakeTrigger.USER_MANUAL && nowMs - state.lastWakeAttemptMs >= THROTTLE_MS) {
                WakeGateDecision.PROCEED
            } else if (trigger == WakeTrigger.USER_MANUAL) {
                WakeGateDecision.SKIP_THROTTLED
            } else {
                WakeGateDecision.SKIP_WAKING_IN_PROGRESS
            }
        }

        // 4. 用户刚切好网络或代理后主动点击重试，豁免常规节流立即探测。
        if (trigger == WakeTrigger.USER_MANUAL && state.phase == WakePhase.NETWORK_ERROR) {
            return WakeGateDecision.PROCEED
        }

        // 5. 常规节流保护：自动来源 30 秒；手动来源 10 秒防连点。
        if (state.lastWakeAttemptMs > 0L) {
            val elapsed = (nowMs - state.lastWakeAttemptMs).coerceAtLeast(0L)
            val minGap = if (trigger == WakeTrigger.USER_MANUAL) {
                MANUAL_RETRY_MIN_INTERVAL_MS
            } else {
                THROTTLE_MS
            }
            if (elapsed < minGap) {
                return WakeGateDecision.SKIP_THROTTLED
            }
        }

        return WakeGateDecision.PROCEED
    }

    /** 将官方 `MuseApi.wakeVm` 的 HTTP 状态码与 `Retry-After` 归类为下一步执行动作。 */
    fun classifyWakeHttpResponse(
        status: Int?,
        retryAfterSeconds: Double?,
        alreadyRetriedAfterRefresh: Boolean,
    ): WakeHttpAction {
        if (status == null) return WakeHttpAction.NETWORK_UNREACHABLE
        return when (status) {
            200, 202, 204 -> WakeHttpAction.WAKE_ACCEPTED
            401 -> if (alreadyRetriedAfterRefresh) {
                WakeHttpAction.AUTH_PERMANENTLY_FAILED
            } else {
                WakeHttpAction.REFRESH_AND_RETRY
            }
            429 -> WakeHttpAction.RATE_LIMITED
            503 -> if (retryAfterSeconds != null && retryAfterSeconds > 0.0) {
                WakeHttpAction.RATE_LIMITED
            } else {
                WakeHttpAction.SERVER_ERROR
            }
            403, 404 -> WakeHttpAction.VM_UNAVAILABLE
            else -> WakeHttpAction.SERVER_ERROR
        }
    }

    /** 构造“正在向官方服务器发起唤醒探测”的过渡态。 */
    fun markChecking(
        previous: CloudVmWakeState,
        trigger: WakeTrigger,
        nowMs: Long,
    ): CloudVmWakeState = previous.copy(
        phase = WakePhase.CHECKING,
        message = "正在检测并唤醒云端 Muse 实例...",
        shortChipLabel = "唤醒中",
        lastWakeAttemptMs = nowMs,
        trigger = trigger,
    )

    /** 根据最终 HTTP 归类结果推导出新的可观测状态。 */
    fun applyWakeAction(
        action: WakeHttpAction,
        status: Int?,
        retryAfterSeconds: Double?,
        trigger: WakeTrigger,
        nowMs: Long,
        recoveredFromTokenExpiry: Boolean = false,
    ): CloudVmWakeState = when (action) {
        WakeHttpAction.WAKE_ACCEPTED -> {
            val suffix = if (recoveredFromTokenExpiry) "（已自动续期凭据）" else ""
            CloudVmWakeState(
                phase = WakePhase.WAKING,
                message = "云端 Muse 正在苏醒中（约 15–40 秒），启动后自动连上$suffix",
                shortChipLabel = "苏醒中",
                wakingUntilMs = nowMs + WAKING_WINDOW_MS,
                lastWakeAttemptMs = nowMs,
                acceleratedReconnectCount = 0,
                lastHttpStatus = status,
                trigger = trigger,
                recoveredFromTokenExpiry = recoveredFromTokenExpiry,
            )
        }
        WakeHttpAction.RATE_LIMITED -> {
            val cooldownSec = normalizeRetryAfterSeconds(retryAfterSeconds)
            CloudVmWakeState(
                phase = WakePhase.COOLDOWN,
                message = "云端唤醒排队中，${cooldownSec} 秒后重试",
                shortChipLabel = "排队 ${cooldownSec}s",
                retryAfterUntilMs = nowMs + cooldownSec * 1000L,
                lastWakeAttemptMs = nowMs,
                lastHttpStatus = status,
                trigger = trigger,
            )
        }
        WakeHttpAction.AUTH_PERMANENTLY_FAILED -> CloudVmWakeState(
            phase = WakePhase.AUTH_EXPIRED,
            message = "配对凭据已失效，请前往「连接与配对」重新蓝牙配对",
            shortChipLabel = "需重配对",
            lastWakeAttemptMs = nowMs,
            lastHttpStatus = status,
            trigger = trigger,
        )
        WakeHttpAction.VM_UNAVAILABLE -> {
            val detail = if (status == 404) {
                "未找到当前账号对应的云端 Muse 实例（HTTP 404），请检查云端状态或重新配对"
            } else {
                "当前配对无权唤醒该云端 Muse 实例（HTTP 403），请检查账号或重新配对"
            }
            CloudVmWakeState(
                phase = WakePhase.VM_UNAVAILABLE,
                message = detail,
                shortChipLabel = "实例异常",
                lastWakeAttemptMs = nowMs,
                lastHttpStatus = status,
                trigger = trigger,
            )
        }
        WakeHttpAction.NETWORK_UNREACHABLE -> CloudVmWakeState(
            phase = WakePhase.NETWORK_ERROR,
            message = "无法连通官方服务器，请检查网络或代理节点",
            shortChipLabel = "网络异常",
            lastWakeAttemptMs = nowMs,
            lastHttpStatus = null,
            trigger = trigger,
        )
        WakeHttpAction.SERVER_ERROR -> CloudVmWakeState(
            phase = WakePhase.NETWORK_ERROR,
            message = if (status != null) {
                "官方唤醒服务暂时不可用（HTTP $status），将自动重试连接"
            } else {
                "官方唤醒服务暂时不可用，将自动重试连接"
            },
            shortChipLabel = "云端繁忙",
            lastWakeAttemptMs = nowMs,
            lastHttpStatus = status,
            trigger = trigger,
        )
        WakeHttpAction.REFRESH_AND_RETRY -> CloudVmWakeState(
            phase = WakePhase.CHECKING,
            message = "本地登录凭据已过期，正在自动续期并重新唤醒...",
            shortChipLabel = "续期中",
            lastWakeAttemptMs = nowMs,
            lastHttpStatus = status,
            trigger = trigger,
        )
    }

    /**
     * 当 `GadgetService` 进入 `ServiceEvent.Waiting(delayMs)` 时，
     * 判断是否需要在苏醒窗口内把超长退避（如 16s / 32s / 60s）温和压缩至约 8 秒。
     *
     * 返回 null 表示不干预，完全沿用 SDK 原有退避节奏。
     */
    fun evaluateWaitingAcceleration(
        state: CloudVmWakeState,
        waitingDelayMs: Long,
        nowMs: Long,
    ): Long? {
        if (!state.isWakingActive(nowMs)) return null
        if (state.acceleratedReconnectCount >= MAX_ACCELERATED_RECONNECTS) return null
        if (waitingDelayMs <= FAST_RECONNECT_TARGET_MS) return null
        val remainingWindow = (state.wakingUntilMs - nowMs).coerceAtLeast(1_000L)
        return minOf(FAST_RECONNECT_TARGET_MS, remainingWindow)
    }

    /** 记录已经完成一次苏醒窗口内的温和退避压缩。 */
    fun recordAcceleratedReconnect(state: CloudVmWakeState): CloudVmWakeState =
        state.copy(acceleratedReconnectCount = state.acceleratedReconnectCount + 1)

    /** 规范化服务端 `Retry-After` 秒数，缺省或非法时回落到安全区间。 */
    fun normalizeRetryAfterSeconds(retryAfterSeconds: Double?): Int {
        val raw = retryAfterSeconds?.takeIf { it.isFinite() && it > 0.0 } ?: return DEFAULT_RATE_LIMIT_SEC
        return ceil(raw).toInt().coerceIn(1, MAX_RATE_LIMIT_SEC)
    }

    /** 通道恢复注册或解绑后，清除瞬态唤醒提示，回归干净基线。 */
    fun reset(): CloudVmWakeState = CloudVmWakeState()
}
