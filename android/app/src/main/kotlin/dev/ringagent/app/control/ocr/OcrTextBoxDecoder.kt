// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import dev.ringagent.app.control.UiNodeBounds
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 零 OpenCV 依赖的纯 Kotlin DBNet 文本检测后处理与 PP-OCRv5 CTC 解码器（供 JVM 单测直接覆盖）。
 *
 * 设计取舍：
 * - 手机应用截图中的文字绝大多数为正向水平矩形，使用轻量 4-邻域 BFS 连通域 + DBNet 标准面积/周长 unclip 扩张，
 *   无需引入近 30 MB 的 OpenCV 原生库即可在 2–5ms 内提取高精度文字包围框；
 * - CTC 解码严格遵循 RapidOCR 约定：索引 0 为 blank，字符集末尾追加空格符，合并连续重复索引并跳过 blank。
 */
object OcrTextBoxDecoder {

    /** 按 RapidOCR 约定构建 PP-OCRv5 CTC 词表：index 0 = blank，末尾追加空格。 */
    fun buildRapidOcrVocab(rawCharacterMetadata: String): List<String> {
        val lines = rawCharacterMetadata
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split('\n')
            .filter { it.isNotEmpty() }
        val vocab = ArrayList<String>(lines.size + 2)
        vocab.add("blank")
        vocab.addAll(lines)
        vocab.add(" ")
        return vocab
    }

    /**
     * 从 DBNet 检测概率图 `[mapH, mapW]` 提取原始屏幕坐标系下的水平文字包围框并按阅读顺序排序。
     */
    fun extractTextBoxesFromProbMap(
        probMap: FloatArray,
        mapW: Int,
        mapH: Int,
        origW: Int,
        origH: Int,
        thresh: Float = 0.30f,
        boxThresh: Float = 0.50f,
        unclipRatio: Float = 1.55f,
        maxBoxes: Int = 80,
    ): List<UiNodeBounds> {
        val totalPixels = mapW * mapH
        if (mapW <= 0 || mapH <= 0 || origW <= 0 || origH <= 0 || probMap.size < totalPixels) {
            return emptyList()
        }

        val visited = BooleanArray(totalPixels)
        // 复用基础 IntArray 作为 BFS 队列，避免为每个像素装箱分配 Pair/Int 对象。
        val queue = IntArray(totalPixels)
        val scaleX = origW.toFloat() / mapW.toFloat()
        val scaleY = origH.toFloat() / mapH.toFloat()

        val candidates = ArrayList<Pair<UiNodeBounds, Float>>()

        for (startIdx in 0 until totalPixels) {
            if (visited[startIdx] || probMap[startIdx] <= thresh) continue
            visited[startIdx] = true

            var head = 0
            var tail = 0
            queue[tail++] = startIdx

            var minX = startIdx % mapW
            var maxX = minX
            var minY = startIdx / mapW
            var maxY = minY
            var pixelCount = 0
            var scoreSum = 0f

            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % mapW
                val cy = cur / mapW
                pixelCount++
                scoreSum += probMap[cur]

                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                // 4-邻域连通搜索
                if (cx > 0) {
                    val left = cur - 1
                    if (!visited[left] && probMap[left] > thresh) {
                        visited[left] = true
                        queue[tail++] = left
                    }
                }
                if (cx + 1 < mapW) {
                    val right = cur + 1
                    if (!visited[right] && probMap[right] > thresh) {
                        visited[right] = true
                        queue[tail++] = right
                    }
                }
                if (cy > 0) {
                    val up = cur - mapW
                    if (!visited[up] && probMap[up] > thresh) {
                        visited[up] = true
                        queue[tail++] = up
                    }
                }
                if (cy + 1 < mapH) {
                    val down = cur + mapW
                    if (!visited[down] && probMap[down] > thresh) {
                        visited[down] = true
                        queue[tail++] = down
                    }
                }
            }

            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            // 过滤单像素噪点与过小伪框
            if (pixelCount < 6 || bw < 3 || bh < 2) continue

            // 使用连通域内部均值概率（与快算子包围盒均值折中）评估文本置信度。
            val meanScore = scoreSum / pixelCount.toFloat()
            if (meanScore < boxThresh) continue

            // DBNet 经典扩张距离：d = area * unclipRatio / perimeter，将收缩内核还原至完整字形边界。
            val boxArea = (bw * bh).toFloat()
            val perimeter = 2f * (bw + bh).toFloat()
            val unclipDist = if (perimeter > 0f) (boxArea * unclipRatio / perimeter) else 0f
            val padX = (unclipDist * 0.85f).coerceIn(1f, 24f)
            val padY = (unclipDist * 0.92f).coerceIn(1f, 20f)

            val leftPx = ((minX - padX) * scaleX).roundToInt().coerceIn(0, origW - 1)
            val topPx = ((minY - padY) * scaleY).roundToInt().coerceIn(0, origH - 1)
            val rightPx = ((maxX + 1 + padX) * scaleX).roundToInt().coerceIn(leftPx + 1, origW)
            val bottomPx = ((maxY + 1 + padY) * scaleY).roundToInt().coerceIn(topPx + 1, origH)
            if (rightPx - leftPx < 8 || bottomPx - topPx < 8) continue

            candidates.add(UiNodeBounds(leftPx, topPx, rightPx, bottomPx) to meanScore)
        }

        if (candidates.isEmpty()) return emptyList()

