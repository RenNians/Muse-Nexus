// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlEngineRouterTest {

    @Test
    fun autoModeShortCircuitsWhenAccessibilityReadyWithoutProbingShizukuOrRoot() = runBlocking {
        val probed = mutableListOf<PhoneControlEngineKind>()
        val router = PhoneControlEngineRouter(cacheTtlMs = 15_000L, nowMs = { 1_000L })

        val chosen = router.resolveReadyEngine(PhoneControlEngineMode.AUTO) { kind ->
            probed.add(kind)
            PhoneControlEngineStatus(kind, available = kind == PhoneControlEngineKind.ACCESSIBILITY, detail = "ok")
        }

        assertEquals(PhoneControlEngineKind.ACCESSIBILITY, chosen)
        assertEquals(listOf(PhoneControlEngineKind.ACCESSIBILITY), probed)
    }

    @Test
    fun singleEngineModeProbesOnlySelectedEngineAndRespectsTtlCache() = runBlocking {
        var now = 10_000L
        val probed = mutableListOf<PhoneControlEngineKind>()
        val router = PhoneControlEngineRouter(cacheTtlMs = 15_000L, nowMs = { now })

        // 首次 Root 模式仅探活 ROOT，绝不触碰无障碍或 Shizuku。
        val first = router.resolveReadyEngine(PhoneControlEngineMode.ROOT_ONLY) { kind ->
            probed.add(kind)
            PhoneControlEngineStatus(kind, available = true, detail = "root ok")
        }
        assertEquals(PhoneControlEngineKind.ROOT, first)
        assertEquals(listOf(PhoneControlEngineKind.ROOT), probed)

        // 5 秒后仍在 15 秒缓存有效期内，命中缓存不重复起 su。
        now += 5_000L
        val second = router.resolveReadyEngine(PhoneControlEngineMode.ROOT_ONLY) { kind ->
            probed.add(kind)
            PhoneControlEngineStatus(kind, available = true, detail = "root ok")
        }
        assertEquals(PhoneControlEngineKind.ROOT, second)
        assertEquals(1, probed.size)

        // 超过 15 秒后自动过期重探。
        now += 11_000L
        router.resolveReadyEngine(PhoneControlEngineMode.ROOT_ONLY) { kind ->
            probed.add(kind)
            PhoneControlEngineStatus(kind, available = true, detail = "root ok")
        }
        assertEquals(2, probed.size)

        // 主动失效后立刻重探。
        router.invalidate(PhoneControlEngineKind.ROOT)
        router.resolveReadyEngine(PhoneControlEngineMode.ROOT_ONLY) { kind ->
            probed.add(kind)
            PhoneControlEngineStatus(kind, available = true, detail = "root ok")
        }
        assertEquals(3, probed.size)
    }

    @Test
    fun hybridAccessibilityReadEnabledForRootAndShizukuWhenAccessibilityConnected() {
        val router = PhoneControlEngineRouter()
        assertTrue(router.shouldUseAccessibilityHybridRead(PhoneControlEngineKind.ROOT, accessibilityConnected = true))
        assertTrue(router.shouldUseAccessibilityHybridRead(PhoneControlEngineKind.SHIZUKU, accessibilityConnected = true))
        assertFalse(router.shouldUseAccessibilityHybridRead(PhoneControlEngineKind.ROOT, accessibilityConnected = false))
        assertFalse(router.shouldUseAccessibilityHybridRead(PhoneControlEngineKind.ACCESSIBILITY, accessibilityConnected = true))
    }
}
