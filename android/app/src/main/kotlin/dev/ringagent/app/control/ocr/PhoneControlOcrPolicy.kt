// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import dev.ringagent.app.control.PhoneControlOcrMode
import dev.ringagent.app.control.PhoneControlPolicy
import dev.ringagent.app.control.UiNodeBounds
import dev.ringagent.app.control.UiNodeElement
import dev.ringagent.app.control.UiTreeSnapshot
import kotlin.math.max
import kotlin.math.min

/** `nexus.ui_inspect` 显式传入的 OCR 覆盖指令。 */
enum class OcrRequestOverride(val wireValue: String) {
    AUTO("auto"),
    FORCE("force"),
    OFF("off");

    companion object {
        fun fromWire(raw: String?): OcrRequestOverride =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** 端侧 OCR 单条识别结果（屏幕像素坐标系）。 */
data class OcrDetectedBox(
    val text: String,
    val confidence: Float,
    val bounds: UiNodeBounds,
)

/** 三道保险 OCR 触发判定结果。 */
data class OcrTriggerDecision(
    val shouldRun: Boolean,
    val reason: String,
)

/** 空间盲区体检详细报告。 */
data class SpatialBlindSpotReport(
    val hasBlindSpot: Boolean,
    val reason: String,
    val totalReadableCount: Int,
    val mainContentReadableCount: Int,
    val coveredVerticalBands: Int,
)

/**
 * 纯 Kotlin 端侧离线 OCR 触发决策、三道保险空间盲区检测与原生/OCR 坐标去重融合策略。
 *
 * 解决半残无障碍应用（顶栏与底栏原生可读，但中间聊天列表/画布/小程序一片空白）的核心盲区问题：
 * 1. 保险一：全屏带可读文字的节点过少（`< 6`）；
 * 2. 保险二：中间主内容区（垂直 10%–90%）文字节点稀疏（`< 3`）或仅覆盖 `<= 1` 个水平带；
 * 3. 保险三：存在占屏面积 >= 35% 的大容器（如自绘列表、WebView、FlutterView）且其内部文字节点不足 3 项。
 */
object PhoneControlOcrPolicy {

    const val MIN_TOTAL_READABLE_NODES = 6
    const val MIN_MAIN_CONTENT_READABLE_NODES = 3
    const val MAIN_CONTENT_TOP_RATIO = 0.10f
    const val MAIN_CONTENT_BOTTOM_RATIO = 0.90f
    const val MAIN_CONTENT_BAND_COUNT = 8
    const val MIN_COVERED_BANDS = 2
    const val LARGE_CONTAINER_AREA_RATIO = 0.35f
    const val MIN_OCR_CONFIDENCE = 0.55f
    const val DEFAULT_MAX_MERGED_ELEMENTS = 95

    /** 综合工具显式指令、全局策略、白名单单 App 强扫标记与三道保险空间体检，决定是否运行本地 OCR。 */
    fun evaluateTrigger(
        requestOverride: OcrRequestOverride,
        globalMode: PhoneControlOcrMode,
        modelReady: Boolean,
        packageName: String,
        ocrForcedPackages: Set<String>,
        snapshot: UiTreeSnapshot,
    ): OcrTriggerDecision {
        if (!modelReady) {
            return OcrTriggerDecision(false, "model_not_installed")
        }
        when (requestOverride) {
            OcrRequestOverride.OFF -> return OcrTriggerDecision(false, "tool_request_off")
            OcrRequestOverride.FORCE -> return OcrTriggerDecision(true, "tool_request_force")
            OcrRequestOverride.AUTO -> Unit
        }
        if (packageName.isNotBlank() && packageName in ocrForcedPackages) {
            return OcrTriggerDecision(true, "app_forced")
        }
        when (globalMode) {
            PhoneControlOcrMode.OFF -> return OcrTriggerDecision(false, "global_off")
            PhoneControlOcrMode.ALWAYS -> return OcrTriggerDecision(true, "global_always")
            PhoneControlOcrMode.AUTO -> Unit
        }

        val report = detectSpatialBlindSpot(snapshot)
        return OcrTriggerDecision(
            shouldRun = report.hasBlindSpot,
            reason = report.reason,
        )
    }

    /**
     * 三道保险空间盲区体检（零 Android 依赖）：
     * 专门识别“顶栏底栏有原生控件，但中间内容区被自绘/Canvas/半残容器吞空”的界面。
     */
    fun detectSpatialBlindSpot(snapshot: UiTreeSnapshot): SpatialBlindSpotReport {
        val screenW = snapshot.screenWidth.coerceAtLeast(1)
        val screenH = snapshot.screenHeight.coerceAtLeast(1)
        val screenArea = screenW.toFloat() * screenH.toFloat()

        val readableNodes = snapshot.elements.filter { el ->
            !el.password &&
                !el.sensitiveMasked &&
                (el.text.isNotBlank() || el.contentDesc.isNotBlank()) &&
                el.bounds.isValid
        }

        val mainTop = (screenH * MAIN_CONTENT_TOP_RATIO).toInt()
        val mainBottom = (screenH * MAIN_CONTENT_BOTTOM_RATIO).toInt()
        val mainHeight = (mainBottom - mainTop).coerceAtLeast(1)

        val mainNodes = readableNodes.filter { el ->
            val cy = el.bounds.centerY
            cy in mainTop..mainBottom
        }
        val bands = BooleanArray(MAIN_CONTENT_BAND_COUNT)
        for (el in mainNodes) {
            val relY = (el.bounds.centerY - mainTop).coerceIn(0, mainHeight - 1)
            val bandIdx = ((relY.toFloat() / mainHeight.toFloat()) * MAIN_CONTENT_BAND_COUNT)
                .toInt()
                .coerceIn(0, MAIN_CONTENT_BAND_COUNT - 1)
            bands[bandIdx] = true
        }
        val coveredBands = bands.count { it }

        // 保险一：全屏可读文字太少（纯自绘、游戏、画布、空树）
        if (readableNodes.size < MIN_TOTAL_READABLE_NODES) {
            return SpatialBlindSpotReport(
                hasBlindSpot = true,
                reason = "sparse_total_text",
                totalReadableCount = readableNodes.size,
                mainContentReadableCount = mainNodes.size,
                coveredVerticalBands = coveredBands,
            )
        }

        // 保险二：中间 10%–90% 核心内容区缺少文字或垂直分布过窄（典型顶栏+底栏有字、中间列表瞎掉）
        if (mainNodes.size < MIN_MAIN_CONTENT_READABLE_NODES || coveredBands < MIN_COVERED_BANDS) {
            return SpatialBlindSpotReport(
                hasBlindSpot = true,
                reason = "main_content_blind_spot",
                totalReadableCount = readableNodes.size,
                mainContentReadableCount = mainNodes.size,
                coveredVerticalBands = coveredBands,
            )
        }

        // 保险三：存在占屏 >= 35% 的无字大容器（如自绘列表、WebView、FlutterView），且内部覆盖文字不足 3 个
        val hasLargeEmptyContainer = snapshot.elements.any { container ->
            val areaRatio = (container.bounds.width.toFloat() * container.bounds.height.toFloat()) / screenArea
            if (areaRatio < LARGE_CONTAINER_AREA_RATIO) return@any false
            if (container.text.isNotBlank() || container.contentDesc.isNotBlank()) return@any false
            val insideTextCount = readableNodes.count { node ->
                node !== container &&
                    node.bounds.centerX in container.bounds.left..container.bounds.right &&
                    node.bounds.centerY in container.bounds.top..container.bounds.bottom
            }
            insideTextCount < MIN_MAIN_CONTENT_READABLE_NODES
        }
        if (hasLargeEmptyContainer) {
            return SpatialBlindSpotReport(
                hasBlindSpot = true,
                reason = "large_empty_container",
                totalReadableCount = readableNodes.size,
                mainContentReadableCount = mainNodes.size,
                coveredVerticalBands = coveredBands,
            )
        }

        return SpatialBlindSpotReport(
            hasBlindSpot = false,
            reason = "native_tree_sufficient",
            totalReadableCount = readableNodes.size,
            mainContentReadableCount = mainNodes.size,
            coveredVerticalBands = coveredBands,
        )
    }

    /**
     * 将端侧 OCR 识别结果与原生无障碍控件树执行空间去重融合：
     * - 完整保留所有原生无障碍节点与原有 `ref`；
     * - 仅将原生漏检的 OCR 文字块按顺序追加并顺延分配 `ref`（标注 `source = "ocr"`）；
     * - 严格继承密码/验证码脱敏红线：若 OCR 命中敏感词或与原生密码框重叠，强制脱敏且标记不可点击。
     */
    fun mergeNativeAndOcr(
        snapshot: UiTreeSnapshot,
        ocrBoxes: List<OcrDetectedBox>,
        triggerReason: String = "",
        maxElements: Int = DEFAULT_MAX_MERGED_ELEMENTS,
    ): UiTreeSnapshot {
        if (ocrBoxes.isEmpty()) {
            return snapshot.copy(
                ocrApplied = true,
                ocrAddedCount = 0,
                ocrReason = triggerReason,
            )
        }

        val nativeElements = snapshot.elements
        val sensitiveNativeNodes = nativeElements.filter { it.password || it.sensitiveMasked }
        val readableNativeNodes = nativeElements.filter {
            !it.password && !it.sensitiveMasked && (it.text.isNotBlank() || it.contentDesc.isNotBlank())
        }

        val merged = ArrayList<UiNodeElement>(min(maxElements, nativeElements.size + ocrBoxes.size))
        merged.addAll(nativeElements)
        var nextRef = (nativeElements.maxOfOrNull { it.ref } ?: 0) + 1
        var addedCount = 0
        var truncated = snapshot.truncated

        val acceptedOcrBounds = ArrayList<UiNodeBounds>()

        for (box in ocrBoxes) {
            if (box.confidence < MIN_OCR_CONFIDENCE || !box.bounds.isValid) continue
            val cleanText = box.text.trim().replace(Regex("""\s+"""), " ")
            if (cleanText.isEmpty()) continue
            // 过滤纯标点噪声（保留汉字、字母、数字及有交互意义的常见单符号如 + / ×）
            if (cleanText.length == 1 && !isMeaningfulSingleChar(cleanText[0])) continue

            val overlapsSensitiveNative = sensitiveNativeNodes.any { sn ->
                overlapRatioByMinArea(box.bounds, sn.bounds) >= 0.25f ||
                    (box.bounds.centerX in sn.bounds.left..sn.bounds.right &&
                        box.bounds.centerY in sn.bounds.top..sn.bounds.bottom)
            }
            val textIsSensitive = PhoneControlPolicy.isSensitiveNodeSignal(
                text = cleanText,
                contentDesc = "",
                resourceId = "",
                className = "OcrText",
                isPassword = false,
            )
            val isSensitive = overlapsSensitiveNative || textIsSensitive

            // 若与已有原生可读节点显著重叠，说明原生已覆盖该位置，跳过避免制造重复编号。
            val duplicatesNative = !isSensitive && readableNativeNodes.any { native ->
                val iou = computeIoU(box.bounds, native.bounds)
                val overlapMin = overlapRatioByMinArea(box.bounds, native.bounds)
                val nativeText = native.text.ifBlank { native.contentDesc }
                when {
                    iou >= 0.35f -> true
                    overlapMin >= 0.65f && (textsLooselyOverlap(cleanText, nativeText) || nativeText.length >= cleanText.length) -> true
                    else -> false
                }
            }
            if (duplicatesNative) continue

            // 防止同一帧 OCR 内部产生高度重叠的重复子框
            val duplicatesOcr = acceptedOcrBounds.any { prev -> computeIoU(box.bounds, prev) >= 0.60f }
            if (duplicatesOcr) continue

            if (merged.size >= maxElements) {
                truncated = true
                break
            }

            merged.add(
                UiNodeElement(
                    ref = nextRef++,
                    text = if (isSensitive) "" else cleanText.take(80),
                    className = "OcrText",
                    bounds = box.bounds,
                    clickable = !isSensitive,
                    editable = false,
                    scrollable = false,
                    password = overlapsSensitiveNative,
                    sensitiveMasked = isSensitive,
                    source = UiNodeElement.SOURCE_OCR,
                ),
            )
            acceptedOcrBounds.add(box.bounds)
            addedCount++
        }

        return snapshot.copy(
            elements = merged,
            truncated = truncated,
            ocrApplied = true,
            ocrAddedCount = addedCount,
            ocrReason = triggerReason,
        )
    }

    internal fun computeIoU(a: UiNodeBounds, b: UiNodeBounds): Float {
        val interArea = intersectionArea(a, b)
        if (interArea <= 0f) return 0f
        val unionArea = (a.width.toFloat() * a.height.toFloat()) +
            (b.width.toFloat() * b.height.toFloat()) - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }

    internal fun overlapRatioByMinArea(a: UiNodeBounds, b: UiNodeBounds): Float {
        val interArea = intersectionArea(a, b)
        if (interArea <= 0f) return 0f
        val minArea = min(a.width.toFloat() * a.height.toFloat(), b.width.toFloat() * b.height.toFloat())
        return if (minArea > 0f) interArea / minArea else 0f
    }

    private fun intersectionArea(a: UiNodeBounds, b: UiNodeBounds): Float {
        val il = max(a.left, b.left)
        val it = max(a.top, b.top)
        val ir = min(a.right, b.right)
        val ib = min(a.bottom, b.bottom)
        if (ir <= il || ib <= it) return 0f
        return (ir - il).toFloat() * (ib - it).toFloat()
    }

    private fun textsLooselyOverlap(ocrText: String, nativeText: String): Boolean {
        val a = ocrText.lowercase().replace(" ", "")
        val b = nativeText.lowercase().replace(" ", "")
        if (a.isEmpty() || b.isEmpty()) return false
        return a in b || b in a
    }

    private fun isMeaningfulSingleChar(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '+' || ch == '×' || ch == '✓' || ch == '♥' || ch == '★'
}
