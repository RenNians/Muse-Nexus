// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.json.JSONArray
import org.json.JSONObject

/**
 * 6B 受控连续动作单步模型（纯 Kotlin，零 Android Framework 依赖）。
 *
 * 安全设计：
 * - 仅允许导航类低/常规交互动作：`tap`、`swipe`、`key`、`wait`；
 * - 明确禁止把 `input`（文本输入）或 `screenshot` 混入批处理，防止页面跳变后向错误输入框盲写；
 * - 实际执行时每一步都会独立通过白名单、硬黑名单、锁屏与急停门禁，命中需人工确认动作时立刻原地熔断暂停。
 */
sealed interface PhoneControlSequenceStep {
    val wireAction: String
    val needsUiLookup: Boolean get() = false

    data class Tap(
        val ref: Int? = null,
        val text: String? = null,
        val resourceId: String? = null,
        val x: Double? = null,
        val y: Double? = null,
    ) : PhoneControlSequenceStep {
        override val wireAction: String = "tap"
        override val needsUiLookup: Boolean
            get() = ref != null || !text.isNullOrBlank() || !resourceId.isNullOrBlank()
    }

    data class Swipe(
        val direction: String? = null,
        val startX: Double? = null,
        val startY: Double? = null,
        val endX: Double? = null,
        val endY: Double? = null,
        val durationMs: Int? = null,
    ) : PhoneControlSequenceStep {
        override val wireAction: String = "swipe"
    }

    data class Key(
        val key: PhoneControlSafeKey,
    ) : PhoneControlSequenceStep {
        override val wireAction: String = "key"
    }

    data class Wait(
        val delayMs: Long,
    ) : PhoneControlSequenceStep {
        override val wireAction: String = "wait"
    }
}

/** 连续动作单步回执记录。 */
data class SequenceStepOutcome(
    val stepIndex: Int,
    val action: String,
    val summary: String,
    val status: String,
    val detail: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("step", stepIndex)
        put("action", action)
        put("summary", summary)
        put("status", status)
        if (detail.isNotBlank()) put("detail", detail)
    }
}

/**
 * 受控连续动作解析与边界校验器（纯 Kotlin，便于 JVM 单元测试覆盖所有非法输入与越界场景）。
 */
object PhoneControlSequencePolicy {

    const val TOOL_ID = "nexus.ui_sequence"
    const val MAX_SEQUENCE_STEPS = 5
    const val MIN_WAIT_MS = 100L
    const val MAX_WAIT_MS = 2_000L
    const val DEFAULT_WAIT_MS = 450L

