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
 * 云端 Muse 诊断与按需唤醒策略状态机单元测试（纯 JVM）。
 * 覆盖：
 * - /fetch_vms 验票通过后 /vm/wake 返回 401/403 绝不误报「需重配对」，精确进入 SLEEPING_MANUAL_WAKE；
 * - 真正凭据失效仅在未通过 /fetch_vms 且刷新失败/二次 401 时触发；
 * - Retry-After 严格冷却、本地网络故障豁免手动重试、30s/120s 节流及冷启动温和加速边界。
 */
class MuseVmWakePolicyTest {

    @Test
    fun `200 202 204 are classified as wake accepted and enter waking window`() {
        val now = 1_000_000L
        for (code in listOf(200, 202, 204)) {
            val action = MuseVmWakePolicy.classifyWakeHttpResponse(
                status = code,
                retryAfterSeconds = null,
                tokenVerifiedByFetchVms = true,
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
                vmSuspended = true,
                diagnosticTrace = "vms=200(SUSPENDED) → wake=$code",
            )
            assertEquals(WakePhase.WAKING, state.phase)
            assertTrue(state.isWakingActive(now + 15_000L))
            assertFalse(state.isWakingActive(now + MuseVmWakePolicy.WAKING_WINDOW_MS))
            assertEquals("苏醒中", state.formatShortChip(now))
            assertEquals("vms=200(SUSPENDED) → wake=$code", state.diagnosticTrace)
            assertTrue(state.formatStatusMessage(now).contains("15–40 秒"))
            if (code == 202) {
                assertTrue(state.formatStatusMessage(now).contains("已自动续期凭据"))
            }
        }
    }

    @Test
    fun `wake 401 or 403 after fetch_vms 200 enters SLEEPING_MANUAL_WAKE instead of AUTH_EXPIRED`() {
        val now = 120_000L
        for (code in listOf(401, 403)) {
            val action = MuseVmWakePolicy.classifyWakeHttpResponse(
                status = code,
                retryAfterSeconds = null,
                tokenVerifiedByFetchVms = true,
                alreadyRetriedAfterRefresh = false,
            )
            assertEquals(WakeHttpAction.WAKE_RESTRICTED_MANUAL_REQUIRED, action)

            val suspendedState = MuseVmWakePolicy.applyWakeAction(
                action = action,
                status = code,
                retryAfterSeconds = null,
                trigger = WakeTrigger.AUTO_UNREACHABLE,
                nowMs = now,
                vmSuspended = true,
                diagnosticTrace = "vms=200(SUSPENDED) → wake=$code",
            )
            assertEquals(WakePhase.SLEEPING_MANUAL_WAKE, suspendedState.phase)
            assertEquals("已休眠", suspendedState.formatShortChip(now))
            assertTrue(suspendedState.formatStatusMessage(now).contains("官方 Muse App"))
            assertFalse(suspendedState.formatStatusMessage(now).contains("重新蓝牙配对"))
            assertEquals("vms=200(SUSPENDED) → wake=$code", suspendedState.diagnosticTrace)

            val activeState = MuseVmWakePolicy.applyWakeAction(
                action = action,
                status = code,
                retryAfterSeconds = null,
                trigger = WakeTrigger.USER_MANUAL,
                nowMs = now,
                vmSuspended = false,
                diagnosticTrace = "vms=200(ACTIVE) → wake=$code",
            )
            assertEquals(WakePhase.SLEEPING_MANUAL_WAKE, activeState.phase)
            assertEquals("待唤醒", activeState.formatShortChip(now))
        }
    }

    @Test
    fun `unverified 401 triggers refresh once, second unverified 401 marks credentials expired`() {
        val first = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = 401,
            retryAfterSeconds = null,
            tokenVerifiedByFetchVms = false,
            alreadyRetriedAfterRefresh = false,
        )
        assertEquals(WakeHttpAction.REFRESH_AND_RETRY, first)

        val second = MuseVmWakePolicy.classifyWakeHttpResponse(
            status = 401,
            retryAfterSeconds = null,
            tokenVerifiedByFetchVms = false,
            alreadyRetriedAfterRefresh = true,
        )
        assertEquals(WakeHttpAction.AUTH_PERMANENTLY_FAILED, second)

