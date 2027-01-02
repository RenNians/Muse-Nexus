package dev.ringagent.app

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 手机端本地声纹锁状态快照。 */
data class LocalVoiceprintStatus(
    val ready: Boolean = false,
    val enabled: Boolean = true,
    val enrolled: Boolean = false,
    val enrolledCount: Int = 0,
    val sensitivity: VoiceprintSensitivity = VoiceprintSensitivity.BALANCED,
    val loadError: String = "",
    val lastScoreHint: String = "",
)

/** 单次本地声纹核验结果。 */
data class LocalVoiceprintCheck(
    val isOwner: Boolean,
    val score: Float,
    val threshold: Float,
)

/**
 * 手机端本地 Silero VAD + 3D-Speaker CAM++ 声纹引擎（基于 sherpa-onnx Android AAR）。
 *
 * 特点：
 * 1. 全程在手机本地 CPU 运行，主人声纹仅保存在应用私有目录，绝不上传云端；
 * 2. 首次启动自动将 assets/models/ 下的 .onnx 模型解压到 filesDir，规避 APK 压缩导致的 JNI 加载异常；
 * 3. 通话中通过 OnDeviceCallVoiceGate 在发往服务端之前就把旁人语音拦在手机端，实现真正的“旁人不打断、不进 ASR”。
 */
class OnDeviceVoiceprintEngine private constructor(private val appContext: Context) {

    private val lock = Any()
    private val prefs = appContext.getSharedPreferences("ringagent_voiceprint_prefs", Context.MODE_PRIVATE)
    private val modelsDir = File(appContext.filesDir, "models")
    private val sileroFile = File(modelsDir, SILERO_MODEL_NAME)
    private val campplusFile = File(modelsDir, CAMPPLUS_MODEL_NAME)
    private val profileFile = File(appContext.filesDir, "owner_voiceprint.json")

    private var extractor: SpeakerEmbeddingExtractor? = null
    private var loadError: String = ""
    private val embeddings = mutableListOf<FloatArray>()
    private var centroid: FloatArray = FloatArray(0)

    @Volatile
    private var lastScoreHint: String = ""

    @Volatile
    private var initialized = false

    fun isLockEnabled(): Boolean = prefs.getBoolean(KEY_LOCK_ENABLED, true)

    fun setLockEnabled(enabled: Boolean): LocalVoiceprintStatus {
        prefs.edit().putBoolean(KEY_LOCK_ENABLED, enabled).apply()
        synchronized(lock) {
            return statusSnapshotLocked()
        }
    }

    fun getSensitivity(): VoiceprintSensitivity =
        VoiceprintSensitivity.fromWireValue(prefs.getString(KEY_SENSITIVITY, VoiceprintSensitivity.BALANCED.wireValue))

    fun setSensitivity(sensitivity: VoiceprintSensitivity): LocalVoiceprintStatus {
        prefs.edit().putString(KEY_SENSITIVITY, sensitivity.wireValue).apply()
        synchronized(lock) {
            return statusSnapshotLocked()
        }
    }

    /** 确保模型文件已就绪、CAM++ 提取器已初始化并读取已保存的主人声纹。 */
    fun ensureInitialized(): LocalVoiceprintStatus {
        synchronized(lock) {
            if (!initialized) {
                loadError = ""
                try {
                    val sileroOk = ensureAssetCopied("models/$SILERO_MODEL_NAME", sileroFile)
                    val campOk = ensureAssetCopied("models/$CAMPPLUS_MODEL_NAME", campplusFile)
                    if (!sileroOk || !campOk) {
                        loadError = "缺少模型文件，请先将 $SILERO_MODEL_NAME 和 $CAMPPLUS_MODEL_NAME 放入 android/app/src/main/assets/models/ 后重新打包"
                    } else {
                        val cfg = SpeakerEmbeddingExtractorConfig(
                            model = campplusFile.absolutePath,
                            numThreads = 2,
                            debug = false,
                            provider = "cpu",
                        )
                        extractor = SpeakerEmbeddingExtractor(assetManager = null, config = cfg)
                        loadProfileLocked()
                        Log.i(TAG, "本地 CAM++ 声纹引擎初始化成功，已录入样本数=${embeddings.size}")
                    }
                } catch (t: Throwable) {
                    loadError = "本地 sherpa-onnx 初始化失败：${t.message ?: t.javaClass.simpleName}"
                    Log.e(TAG, loadError, t)
                }
                initialized = true
            }
            return statusSnapshotLocked()
        }
    }

