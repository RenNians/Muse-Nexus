package dev.ringagent.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import dev.ringagent.wakeup.WakeupEvent
import dev.ringagent.wakeup.WakeupProvider
import jp.nuits.muse.wakeword.WakeSensitivity
import jp.nuits.muse.wakeword.WakeWordDetector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** 端侧离线语音唤醒引擎类型。 */
enum class WakeEngineMode(val wireValue: String, val label: String) {
    OFFICIAL_HEY_MUSE("hey_muse", "官方 Hey Muse"),
    CUSTOM_CHINESE_KWS("custom_kws", "自定义中文唤醒词");

    companion object {
        fun fromWireValue(value: String?): WakeEngineMode =
            entries.firstOrNull { it.wireValue == value } ?: OFFICIAL_HEY_MUSE
    }
}

/**
 * 端侧离线双引擎关键词唤醒门卫：
 * 1. 官方引擎（`muse-gadget-android:wakeword`）：超轻量离线识别 `"Hey Muse"`；
 * 2. 自定义中文引擎（`sherpa-onnx` `KeywordSpotter`）：基于 3.3M 轻量中文模型，
 *    支持用户自由输入任意中文唤醒词（如「你好Nexus」「小管家」等），自动按内置音素表转换为声母韵母离线识别。
 *
 * 特点：全程纯本地推理不联网不花钱；支持「仅亮屏时监听」省电保护；通话期间自动让出麦克风，挂断后无缝恢复。
 */
class OfflineWakeWordController(context: Context) : WakeupProvider {

    override val providerId: String = "offline_kws_dual"

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("ringagent_p0_prefs", Context.MODE_PRIVATE)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val kwsModelDir = File(appContext.filesDir, "models/kws")

    private val running = AtomicBoolean(false)
    private val pausedForCall = AtomicBoolean(false)

    @Volatile
    private var cooldownUntilElapsedMs: Long = 0L

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var callback: ((WakeupEvent) -> Unit)? = null