    /**
     * 解析云端下发的 `steps` 序列（兼容原生 `JSONArray` 与 JSON 数组字符串）。
     * 超过 5 步、为空、含不允许动作（如 `input` / `screenshot`）或参数不完整时在执行前直接拒绝。
     */
    fun parseSteps(rawSteps: Any?): Result<List<PhoneControlSequenceStep>> {
        val array: JSONArray = when (rawSteps) {
            is JSONArray -> rawSteps
            is String -> runCatching { JSONArray(rawSteps.trim()) }.getOrNull()
                ?: return Result.failure(IllegalArgumentException("steps 必须为合法 JSON 数组。"))
            else -> return Result.failure(IllegalArgumentException("缺少 steps 数组参数（每批 1 到 $MAX_SEQUENCE_STEPS 步）。"))
        }

        if (array.length() == 0) {
            return Result.failure(IllegalArgumentException("steps 不能为空，至少提供 1 步动作。"))
        }
        if (array.length() > MAX_SEQUENCE_STEPS) {
            return Result.failure(
                IllegalArgumentException("单次连续动作最多允许 $MAX_SEQUENCE_STEPS 步（当前传入 ${array.length()} 步），请拆批执行。"),
            )
        }

        val parsed = ArrayList<PhoneControlSequenceStep>(array.length())
        for (i in 0 until array.length()) {
            val stepNo = i + 1
            val item = array.optJSONObject(i)
                ?: return Result.failure(IllegalArgumentException("第 $stepNo 步必须为 JSON 对象。"))
            val action = item.optString("action", "").trim().lowercase()
            val step = when (action) {
                "tap" -> {
                    val ref = optNullableInt(item, "ref")
                    val text = item.optString("text", "").trim().ifBlank { null }
                    val resId = item.optString("resource_id", "").trim().ifBlank { null }
                    val x = optNullableDouble(item, "x")
                    val y = optNullableDouble(item, "y")
                    val hasPoint = x != null && y != null
                    if (ref == null && text == null && resId == null && !hasPoint) {
                        return Result.failure(
                            IllegalArgumentException("第 $stepNo 步 tap 缺少目标，请提供 ref、text、resource_id 或 x/y 坐标。"),
                        )
                    }
                    PhoneControlSequenceStep.Tap(ref = ref, text = text, resourceId = resId, x = x, y = y)
                }
                "swipe" -> {
                    val dir = item.optString("direction", "").trim().ifBlank { null }
                    val sx = optNullableDouble(item, "start_x")
                    val sy = optNullableDouble(item, "start_y")
                    val ex = optNullableDouble(item, "end_x")
                    val ey = optNullableDouble(item, "end_y")
                    val dur = optNullableInt(item, "duration_ms")
                    val hasCoords = sx != null && sy != null && ex != null && ey != null
                    if (dir == null && !hasCoords) {
                        return Result.failure(
                            IllegalArgumentException("第 $stepNo 步 swipe 需提供 direction（up/down/left/right）或完整起止坐标。"),
                        )
                    }
                    if (dir != null && dir.lowercase() !in setOf("up", "down", "left", "right")) {
                        return Result.failure(
                            IllegalArgumentException("第 $stepNo 步 swipe 方向无效：$dir（仅支持 up/down/left/right）。"),
                        )
                    }
                    PhoneControlSequenceStep.Swipe(
                        direction = dir?.lowercase(),
                        startX = sx,
                        startY = sy,
                        endX = ex,
                        endY = ey,
                        durationMs = dur,
                    )
                }
                "key" -> {
                    val safeKey = PhoneControlSafeKey.fromWire(item.optString("key", ""))
                        ?: return Result.failure(
                            IllegalArgumentException("第 $stepNo 步 key 仅允许安全导航键：back、home、recents。"),
                        )
                    PhoneControlSequenceStep.Key(safeKey)
                }
                "wait" -> {
                    val rawDelay = optNullableInt(item, "delay_ms")?.toLong() ?: DEFAULT_WAIT_MS
                    PhoneControlSequenceStep.Wait(rawDelay.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS))
                }
                "input", "screenshot" -> return Result.failure(
                    IllegalArgumentException("为防止跨页盲写或越界截屏，连续动作不支持 $action，请单独调用对应工具。"),
                )
                else -> return Result.failure(
                    IllegalArgumentException("第 $stepNo 步动作类型不受支持：$action（仅允许 tap / swipe / key / wait）。"),
                )
            }
            parsed.add(step)
        }
        return Result.success(parsed)
    }

    /** 构造连续动作结构化回执，统一挂载安全过滤后的最终 `after_ui`。 */
    fun buildSequencePayload(
        engine: PhoneControlEngineKind,
        totalSteps: Int,
        outcomes: List<SequenceStepOutcome>,
        sessionStepCount: Int,
        maxStepsPerSession: Int,
        stoppedAtStep: Int? = null,
        stopReason: String? = null,
        stopMessage: String? = null,
        afterUi: AfterUiAttachment = AfterUiAttachment.Skipped,
    ): JSONObject {
        val completedCount = outcomes.count { it.status == "ok" }
        val overallStatus = when {
            stoppedAtStep == null -> "ok"
            completedCount > 0 -> "partial"
            stopReason == "USER_EMERGENCY_STOP" || stopReason == "confirmation_required" -> "blocked"
            else -> "error"
        }
        return JSONObject().apply {
            put("status", overallStatus)
            put("engine", engine.wireValue)
            put("action", "sequence")
            put("completed_steps", completedCount)
            put("total_steps", totalSteps)
            put("step", sessionStepCount)
            put("max_steps", maxStepsPerSession)
            val arr = JSONArray()
            outcomes.forEach { arr.put(it.toJson()) }
            put("step_results", arr)
            if (stoppedAtStep != null) put("stopped_at_step", stoppedAtStep)
            if (!stopReason.isNullOrBlank()) put("stop_reason", stopReason)
            if (!stopMessage.isNullOrBlank()) put("stop_message", stopMessage)
            PhoneControlResponseBuilder.attachAfterUiTo(this, afterUi)
        }
    }

    private fun optNullableInt(obj: JSONObject, key: String): Int? =
        if (obj.has(key) && !obj.isNull(key)) obj.optInt(key) else null

    private fun optNullableDouble(obj: JSONObject, key: String): Double? =
        if (obj.has(key) && !obj.isNull(key)) {
            obj.optDouble(key, Double.NaN).takeIf { it.isFinite() }
        } else {
            null
        }
}
