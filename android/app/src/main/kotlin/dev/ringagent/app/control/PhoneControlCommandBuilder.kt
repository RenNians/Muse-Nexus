// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.Context
import jp.nuits.muse.protocol.Command
import jp.nuits.muse.protocol.JsonType
import jp.nuits.muse.protocol.Parameter
import org.json.JSONObject

/**
 * 6B 实验性受控手机操控 7 项官方协议指令构造器。
 *
 * 从 [dev.ringagent.app.MuseGadgetController] 拆离以保持控制器精简；
 * 每项指令统一设置 60 秒超时窗口，确保灵动岛高危/审慎确认弹窗（45 秒等待）不会早于用户决策被 SDK 超时掐断。
 */
object PhoneControlCommandBuilder {

    private const val CONTROL_COMMAND_TIMEOUT_MS = 60_000L

    fun buildCommands(
        appContext: Context,
        sdkDescription: (String) -> String,
        executeGuardedTool: suspend (toolId: String, block: suspend () -> JSONObject) -> JSONObject,
    ): List<Command> {
        val coordinator = PhoneControlCoordinator.getInstance(appContext)

        val inspectCmd = Command(
            name = "nexus.ui_inspect",
            description = sdkDescription("nexus.ui_inspect"),
            optional = mapOf(
                "ocr" to Parameter(
                    JsonType.STRING,
                    "Local offline PP-OCRv5 fallback mode: auto (default blind-spot補盲), force (always run OCR merge), or off",
                ),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_inspect") {
                val rawOcr = args.optString("ocr", "").ifBlank { null }
                coordinator.executeInspect(rawOcrMode = rawOcr)
            }
        }

        val tapCmd = Command(
            name = "nexus.ui_tap",
            description = sdkDescription("nexus.ui_tap"),
            optional = mapOf(
                "ref" to Parameter(JsonType.INTEGER, "Element ref index from latest nexus.ui_inspect or after_ui (preferred)"),
                "text" to Parameter(JsonType.STRING, "Visible text or content description to match"),
                "resource_id" to Parameter(JsonType.STRING, "Android view resource ID to match"),
                "x" to Parameter(JsonType.NUMBER, "Fallback X coordinate (pixels or 0..1 normalized)"),
                "y" to Parameter(JsonType.NUMBER, "Fallback Y coordinate (pixels or 0..1 normalized)"),
                "return_ui" to Parameter(JsonType.BOOLEAN, "Whether to return refreshed compact after_ui snapshot (default true)"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_tap") {
                val ref = optNullableInt(args, "ref")
                val x = optNullableDouble(args, "x")
                val y = optNullableDouble(args, "y")
                coordinator.executeTap(
                    ref = ref,
                    targetText = args.optString("text", "").ifBlank { null },
                    targetId = args.optString("resource_id", "").ifBlank { null },
                    rawX = x,
                    rawY = y,
                    returnUi = optBooleanOrDefault(args, "return_ui", true),
                )
            }
        }

        val swipeCmd = Command(
            name = "nexus.ui_swipe",
            description = sdkDescription("nexus.ui_swipe"),
            optional = mapOf(
                "direction" to Parameter(JsonType.STRING, "Swipe direction: up, down, left, or right"),
                "start_x" to Parameter(JsonType.NUMBER, "Start X coordinate (pixels or 0..1 normalized)"),
                "start_y" to Parameter(JsonType.NUMBER, "Start Y coordinate (pixels or 0..1 normalized)"),
                "end_x" to Parameter(JsonType.NUMBER, "End X coordinate (pixels or 0..1 normalized)"),
                "end_y" to Parameter(JsonType.NUMBER, "End Y coordinate (pixels or 0..1 normalized)"),
                "duration_ms" to Parameter(JsonType.INTEGER, "Gesture duration in ms (120..1200)"),
                "return_ui" to Parameter(JsonType.BOOLEAN, "Whether to return refreshed compact after_ui snapshot (default true)"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_swipe") {
                coordinator.executeSwipe(
                    direction = args.optString("direction", "").ifBlank { null },
                    startX = optNullableDouble(args, "start_x"),
                    startY = optNullableDouble(args, "start_y"),
                    endX = optNullableDouble(args, "end_x"),
                    endY = optNullableDouble(args, "end_y"),
                    durationMs = optNullableInt(args, "duration_ms"),
                    returnUi = optBooleanOrDefault(args, "return_ui", true),
                )
            }
        }

        val inputCmd = Command(
            name = "nexus.ui_input",
            description = sdkDescription("nexus.ui_input"),
            required = mapOf(
                "text" to Parameter(JsonType.STRING, "Text to input (supports Chinese and Unicode)"),
            ),
            optional = mapOf(
                "ref" to Parameter(JsonType.INTEGER, "Editable element ref from latest nexus.ui_inspect or after_ui"),
                "target_text" to Parameter(JsonType.STRING, "Hint/label of target input field"),
                "resource_id" to Parameter(JsonType.STRING, "Resource ID of target input field"),
                "clear_first" to Parameter(JsonType.BOOLEAN, "Clear existing text in the input field before typing (default false)"),
                "submit" to Parameter(JsonType.BOOLEAN, "Trigger IME search/enter submission after typing (default false)"),
                "return_ui" to Parameter(JsonType.BOOLEAN, "Whether to return refreshed compact after_ui snapshot (default true)"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_input") {
                coordinator.executeInput(
                    rawText = args.optString("text", ""),
                    ref = optNullableInt(args, "ref"),
                    targetText = args.optString("target_text", "").ifBlank { null },
                    targetId = args.optString("resource_id", "").ifBlank { null },
                    clearFirst = optBooleanOrDefault(args, "clear_first", false),
                    submit = optBooleanOrDefault(args, "submit", false),
                    returnUi = optBooleanOrDefault(args, "return_ui", true),
                )
            }
        }

        val keyCmd = Command(
            name = "nexus.ui_key",
            description = sdkDescription("nexus.ui_key"),
            required = mapOf(
                "key" to Parameter(JsonType.STRING, "Safe navigation key: back, home, or recents"),
            ),
            optional = mapOf(
                "return_ui" to Parameter(JsonType.BOOLEAN, "Whether to return refreshed compact after_ui snapshot (default true)"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_key") {
                coordinator.executeKey(
                    rawKey = args.optString("key", ""),
                    returnUi = optBooleanOrDefault(args, "return_ui", true),
                )
            }
        }

        val sequenceCmd = Command(
            name = PhoneControlSequencePolicy.TOOL_ID,
            description = sdkDescription(PhoneControlSequencePolicy.TOOL_ID),
            required = mapOf(
                "steps" to Parameter(
                    JsonType.ARRAY,
                    "1..5 sequential action objects: {action:'tap', ref/text/resource_id/x/y}, {action:'swipe', direction/coords}, {action:'key', key:'back|home|recents'}, or {action:'wait', delay_ms:100..2000}",
                ),
            ),
            optional = mapOf(
                "return_ui" to Parameter(JsonType.BOOLEAN, "Whether to return refreshed compact after_ui snapshot after the sequence (default true)"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool(PhoneControlSequencePolicy.TOOL_ID) {
                val rawSteps: Any? = if (args.has("steps") && !args.isNull("steps")) args.opt("steps") else null
                coordinator.executeSequence(
                    rawSteps = rawSteps,
                    returnUi = optBooleanOrDefault(args, "return_ui", true),
                )
            }
        }

        val screenshotCmd = Command(
            name = "nexus.ui_screenshot",
            description = sdkDescription("nexus.ui_screenshot"),
            optional = mapOf(
                "som_overlay" to Parameter(JsonType.BOOLEAN, "Whether to overlay numbered SoM element boxes"),
                "grid_overlay" to Parameter(JsonType.BOOLEAN, "Whether to overlay normalized 0.1..0.9 coordinate grid (auto-enabled when no SoM boxes exist)"),
                "region" to Parameter(JsonType.STRING, "Semantic zoom preset: full, top, middle, bottom, top_half, or bottom_half"),
                "crop" to Parameter(JsonType.STRING, "Optional crop region 'left,top,right,bottom' (0..1 normalized or pixels) for focused HD inspection"),
                "compact" to Parameter(JsonType.BOOLEAN, "Optional compression hint: false forces max clarity (<=68 KiB), true uses faster <=46 KiB when UI tree is dense; omit for smart adaptive clarity"),
            ),
            timeoutMs = CONTROL_COMMAND_TIMEOUT_MS,
        ) { args ->
            executeGuardedTool("nexus.ui_screenshot") {
                val som = if (args.has("som_overlay") && !args.isNull("som_overlay")) {
                    args.optBoolean("som_overlay")
                } else {
                    null
                }
                val grid = if (args.has("grid_overlay") && !args.isNull("grid_overlay")) {
                    args.optBoolean("grid_overlay")
                } else {
                    null
                }
                val region = args.optString("region", "").ifBlank { null }
                val rawCrop: Any? = if (args.has("crop") && !args.isNull("crop")) args.opt("crop") else null
                val compact = if (args.has("compact") && !args.isNull("compact")) {
                    args.optBoolean("compact")
                } else {
                    null
                }
                coordinator.executeScreenshot(
                    includeSom = som,
                    includeGrid = grid,
                    rawRegion = region,
                    rawCrop = rawCrop,
                    explicitCompact = compact,
                )
            }
        }

        return listOf(inspectCmd, tapCmd, swipeCmd, inputCmd, keyCmd, sequenceCmd, screenshotCmd)
    }

    private fun optNullableInt(args: JSONObject, key: String): Int? =
        if (args.has(key) && !args.isNull(key)) args.optInt(key) else null

    private fun optBooleanOrDefault(args: JSONObject, key: String, defaultValue: Boolean): Boolean =
        if (args.has(key) && !args.isNull(key)) args.optBoolean(key, defaultValue) else defaultValue

    private fun optNullableDouble(args: JSONObject, key: String): Double? =
        if (args.has(key) && !args.isNull(key)) {
            args.optDouble(key, Double.NaN).takeIf { it.isFinite() }
        } else {
            null
        }
}
