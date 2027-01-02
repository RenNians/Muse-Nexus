// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

/**
 * 写动作后 UI 稳定收敛等待参数（纯 Kotlin，便于 JVM 单元测试）。
 *
 * - [minWaitMs]：动作完成后最少等待时间，确保目标应用已收到点击/输入事件并触发首帧重绘；
 * - [quietWindowMs]：连续未收到新窗口/内容变化事件的安静阈值，达标即提前放行；
 * - [maxWaitMs]：页面持续动画或网络加载时的最大耐心等待上限，避免无限卡顿；
 * - [fallbackFixedWaitMs]：无障碍事件源不可用（纯 Shizuku/Root）时的保守固定等待时长。
 */
data class UiStabilizationConfig(
    val minWaitMs: Long = 120L,
    val quietWindowMs: Long = 110L,
    val maxWaitMs: Long = 550L,
    val fallbackFixedWaitMs: Long = 240L,
    val pollStepMs: Long = 30L,
)

/**
 * 基于无障碍事件时间戳的事件驱动 UI 稳定收敛等待器（纯 Kotlin）。
 *
 * 替代原先每步机械 `delay(360L)` 的盲等方案：
 * - 普通弹窗/按钮切换约 150–230ms 即判定收敛并提前放行，明显压缩单步延迟；
 * - 遇到复杂转场动画时耐心等到 550ms，减少旧版 360ms 硬切采到半截空白页的概率。
 */
class PhoneControlStabilizer(
    private val config: UiStabilizationConfig = UiStabilizationConfig(),
    private val nowElapsedMs: () -> Long,
    private val sleepFn: suspend (Long) -> Unit,
) {
    /**
     * 等待目标界面收敛稳定，返回实际等待毫秒数（便于观测与单测断言）。
     *
     * @param actionFinishedElapsedMs 写动作刚结束时的单调时钟毫秒值
     * @param hasLiveEventSource 无障碍事件流是否在线可用
     * @param lastEventElapsedMs 读取最近一次窗口/内容变更时间戳
     */
    suspend fun awaitUiSettled(
        actionFinishedElapsedMs: Long,
        hasLiveEventSource: Boolean,
        lastEventElapsedMs: () -> Long,
    ): Long {
        if (!hasLiveEventSource) {
            val wait = config.fallbackFixedWaitMs.coerceAtLeast(50L)
            sleepFn(wait)
            return wait
        }

        val minWait = config.minWaitMs.coerceAtLeast(40L)
        val maxWait = config.maxWaitMs.coerceAtLeast(minWait)
        val quietWindow = config.quietWindowMs.coerceAtLeast(40L)
        val pollStep = config.pollStepMs.coerceIn(15L, 80L)

        // 第一阶段：先等满最小响应时间，给系统输入管线派发点击和首帧变化的时间。
        val initialElapsed = (nowElapsedMs() - actionFinishedElapsedMs).coerceAtLeast(0L)
        if (initialElapsed < minWait) {
            sleepFn(minWait - initialElapsed)
        }

        // 第二阶段：若最近一次 UI 事件距离现在已安静超过 quietWindow，则说明页面已稳定，立即放行。
        while (true) {
            val now = nowElapsedMs()
            val totalElapsed = (now - actionFinishedElapsedMs).coerceAtLeast(0L)
            if (totalElapsed >= maxWait) {
                return totalElapsed
            }
            val lastChange = lastEventElapsedMs().coerceAtLeast(actionFinishedElapsedMs)
            val quietFor = (now - lastChange).coerceAtLeast(0L)
            if (quietFor >= quietWindow) {
                return totalElapsed
            }
            val remainingToQuiet = (quietWindow - quietFor).coerceAtLeast(1L)
            val remainingToMax = (maxWait - totalElapsed).coerceAtLeast(1L)
            sleepFn(minOf(pollStep, remainingToQuiet, remainingToMax))
        }
    }
}