    suspend fun getStatus(): LocalVoiceprintStatus = withContext(Dispatchers.IO) {
        ensureInitialized()
    }

    /**
     * 在手机本地录入一条 16kHz / 16-bit / 单声道 PCM 主人声纹样本并落盘保存。
     * 先经 Silero VAD（失败回落能量门限）裁去首尾空白静音，避免环境底噪稀释 CAM++ 特征向量。
     */
    suspend fun enrollPcm(pcmBytes: ByteArray): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val durSec = (pcmBytes.size / 2.0f) / SAMPLE_RATE
            if (durSec < 0.8f) {
                throw IllegalArgumentException("录音过短（${String.format("%.1f", durSec)}s），请至少清晰读完一句（约 2–4 秒）")
            }
            val rawSamples = pcm16ToFloatArray(pcmBytes)
            synchronized(lock) {
                val st = ensureInitialized()
                val ex = extractor ?: throw IllegalStateException(st.loadError.ifBlank { "声纹引擎未就绪" })
                val cleanSpeech = extractVoicedSpeechLocked(rawSamples)
                val cleanSec = VoiceprintPolicy.durationSeconds(cleanSpeech.size, SAMPLE_RATE)
                if (cleanSec < VoiceprintPolicy.MIN_EFFECTIVE_SPEECH_SEC) {
                    throw IllegalArgumentException("未检测到足够清晰的人声（有效语音仅 ${String.format("%.1f", cleanSec)}s），请靠近麦克风自然朗读")
                }
                val emb = extractEmbeddingLocked(ex, cleanSpeech)
                embeddings.add(emb)
                if (embeddings.size > MAX_SAMPLES) {
                    embeddings.removeAt(0)
                }
                centroid = computeCentroid(embeddings)
                saveProfileLocked()
                Log.i(TAG, "本地声纹录入成功，有效人声=${String.format("%.2f", cleanSec)}s，当前样本数=${embeddings.size}")
                embeddings.size
            }
        }
    }

    /** 即时自测一段 16kHz PCM 语音是否匹配当前主人声纹，便于用户录完当场验证准确度。 */
    suspend fun verifySamplePcm(pcmBytes: ByteArray): Result<LocalVoiceprintCheck> = withContext(Dispatchers.IO) {
        runCatching {
            val rawSamples = pcm16ToFloatArray(pcmBytes)
            synchronized(lock) {
                val st = ensureInitialized()
                if (extractor == null) {
                    throw IllegalStateException(st.loadError.ifBlank { "声纹引擎未就绪" })
                }
                if (centroid.isEmpty()) {
                    throw IllegalStateException("请先至少录制 1 句本人声纹后再自测")
                }
                val cleanSpeech = extractVoicedSpeechLocked(rawSamples)
                val cleanSec = VoiceprintPolicy.durationSeconds(cleanSpeech.size, SAMPLE_RATE)
                if (cleanSec < 0.35f) {
                    throw IllegalArgumentException("未检测到清晰人声，请说满 1 秒以上再停止")
                }
                verifyFloatSamples(cleanSpeech, getSensitivity().verifyThreshold)
            }
        }
    }

    /** 清空手机本地保存的主人声纹。 */
    suspend fun clearEnrollment(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(lock) {
                embeddings.clear()
                centroid = FloatArray(0)
                if (profileFile.exists()) {
                    profileFile.delete()
                }
            }
        }
    }

    /** 实时核验一段 16kHz 浮点音频是否为主人声纹。 */
    fun verifyFloatSamples(samples: FloatArray, threshold: Float = DEFAULT_THRESHOLD): LocalVoiceprintCheck {
        synchronized(lock) {
            val ex = extractor
            if (ex == null || centroid.isEmpty()) {
                return LocalVoiceprintCheck(isOwner = true, score = 1.0f, threshold = threshold)
            }
            if (samples.size < (SAMPLE_RATE * 0.35f).toInt()) {
                return LocalVoiceprintCheck(isOwner = false, score = 0.0f, threshold = threshold)
            }
            val emb = runCatching { extractEmbeddingLocked(ex, samples) }.getOrNull()
                ?: return LocalVoiceprintCheck(isOwner = false, score = 0.0f, threshold = threshold)

            val centroidScore = cosineSimilarity(emb, centroid)
            var bestSample = -1.0f
            for (ref in embeddings) {
                val s = cosineSimilarity(emb, ref)
                if (s > bestSample) bestSample = s
            }
            val finalScore = maxOf(centroidScore, bestSample * 0.96f)
            val matched = finalScore >= threshold
            lastScoreHint = if (matched) {
                "最近通话声纹：已放行 (得分 ${String.format("%.2f", finalScore)} >= ${String.format("%.2f", threshold)})"
            } else {
                "最近通话声纹：已拦截 (得分 ${String.format("%.2f", finalScore)} < ${String.format("%.2f", threshold)}，若为本人请清空重录)"
            }
            return LocalVoiceprintCheck(
                isOwner = matched,
                score = finalScore,
                threshold = threshold,
            )
        }
    }

    /** 为单通电话创建独立的本地 Silero VAD + CAM++ 声纹门控实例。 */
    fun createCallVoiceGate(onEmitUplinkPcm: (ByteArray) -> Unit): OnDeviceCallVoiceGate? {
        val st = ensureInitialized()
        if (!st.enabled) {
            Log.i(TAG, "用户已手动关闭本地声纹锁，上行音频直通")
            return null
        }
        if (!st.ready || !st.enrolled || !sileroFile.isFile) {
            Log.i(TAG, "本地声纹门控未激活（ready=${st.ready}, enrolled=${st.enrolled}），上行音频直通")
            return null
        }
        return runCatching {
            OnDeviceCallVoiceGate(
                sileroModelPath = sileroFile.absolutePath,
                engine = this,
                onEmitUplinkPcm = onEmitUplinkPcm,
            )
        }.onFailure { err ->
            Log.e(TAG, "创建本地 Silero VAD 门控失败，已自动降级为直通", err)
        }.getOrNull()
    }

    private fun statusSnapshotLocked(): LocalVoiceprintStatus = LocalVoiceprintStatus(
        ready = extractor != null && sileroFile.isFile,
        enabled = isLockEnabled(),
        enrolled = centroid.isNotEmpty(),
        enrolledCount = embeddings.size,
        sensitivity = getSensitivity(),
        loadError = loadError,
        lastScoreHint = lastScoreHint,
    )

    /**
     * 先利用本地 Silero VAD 切出所有有效人声段并拼接，去除录入首尾等待静音与突发环境空帧；
     * 若轻声朗读导致 VAD 未切出足够语音，则平滑回落至能量门限首尾裁剪。
     */
    private fun extractVoicedSpeechLocked(rawSamples: FloatArray): FloatArray {
        val vadTrimmed = if (sileroFile.isFile) {
            runCatching {
                val vad = Vad(
                    assetManager = null,
                    config = VadModelConfig(
                        sileroVadModelConfig = SileroVadModelConfig(
                            model = sileroFile.absolutePath,
                            threshold = 0.42f,
                            minSilenceDuration = 0.30f,
                            minSpeechDuration = 0.20f,
                            windowSize = 512,
                            maxSpeechDuration = 15.0f,
                        ),
                        sampleRate = SAMPLE_RATE,
                        numThreads = 1,
                        provider = "cpu",
                        debug = false,
                    ),
                )
                try {
                    val windowSize = 512
                    var offset = 0
                    while (offset + windowSize <= rawSamples.size) {
                        vad.acceptWaveform(rawSamples.copyOfRange(offset, offset + windowSize))
                        offset += windowSize
                    }
                    vad.flush()
                    val voicedChunks = mutableListOf<FloatArray>()
                    var totalLen = 0
                    while (!vad.empty()) {
                        val seg = vad.front().samples
                        vad.pop()
                        if (seg.isNotEmpty()) {
                            voicedChunks.add(seg)
                            totalLen += seg.size
                        }
                    }
                    if (totalLen <= 0) {
                        FloatArray(0)
                    } else {
                        val merged = FloatArray(totalLen)
                        var cursor = 0
                        for (chunk in voicedChunks) {
                            chunk.copyInto(merged, cursor)
                            cursor += chunk.size
                        }
                        merged
                    }
                } finally {
                    runCatching { vad.release() }
                }
            }.getOrDefault(FloatArray(0))
        } else {
            FloatArray(0)
        }

        if (VoiceprintPolicy.durationSeconds(vadTrimmed.size, SAMPLE_RATE) >= 0.35f) {
            return vadTrimmed
        }
        return VoiceprintPolicy.trimSilenceByEnergy(rawSamples, SAMPLE_RATE)
    }

    private fun extractEmbeddingLocked(ex: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray {
        val stream = ex.createStream()
        try {
            stream.acceptWaveform(samples = samples, sampleRate = SAMPLE_RATE)
            stream.inputFinished()
            if (!ex.isReady(stream)) {
                throw IllegalArgumentException("有效人声帧不足，请靠近手机再清晰说一遍")
            }
            return l2Normalize(ex.compute(stream))
        } finally {
            stream.release()
        }
    }

    private fun ensureAssetCopied(assetPath: String, destFile: File): Boolean {
        if (destFile.isFile && destFile.length() > 0L) {
            return true
        }
        return runCatching {
            destFile.parentFile?.mkdirs()
            appContext.assets.open(assetPath).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.isFile && destFile.length() > 0L
        }.getOrDefault(false)
    }

    private fun loadProfileLocked() {
        if (!profileFile.isFile) return
        runCatching {
            val root = JSONObject(profileFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("embeddings") ?: return
            embeddings.clear()
            for (i in 0 until arr.length()) {
                val vecJson = arr.optJSONArray(i) ?: continue
                val vec = FloatArray(vecJson.length()) { idx -> vecJson.optDouble(idx, 0.0).toFloat() }
                if (vec.isNotEmpty()) {
                    embeddings.add(l2Normalize(vec))
                }
            }
            centroid = computeCentroid(embeddings)
        }.onFailure { err ->
            Log.w(TAG, "读取本地声纹文件失败，已忽略：${err.message}")
            embeddings.clear()
            centroid = FloatArray(0)
        }
    }

    private fun saveProfileLocked() {
        val arr = JSONArray()
        for (vec in embeddings) {
            val item = JSONArray()
            for (v in vec) item.put(v.toDouble())
            arr.put(item)
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("model", CAMPPLUS_MODEL_NAME)
            put("sample_count", embeddings.size)
            put("embeddings", arr)
        }
        val tmp = File(profileFile.parentFile, "${profileFile.name}.tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        tmp.renameTo(profileFile)
    }

    companion object {
        private const val TAG = "NexusVoiceprint"
        private const val KEY_LOCK_ENABLED = "voiceprint_lock_enabled"
        private const val KEY_SENSITIVITY = "voiceprint_sensitivity"
        const val SAMPLE_RATE = 16_000
        const val SILERO_MODEL_NAME = "silero_vad.onnx"
        const val CAMPPLUS_MODEL_NAME = "3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
        // 适配免提/通话模式 DSP 频响后的推荐阈值（仍可有效拦截常见旁人声音）
        const val DEFAULT_THRESHOLD = 0.40f
        const val BARGE_IN_THRESHOLD = 0.36f
        private const val MAX_SAMPLES = 10

        @Volatile
        private var instance: OnDeviceVoiceprintEngine? = null

        fun getInstance(context: Context): OnDeviceVoiceprintEngine =
            instance ?: synchronized(this) {
                instance ?: OnDeviceVoiceprintEngine(context.applicationContext).also { instance = it }
            }

        fun pcm16ToFloatArray(pcmBytes: ByteArray): FloatArray {
            val count = pcmBytes.size / 2
            val out = FloatArray(count)
            for (i in 0 until count) {
                val lo = pcmBytes[i * 2].toInt() and 0xFF
                val hi = pcmBytes[i * 2 + 1].toInt()
                val sample = (hi shl 8) or lo
                out[i] = sample / 32768.0f
            }
            return out
        }

        fun floatArrayToPcm16(samples: FloatArray): ByteArray {
            val out = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val clamped = (samples[i] * 32767.0f).roundToInt().coerceIn(-32768, 32767)
                out[i * 2] = (clamped and 0xFF).toByte()
                out[i * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
            }
            return out
        }

        private fun l2Normalize(vec: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vec) sumSq += (v * v).toDouble()
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-12f) return FloatArray(vec.size)
            return FloatArray(vec.size) { i -> vec[i] / norm }
        }

        private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            val denom = sqrt(na) * sqrt(nb)
            if (denom <= 1e-12) return 0f
            return (dot / denom).toFloat()
        }

        private fun computeCentroid(vectors: List<FloatArray>): FloatArray {
            if (vectors.isEmpty()) return FloatArray(0)
            val dim = vectors[0].size
            val acc = FloatArray(dim)
            for (vec in vectors) {
                if (vec.size != dim) continue
                for (i in 0 until dim) acc[i] += vec[i]
            }
            return l2Normalize(acc)
        }
    }
}