        val expired = MuseVmWakePolicy.applyWakeAction(
            action = second,
            status = 401,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = 50_000L,
            diagnosticTrace = "vms=401 → refresh=401",
        )
        assertEquals(WakePhase.AUTH_EXPIRED, expired.phase)
        assertEquals("需重配对", expired.formatShortChip(50_000L))
        assertTrue(expired.formatStatusMessage(50_000L).contains("重新蓝牙配对"))
    }

    @Test
    fun `SLEEPING_MANUAL_WAKE holds automatic retries for 2 minutes but allows quick manual recheck`() {
        val start = 250_000L
        val sleeping = MuseVmWakePolicy.applyWakeAction(
            action = WakeHttpAction.WAKE_RESTRICTED_MANUAL_REQUIRED,
            status = 401,
            retryAfterSeconds = null,
            trigger = WakeTrigger.AUTO_UNREACHABLE,
            nowMs = start,
            vmSuspended = true,
        )

        // 自动来源在 2 分钟内被静默节流，避免反复撞 401
        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(sleeping, WakeTrigger.AUTO_UNREACHABLE, start + 60_000L),
        )
        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(sleeping, WakeTrigger.OFFLINE_SEND, start + 119_000L),
        )
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(sleeping, WakeTrigger.AUTO_UNREACHABLE, start + 120_000L),
        )

        // 手动点击 5 秒后即可复查（例如刚去官方 Muse App 点醒切回）
        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(sleeping, WakeTrigger.USER_MANUAL, start + 3_000L),
        )
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(sleeping, WakeTrigger.USER_MANUAL, start + 5_000L),
        )
    }

    @Test
    fun `429 and 503 with Retry-After enforce strict cooldown for all triggers`() {
        val now = 200_000L
        assertEquals(
            WakeHttpAction.RATE_LIMITED,
            MuseVmWakePolicy.classifyWakeHttpResponse(429, 18.2, true, false),
        )
        assertEquals(
            WakeHttpAction.RATE_LIMITED,
            MuseVmWakePolicy.classifyWakeHttpResponse(503, 12.0, true, false),
        )
        assertEquals(
            WakeHttpAction.SERVER_ERROR,
            MuseVmWakePolicy.classifyWakeHttpResponse(503, null, true, false),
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

        assertEquals(
            WakeGateDecision.SKIP_COOLDOWN,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.USER_MANUAL, now + 10_000L),
        )
        assertEquals(
            WakeGateDecision.SKIP_COOLDOWN,
            MuseVmWakePolicy.evaluateTrigger(cooldown, WakeTrigger.AUTO_UNREACHABLE, now + 10_000L),
        )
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
            tokenVerifiedByFetchVms = true,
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

        assertEquals(
            WakeGateDecision.SKIP_THROTTLED,
            MuseVmWakePolicy.evaluateTrigger(netErr, WakeTrigger.AUTO_UNREACHABLE, now + 5_000L),
        )
        assertEquals(
            WakeGateDecision.PROCEED,
            MuseVmWakePolicy.evaluateTrigger(netErr, WakeTrigger.USER_MANUAL, now + 2_000L),
        )
    }

    @Test
    fun `404 and unverified 403 are classified as VM unavailable with distinct messages`() {
        val now = 400_000L
        val action403 = MuseVmWakePolicy.classifyWakeHttpResponse(403, null, false, false)
        val action404 = MuseVmWakePolicy.classifyWakeHttpResponse(404, null, true, false)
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

        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 4_000L, start + 2_000L))
        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 8_000L, start + 2_000L))

        for (i in 1..MuseVmWakePolicy.MAX_ACCELERATED_RECONNECTS) {
            val accel = MuseVmWakePolicy.evaluateWaitingAcceleration(state, 32_000L, start + i * 8_000L)
            assertNotNull("Attempt $i should accelerate long backoff", accel)
            assertEquals(MuseVmWakePolicy.FAST_RECONNECT_TARGET_MS, accel)
            state = MuseVmWakePolicy.recordAcceleratedReconnect(state)
        }

        assertNull(MuseVmWakePolicy.evaluateWaitingAcceleration(state, 60_000L, start + 30_000L))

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
    fun `normalizeRetryAfterSeconds handles missing zero NaN and excessive values`() {
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(null))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(0.0))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(-5.0))
        assertEquals(MuseVmWakePolicy.DEFAULT_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(Double.NaN))
        assertEquals(1, MuseVmWakePolicy.normalizeRetryAfterSeconds(0.2))
        assertEquals(MuseVmWakePolicy.MAX_RATE_LIMIT_SEC, MuseVmWakePolicy.normalizeRetryAfterSeconds(9999.0))
    }
}
