// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlSequencePolicyTest {

    @Test
    fun parseStepsAcceptsTapSwipeKeyWaitAndClampsWaitDelay() {
        val raw = JSONArray()
            .put(JSONObject().put("action", "tap").put("text", "发现"))
            .put(JSONObject().put("action", "tap").put("ref", 12))
            .put(JSONObject().put("action", "swipe").put("direction", "UP"))
            .put(JSONObject().put("action", "wait").put("delay_ms", 9_999))
            .put(JSONObject().put("action", "key").put("key", "back"))

        val parsed = PhoneControlSequencePolicy.parseSteps(raw).getOrThrow()
        assertEquals(5, parsed.size)
        val step1 = parsed[0] as PhoneControlSequenceStep.Tap
        assertEquals("发现", step1.text)
        assertTrue(step1.needsUiLookup)
        val step2 = parsed[1] as PhoneControlSequenceStep.Tap
        assertEquals(12, step2.ref)
        val step3 = parsed[2] as PhoneControlSequenceStep.Swipe
        assertEquals("up", step3.direction)
        val step4 = parsed[3] as PhoneControlSequenceStep.Wait
        assertEquals(PhoneControlSequencePolicy.MAX_WAIT_MS, step4.delayMs)
        val step5 = parsed[4] as PhoneControlSequenceStep.Key
        assertEquals(PhoneControlSafeKey.BACK, step5.key)

        // 也兼容模型把 steps 序列化为 JSON 数组字符串的情况。
        val fromStr = PhoneControlSequencePolicy.parseSteps(
            """[{"action":"wait","delay_ms":10},{"action":"tap","x":0.5,"y":0.5}]""",
        ).getOrThrow()
        assertEquals(2, fromStr.size)
        assertEquals(PhoneControlSequencePolicy.MIN_WAIT_MS, (fromStr[0] as PhoneControlSequenceStep.Wait).delayMs)
        assertFalse((fromStr[1] as PhoneControlSequenceStep.Tap).needsUiLookup)
    }

    @Test
    fun parseStepsRejectsEmptyOverLimitAndDisallowedActions() {
        assertTrue(PhoneControlSequencePolicy.parseSteps(JSONArray()).isFailure)
        assertTrue(PhoneControlSequencePolicy.parseSteps("not-json").isFailure)

        val sixSteps = JSONArray()
        repeat(6) { sixSteps.put(JSONObject().put("action", "key").put("key", "back")) }
        assertTrue(PhoneControlSequencePolicy.parseSteps(sixSteps).isFailure)

        // 严禁把文本输入或截屏混入连续动作批处理。
        val withInput = JSONArray().put(JSONObject().put("action", "input").put("text", "hello"))
        assertTrue(PhoneControlSequencePolicy.parseSteps(withInput).isFailure)

        val withShot = JSONArray().put(JSONObject().put("action", "screenshot"))
        assertTrue(PhoneControlSequencePolicy.parseSteps(withShot).isFailure)

        // 严禁非白名单导航键或空目标 tap。
        val badKey = JSONArray().put(JSONObject().put("action", "key").put("key", "power"))
        assertTrue(PhoneControlSequencePolicy.parseSteps(badKey).isFailure)

        val badTap = JSONArray().put(JSONObject().put("action", "tap"))
        assertTrue(PhoneControlSequencePolicy.parseSteps(badTap).isFailure)
    }

    @Test
    fun buildSequencePayloadDistinguishesCompletePartialAndBlocked() {
        val snap = UiTreeSnapshot(
            packageName = "com.example.social",
            activityName = "FeedActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1_000L,
            engine = PhoneControlEngineKind.ROOT,
            elements = listOf(
                UiNodeElement(ref = 1, text = "点赞", bounds = UiNodeBounds(800, 600, 960, 680), clickable = true),
            ),
        )

        val fullOk = PhoneControlSequencePolicy.buildSequencePayload(
            engine = PhoneControlEngineKind.ROOT,
            totalSteps = 2,
            outcomes = listOf(
                SequenceStepOutcome(1, "tap", "点击「发现」", "ok"),
                SequenceStepOutcome(2, "tap", "点击「动态」", "ok"),
            ),
            sessionStepCount = 2,
            maxStepsPerSession = 20,
            afterUi = AfterUiAttachment.Attached(snap, "演示应用", readAcceleratedByAccessibility = true),
        )
        assertEquals("ok", fullOk.getString("status"))
        assertEquals(2, fullOk.getInt("completed_steps"))
        assertEquals("ok", fullOk.getString("after_ui_status"))
        assertEquals("accessibility", fullOk.getString("read_accel"))
        assertEquals("点赞", fullOk.getJSONObject("after_ui").getJSONArray("visible_text_summary").getString(0))

        val partial = PhoneControlSequencePolicy.buildSequencePayload(
            engine = PhoneControlEngineKind.ROOT,
            totalSteps = 3,
            outcomes = listOf(
                SequenceStepOutcome(1, "tap", "点击「发现」", "ok"),
                SequenceStepOutcome(2, "tap", "点击「立即支付」", "blocked", "命中确认策略"),
            ),
            sessionStepCount = 3,
            maxStepsPerSession = 20,
            stoppedAtStep = 2,
            stopReason = "confirmation_required",
            stopMessage = "需人工确认",
            afterUi = AfterUiAttachment.Attached(snap, "演示应用"),
        )
        assertEquals("partial", partial.getString("status"))
        assertEquals(1, partial.getInt("completed_steps"))
        assertEquals(2, partial.getInt("stopped_at_step"))
        assertEquals("confirmation_required", partial.getString("stop_reason"))
    }

    @Test
    fun resolveCropRectHandlesNormalizedPixelsAndRejectsInvalidRegions() {
        val norm = PhoneControlSomRenderer.resolveCropRect("0,0.15,1,0.55", 1080, 2400)
        assertNotNull(norm)
        assertEquals(0, norm!!.left)
        assertEquals(360, norm.top)
        assertEquals(1080, norm.right)
        assertEquals(1320, norm.bottom)

        val pix = PhoneControlSomRenderer.resolveCropRect(
            JSONArray().put(100).put(200).put(900).put(1200),
            1080,
            2400,
        )
        assertNotNull(pix)
        assertEquals(UiNodeBounds(100, 200, 900, 1200), pix)

        // 拒绝倒置坐标、过小区域（<32px）与非法格式。
        assertNull(PhoneControlSomRenderer.resolveCropRect("0.8,0.2,0.2,0.9", 1080, 2400))
        assertNull(PhoneControlSomRenderer.resolveCropRect("100,100,110,110", 1080, 2400))
        assertNull(PhoneControlSomRenderer.resolveCropRect("bad-crop", 1080, 2400))
    }
}