/**
 * 单通电话的本地 Silero VAD + CAM++ 声纹门控器。
 *
 * 工作流：
 * 1. 用 Silero VAD 实时切分人声；
 * 2. 人声积累到 500ms 时在手机本地跑一次 CAM++ 声纹核验；
 * 3. 确认是主人后立即补发这 500ms 并放行后续实时帧（触发正常打断与 ASR）；
 * 4. 旁人说话直接拦在手机端不发任何音频给服务端，从源头杜绝误打断与误识别。
 */
class OnDeviceCallVoiceGate(
    sileroModelPath: String,
    private val engine: OnDeviceVoiceprintEngine,
    private val onEmitUplinkPcm: (ByteArray) -> Unit,
) {
    private val vad: Vad = Vad(
        assetManager = null,
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = sileroModelPath,
                threshold = 0.50f,
                minSilenceDuration = 0.55f,
                minSpeechDuration = 0.25f,
                windowSize = WINDOW_SIZE,
                maxSpeechDuration = 20.0f,
            ),
            sampleRate = OnDeviceVoiceprintEngine.SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        ),
    )

    private val floatResidual = ArrayList<Float>(WINDOW_SIZE * 4)
    private val pendingSpeechPcm = ByteArrayOutputStream()
    private val pendingSpeechFloats = ArrayList<Float>(16_000)
    private var ownerVerifiedInTurn = false
    private var lastVerifySamples = 0
    private var trailingSilenceFrames = 0
    @Volatile
    private var closed = false

    fun processPcmChunk(pcmBytes: ByteArray) {
        if (closed || pcmBytes.isEmpty()) return

        val chunkFloats = OnDeviceVoiceprintEngine.pcm16ToFloatArray(pcmBytes)
        for (s in chunkFloats) floatResidual.add(s)

        var speechDetectedInChunk = false
        while (floatResidual.size >= WINDOW_SIZE) {
            val window = FloatArray(WINDOW_SIZE) { i -> floatResidual[i] }
            floatResidual.subList(0, WINDOW_SIZE).clear()
            vad.acceptWaveform(window)
            if (vad.isSpeechDetected()) {
                speechDetectedInChunk = true
            }
        }

        // 1) 处理 Silero 刚刚判停的完整语音段
        var finishedAnySegment = false
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            finishedAnySegment = true

            if (ownerVerifiedInTurn) {
                // 主人这一句已经实时发完，补发静音帧让服务端 VAD 立刻干净切句
                trailingSilenceFrames = 8
            } else if (segment.samples.size >= (OnDeviceVoiceprintEngine.SAMPLE_RATE * 0.35f).toInt()) {
                // 短句（比如 0.4s 的“停一下”/“喂”）在句尾做一次最终声纹核验
                val check = engine.verifyFloatSamples(segment.samples, engine.getSensitivity().verifyThreshold)
                if (check.isOwner) {
                    Log.i(TAG, "短句声纹通过 (score=${String.format("%.2f", check.score)})，补发整句")
                    emitInChunks(OnDeviceVoiceprintEngine.floatArrayToPcm16(segment.samples))
                    trailingSilenceFrames = 8
                } else {
                    Log.i(TAG, "拦截旁人整句 (score=${String.format("%.2f", check.score)} < ${check.threshold})")
                }
            }
            resetPendingSpeech()
        }
        if (finishedAnySegment) {
            emitOneTrailingSilenceIfNeeded()
            return
        }

        // 2) 进行中的人声：积累满 500ms 先验明主人身份，确认后立刻放行实时流
        val isSpeech = speechDetectedInChunk || vad.isSpeechDetected()
        if (isSpeech) {
            trailingSilenceFrames = 0
            if (ownerVerifiedInTurn) {
                onEmitUplinkPcm(pcmBytes)
                return
            }

            pendingSpeechPcm.write(pcmBytes)
            for (s in chunkFloats) pendingSpeechFloats.add(s)

            if (pendingSpeechFloats.size >= MIN_VERIFY_SAMPLES &&
                (pendingSpeechFloats.size - lastVerifySamples) >= RECHECK_INTERVAL_SAMPLES
            ) {
                lastVerifySamples = pendingSpeechFloats.size
                val snapshot = FloatArray(pendingSpeechFloats.size) { i -> pendingSpeechFloats[i] }
                val check = engine.verifyFloatSamples(snapshot, engine.getSensitivity().bargeInThreshold)
                if (check.isOwner) {
                    ownerVerifiedInTurn = true
                    Log.i(TAG, "实时声纹通过 (score=${String.format("%.2f", check.score)})，立即放行上行语音")
                    emitInChunks(pendingSpeechPcm.toByteArray())
                    pendingSpeechPcm.reset()
                    pendingSpeechFloats.clear()
                } else {
                    Log.i(TAG, "拦截旁人插话 (score=${String.format("%.2f", check.score)} < ${check.threshold})，不发往服务端")
                }
            }
            return
        }

        // 3) 静音期：如果刚刚是主人说完话，补发几帧静音帮助服务端判停；否则静默省流量
        if (ownerVerifiedInTurn) {
            onEmitUplinkPcm(pcmBytes)
        } else {
            emitOneTrailingSilenceIfNeeded()
        }
    }

    private fun emitInChunks(allBytes: ByteArray) {
        var offset = 0
        while (offset < allBytes.size && !closed) {
            val len = minOf(CHUNK_BYTES, allBytes.size - offset)
            onEmitUplinkPcm(allBytes.copyOfRange(offset, offset + len))
            offset += len
        }
    }

    private fun emitOneTrailingSilenceIfNeeded() {
        if (trailingSilenceFrames > 0 && !closed) {
            trailingSilenceFrames--
            onEmitUplinkPcm(SILENCE_CHUNK)
        }
    }

    private fun resetPendingSpeech() {
        pendingSpeechPcm.reset()
        pendingSpeechFloats.clear()
        ownerVerifiedInTurn = false
        lastVerifySamples = 0
    }

    fun close() {
        if (closed) return
        closed = true
        resetPendingSpeech()
        runCatching { vad.release() }
    }

    companion object {
        private const val TAG = "OnDeviceVoiceGate"
        private const val WINDOW_SIZE = 512
        private const val CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        private const val MIN_VERIFY_SAMPLES = 8000 // 500ms
        private const val RECHECK_INTERVAL_SAMPLES = 4800 // 300ms
        private val SILENCE_CHUNK = ByteArray(CHUNK_BYTES)
    }
}
