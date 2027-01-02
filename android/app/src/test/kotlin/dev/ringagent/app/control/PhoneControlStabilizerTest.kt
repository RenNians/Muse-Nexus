// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlStabilizerTest {

    @Test
    fun settlesEarlyWhenNoRecentAccessibilityEventsArrive() = runBlocking {
        var clock = 1_000L
        val stabilizer = PhoneControlStabilizer(
            config = UiStabilizationConfig(minWaitMs = 120L, quietWindowMs = 110L, maxWaitMs = 550L, pollStepMs = 30L),
            nowElapsedMs = { clock },
            sleepFn = { ms -> clock += ms },
        )

        val waited = stabilizer.awaitUiSettled(
            actionFinishedElapsedMs = 1_000L,
            hasLiveEventSource = true,
            lastEventElapsedMs = { 980L }, // 动作后未产生新事件，等满 minWait(120ms) 即满足 quietWindow(110ms)
        )
        assertEquals(120L, waited)
    }

    @Test
    fun waitsThroughTransitionEventsAndCapsAtMaxWaitMs() = runBlocking {
        var clock = 2_000L
        val stabilizer = PhoneControlStabilizer(
            config = UiStabilizationConfig(minWaitMs = 120L, quietWindowMs = 110L, maxWaitMs = 550L, pollStepMs = 30L),
            nowElapsedMs = { clock },
            sleepFn = { ms -> clock += ms },
        )

        // 模拟页面在 2_180ms 产生一次内容更新后立刻安静，应在约 290ms 左右收敛而非拖满 550ms。
        val waitedTransition = stabilizer.awaitUiSettled(
            actionFinishedElapsedMs = 2_000L,
            hasLiveEventSource = true,
            lastEventElapsedMs = { if (clock >= 2_120L) 2_180L.coerceAtMost(clock) else 2_000L },
        )
        assertTrue("转场收敛应显著快于最大等待上限: $waitedTransition", waitedTransition in 260L..340L)

        // 模拟持续动画不断刷事件，应在 maxWaitMs=550ms 准时封顶放行。
        val animStart = clock
        val waitedCap = stabilizer.awaitUiSettled(
            actionFinishedElapsedMs = animStart,
            hasLiveEventSource = true,
            lastEventElapsedMs = { clock },
        )
        assertEquals(550L, waitedCap)
    }

    @Test
    fun fallsBackToFixedDelayWhenAccessibilityEventSourceUnavailable() = runBlocking {
        var clock = 5_000L
        val stabilizer = PhoneControlStabilizer(
            config = UiStabilizationConfig(fallbackFixedWaitMs = 240L),
            nowElapsedMs = { clock },
            sleepFn = { ms -> clock += ms },
        )

        val waited = stabilizer.awaitUiSettled(
            actionFinishedElapsedMs = 5_000L,
            hasLiveEventSource = false,
            lastEventElapsedMs = { 0L },
        )
        assertEquals(240L, waited)
        assertEquals(5_240L, clock)
    }
}
