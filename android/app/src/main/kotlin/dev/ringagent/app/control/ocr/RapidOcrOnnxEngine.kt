// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import dev.ringagent.app.control.UiNodeBounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/**
 * 端侧离线 PP-OCRv5 Mobile ONNX Runtime 原生加速推理引擎。
 *
 * 工程与性能特性：
 * - 底层直连微软官方开源 `onnxruntime-android`（ARM64 NEON 向量加速），前后处理全部用轻量纯 Kotlin 实现，零 OpenCV 体积负担；
 * - 从 `ch_PP-OCRv5_rec_mobile.onnx` 的 ONNX Metadata `character` 字段自动加载内嵌词表；
 * - 采用按需懒加载 + 120 秒空闲自动卸载策略，不操作手机时不常驻占用本机内存；
 * - 严格遵守 RapidOCR 预处理标准：BGR 通道顺序 + `(px / 255 - 0.5) / 0.5` 归一化 + NCHW 排布。
 */
object RapidOcrOnnxEngine {

    private const val TAG = "NexusRapidOcr"
    private const val IDLE_UNLOAD_MS = 120_000L
    private const val MAX_DET_SIDE_LEN = 1152
    private const val REC_TARGET_HEIGHT = 48
    private const val REC_MAX_WIDTH = 960
    private const val MAX_REC_LINES_PER_FRAME = 70

    private val mutex = Mutex()
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var ortEnv: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var vocab: List<String> = emptyList()
    private var idleUnloadJob: Job? = null

    /**
     * 对内存位图 [source] 执行一次本地端侧中文 OCR（检测 + 识别），不回收调用方传入的 [source]。
     * 返回的所有边界框均已换算至逻辑屏幕坐标系 `logicalScreenWidth x logicalScreenHeight`。
     */
    suspend fun recognizeBitmap(
        context: Context,
        source: Bitmap,
        logicalScreenWidth: Int,
        logicalScreenHeight: Int,
    ): Result<List<OcrDetectedBox>> = withContext(Dispatchers.Default) {
        mutex.withLock {
            val appCtx = context.applicationContext
            if (!OcrModelManager.isModelReady(appCtx)) {
                return@withLock Result.failure(IllegalStateException("尚未下载离线 PP-OCRv5 模型"))
            }
            if (source.isRecycled || source.width < 16 || source.height < 16) {
                return@withLock Result.failure(IllegalArgumentException("待识别画面无效"))
            }

            try {
                ensureSessionsLoaded(appCtx)
                scheduleIdleUnload()

                val env = ortEnv ?: return@withLock Result.failure(IllegalStateException("ONNX 环境未就绪"))
                val det = detSession ?: return@withLock Result.failure(IllegalStateException("文本检测模型未就绪"))
                val rec = recSession ?: return@withLock Result.failure(IllegalStateException("文本识别模型未就绪"))
                val dict = vocab
                if (dict.size <= 2) {
                    return@withLock Result.failure(IllegalStateException("识别模型内嵌词表缺失"))
                }

                val bmpW = source.width
                val bmpH = source.height
                val refW = if (logicalScreenWidth > 0) logicalScreenWidth else bmpW
                val refH = if (logicalScreenHeight > 0) logicalScreenHeight else bmpH

                // 阶段 1：DBNet 文本检测（缩放到 32 倍数尺寸，BGR 归一化）
                val detectedInBmpCoords = runDetection(env, det, source)
                if (detectedInBmpCoords.isEmpty()) {
                    return@withLock Result.success(emptyList())
                }

                // 阶段 2：逐行裁剪并执行 PP-OCRv5 SVTR/CTC 文本识别
                val scaleToLogicalX = refW.toFloat() / bmpW.toFloat()
                val scaleToLogicalY = refH.toFloat() / bmpH.toFloat()
                val boxesToRun = detectedInBmpCoords.take(MAX_REC_LINES_PER_FRAME)
                val results = ArrayList<OcrDetectedBox>(boxesToRun.size)

                for (bmpBox in boxesToRun) {
                    val cropL = bmpBox.left.coerceIn(0, bmpW - 1)
                    val cropT = bmpBox.top.coerceIn(0, bmpH - 1)
                    val cropW = (bmpBox.right - cropL).coerceIn(1, bmpW - cropL)
                    val cropH = (bmpBox.bottom - cropT).coerceIn(1, bmpH - cropT)
                    if (cropW < 6 || cropH < 6) continue

                    val lineBmp = Bitmap.createBitmap(source, cropL, cropT, cropW, cropH)
                    val (text, confidence) = try {
                        runRecognitionLine(env, rec, lineBmp, dict)
                    } finally {
                        if (!lineBmp.isRecycled) lineBmp.recycle()
                    }
                    if (text.isBlank() || confidence < PhoneControlOcrPolicy.MIN_OCR_CONFIDENCE) continue

                    val logicalBounds = UiNodeBounds(
                        left = (cropL * scaleToLogicalX).roundToInt().coerceIn(0, refW - 1),
                        top = (cropT * scaleToLogicalY).roundToInt().coerceIn(0, refH - 1),
                        right = ((cropL + cropW) * scaleToLogicalX).roundToInt().coerceIn(1, refW),
                        bottom = ((cropT + cropH) * scaleToLogicalY).roundToInt().coerceIn(1, refH),
                    )
                    if (logicalBounds.isValid) {
                        results.add(OcrDetectedBox(text = text, confidence = confidence, bounds = logicalBounds))
                    }
                }

                Result.success(results)
            } catch (err: Throwable) {
                Log.w(TAG, "Local PP-OCRv5 inference failed: ${err.message}", err)
                Result.failure(err)
            }
        }
    }

