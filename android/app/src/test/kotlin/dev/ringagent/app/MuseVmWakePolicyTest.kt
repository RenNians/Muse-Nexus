// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端 Muse 按需唤醒策略状态机单元测试（纯 JVM）。
 * 覆盖 401 死锁恢复、Retry-After 严格冷却、本地网络/代理故障区分、30 秒节流及冷启动温和加速边界。
 */
class MuseVmWakePolicyTest {

    @Test
    fun `200 202 204 are classified as wake accepted and enter waking window`() {
        val now = 1_000_000L
        for (code in listOf(200, 202, 204)) {
            val action = MuseVmWakePolicy.classifyWakeHttpResponse(
                status = code,
                retryAfterSeconds = null,
                alreadyRetriedAfterRefresh = false,
            )
            assertEquals(WakeHttpAction.WAKE_ACCEPTED, action)

            val state = MuseVmWakePolicy.applyWakeAction(
                action = action,
                status = code,
                retryAfterSeconds = null,
                trigger = WakeTrigger.AUTO_UNREACHABLE,
                nowMs = now,
                recoveredFromTokenExpiry = code == 202,
            )
            assertEquals(WakePhase.WAKING, state.phase)
            assertTrue(state.isWakingActive(now + 15_000L))
            assertFalse(state.isWakingActive(now + MuseVmWakePolicy.WAKING_WINDOW_MS))
            assertEquals("苏醒中", state.formatShortChip(now))
            assertTrue(state.formatStatusMessage(now).contains("15–40 秒"))
            if (code == 202) {
                assertTrue(state.formatStatusMessage(now).contains("已自动续期凭据"))
            }
        }
    }

    @Test
    fun `401 triggers refresh and retry once, second 401 marks credentials expired`() {
        val first = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = 401,
            retryAfterSeconds = null,
            alreadyRetriedAfterRefresh = false,
        )
        assertEquals(WakeHttpAction.REFRESH_AND_RETRY, first)