    fun isEnabled(): Boolean = prefs.getBoolean(PREF_KWS_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_KWS_ENABLED, enabled).apply()
        if (!enabled) {
            _liveStatus.value = "未开启"
        }
    }

    fun isScreenOnOnly(): Boolean = prefs.getBoolean(PREF_KWS_SCREEN_ON_ONLY, true)

    fun setScreenOnOnly(screenOnOnly: Boolean) {
        prefs.edit().putBoolean(PREF_KWS_SCREEN_ON_ONLY, screenOnOnly).apply()
    }

    fun getEngineMode(): WakeEngineMode =
        WakeEngineMode.fromWireValue(prefs.getString(PREF_KWS_ENGINE_MODE, WakeEngineMode.OFFICIAL_HEY_MUSE.wireValue))

    fun setEngineMode(mode: WakeEngineMode) {
        prefs.edit().putString(PREF_KWS_ENGINE_MODE, mode.wireValue).apply()
    }

    fun getCustomPhrases(): String {
        val saved = prefs.getString(PREF_KWS_CUSTOM_PHRASES, DEFAULT_CUSTOM_PHRASE)
        // 离线识别只接受汉字音节；品牌升级时把旧版自动保存的中文品牌默认词迁移为同音新词。
        if (saved == null || saved.isBlank() || saved == LEGACY_DEFAULT_PHRASE) {
            return DEFAULT_CUSTOM_PHRASE
        }
        return saved
    }

    fun setCustomPhrases(raw: String) {
        val cleaned = raw.trim().ifBlank { DEFAULT_CUSTOM_PHRASE }
        prefs.edit().putString(PREF_KWS_CUSTOM_PHRASES, cleaned).apply()
    }

    /** 重启监听以使新切换的引擎或新编辑的自定义唤醒词立即生效。 */
    fun restartIfEnabled() {
        val cb = callback
        stop()
        if (isEnabled() && cb != null) {
            start(cb)
        }
    }

    override fun start(onTriggered: (WakeupEvent) -> Unit) {
        callback = onTriggered
        if (!isEnabled()) {
            _liveStatus.value = "未开启"
            return
        }
        if (pausedForCall.get()) {
            _liveStatus.value = "通话中自动暂停"
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            _liveStatus.value = "缺少麦克风权限，无法监听"
            Log.w(TAG, "RECORD_AUDIO missing, cannot start offline wake-word listener")
            return
        }
        if (!running.compareAndSet(false, true)) return

        val mode = getEngineMode()
        workerThread = thread(start = true, name = "Nexus-OfflineKWS") {
            when (mode) {
                WakeEngineMode.OFFICIAL_HEY_MUSE -> runOfficialHeyMuseLoop()
                WakeEngineMode.CUSTOM_CHINESE_KWS -> runCustomSherpaKwsLoop()
            }
        }
    }

    override fun stop() {
        running.set(false)
        runCatching { workerThread?.join(700) }
        workerThread = null
        if (!isEnabled()) {
            _liveStatus.value = "未开启"
        }
    }

    /** 通话开始前立刻暂停并释放麦克风，避免与实时语音通话冲突。 */
    fun pauseForCall() {
        pausedForCall.set(true)
        _liveStatus.value = "通话中自动暂停"
        stop()
    }

    /** 通话结束后若用户仍开启离线唤醒，则自动恢复门卫监听（附带防挂断回声冷却期）。 */
    fun resumeAfterCall() {
        pausedForCall.set(false)
        cooldownUntilElapsedMs = SystemClock.elapsedRealtime() + POST_TRIGGER_COOLDOWN_MS
        val cb = callback ?: return
        if (isEnabled()) {
            start(cb)
        }
    }

    @SuppressLint("MissingPermission")
    private fun runOfficialHeyMuseLoop() {
        val detector = runCatching { WakeWordDetector(WakeSensitivity.DEFAULT) }
            .onFailure {
                Log.e(TAG, "Failed to init WakeWordDetector: ${it.message}", it)
                _liveStatus.value = "官方唤醒引擎初始化失败：${it.message}"
            }
            .getOrNull() ?: run {
                running.set(false)
                return
            }

        var recorder: AudioRecord? = null
        val frameShorts = ShortArray(320) // 20ms @ 16kHz
        val minBuf = AudioRecord.getMinBufferSize(
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(frameShorts.size * 4)

        try {
            Log.i(TAG, "Offline KWS listener started (Official Hey Muse)")
            while (running.get()) {
                val shouldListen = !isScreenOnOnly() || (powerManager?.isInteractive == true)
                if (!shouldListen) {
                    if (recorder != null) {
                        releaseRecorder(recorder)
                        recorder = null
                        detector.reset()
                    }
                    _liveStatus.value = "已暂停（息屏省电中）"
                    Thread.sleep(600L)
                    continue
                }

                if (recorder == null) {
                    val created = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        16_000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                    if (created.state != AudioRecord.STATE_INITIALIZED) {
                        created.release()
                        _liveStatus.value = "麦克风被占用，等待重试..."
                        Thread.sleep(1000L)
                        continue
                    }
                    created.startRecording()
                    recorder = created
                    _liveStatus.value = "监听中 · 对手机说「Hey Muse」"
                }

                val read = recorder.read(frameShorts, 0, frameShorts.size)
                if (read > 0) {
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val suppressed = nowElapsed < cooldownUntilElapsedMs ||
                        MuseSoundPlayerBridge.isPlayingOrInEchoTail() ||
                        ChatVoicePlayer.isPlaying()
                    // 冷却期、官方音效残响期及语音条外放期间抑制唤醒检测，避免自播音频与挂断爆音循环误触发。
                    detector.setSuppressed(suppressed)
                    val detected = detector.feed16k(frameShorts, read)
                    if (detected && !suppressed) {
                        Log.i(TAG, "Offline wake-word triggered: Hey Muse")
                        cooldownUntilElapsedMs = nowElapsed + POST_TRIGGER_COOLDOWN_MS
                        releaseRecorder(recorder)
                        recorder = null
                        running.set(false)
                        _liveStatus.value = "已唤醒：Hey Muse"
                        callback?.invoke(WakeupEvent(source = "kws", keyword = "Hey Muse"))
                        break
                    }
                }
            }
        } catch (err: Throwable) {
            Log.w(TAG, "Offline KWS loop stopped: ${err.message}")
        } finally {
            releaseRecorder(recorder)
            runCatching { detector.close() }
            running.set(false)
            Log.i(TAG, "Offline KWS listener stopped")
        }
    }

    @SuppressLint("MissingPermission")
    private fun runCustomSherpaKwsLoop() {
        val phrasesRaw = getCustomPhrases()
        val prepared = prepareCustomKwsFiles(phrasesRaw)
        if (prepared == null) {
            _liveStatus.value = "唤醒词需 3 字以上汉字（支持 Muse/Nexus），请修改后保存"
            running.set(false)
            return
        }
        val (encoderPath, decoderPath, joinerPath, tokensPath, keywordsFilePath, displayLabels) = prepared

        val spotter = runCatching {
            val cfg = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = encoderPath,
                        decoder = decoderPath,
                        joiner = joinerPath,
                    ),
                    tokens = tokensPath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                ),
                maxActivePaths = 4,
                keywordsFile = keywordsFilePath,
                // 稳健灵敏度参数：避免过高 boost 与 0.25 极低阈值把环境底噪强推成持续误唤醒。
                keywordsScore = CUSTOM_KEYWORDS_SCORE,
                keywordsThreshold = CUSTOM_KEYWORDS_THRESHOLD,
                numTrailingBlanks = 1,
            )
            KeywordSpotter(assetManager = null, config = cfg)
        }.onFailure { err ->
            Log.e(TAG, "Failed to init sherpa-onnx KeywordSpotter: ${err.message}", err)
            _liveStatus.value = "自定义唤醒引擎初始化失败：${err.message}"
        }.getOrNull() ?: run {
            running.set(false)
            return
        }

        val stream = spotter.createStream()
        var recorder: AudioRecord? = null
        val frameShorts = ShortArray(1600) // 100ms @ 16kHz
        val frameFloats = FloatArray(frameShorts.size)
        val minBuf = AudioRecord.getMinBufferSize(
            16_000,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(frameShorts.size * 4)

        try {
            Log.i(TAG, "Custom KWS listener started: labels=$displayLabels")
            var lastSpeechElapsedMs = 0L
            var streamHasUnresetAudio = false
            while (running.get()) {
                val shouldListen = !isScreenOnOnly() || (powerManager?.isInteractive == true)
                if (!shouldListen) {
                    if (recorder != null) {
                        releaseRecorder(recorder)
                        recorder = null
                        spotter.reset(stream)
                        streamHasUnresetAudio = false
                    }
                    _liveStatus.value = "已暂停（息屏省电中）"
                    Thread.sleep(600L)
                    continue
                }

                if (recorder == null) {
                    val created = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        16_000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                    if (created.state != AudioRecord.STATE_INITIALIZED) {
                        created.release()
                        _liveStatus.value = "麦克风被占用，等待重试..."
                        Thread.sleep(1000L)
                        continue
                    }
                    created.startRecording()
                    recorder = created
                    _liveStatus.value = "监听中 · 自定义词：$displayLabels"
                }

                val read = recorder.read(frameShorts, 0, frameShorts.size)
                if (read > 0) {
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (nowElapsed < cooldownUntilElapsedMs ||
                        MuseSoundPlayerBridge.isPlayingOrInEchoTail() ||
                        ChatVoicePlayer.isPlaying()
                    ) {
                        if (streamHasUnresetAudio) {
                            spotter.reset(stream)
                            streamHasUnresetAudio = false
                        }
                        continue
                    }
                    // 人声能量门限：纯静音与轻底噪不送入解码，且连续静音超过 1.2s 自动重置流，彻底杜绝幽灵连发。
                    val frameRms = computePcm16Rms(frameShorts, read)
                    if (frameRms >= MIN_SPEECH_RMS) {
                        lastSpeechElapsedMs = nowElapsed
                    }
                    val withinSpeechTail = lastSpeechElapsedMs > 0L && (nowElapsed - lastSpeechElapsedMs) <= SPEECH_TAIL_MS
                    if (!withinSpeechTail) {
                        if (streamHasUnresetAudio && (nowElapsed - lastSpeechElapsedMs) >= SILENCE_RESET_MS) {
                            spotter.reset(stream)
                            streamHasUnresetAudio = false
                        }
                        continue
                    }
                    for (i in 0 until read) {
                        frameFloats[i] = frameShorts[i] / 32768.0f
                    }
                    val slice = if (read == frameFloats.size) frameFloats else frameFloats.copyOf(read)
                    stream.acceptWaveform(slice, 16_000)
                    streamHasUnresetAudio = true
                    while (spotter.isReady(stream)) {
                        spotter.decode(stream)
                    }
                    val kw = spotter.getResult(stream).keyword.trim()
                    if (kw.isNotEmpty()) {
                        Log.i(TAG, "Custom KWS wake-word triggered: $kw (rms=$frameRms)")
                        cooldownUntilElapsedMs = nowElapsed + POST_TRIGGER_COOLDOWN_MS
                        spotter.reset(stream)
                        streamHasUnresetAudio = false
                        releaseRecorder(recorder)
                        recorder = null
                        running.set(false)
                        _liveStatus.value = "已唤醒：$kw"
                        callback?.invoke(WakeupEvent(source = "custom_kws", keyword = kw))
                        break
                    }
                }
            }
        } catch (err: Throwable) {
            Log.w(TAG, "Custom KWS loop stopped: ${err.message}")
        } finally {
            releaseRecorder(recorder)
            runCatching { stream.release() }
            runCatching { spotter.release() }
            running.set(false)
            Log.i(TAG, "Custom KWS listener stopped")
        }
    }

    private data class PreparedKwsFiles(
        val encoderPath: String,
        val decoderPath: String,
        val joinerPath: String,
        val tokensPath: String,
        val keywordsFilePath: String,
        val displayLabels: String,
    )

    private fun prepareCustomKwsFiles(rawPhrases: String): PreparedKwsFiles? {
        val encoderFile = File(kwsModelDir, "encoder.int8.onnx")
        val decoderFile = File(kwsModelDir, "decoder.onnx")
        val joinerFile = File(kwsModelDir, "joiner.int8.onnx")
        val tokensFile = File(kwsModelDir, "tokens.txt")
        val hanziMapFile = File(kwsModelDir, "hanzi_tokens.tsv")

        val ok = ensureAssetCopied("models/kws/encoder.int8.onnx", encoderFile) &&
            ensureAssetCopied("models/kws/decoder.onnx", decoderFile) &&
            ensureAssetCopied("models/kws/joiner.int8.onnx", joinerFile) &&
            ensureAssetCopied("models/kws/tokens.txt", tokensFile) &&
            ensureAssetCopied("kws_zh/hanzi_tokens.tsv", hanziMapFile)
        if (!ok) {
            Log.w(TAG, "Custom KWS model assets or project Hanzi map are missing")
            return null
        }

        val validTokens = runCatching {
            WakeWordKeywordCompiler.parseValidTokens(tokensFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptySet())
        val hanziToTokens = runCatching {
            WakeWordKeywordCompiler.parseHanziTokenMap(hanziMapFile.readText(Charsets.UTF_8))
        }.getOrDefault(emptyMap())
        if (validTokens.isEmpty() || hanziToTokens.isEmpty()) {
            Log.w(TAG, "Custom KWS tokens table or Hanzi phoneme map is empty or corrupted")
            return null
        }

        val compiled = WakeWordKeywordCompiler.compile(
            rawPhrases = rawPhrases,
            hanziToTokens = hanziToTokens,
            validTokens = validTokens,
        )
        if (compiled.skippedPhrases.isNotEmpty()) {
            Log.w(TAG, "Skipped invalid custom KWS phrases: ${compiled.skippedPhrases.joinToString(", ")}")
        }
        if (compiled.isEmpty) {
            Log.w(TAG, "No valid >=2-char Chinese wake phrases from input: $rawPhrases")
            return null
        }

        val keywordsFile = File(kwsModelDir, "keywords_custom.txt")
        val tmpKeywords = File(kwsModelDir, "keywords_custom.txt.tmp")
        val wrote = runCatching {
            tmpKeywords.writeText(compiled.toKeywordsFileContent(), Charsets.UTF_8)
            if (keywordsFile.exists()) keywordsFile.delete()
            tmpKeywords.renameTo(keywordsFile)
        }.getOrDefault(false)
        if (!wrote || !keywordsFile.isFile || keywordsFile.length() <= 0L) {
            Log.w(TAG, "Failed to write verified custom KWS keywords file")
            return null
        }

        return PreparedKwsFiles(
            encoderPath = encoderFile.absolutePath,
            decoderPath = decoderFile.absolutePath,
            joinerPath = joinerFile.absolutePath,
            tokensPath = tokensFile.absolutePath,
            keywordsFilePath = keywordsFile.absolutePath,
            displayLabels = compiled.acceptedLabels.joinToString(" / "),
        )
    }

    private fun ensureAssetCopied(assetPath: String, target: File): Boolean {
        if (target.exists() && target.length() > 0L) return true
        return runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            appContext.assets.open(assetPath).use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                }
            }
            if (temp.length() <= 0L) {
                temp.delete()
                return@runCatching false
            }
            if (target.exists()) target.delete()
            temp.renameTo(target) && target.exists() && target.length() > 0L
        }.getOrDefault(false)
    }

    private fun releaseRecorder(rec: AudioRecord?) {
        if (rec == null) return
        runCatching {
            rec.stop()
            rec.release()
        }
    }

    companion object {
        private const val TAG = "OfflineKWS"
        private const val CUSTOM_KEYWORDS_SCORE = 1.0f
        private const val CUSTOM_KEYWORDS_THRESHOLD = 0.50f
        private const val MIN_SPEECH_RMS = 0.012f
        private const val SPEECH_TAIL_MS = 800L
        private const val SILENCE_RESET_MS = 1_200L
        private const val POST_TRIGGER_COOLDOWN_MS = 3_500L

        const val PREF_KWS_ENABLED = "kws_hey_muse_enabled"
        const val PREF_KWS_SCREEN_ON_ONLY = "kws_screen_on_only"
        const val PREF_KWS_ENGINE_MODE = "kws_engine_mode"
        const val PREF_KWS_CUSTOM_PHRASES = "kws_custom_phrases"
        const val DEFAULT_CUSTOM_PHRASE = "你好奈克瑟斯"
        // 旧版默认唤醒词只用于升级迁移，命中后切换到新的默认词；不能随品牌文案一起删除。
        private const val LEGACY_DEFAULT_PHRASE = "你好灵响"

        private val _liveStatus = MutableStateFlow("未开启")
        val liveStatus: StateFlow<String> = _liveStatus.asStateFlow()

        /** 计算 16-bit PCM 音频帧的归一化 RMS 能量（0.0..1.0），用于静音门限拦截底噪误触。 */
        internal fun computePcm16Rms(samples: ShortArray, count: Int): Float {
            val len = count.coerceIn(0, samples.size)
            if (len == 0) return 0f
            var sumSq = 0.0
            for (i in 0 until len) {
                val norm = samples[i] / 32768.0
                sumSq += norm * norm
            }
            return kotlin.math.sqrt(sumSq / len).toFloat()
        }
    }
}