    /** 立即释放 ONNX 会话与模型内存（删除模型或进程退出时调用）。 */
    fun release() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        idleScope.launch {
            mutex.withLock {
                releaseSessionsLocked()
            }
        }
    }

    private fun ensureSessionsLoaded(context: Context) {
        if (detSession != null && recSession != null && vocab.size > 2) return
        val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

        val detOpts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val recOpts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        try {
            val detFile = OcrModelManager.detModelFile(context)
            val recFile = OcrModelManager.recModelFile(context)
            val loadedDet = env.createSession(detFile.absolutePath, detOpts)
            val loadedRec = env.createSession(recFile.absolutePath, recOpts)
            val rawCharMeta = loadedRec.metadata.customMetadata["character"].orEmpty()
            val builtVocab = OcrTextBoxDecoder.buildRapidOcrVocab(rawCharMeta)
            if (builtVocab.size <= 2) {
                loadedDet.close()
                loadedRec.close()
                throw IllegalStateException("PP-OCRv5 识别模型缺少内嵌字符词表")
            }
            detSession = loadedDet
            recSession = loadedRec
            vocab = builtVocab
            Log.i(TAG, "Loaded PP-OCRv5 ONNX sessions (threads=$threads, vocab=${builtVocab.size})")
        } finally {
            runCatching { detOpts.close() }
            runCatching { recOpts.close() }
        }
    }

    private fun runDetection(
        env: OrtEnvironment,
        session: OrtSession,
        source: Bitmap,
    ): List<UiNodeBounds> {
        val (detW, detH) = OcrTextBoxDecoder.computeDetInputSize(source.width, source.height, MAX_DET_SIDE_LEN)
        val scaled = if (source.width == detW && source.height == detH) {
            source
        } else {
            Bitmap.createScaledBitmap(source, detW, detH, true)
        }
        val inputBuffer = try {
            bitmapToBgrNchwFloatBuffer(scaled)
        } finally {
            if (scaled !== source && !scaled.isRecycled) scaled.recycle()
        }

        val inputName = session.inputNames.first()
        val shape = longArrayOf(1L, 3L, detH.toLong(), detW.toLong())
        OnnxTensor.createTensor(env, inputBuffer, shape).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { output ->
                val outTensor = output[0] as? OnnxTensor ?: return emptyList()
                val outShape = outTensor.info.shape
                if (outShape.size < 4) return emptyList()
                val mapH = outShape[outShape.size - 2].toInt()
                val mapW = outShape[outShape.size - 1].toInt()
                val fb = outTensor.floatBuffer
                val probMap = FloatArray(mapW * mapH)
                fb.rewind()
                fb.get(probMap, 0, minOf(probMap.size, fb.remaining()))
                return OcrTextBoxDecoder.extractTextBoxesFromProbMap(
                    probMap = probMap,
                    mapW = mapW,
                    mapH = mapH,
                    origW = source.width,
                    origH = source.height,
                )
            }
        }
    }

    private fun runRecognitionLine(
        env: OrtEnvironment,
        session: OrtSession,
        lineBmp: Bitmap,
        dict: List<String>,
    ): Pair<String, Float> {
        val recW = OcrTextBoxDecoder.computeRecInputWidth(
            cropW = lineBmp.width,
            cropH = lineBmp.height,
            targetHeight = REC_TARGET_HEIGHT,
            maxRecWidth = REC_MAX_WIDTH,
        )
        val scaled = if (lineBmp.width == recW && lineBmp.height == REC_TARGET_HEIGHT) {
            lineBmp
        } else {
            Bitmap.createScaledBitmap(lineBmp, recW, REC_TARGET_HEIGHT, true)
        }
        val inputBuffer = try {
            bitmapToBgrNchwFloatBuffer(scaled)
        } finally {
            if (scaled !== lineBmp && !scaled.isRecycled) scaled.recycle()
        }

        val inputName = session.inputNames.first()
        val shape = longArrayOf(1L, 3L, REC_TARGET_HEIGHT.toLong(), recW.toLong())
        OnnxTensor.createTensor(env, inputBuffer, shape).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { output ->
                val outTensor = output[0] as? OnnxTensor ?: return "" to 0f
                val outShape = outTensor.info.shape
                if (outShape.size < 3) return "" to 0f
                val timeSteps = outShape[1].toInt()
                val vocabSize = outShape[2].toInt()
                val fb = outTensor.floatBuffer
                val total = timeSteps * vocabSize
                val scores = FloatArray(total)
                fb.rewind()
                fb.get(scores, 0, minOf(total, fb.remaining()))
                return OcrTextBoxDecoder.decodeCtcLine(
                    scores = scores,
                    timeSteps = timeSteps,
                    vocabSize = vocabSize,
                    vocab = dict,
                )
            }
        }
    }

    /** 将 Android ARGB_8888 位图转换为 RapidOCR 约定的 BGR 通道、`(px / 255 - 0.5) / 0.5` 归一化 NCHW 缓冲。 */
    private fun bitmapToBgrNchwFloatBuffer(bitmap: Bitmap): FloatBuffer {
        val w = bitmap.width
        val h = bitmap.height
        val planeSize = w * h
        val pixels = IntArray(planeSize)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val floats = FloatArray(3 * planeSize)
        val invHalf = 1f / 127.5f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            floats[i] = b * invHalf - 1f
            floats[planeSize + i] = g * invHalf - 1f
            floats[planeSize * 2 + i] = r * invHalf - 1f
        }
        return FloatBuffer.wrap(floats)
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = idleScope.launch {
            delay(IDLE_UNLOAD_MS)
            mutex.withLock {
                releaseSessionsLocked()
                Log.i(TAG, "Unloaded idle PP-OCRv5 ONNX sessions to reclaim memory")
            }
        }
    }

    private fun releaseSessionsLocked() {
        runCatching { detSession?.close() }
        runCatching { recSession?.close() }
        detSession = null
        recSession = null
        vocab = emptyList()
    }
}