        // 超过上限时优先保留得分更高的核心文本区域，再按正常人类从上到下、从左到右顺序排列。
        val topBoxes = if (candidates.size > maxBoxes) {
            candidates.sortedByDescending { it.second }.take(maxBoxes).map { it.first }
        } else {
            candidates.map { it.first }
        }
        return sortBoxesReadingOrder(topBoxes)
    }

    private const val MIN_LINE_SORT_TOLERANCE_PX = 18

    /** 按屏幕阅读顺序排序（同一行内按从左到右，不同行按从上到下，按行高自适应判定同行）。 */
    fun sortBoxesReadingOrder(boxes: List<UiNodeBounds>): List<UiNodeBounds> {
        if (boxes.size <= 1) return boxes
        val sortedByCenterY = boxes.sortedWith(compareBy<UiNodeBounds> { it.centerY }.thenBy { it.left })
        val result = ArrayList<UiNodeBounds>(boxes.size)
        var currentRow = ArrayList<UiNodeBounds>()
        var rowAnchorCenterY = sortedByCenterY.first().centerY
        var rowAnchorHeight = sortedByCenterY.first().height.coerceAtLeast(1)

        for (box in sortedByCenterY) {
            val tolerance = max(MIN_LINE_SORT_TOLERANCE_PX, (min(rowAnchorHeight, box.height) * 0.60f).roundToInt())
            val sameRow = currentRow.isEmpty() || kotlin.math.abs(box.centerY - rowAnchorCenterY) <= tolerance
            if (sameRow) {
                currentRow.add(box)
                if (currentRow.size == 1) {
                    rowAnchorCenterY = box.centerY
                    rowAnchorHeight = box.height.coerceAtLeast(1)
                }
            } else {
                currentRow.sortBy { it.left }
                result.addAll(currentRow)
                currentRow = ArrayList()
                currentRow.add(box)
                rowAnchorCenterY = box.centerY
                rowAnchorHeight = box.height.coerceAtLeast(1)
            }
        }
        if (currentRow.isNotEmpty()) {
            currentRow.sortBy { it.left }
            result.addAll(currentRow)
        }
        return result
    }

    /**
     * 对单行 CTC 输出 `[timeSteps, vocabSize]` 执行贪心解码并返回 `(文本, 平均置信度)`。
     * 同时兼容已经过 Softmax 的标准 PP-OCRv5 概率输出与未归一化 Logits 输出。
     */
    fun decodeCtcLine(
        scores: FloatArray,
        timeSteps: Int,
        vocabSize: Int,
        vocab: List<String>,
    ): Pair<String, Float> {
        if (timeSteps <= 0 || vocabSize <= 1 || vocab.isEmpty() || scores.size < timeSteps * vocabSize) {
            return "" to 0f
        }
        val sb = StringBuilder()
        var prevIdx = -1
        var confSum = 0f
        var charCount = 0

        for (t in 0 until timeSteps) {
            val base = t * vocabSize
            var bestIdx = 0
            var bestVal = scores[base]
            var minVal = bestVal
            for (c in 1 until vocabSize) {
                val v = scores[base + c]
                if (v > bestVal) {
                    bestVal = v
                    bestIdx = c
                }
                if (v < minVal) minVal = v
            }
            if (bestIdx != 0 && bestIdx != prevIdx && bestIdx < vocab.size) {
                val ch = vocab[bestIdx]
                sb.append(ch)
                val prob = if (bestVal > 1.001f || minVal < -0.001f) {
                    // 若模型输出为原始 logits，仅对命中字符计算局部数值稳定 Softmax 概率。
                    var sumExp = 0.0
                    for (c in 0 until vocabSize) {
                        sumExp += exp((scores[base + c] - bestVal).toDouble())
                    }
                    if (sumExp > 0.0) (1.0 / sumExp).toFloat() else 0f
                } else {
                    bestVal.coerceIn(0f, 1f)
                }
                confSum += prob
                charCount++
            }
            prevIdx = bestIdx
        }

        val text = sb.toString().trim()
        val avgConf = if (charCount > 0 && text.isNotEmpty()) confSum / charCount.toFloat() else 0f
        return text to avgConf
    }

    /**
     * 计算 DBNet 文本检测输入尺寸：将最长边钳制在 [maxSideLen] 内并对齐至 32 的整数倍。
     */
    fun computeDetInputSize(origW: Int, origH: Int, maxSideLen: Int = 1152): Pair<Int, Int> {
        val safeW = origW.coerceAtLeast(32)
        val safeH = origH.coerceAtLeast(32)
        val maxEdge = max(safeW, safeH)
        val ratio = if (maxEdge > maxSideLen) maxSideLen.toFloat() / maxEdge.toFloat() else 1f
        val targetW = (((safeW * ratio) / 32f).roundToInt() * 32).coerceAtLeast(32)
        val targetH = (((safeH * ratio) / 32f).roundToInt() * 32).coerceAtLeast(32)
        return targetW to targetH
    }

    /** 计算单行识别模型输入宽度（固定高度 48px，宽度钳制在 [32, maxRecWidth]）。 */
    fun computeRecInputWidth(cropW: Int, cropH: Int, targetHeight: Int = 48, maxRecWidth: Int = 960): Int {
        val safeH = cropH.coerceAtLeast(1)
        val safeW = cropW.coerceAtLeast(1)
        val scaled = ((safeW.toFloat() / safeH.toFloat()) * targetHeight).roundToInt()
        return min(maxRecWidth, max(32, scaled))
    }
}