        val second = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = 401,
            retryAfterSeconds = null,
            alreadyRetriedAfterRefresh = true,
        )
        assertEquals(WakeHttpAction.AUTH_PERMANENTLY_FAILED, second)

        val expired = MuseVmWakePolicy.applyWakeAction(
            action = second,
            status = 401,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = 50_000L,
        )
        assertEquals(WakePhase.AUTH_EXPIRED, expired.phase)
        assertEquals("需重配对", expired.formatShortChip(50_000L))
        assertTrue(expired.formatStatusMessage(50_000L).contains("重新蓝牙配对"))
    }

    @Test
    fun `429 and 503 with Retry-After enforce strict cooldown for all triggers`() {
        val now = 200_000L
        assertEquals(
            WakeHttpAction.RATE_LIMITED,
            MuseVmWakePolicy.classifyWakeHttpResponse(429, 18.2, false),
        )
        assertEquals(
            WakeHttpAction.RATE_LIMITED,
            MuseVmWakePolicy.classifyWakeHttpResponse(503, 12.0, false),
        )
        assertEquals(
            WakeHttpAction.SERVER_ERROR,
            MuseVmWakePolicy.classifyWakeHttpResponse(503, null, false),
        )

        val cooldown = MuseVmWakePolicy.applyWakeAction(
            action = WakeHttpAction.RATE_LIMITED,
            status = 429,
            retryAfterSeconds = 18.2,
            trigger = WakeTrigger.USER_MANUAL,
            nowMs = now,
        )
        assertEquals(WakePhase.COOLDOWN, cooldown.phase)
        assertEquals(19, cooldown.remainingCooldownSec(now))
        assertEquals("排队 19s", cooldown.formatShortChip(now))
        assertTrue(cooldown.formatStatusMessage(now).contains("19 秒后重试"))

        // 冷却未结束前，无论自动还是手动触发都必须遵守服务端 Retry-After
        assertEquals(
            WakeGateDecision.SKIP_COOLDOWN,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.USER_MANUAL, now + 10_000L),
        )
        assertEquals(
            WakeGateDecision.SKIP_COOLDOWN,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.AUTO_UNREACHABLE, now + 10_000L),
        )
        assertEquals(
            WakeGateDecision.SKIP_COOLDOWN,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.OFFLINE_SEND, now + 10_000L),
        )

        // 冷却结束且满足最短间隔后恢复放行
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.USER_MANUAL, now + 20_000L),
        )
    }

    @Test
    fun `null status isolates local network or proxy error and allows immediate manual retry`() {
        val now = 300_000L
        val action = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = null,
            retryAfterSeconds = null,
            alreadyRetriedAfterRefresh = false,
        )
        assertEquals(WakeHttpAction.NETWORK_UNREACHABLE, action)

        val netErr = MuseVmWakePolicy.applyWakeAction(
            action = action,
            status = null,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = now,
        )
        assertEquals(WakePhase.NETWORK_ERROR, netErr.phase)
        assertEquals("网络异常", netErr.formatShortChip(now))
        assertTrue(netErr.formatStatusMessage(now).contains("无法连通官方服务器"))

        // 自动触发在 30 秒内节流
        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(netErr, WakeTrigger.AUTO_UNREACHABLE, now + 5_000L),
        )
        // 用户切完代理后手动重试允许立刻探测
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(netErr, WakeTrigger.USER_MANUAL, now + 2_000L),
        )
    }

    @Test
    fun `403 and 404 are classified as VM unavailable with distinct messages`() {
        val now = 400_000L
        val action403 = MuseVmWakePolicy.classifyWakeHttpResponse(403, null, false)
        val action404 = MuseVmWakePolicy.classifyWakeHttpResponse(404, null, false)
        assertEquals(WakeHttpAction.VM_UNAVAILABLE, action403)
        assertEquals(WakeHttpAction.VM_UNAVAILABLE, action404)

        val state403 = MuseVmWakePolicy.applyWakeAction(action403, 403, null, WakeTrigger.USER_MANUAL, now)
        val state404 = MuseVmWakePolicy.applyWakeAction(action404, 404, null, WakeTrigger.USER_MANUAL, now)
        assertTrue(state403.formatStatusMessage(now).contains("403"))
        assertTrue(state404.formatStatusMessage(now).contains("404"))
    }

    @Test
    fun `waking window accelerates only long backoff delays and respects cap`() {
        val start = 500_000L
        var state = MuseVmWakePolicy.applyWakeAction(
            action = WakeHttpAction.WAKE_ACCEPTED,
            status = 202,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = start,
        )

        // 低于等于 8 秒的原退避不打断
        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 4_000L, start + 2_000L))
        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 8_000L, start + 2_000L))

        // 32 秒 / 60 秒长退避被温和拉回至 8 秒，最多 3 次
        for (i in 1..MuseVmWakePolicy.MAX_ACCELERATED_RECONNECTS) {
            val accel = MuseVmWakePolicy.evaluateWaitingAcceleration(state, 32_000L, start + i * 8_000L)
            assertNotNull("Attempt $i should accelerate long backoff", accel)
            assertEquals(MuseVmWakePolicy.FAST_RECONNECT_TARGET_MS, accel)
            state = MuseVmWakePolicy.recordAcceleratedReconnect(state)
        }

        // 超过上限 3 次后不再介入
        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 60_000L, start + 30_000L))

        // 超过 45 秒冷启动窗口后不再介入
        val freshWaking = MuseVmWakePolicy.applyWakeAction(
            action = WakeHttpAction.WAKE_ACCEPTED,
            status = 202,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = start,
        )
        assertNull(
            MuseVmWakePolicy.evaluateWaitingAcceleration(
                freshWaking,
                60_000L,
                start + MuseVmWakePolicy.WAKING_WINDOW_MS + 1L,
            )
        )
    }

    @Test
    fun `throttle blocks duplicate automatic triggers within 30s and allows after window`() {
        val start = 600_000L
        val waking = MuseVmWakePolicy.applyWakeAction(
            action = WakeHttpAction.WAKE_ACCEPTED,
            status = 200,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = start,
        )

        // 苏醒中：自动与离线发送均不重复发 /vm/wake
        assertEquals(
            WakeGateDecision.SKIP_WAKING_IN_PROGRESS,
            MuseVmWakePolicy.evaluateTrigger(waking, WakeTrigger.AUTO_UNREACHABLE, start + 10_000L),
        )
        assertEquals(
            WakeGateDecision.SKIP_WAKING_IN_PROGRESS,
            MuseVmWakePolicy.evaluateTrigger(waking, WakeTrigger.OFFLINE_SEND, start + 15_000L),
        )
        // 苏醒中：手动在 30 秒内温和节流，满 30 秒允许再次探测
        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(waking, WakeTrigger.USER_MANUAL, start + 15_000L),
        )
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(waking, WakeTrigger.USER_MANUAL, start + 30_000L),
        )
        // 超过 45 秒苏醒窗口后，自动触发恢复放行
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(waking, WakeTrigger.AUTO_UNREACHABLE, start + 46_000L),
        )
    }

    @Test
    fun `normalizeRetryAfterSeconds handles missing zero NaN and excessive values`() {
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(null))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(0.0))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(-5.0))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(Double.NaN))
        assertEquals(1, MuseVmWakePolicy.normalizeRetryAfterSeconds(0.2))
        assertEquals(MuseVmWakePolicy.MAX_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(9999.0))
    }
}
