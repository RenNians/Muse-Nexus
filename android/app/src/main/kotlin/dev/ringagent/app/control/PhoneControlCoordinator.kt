// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.WindowManager
import dev.ringagent.app.DynamicIslandController
import dev.ringagent.app.control.ocr.OcrModelManager
import dev.ringagent.app.control.ocr.OcrRequestOverride
import dev.ringagent.app.control.ocr.PhoneControlOcrPolicy
import dev.ringagent.app.control.ocr.RapidOcrOnnxEngine
import dev.ringagent.app.island.IslandAlertKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * 6B 实验性受控手机操控中央协调器。
 *
 * 经 7C 提速与模块化重构后，核心纯领域职责已拆至：
 * - [PhoneControlPolicy]：安全门禁、硬黑名单、三档确认与坐标/方向策略；
 * - [PhoneControlEngineRouter]：三引擎短路选择、15 秒探活缓存与跨引擎混合无障碍读屏决策；
 * - [PhoneControlStabilizer]：基于无障碍事件时间戳的防抖 UI 收敛等待；
 * - [PhoneControlResponseBuilder]：`after_ui` 安全封装与统一 JSON 响应构建。
 *
 * 本类专注平台宿主编排：安全串联 6 项原子工具、灵动岛监控与急停、锁屏抢占熔断及双计时器退场。
 */
class PhoneControlCoordinator private constructor(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val actionMutex = Mutex()
    private val auditSeq = AtomicLong(0L)
    private val actionSeqGen = AtomicLong(0L)
    private val recentTimeline = ArrayDeque<PhoneControlTimelineEntry>(MAX_TIMELINE_ITEMS)

    private val accessibilityEngine = AccessibilityControlEngine(appContext)
    private val shizukuEngine = ShizukuControlEngine(appContext)
    private val rootEngine = RootControlEngine(appContext)
    private val enginesByKind: Map<PhoneControlEngineKind, PhoneControlEngine> = mapOf(
        PhoneControlEngineKind.ACCESSIBILITY to accessibilityEngine,
        PhoneControlEngineKind.SHIZUKU to shizukuEngine,
        PhoneControlEngineKind.ROOT to rootEngine,
    )

    private val engineRouter = PhoneControlEngineRouter()
    private val stabilizer = PhoneControlStabilizer(
        nowElapsedMs = { SystemClock.elapsedRealtime() },
        sleepFn = { ms -> delay(ms) },
    )
    private val tapFeedback = TapFeedbackOverlay(appContext)

    private val _liveState = MutableStateFlow(PhoneControlLiveState())
    val liveState: StateFlow<PhoneControlLiveState> = _liveState.asStateFlow()

    @Volatile
    private var lastSnapshot: UiTreeSnapshot? = null
    @Volatile
    private var currentActionSeq: Long = 0L
    @Volatile
    private var stepCount: Int = 0
    @Volatile
    private var lastActionElapsedMs: Long = 0L
    @Volatile
    private var lastSessionActiveWallMs: Long = 0L
    @Volatile
    private var emergencyStopped: Boolean = false
    @Volatile
    private var emergencyReason: String = ""
    @Volatile
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    /** 灵动岛动作完成后的紧凑退场计时器（只读 ~1.5s，写入 ~2.5s，严格校验 actionSeq 防误清）。 */
    private var islandIdleDismissJob: Job? = null
    /** 步数计数与会话状态 5 分钟重置计时器。 */
    private var sessionResetJob: Job? = null

    private val screenLockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                onNaturalPreemption("检测到设备息屏/锁屏，已自动中止操控会话")
            }
        }
    }

    init {
        PhoneControlStore.init(appContext)
        registerScreenReceiverSafe()
    }

    /** 探测全部三个引擎的实时就绪状态并刷新路由缓存（供设置页卡片展示）。 */
    suspend fun probeEngineStatuses(forceRefresh: Boolean = true): List<PhoneControlEngineStatus> =
        engineRouter.probeAllStatuses(forceRefresh = forceRefresh) { kind ->
            enginesByKind.getValue(kind).checkStatus()
        }

    /** 清空引擎探活缓存（用户切换模式或刚从系统权限页返回时调用）。 */
    fun invalidateEngineCache() {
        engineRouter.invalidateAll()
    }

    /** 触发 Shizuku 授权弹窗。 */
    fun requestShizukuPermission(): Boolean = shizukuEngine.requestShizukuPermission()

    /**
     * 红色「急停」按钮回调（Kill Switch）：
     * 立即中止任何等待中的确认与执行，锁死当前操控会话，向云端返回 `USER_EMERGENCY_STOP`。
     */
    fun triggerEmergencyStop(reason: String = "用户点击灵动岛急停") {
        emergencyStopped = true
        emergencyReason = reason
        lastSnapshot = null
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        islandIdleDismissJob?.cancel()
        sessionResetJob?.cancel()

        val cur = _liveState.value
        _liveState.value = PhoneControlLiveState(
            active = false,
            engineKind = cur.engineKind,
            stepCount = stepCount,
            maxSteps = PhoneControlStore.currentConfig(appContext).maxStepsPerSession,
            targetAppLabel = cur.targetAppLabel,
            actionSummary = "已紧急停止",
            emergencyStopped = true,
            emergencyReason = reason,
        )
        DynamicIslandController.clearPhoneControl()
        DynamicIslandController.showAlert(
            title = "手机操控已急停",
            message = "已立即中止并锁死操控会话，可在 6B 设置页按需解除。",
            kind = IslandAlertKind.ERROR,
            accentHex = 0xFFFF453AL,
            actionLabel = null,
            sourceLabel = "安全急停",
            startExpanded = true,
            durationMs = 3_500L,
        )
        recordAudit(cur.engineKind, "", PhoneControlActionType.KEY, "触发紧急停止", PhoneControlAuditOutcome.EMERGENCY_STOP, reason)
        Log.w(TAG, "Emergency stop triggered: $reason")
    }

    /** 由用户在 6B 设置页或灵动岛快捷入口主动解除急停锁定并重置步数。 */
    fun clearEmergencyStop() {
        emergencyStopped = false
        emergencyReason = ""
        stepCount = 0
        lastSnapshot = null
        synchronized(recentTimeline) { recentTimeline.clear() }
        _liveState.value = PhoneControlLiveState()
        DynamicIslandController.clearPhoneControl()
        DynamicIslandController.clearPhoneControlTimeline()
    }

    /** 用户发出新对话消息或主动帮扫时自动清零本轮连续步数（急停锁死态除外）。 */
    fun onUserNewInstruction() {
        if (emergencyStopped) return
        if (stepCount == 0) return
        resetSessionSteps("收到用户新指令，自动清零本轮步数")
    }

    /** 手动或自动重置本轮连续写操作步数计数，立即同步至灵动岛与设置页。 */
    fun resetSessionSteps(reason: String = "用户重置本轮步数") {
        stepCount = 0
        lastSessionActiveWallMs = 0L
        val maxSteps = PhoneControlStore.currentConfig(appContext).maxStepsPerSession
        _liveState.value = _liveState.value.copy(stepCount = 0, maxSteps = maxSteps)
        DynamicIslandController.syncPhoneControlStepMeta(stepCount = 0, maxSteps = maxSteps)
        Log.i(TAG, "Phone control step counter reset: $reason")
    }

    /** 用户在灵动岛确认条点击「允许本次」或「拒绝」。 */
    fun resolvePendingConfirmation(approved: Boolean) {
        pendingConfirmation?.complete(approved)
    }

    /** 释放当前活动的 Shizuku 绑定、持久 Root Shell 与等待中的确认。 */
    fun releaseEngineConnections() {
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        islandIdleDismissJob?.cancel()
        sessionResetJob?.cancel()
        engineRouter.invalidateAll()
        shizukuEngine.unbind()
        rootEngine.releaseSession()
    }

    /** 释放非活跃资源（应用彻底销毁时调用）。 */
    fun shutdown() {
        releaseEngineConnections()
        RapidOcrOnnxEngine.release()
        runCatching { appContext.unregisterReceiver(screenLockReceiver) }
    }

    // region 7 项原子操控工具执行入口

    suspend fun executeInspect(rawOcrMode: String? = null): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)
        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (decision is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INSPECT, "读取当前界面", PhoneControlAuditOutcome.DENIED_POLICY, decision.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(decision, resolveAppLabel(decision.foregroundPackage.orEmpty()))
        }

        val ocrOverride = OcrRequestOverride.fromWire(rawOcrMode)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val seq = beginAction(PhoneControlActionPhase.READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在读取界面结构")
        val (result, usedHybridA11y) = captureSnapshotSmart(engine, screenW, screenH, fg)
        return@withLock result.fold(
            onSuccess = { rawSnapshot ->
                val postDecision = PhoneControlPolicy.evaluateAction(
                    config = config,
                    toolId = "nexus.ui_inspect",
                    actionType = PhoneControlActionType.INSPECT,
                    foregroundPackage = rawSnapshot.packageName,
                    foregroundActivity = rawSnapshot.activityName,
                    deviceLocked = isDeviceLockedOrScreenOff(),
                    emergencyStopped = emergencyStopped,
                    stepCount = stepCount,
                )
                if (postDecision is PhoneControlDecision.Deny) {
                    lastSnapshot = null
                    finishAction(seq, PhoneControlActionPhase.READING, engine.kind, config, appLabel, rawSnapshot.packageName, "读取被安全门禁拦截", isWriteAction = false, succeeded = false)
                    recordAudit(engine.kind, rawSnapshot.packageName, PhoneControlActionType.INSPECT, "读取当前界面", PhoneControlAuditOutcome.DENIED_POLICY, postDecision.message)
                    return@fold PhoneControlResponseBuilder.buildDenyPayload(postDecision, resolveAppLabel(postDecision.foregroundPackage.orEmpty()))
                }

                val resolvedLabel = resolveAppLabel(rawSnapshot.packageName)
                val (snapshot, ocrNote) = enrichSnapshotWithOcrIfNeeded(
                    snapshot = rawSnapshot,
                    config = config,
                    engine = engine,
                    screenW = screenW,
                    screenH = screenH,
                    requestOverride = ocrOverride,
                    onOcrStarting = {
                        updateActiveActionPhase(
                            seq = seq,
                            phase = PhoneControlActionPhase.OCR_SCANNING,
                            engineKind = engine.kind,
                            config = config,
                            appLabel = resolvedLabel,
                            pkgName = rawSnapshot.packageName,
                            summary = "正在本地离线 OCR 补盲扫描",
                        )
                    },
                )
                lastSnapshot = snapshot
                val donePhase = if (snapshot.ocrApplied) PhoneControlActionPhase.OCR_SCANNING else PhoneControlActionPhase.READING
                val doneSummary = if (snapshot.ocrApplied) {
                    "已融合 ${snapshot.elements.size} 项（OCR +${snapshot.ocrAddedCount}）"
                } else {
                    "已读取 ${snapshot.elements.size} 个界面元素"
                }
                finishAction(seq, donePhase, engine.kind, config, resolvedLabel, snapshot.packageName, doneSummary, isWriteAction = false, succeeded = true)
                val auditDetail = if (snapshot.ocrApplied) "白名单放行·OCR 补盲 +${snapshot.ocrAddedCount}" else "白名单放行"
                recordAudit(engine.kind, snapshot.packageName, PhoneControlActionType.INSPECT, "读取界面（${snapshot.elements.size} 项）", PhoneControlAuditOutcome.ALLOWED, auditDetail)
                snapshot.toCompactJson(appLabel = resolvedLabel).apply {
                    if (usedHybridA11y) put("read_accel", "accessibility")
                    if (!ocrNote.isNullOrBlank()) put("ocr_hint", ocrNote)
                }
            },
            onFailure = { err ->
                engineRouter.invalidate(engine.kind)
                val msg = err.message ?: "控件树采集失败"
                finishAction(seq, PhoneControlActionPhase.READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "界面读取失败", isWriteAction = false, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INSPECT, "读取当前界面", PhoneControlAuditOutcome.FAILED, msg)
                PhoneControlResponseBuilder.buildErrorPayload("inspect_failed", msg)
            },
        )
    }

    suspend fun executeTap(
        ref: Int?,
        targetText: String?,
        targetId: String?,
        rawX: Double?,
        rawY: Double?,
        returnUi: Boolean = true,
    ): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        // 先执行前置基础安全门禁（总开关/急停/锁屏/硬黑名单/白名单），急停后绝不先抓屏。
        val preGate = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (preGate is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击（前置拦截）", PhoneControlAuditOutcome.DENIED_POLICY, preGate.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(preGate, resolveAppLabel(preGate.foregroundPackage.orEmpty()))
        }

        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val earlySeq = if (ref == null && (!targetText.isNullOrBlank() || !targetId.isNullOrBlank())) {
            beginAction(PhoneControlActionPhase.READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在定位点击目标")
        } else {
            0L
        }
        val activeSnapshot = ensureFreshSnapshotForLookup(
            config = config,
            engine = engine,
            fg = fg,
            screenW = screenW,
            screenH = screenH,
            needLookup = ref == null && (!targetText.isNullOrBlank() || !targetId.isNullOrBlank()),
        )
        val matchedNode = PhoneControlUiTreeParser.findTargetElement(activeSnapshot, ref, targetText, targetId)
        if (ref != null && matchedNode == null) {
            return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                "stale_or_invalid_ref",
                "未找到编号 ref=$ref 对应的控件（页面可能已变化），请先重新调用 nexus.ui_inspect 获取最新界面。",
            )
        }
        val coords = matchedNode?.let { it.bounds.centerX to it.bounds.centerY }
            ?: PhoneControlPolicy.resolvePoint(rawX, rawY, screenW, screenH)
            ?: run {
                if (earlySeq > 0L) {
                    finishAction(earlySeq, PhoneControlActionPhase.READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "未定位到点击目标", isWriteAction = false, succeeded = false)
                }
                return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                    "target_not_found",
                    "未能定位点击目标，请提供有效的 ref、text、resource_id 或 x/y 坐标。",
                )
            }

        val label = matchedNode?.displayLabel ?: targetText?.trim().orEmpty().ifBlank { "(${coords.first}, ${coords.second})" }
        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_tap",
            actionType = PhoneControlActionType.TAP,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
            targetLabel = label,
            targetNode = matchedNode,
        )
        enforceDecision(decision, engine, config, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」")?.let { return@withLock it }

        enforceStepThrottle(config)
        val seq = beginAction(PhoneControlActionPhase.TAPPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在点击「$label」")
        if (config.tapFeedbackEnabled) {
            tapFeedback.showTapRipple(coords.first, coords.second)
        }

        val result = engine.tap(coords.first, coords.second, matchedNode)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                // 落手成功瞬间立即推进灵动岛状态，不再死等 1 秒的页面稳定与 OCR 扫屏才变字。
                if (returnUi) {
                    updateActiveActionPhase(seq, PhoneControlActionPhase.AFTER_UI_READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已点击「$label」· 读新页")
                }
                awaitUiSettledAfterWrite()
                val afterUi = captureAfterUiSafely(
                    config = config,
                    engine = engine,
                    screenW = screenW,
                    screenH = screenH,
                    returnUi = returnUi,
                    onOcrStarting = {
                        updateActiveActionPhase(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已点击「$label」· 扫屏")
                    },
                )
                val finalLabel = (afterUi as? AfterUiAttachment.Attached)?.appLabel ?: appLabel
                val finalPkg = (afterUi as? AfterUiAttachment.Attached)?.snapshot?.packageName ?: fg?.packageName.orEmpty()
                finishAction(seq, PhoneControlActionPhase.TAPPING, engine.kind, config, finalLabel, finalPkg, "已点击「$label」", isWriteAction = true, succeeded = true)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」", PhoneControlAuditOutcome.ALLOWED, formatAfterUiAuditNote("已执行", afterUi))
                PhoneControlResponseBuilder.buildWriteActionOk(
                    engine = engine.kind,
                    action = "tap",
                    stepCount = stepCount,
                    maxSteps = config.maxStepsPerSession,
                    extraFields = {
                        put("target", label)
                        put("x", coords.first)
                        put("y", coords.second)
                    },
                    afterUi = afterUi,
                )
            },
            onFailure = { err ->
                engineRouter.invalidate(engine.kind)
                val msg = err.message ?: "点击执行失败"
                finishAction(seq, PhoneControlActionPhase.TAPPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "点击「$label」失败", isWriteAction = true, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」", PhoneControlAuditOutcome.FAILED, msg)
                PhoneControlResponseBuilder.buildErrorPayload("tap_failed", msg)
            },
        )
    }

    suspend fun executeSwipe(
        direction: String?,
        startX: Double?,
        startY: Double?,
        endX: Double?,
        endY: Double?,
        durationMs: Int?,
        returnUi: Boolean = true,
    ): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        val dirClean = direction?.trim().orEmpty()
        val points = if (dirClean.isNotEmpty()) {
            PhoneControlPolicy.resolveDirectionSwipe(dirClean, screenW, screenH)
        } else {
            val p1 = PhoneControlPolicy.resolvePoint(startX, startY, screenW, screenH)
            val p2 = PhoneControlPolicy.resolvePoint(endX, endY, screenW, screenH)
            if (p1 != null && p2 != null) intArrayOf(p1.first, p1.second, p2.first, p2.second) else null
        } ?: return@withLock PhoneControlResponseBuilder.buildErrorPayload("invalid_swipe", "请提供 direction（up/down/left/right）或完整的起止坐标。")

        val safeDur = PhoneControlPolicy.clampSwipeDurationMs(durationMs)
        val dirLabel = when (dirClean.lowercase()) {
            "up" -> "向上滑"
            "down" -> "向下滑"
            "left" -> "向左滑"
            "right" -> "向右滑"
            else -> "自定义滑动"
        }
        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_swipe",
            actionType = PhoneControlActionType.SWIPE,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
            targetLabel = dirLabel,
        )
        enforceDecision(decision, engine, config, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）")?.let { return@withLock it }

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val seq = beginAction(PhoneControlActionPhase.SWIPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在$dirLabel")
        if (config.tapFeedbackEnabled) {
            tapFeedback.showSwipeTrail(points[0], points[1], points[2], points[3], safeDur)
        }

        val result = engine.swipe(points[0], points[1], points[2], points[3], safeDur)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                if (returnUi) {
                    updateActiveActionPhase(seq, PhoneControlActionPhase.AFTER_UI_READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已完成$dirLabel · 读新页")
                }
                awaitUiSettledAfterWrite()
                val afterUi = captureAfterUiSafely(
                    config = config,
                    engine = engine,
                    screenW = screenW,
                    screenH = screenH,
                    returnUi = returnUi,
                    onOcrStarting = {
                        updateActiveActionPhase(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已完成$dirLabel · 扫屏")
                    },
                )
                val finalLabel = (afterUi as? AfterUiAttachment.Attached)?.appLabel ?: appLabel
                val finalPkg = (afterUi as? AfterUiAttachment.Attached)?.snapshot?.packageName ?: fg?.packageName.orEmpty()
                finishAction(seq, PhoneControlActionPhase.SWIPING, engine.kind, config, finalLabel, finalPkg, "已完成$dirLabel", isWriteAction = true, succeeded = true)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）", PhoneControlAuditOutcome.ALLOWED, formatAfterUiAuditNote("已执行", afterUi))
                PhoneControlResponseBuilder.buildWriteActionOk(
                    engine = engine.kind,
                    action = "swipe",
                    stepCount = stepCount,
                    maxSteps = config.maxStepsPerSession,
                    extraFields = {
                        put("direction", dirLabel)
                        put("duration_ms", safeDur)
                    },
                    afterUi = afterUi,
                )
            },
            onFailure = { err ->
                engineRouter.invalidate(engine.kind)
                val msg = err.message ?: "滑动执行失败"
                finishAction(seq, PhoneControlActionPhase.SWIPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "滑动失败", isWriteAction = true, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）", PhoneControlAuditOutcome.FAILED, msg)
                PhoneControlResponseBuilder.buildErrorPayload("swipe_failed", msg)
            },
        )
    }

    suspend fun executeInput(
        rawText: String,
        ref: Int?,
        targetText: String?,
        targetId: String?,
        clearFirst: Boolean = false,
        submit: Boolean = false,
        returnUi: Boolean = true,
    ): JSONObject = actionMutex.withLock {
        val text = PhoneControlPolicy.sanitizeInputText(rawText)
        if (text.isEmpty()) {
            return@withLock PhoneControlResponseBuilder.buildErrorPayload("empty_text", "输入文本不能为空。")
        }
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        // 先执行前置安全门禁（总开关/急停/锁屏/黑名单/白名单），急停后绝不先抓屏。
        val preGate = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (preGate is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, "输入（前置拦截）", PhoneControlAuditOutcome.DENIED_POLICY, preGate.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(preGate, resolveAppLabel(preGate.foregroundPackage.orEmpty()))
        }

        val explicitTargetRequested = ref != null || !targetText.isNullOrBlank() || !targetId.isNullOrBlank()
        val activeSnapshot = ensureFreshSnapshotForLookup(
            config = config,
            engine = engine,
            fg = fg,
            screenW = screenW,
            screenH = screenH,
            needLookup = true,
        )
        var matchedNode = PhoneControlUiTreeParser.findTargetElement(activeSnapshot, ref, targetText, targetId)
        if (ref != null && matchedNode == null) {
            return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                "stale_or_invalid_ref",
                "未找到编号 ref=$ref 对应的输入框，请先重新调用 nexus.ui_inspect。",
            )
        }
        // 严禁在指定 target_text/resource_id 失配（含命中密码/验证码框被过滤）时降级为 null 盲写！
        if (explicitTargetRequested && matchedNode == null) {
            return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                "target_not_found",
                "未能定位到允许输入的非敏感目标输入框（若为密码或验证码框已被硬拦截），请重新读取界面并指定准确的 ref。",
            )
        }
        // 省略目标参数时，仅当当前页面没有敏感输入框且恰好存在唯一安全的非密码可编辑框时自动锁定，杜绝盲写密码框。
        if (!explicitTargetRequested) {
            val snap = activeSnapshot
            val hasSensitiveField = snap?.elements?.any { it.password || it.sensitiveMasked } == true
            val safeEditables = snap?.elements?.filter { it.editable && !it.password && !it.sensitiveMasked }.orEmpty()
            if (hasSensitiveField || safeEditables.size != 1) {
                return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                    "target_required",
                    "当前页面无法唯一确定安全的非敏感输入框，请传入明确的 ref、target_text 或 resource_id 后再输入。",
                )
            }
            matchedNode = safeEditables.first()
        }
        val label = matchedNode?.displayLabel ?: targetText?.trim().orEmpty().ifBlank { "当前输入框" }
        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_input",
            actionType = PhoneControlActionType.INPUT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
            targetLabel = label,
            targetNode = matchedNode,
            inputTextPreview = text,
            submitAfterInput = submit,
        )
        val summary = PhoneControlPolicy.buildActionSummary(PhoneControlActionType.INPUT, label, text, submit)
        enforceDecision(decision, engine, config, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary)?.let { return@withLock it }

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val seq = beginAction(PhoneControlActionPhase.TYPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), summary)
        if (config.tapFeedbackEnabled && matchedNode != null) {
            tapFeedback.showTapRipple(matchedNode.bounds.centerX, matchedNode.bounds.centerY)
        }

        val result = engine.inputText(text, matchedNode, clearFirst = clearFirst, submit = submit)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = { actuallySubmitted ->
                stepCount++
                val doneText = if (actuallySubmitted) "已输入 ${text.length} 字并提交" else "已输入 ${text.length} 字"
                if (returnUi) {
                    updateActiveActionPhase(seq, PhoneControlActionPhase.AFTER_UI_READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "$doneText · 读新页")
                }
                awaitUiSettledAfterWrite()
                val afterUi = captureAfterUiSafely(
                    config = config,
                    engine = engine,
                    screenW = screenW,
                    screenH = screenH,
                    returnUi = returnUi,
                    onOcrStarting = {
                        updateActiveActionPhase(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "$doneText · 扫屏")
                    },
                )
                val finalLabel = (afterUi as? AfterUiAttachment.Attached)?.appLabel ?: appLabel
                val finalPkg = (afterUi as? AfterUiAttachment.Attached)?.snapshot?.packageName ?: fg?.packageName.orEmpty()
                finishAction(seq, PhoneControlActionPhase.TYPING, engine.kind, config, finalLabel, finalPkg, doneText, isWriteAction = true, succeeded = true)
                // 审计日志仅记字数与脱敏目标，绝不落盘输入原文。
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary, PhoneControlAuditOutcome.ALLOWED, formatAfterUiAuditNote("已执行（原文已脱敏）", afterUi))
                PhoneControlResponseBuilder.buildWriteActionOk(
                    engine = engine.kind,
                    action = "input",
                    stepCount = stepCount,
                    maxSteps = config.maxStepsPerSession,
                    extraFields = {
                        put("length", text.length)
                        if (clearFirst) put("cleared_first", true)
                        if (submit) put("submitted", actuallySubmitted)
                    },
                    afterUi = afterUi,
                )
            },
            onFailure = { err ->
                engineRouter.invalidate(engine.kind)
                val msg = err.message ?: "输入文本失败"
                finishAction(seq, PhoneControlActionPhase.TYPING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "文本输入失败", isWriteAction = true, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary, PhoneControlAuditOutcome.FAILED, msg)
                PhoneControlResponseBuilder.buildErrorPayload("input_failed", msg)
            },
        )
    }

    suspend fun executeKey(
        rawKey: String,
        returnUi: Boolean = true,
    ): JSONObject = actionMutex.withLock {
        val safeKey = PhoneControlSafeKey.fromWire(rawKey)
            ?: return@withLock PhoneControlResponseBuilder.buildErrorPayload("invalid_key", "仅支持安全导航键：back、home、recents。")
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_key",
            actionType = PhoneControlActionType.KEY,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
            targetLabel = safeKey.label,
        )
        enforceDecision(decision, engine, config, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」")?.let { return@withLock it }

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val seq = beginAction(PhoneControlActionPhase.KEYING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在执行「${safeKey.label}」")
        val result = engine.pressKey(safeKey)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                if (returnUi) {
                    updateActiveActionPhase(seq, PhoneControlActionPhase.AFTER_UI_READING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已执行「${safeKey.label}」· 读新页")
                }
                awaitUiSettledAfterWrite()
                val afterUi = captureAfterUiSafely(
                    config = config,
                    engine = engine,
                    screenW = screenW,
                    screenH = screenH,
                    returnUi = returnUi,
                    onOcrStarting = {
                        updateActiveActionPhase(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "已执行「${safeKey.label}」· 扫屏")
                    },
                )
                val finalLabel = (afterUi as? AfterUiAttachment.Attached)?.appLabel ?: appLabel
                val finalPkg = (afterUi as? AfterUiAttachment.Attached)?.snapshot?.packageName ?: fg?.packageName.orEmpty()
                finishAction(seq, PhoneControlActionPhase.KEYING, engine.kind, config, finalLabel, finalPkg, "已执行「${safeKey.label}」", isWriteAction = true, succeeded = true)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」", PhoneControlAuditOutcome.ALLOWED, formatAfterUiAuditNote("已执行", afterUi))
                PhoneControlResponseBuilder.buildWriteActionOk(
                    engine = engine.kind,
                    action = "key",
                    stepCount = stepCount,
                    maxSteps = config.maxStepsPerSession,
                    extraFields = { put("key", safeKey.wireValue) },
                    afterUi = afterUi,
                )
            },
            onFailure = { err ->
                engineRouter.invalidate(engine.kind)
                val msg = err.message ?: "系统导航键执行失败"
                finishAction(seq, PhoneControlActionPhase.KEYING, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "导航键执行失败", isWriteAction = true, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」", PhoneControlAuditOutcome.FAILED, msg)
                PhoneControlResponseBuilder.buildErrorPayload("key_failed", msg)
            },
        )
    }

    /**
     * 受控连续动作执行入口（最多 5 步，仅限 tap / swipe / key / wait）：
     * - 每一步执行前独立重验开关、急停、锁屏、前台白名单与硬黑名单；
     * - 任意一步命中人工确认策略（RequireConfirmation）、切离白名单或目标缺失时立刻原地熔断暂停，
     *   绝不静默跳过确认或盲目继续执行后续动作；
     * - 序列收尾统一附带一次最新 `after_ui`（含 `visible_text_summary` 与新 `ref`）。
     */
    suspend fun executeSequence(
        rawSteps: Any?,
        returnUi: Boolean = true,
    ): JSONObject = actionMutex.withLock {
        val steps = PhoneControlSequencePolicy.parseSteps(rawSteps).getOrElse { err ->
            return@withLock PhoneControlResponseBuilder.buildErrorPayload(
                "invalid_sequence",
                err.message ?: "连续动作参数无效。",
            )
        }
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val initialFg = resolveForegroundContext(engine)

        val initialGate = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = PhoneControlSequencePolicy.TOOL_ID,
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = initialFg?.packageName.orEmpty(),
            foregroundActivity = initialFg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (initialGate is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, initialFg?.packageName.orEmpty(), PhoneControlActionType.SEQUENCE, "连续动作（前置拦截）", PhoneControlAuditOutcome.DENIED_POLICY, initialGate.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(initialGate, resolveAppLabel(initialGate.foregroundPackage.orEmpty()))
        }

        val outcomes = ArrayList<SequenceStepOutcome>(steps.size)
        val summaryParts = ArrayList<String>(steps.size)
        var stoppedAtStep: Int? = null
        var stopReason: String? = null
        var stopMessage: String? = null
        var stoppedByPolicyDeny = false
        var executedWriteCount = 0
        var lastPkg = initialFg?.packageName.orEmpty()

        for ((idx, step) in steps.withIndex()) {
            val stepNo = idx + 1
            val stepConfig = PhoneControlStore.currentConfig(appContext)
            val stepFg = resolveForegroundContext(engine)
            val stepPkg = stepFg?.packageName.orEmpty()
            val stepAct = stepFg?.activityName.orEmpty()
            if (stepPkg.isNotBlank()) lastPkg = stepPkg

            val stepGate = PhoneControlPolicy.evaluateAction(
                config = stepConfig,
                toolId = PhoneControlSequencePolicy.TOOL_ID,
                actionType = PhoneControlActionType.INSPECT,
                foregroundPackage = stepPkg,
                foregroundActivity = stepAct,
                deviceLocked = isDeviceLockedOrScreenOff(),
                emergencyStopped = emergencyStopped,
                stepCount = stepCount,
            )
            if (stepGate is PhoneControlDecision.Deny) {
                stoppedAtStep = stepNo
                stopReason = stepGate.errorCode
                stopMessage = stepGate.message
                stoppedByPolicyDeny = true
                outcomes.add(SequenceStepOutcome(stepNo, step.wireAction, "安全门禁拦截", "blocked", stepGate.message))
                break
            }

            val stepAppLabel = resolveAppLabel(stepPkg)
            when (step) {
                is PhoneControlSequenceStep.Wait -> {
                    beginAction(PhoneControlActionPhase.SEQUENCE, engine.kind, stepConfig, stepAppLabel, stepPkg, "连招 $stepNo/${steps.size}：等待")
                    var remaining = step.delayMs
                    var interrupted = false
                    while (remaining > 0L) {
                        if (emergencyStopped || isDeviceLockedOrScreenOff()) {
                            interrupted = true
                            break
                        }
                        val chunk = minOf(remaining, 100L)
                        delay(chunk)
                        remaining -= chunk
                    }
                    if (interrupted) {
                        stoppedAtStep = stepNo
                        stopReason = if (emergencyStopped) "USER_EMERGENCY_STOP" else "DEVICE_LOCKED"
                        stopMessage = if (emergencyStopped) "用户已点击急停，连续动作已终止。" else "屏幕已锁定，连续动作已终止。"
                        stoppedByPolicyDeny = true
                        outcomes.add(SequenceStepOutcome(stepNo, "wait", "等待 ${step.delayMs}ms", "blocked", stopMessage))
                        break
                    }
                    summaryParts.add("等待${step.delayMs}ms")
                    outcomes.add(SequenceStepOutcome(stepNo, "wait", "等待 ${step.delayMs}ms", "ok"))
                }

                is PhoneControlSequenceStep.Tap -> {
                    val activeSnapshot = ensureFreshSnapshotForLookup(
                        config = stepConfig,
                        engine = engine,
                        fg = stepFg,
                        screenW = screenW,
                        screenH = screenH,
                        needLookup = step.needsUiLookup,
                    )
                    val matchedNode = PhoneControlUiTreeParser.findTargetElement(activeSnapshot, step.ref, step.text, step.resourceId)
                    if (step.ref != null && matchedNode == null) {
                        stoppedAtStep = stepNo
                        stopReason = "stale_or_invalid_ref"
                        stopMessage = "第 $stepNo 步未找到 ref=${step.ref} 对应控件，序列已安全停止。"
                        outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击 ref=${step.ref}", "error", stopMessage))
                        break
                    }
                    val coords = matchedNode?.let { it.bounds.centerX to it.bounds.centerY }
                        ?: PhoneControlPolicy.resolvePoint(step.x, step.y, screenW, screenH)
                    if (coords == null) {
                        val hintTarget = step.text ?: step.resourceId ?: "未知目标"
                        stoppedAtStep = stepNo
                        stopReason = "target_not_found"
                        stopMessage = "第 $stepNo 步未能定位点击目标「$hintTarget」，序列已安全停止。"
                        outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击「$hintTarget」", "error", stopMessage))
                        break
                    }
                    val label = matchedNode?.displayLabel ?: step.text?.trim().orEmpty().ifBlank { "(${coords.first}, ${coords.second})" }
                    val decision = PhoneControlPolicy.evaluateAction(
                        config = stepConfig,
                        toolId = "nexus.ui_tap",
                        actionType = PhoneControlActionType.TAP,
                        foregroundPackage = stepPkg,
                        foregroundActivity = stepAct,
                        deviceLocked = isDeviceLockedOrScreenOff(),
                        emergencyStopped = emergencyStopped,
                        stepCount = stepCount,
                        targetLabel = label,
                        targetNode = matchedNode,
                    )
                    when (decision) {
                        is PhoneControlDecision.Deny -> {
                            stoppedAtStep = stepNo
                            stopReason = decision.errorCode
                            stopMessage = decision.message
                            stoppedByPolicyDeny = true
                            outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击「$label」", "blocked", decision.message))
                            break
                        }
                        is PhoneControlDecision.RequireConfirmation -> {
                            stoppedAtStep = stepNo
                            stopReason = "confirmation_required"
                            stopMessage = "第 $stepNo 步点击「$label」命中确认策略（${decision.riskLabel}），连续动作已在此步前暂停；请改用单步 nexus.ui_tap 发起人工确认。"
                            outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击「$label」", "blocked", stopMessage))
                            break
                        }
                        PhoneControlDecision.Allow -> Unit
                    }

                    enforceStepThrottle(stepConfig)
                    val tapSeq = beginAction(PhoneControlActionPhase.TAPPING, engine.kind, stepConfig, stepAppLabel, stepPkg, "连招 $stepNo/${steps.size}：点击「$label」")
                    if (stepConfig.tapFeedbackEnabled) {
                        tapFeedback.showTapRipple(coords.first, coords.second)
                    }
                    val res = engine.tap(coords.first, coords.second, matchedNode)
                    lastSnapshot = null
                    if (res.isFailure) {
                        engineRouter.invalidate(engine.kind)
                        stoppedAtStep = stepNo
                        stopReason = "tap_failed"
                        stopMessage = res.exceptionOrNull()?.message ?: "点击执行失败"
                        markTimelineEntry(tapSeq, "连招第 $stepNo 步点击失败", PhoneControlActionPhase.TAPPING, completed = false, failed = true)
                        outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击「$label」", "error", stopMessage))
                        break
                    }
                    stepCount++
                    executedWriteCount++
                    markTimelineEntry(tapSeq, "已点击「$label」", PhoneControlActionPhase.TAPPING, completed = true, failed = false)
                    summaryParts.add("点击「$label」")
                    outcomes.add(SequenceStepOutcome(stepNo, "tap", "点击「$label」", "ok", "(${coords.first}, ${coords.second})"))
                    if (idx < steps.lastIndex) awaitUiSettledAfterWrite()
                }

                is PhoneControlSequenceStep.Swipe -> {
                    val dirClean = step.direction?.trim().orEmpty()
                    val points = if (dirClean.isNotEmpty()) {
                        PhoneControlPolicy.resolveDirectionSwipe(dirClean, screenW, screenH)
                    } else {
                        val p1 = PhoneControlPolicy.resolvePoint(step.startX, step.startY, screenW, screenH)
                        val p2 = PhoneControlPolicy.resolvePoint(step.endX, step.endY, screenW, screenH)
                        if (p1 != null && p2 != null) intArrayOf(p1.first, p1.second, p2.first, p2.second) else null
                    }
                    if (points == null) {
                        stoppedAtStep = stepNo
                        stopReason = "invalid_swipe"
                        stopMessage = "第 $stepNo 步滑动参数无效，序列已停止。"
                        outcomes.add(SequenceStepOutcome(stepNo, "swipe", "滑动", "error", stopMessage))
                        break
                    }
                    val safeDur = PhoneControlPolicy.clampSwipeDurationMs(step.durationMs)
                    val dirLabel = when (dirClean.lowercase()) {
                        "up" -> "向上滑"
                        "down" -> "向下滑"
                        "left" -> "向左滑"
                        "right" -> "向右滑"
                        else -> "自定义滑动"
                    }
                    val decision = PhoneControlPolicy.evaluateAction(
                        config = stepConfig,
                        toolId = "nexus.ui_swipe",
                        actionType = PhoneControlActionType.SWIPE,
                        foregroundPackage = stepPkg,
                        foregroundActivity = stepAct,
                        deviceLocked = isDeviceLockedOrScreenOff(),
                        emergencyStopped = emergencyStopped,
                        stepCount = stepCount,
                        targetLabel = dirLabel,
                    )
                    when (decision) {
                        is PhoneControlDecision.Deny -> {
                            stoppedAtStep = stepNo
                            stopReason = decision.errorCode
                            stopMessage = decision.message
                            stoppedByPolicyDeny = true
                            outcomes.add(SequenceStepOutcome(stepNo, "swipe", "滑动（$dirLabel）", "blocked", decision.message))
                            break
                        }
                        is PhoneControlDecision.RequireConfirmation -> {
                            stoppedAtStep = stepNo
                            stopReason = "confirmation_required"
                            stopMessage = "第 $stepNo 步滑动（$dirLabel）命中确认策略，连续动作已暂停；请改用单步 nexus.ui_swipe。"
                            outcomes.add(SequenceStepOutcome(stepNo, "swipe", "滑动（$dirLabel）", "blocked", stopMessage))
                            break
                        }
                        PhoneControlDecision.Allow -> Unit
                    }

                    enforceStepThrottle(stepConfig)
                    val swipeSeq = beginAction(PhoneControlActionPhase.SWIPING, engine.kind, stepConfig, stepAppLabel, stepPkg, "连招 $stepNo/${steps.size}：$dirLabel")
                    if (stepConfig.tapFeedbackEnabled) {
                        tapFeedback.showSwipeTrail(points[0], points[1], points[2], points[3], safeDur)
                    }
                    val res = engine.swipe(points[0], points[1], points[2], points[3], safeDur)
                    lastSnapshot = null
                    if (res.isFailure) {
                        engineRouter.invalidate(engine.kind)
                        stoppedAtStep = stepNo
                        stopReason = "swipe_failed"
                        stopMessage = res.exceptionOrNull()?.message ?: "滑动执行失败"
                        markTimelineEntry(swipeSeq, "连招第 $stepNo 步滑动失败", PhoneControlActionPhase.SWIPING, completed = false, failed = true)
                        outcomes.add(SequenceStepOutcome(stepNo, "swipe", "滑动（$dirLabel）", "error", stopMessage))
                        break
                    }
                    stepCount++
                    executedWriteCount++
                    markTimelineEntry(swipeSeq, "已完成$dirLabel", PhoneControlActionPhase.SWIPING, completed = true, failed = false)
                    summaryParts.add(dirLabel)
                    outcomes.add(SequenceStepOutcome(stepNo, "swipe", "滑动（$dirLabel）", "ok"))
                    if (idx < steps.lastIndex) awaitUiSettledAfterWrite()
                }

                is PhoneControlSequenceStep.Key -> {
                    val safeKey = step.key
                    val decision = PhoneControlPolicy.evaluateAction(
                        config = stepConfig,
                        toolId = "nexus.ui_key",
                        actionType = PhoneControlActionType.KEY,
                        foregroundPackage = stepPkg,
                        foregroundActivity = stepAct,
                        deviceLocked = isDeviceLockedOrScreenOff(),
                        emergencyStopped = emergencyStopped,
                        stepCount = stepCount,
                        targetLabel = safeKey.label,
                    )
                    when (decision) {
                        is PhoneControlDecision.Deny -> {
                            stoppedAtStep = stepNo
                            stopReason = decision.errorCode
                            stopMessage = decision.message
                            stoppedByPolicyDeny = true
                            outcomes.add(SequenceStepOutcome(stepNo, "key", "导航键「${safeKey.label}」", "blocked", decision.message))
                            break
                        }
                        is PhoneControlDecision.RequireConfirmation -> {
                            stoppedAtStep = stepNo
                            stopReason = "confirmation_required"
                            stopMessage = "第 $stepNo 步导航键「${safeKey.label}」命中确认策略，连续动作已暂停；请改用单步 nexus.ui_key。"
                            outcomes.add(SequenceStepOutcome(stepNo, "key", "导航键「${safeKey.label}」", "blocked", stopMessage))
                            break
                        }
                        PhoneControlDecision.Allow -> Unit
                    }

                    enforceStepThrottle(stepConfig)
                    val keySeq = beginAction(PhoneControlActionPhase.KEYING, engine.kind, stepConfig, stepAppLabel, stepPkg, "连招 $stepNo/${steps.size}：${safeKey.label}")
                    val res = engine.pressKey(safeKey)
                    lastSnapshot = null
                    if (res.isFailure) {
                        engineRouter.invalidate(engine.kind)
                        stoppedAtStep = stepNo
                        stopReason = "key_failed"
                        stopMessage = res.exceptionOrNull()?.message ?: "系统导航键执行失败"
                        markTimelineEntry(keySeq, "连招第 $stepNo 步按键失败", PhoneControlActionPhase.KEYING, completed = false, failed = true)
                        outcomes.add(SequenceStepOutcome(stepNo, "key", "导航键「${safeKey.label}」", "error", stopMessage))
                        break
                    }
                    stepCount++
                    executedWriteCount++
                    markTimelineEntry(keySeq, "已执行「${safeKey.label}」", PhoneControlActionPhase.KEYING, completed = true, failed = false)
                    summaryParts.add(safeKey.label)
                    outcomes.add(SequenceStepOutcome(stepNo, "key", "导航键「${safeKey.label}」", "ok"))
                    if (idx < steps.lastIndex) awaitUiSettledAfterWrite()
                }
            }
        }

        if (executedWriteCount > 0 && !stoppedByPolicyDeny) {
            awaitUiSettledAfterWrite()
        }
        val latestConfig = PhoneControlStore.currentConfig(appContext)
        val seqAfter = currentActionSeq
        if (returnUi && !stoppedByPolicyDeny && executedWriteCount > 0 && seqAfter > 0L) {
            updateActiveActionPhase(seqAfter, PhoneControlActionPhase.AFTER_UI_READING, engine.kind, latestConfig, resolveAppLabel(lastPkg), lastPkg, "连招完成 · 读新页")
        }
        val afterUi: AfterUiAttachment = when {
            !returnUi -> AfterUiAttachment.Skipped
            stoppedByPolicyDeny -> AfterUiAttachment.BlockedByPolicy(
                errorCode = stopReason ?: "POLICY_DENIED",
                reason = stopMessage ?: "连续动作触发安全拦截",
                foregroundPackage = lastPkg.ifBlank { null },
            )
            else -> captureAfterUiSafely(
                config = latestConfig,
                engine = engine,
                screenW = screenW,
                screenH = screenH,
                returnUi = true,
                onOcrStarting = {
                    if (seqAfter > 0L) {
                        updateActiveActionPhase(seqAfter, PhoneControlActionPhase.OCR_SCANNING, engine.kind, latestConfig, resolveAppLabel(lastPkg), lastPkg, "连招完成 · 扫屏")
                    }
                },
            )
        }

        val completedSteps = outcomes.count { it.status == "ok" }
        val actionTrail = summaryParts.joinToString("→").ifBlank { "无已执行步骤" }
        val finalLabel = (afterUi as? AfterUiAttachment.Attached)?.appLabel ?: resolveAppLabel(lastPkg)
        val finalPkg = (afterUi as? AfterUiAttachment.Attached)?.snapshot?.packageName ?: lastPkg
        val seqEnd = currentActionSeq.takeIf { it > 0L } ?: actionSeqGen.incrementAndGet()
        if (!stoppedByPolicyDeny && completedSteps > 0) {
            finishAction(seqEnd, PhoneControlActionPhase.SEQUENCE, engine.kind, latestConfig, finalLabel, finalPkg, "已完成连招 $completedSteps/${steps.size}", isWriteAction = true, succeeded = stoppedAtStep == null)
        } else if (currentActionSeq > 0L) {
            finishAction(seqEnd, PhoneControlActionPhase.SEQUENCE, engine.kind, latestConfig, finalLabel, finalPkg, "连招已中止（第 ${stoppedAtStep ?: 1} 步）", isWriteAction = true, succeeded = false)
        }
        val auditOutcome = when {
            stoppedAtStep == null -> PhoneControlAuditOutcome.ALLOWED
            stoppedByPolicyDeny || stopReason == "confirmation_required" -> PhoneControlAuditOutcome.DENIED_POLICY
            completedSteps > 0 -> PhoneControlAuditOutcome.ALLOWED
            else -> PhoneControlAuditOutcome.FAILED
        }
        val baseNote = if (stoppedAtStep == null) {
            "连续执行 $completedSteps/${steps.size} 步"
        } else {
            "完成 $completedSteps/${steps.size} 步，第 $stoppedAtStep 步停止（${stopReason ?: "interrupted"}）"
        }
        recordAudit(
            engine.kind,
            lastPkg,
            PhoneControlActionType.SEQUENCE,
            "连续动作（$actionTrail）",
            auditOutcome,
            formatAfterUiAuditNote(baseNote, afterUi),
        )

        return@withLock PhoneControlSequencePolicy.buildSequencePayload(
            engine = engine.kind,
            totalSteps = steps.size,
            outcomes = outcomes,
            sessionStepCount = stepCount,
            maxStepsPerSession = latestConfig.maxStepsPerSession,
            stoppedAtStep = stoppedAtStep,
            stopReason = stopReason,
            stopMessage = stopMessage,
            afterUi = afterUi,
        )
    }

    suspend fun executeScreenshot(
        includeSom: Boolean?,
        includeGrid: Boolean? = null,
        rawRegion: String? = null,
        rawCrop: Any? = null,
        explicitCompact: Boolean? = null,
    ): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock PhoneControlResponseBuilder.buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val regionResolution = PhoneControlScreenshotPolicy.resolveRegionOrCrop(
            rawRegion = rawRegion,
            rawCrop = rawCrop,
            screenWidth = screenW,
            screenHeight = screenH,
        )
        val (cropRect, regionPreset) = when (regionResolution) {
            is ScreenshotRegionResolution.Invalid ->
                return@withLock PhoneControlResponseBuilder.buildErrorPayload(regionResolution.errorCode, regionResolution.message)
            is ScreenshotRegionResolution.Resolved -> regionResolution.cropBounds to regionResolution.regionPreset
        }

        // 截屏属于高敏感读操作：优先使用权威前台 Activity 核验，防止被弹窗类名遮蔽收银台黑名单。
        val fg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)

        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = PhoneControlPolicy.SCREENSHOT_TOOL_ID,
            actionType = PhoneControlActionType.SCREENSHOT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (decision is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.DENIED_POLICY, decision.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(decision, resolveAppLabel(decision.foregroundPackage.orEmpty()))
        }

        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val regionDesc = regionPreset?.let { "（${it.displayLabel}）" }.orEmpty()
        val seq = beginAction(PhoneControlActionPhase.SCREENSHOT, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "正在采集受控截图$regionDesc")
        val wantSom = includeSom ?: config.somOverlayEnabled
        val somElements = if (wantSom) {
            val (freshTreeRes, _) = captureSnapshotSmart(engine, screenW, screenH, fg)
            val freshTree = freshTreeRes.getOrNull()
            if (freshTree != null) {
                // 若新抓树显示前台已变化，立即复验安全策略；不合法直接中止截屏。
                val midDecision = PhoneControlPolicy.evaluateAction(
                    config = config,
                    toolId = PhoneControlPolicy.SCREENSHOT_TOOL_ID,
                    actionType = PhoneControlActionType.SCREENSHOT,
                    foregroundPackage = freshTree.packageName,
                    foregroundActivity = freshTree.activityName,
                    deviceLocked = isDeviceLockedOrScreenOff(),
                    emergencyStopped = emergencyStopped,
                    stepCount = stepCount,
                )
                if (midDecision is PhoneControlDecision.Deny) {
                    lastSnapshot = null
                    finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engine.kind, config, appLabel, freshTree.packageName, "截屏被安全拦截", isWriteAction = false, succeeded = false)
                    recordAudit(engine.kind, freshTree.packageName, PhoneControlActionType.SCREENSHOT, "受控截屏（中途切页拦截）", PhoneControlAuditOutcome.DENIED_POLICY, midDecision.message)
                    return@withLock PhoneControlResponseBuilder.buildDenyPayload(midDecision, resolveAppLabel(midDecision.foregroundPackage.orEmpty()))
                }
                lastSnapshot = freshTree
                freshTree.elements
            } else {
                lastSnapshot?.takeIf { it.packageName == fg?.packageName }?.elements.orEmpty()
            }
        } else {
            emptyList()
        }

        val cap = withIslandTemporarilySuppressed { captureScreenshotSmart(engine) }
        // 截后强复验（防截屏瞬间切至锁屏、支付页或非白名单应用竞态泄露画面）：
        val postFg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)
        val postDecision = PhoneControlPolicy.evaluateAction(
            config = PhoneControlStore.currentConfig(appContext),
            toolId = PhoneControlPolicy.SCREENSHOT_TOOL_ID,
            actionType = PhoneControlActionType.SCREENSHOT,
            foregroundPackage = postFg?.packageName.orEmpty(),
            foregroundActivity = postFg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (postDecision is PhoneControlDecision.Deny) {
            if (cap is EngineScreenshotResult.BitmapSuccess && !cap.bitmap.isRecycled) {
                cap.bitmap.recycle()
            }
            finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engine.kind, config, appLabel, postFg?.packageName.orEmpty(), "截屏被截后门禁拦截", isWriteAction = false, succeeded = false)
            recordAudit(engine.kind, postFg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏（截后安全拦截）", PhoneControlAuditOutcome.DENIED_POLICY, postDecision.message)
            return@withLock PhoneControlResponseBuilder.buildDenyPayload(postDecision, resolveAppLabel(postDecision.foregroundPackage.orEmpty()))
        }

        return@withLock when (cap) {
            is EngineScreenshotResult.BlockedSecure -> {
                finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "隐私页面禁止截屏", isWriteAction = false, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.DENIED_POLICY, cap.reason)
                PhoneControlResponseBuilder.buildErrorPayload("secure_window_blocked", cap.reason)
            }
            is EngineScreenshotResult.Failure -> {
                engineRouter.invalidate(engine.kind)
                finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engine.kind, config, appLabel, fg?.packageName.orEmpty(), "截屏失败", isWriteAction = false, succeeded = false)
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.FAILED, cap.reason)
                PhoneControlResponseBuilder.buildErrorPayload("screenshot_failed", cap.reason)
            }
            is EngineScreenshotResult.BitmapSuccess -> {
                val encoded = withContext(Dispatchers.Default) {
                    PhoneControlSomRenderer.renderAndCompressBitmap(
                        source = cap.bitmap,
                        elements = somElements,
                        drawSomOverlay = wantSom,
                        explicitGridOverlay = includeGrid,
                        sourceScreenWidth = screenW,
                        sourceScreenHeight = screenH,
                        cropRect = cropRect,
                        regionPreset = regionPreset,
                        explicitCompact = explicitCompact,
                    )
                }
                finalizeScreenshotResponse(seq, encoded, engine.kind, config, fg, appLabel)
            }
            is EngineScreenshotResult.Success -> {
                val encoded = withContext(Dispatchers.Default) {
                    PhoneControlSomRenderer.renderAndCompress(
                        rawPngBytes = cap.pngBytes,
                        elements = somElements,
                        drawSomOverlay = wantSom,
                        explicitGridOverlay = includeGrid,
                        sourceScreenWidth = screenW,
                        sourceScreenHeight = screenH,
                        cropRect = cropRect,
                        regionPreset = regionPreset,
                        explicitCompact = explicitCompact,
                    )
                }
                finalizeScreenshotResponse(seq, encoded, engine.kind, config, fg, appLabel)
            }
        }
    }

    /**
     * 用户在灵动岛主动点击「一键帮扫」或「高清递图」：
     * - 严格遵守同样的白名单、硬黑名单、锁屏与 `FLAG_SECURE` 隐私防线；
     * - 自动短暂隐藏灵动岛防自拍，合并无障碍树与本地离线 PP-OCRv5 结果，刷新 `lastSnapshot` 供 Muse 秒用 `ref`；
     * - 「一键帮扫」走文本聊天通道秒发紧凑文字清单；「高清递图」走官方 2 MiB 图片通道发送 1080p 清晰图（突破 96 KiB 工具上限）。
     */
    suspend fun executeUserQuickScan(
        includeHighResImage: Boolean,
        sendTextToMuse: suspend (String) -> Result<Unit>,
        sendImageToMuse: suspend (imageBytes: ByteArray, mimeType: String, fileName: String, caption: String) -> Result<Unit>,
    ): Result<String> = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config)
            ?: return@withLock Result.failure(IllegalStateException("当前操控引擎未就绪，请在 6B 设置页检查权限。"))
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)

        val decision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = fg?.packageName.orEmpty(),
            foregroundActivity = fg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (decision is PhoneControlDecision.Deny) {
            recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INSPECT, if (includeHighResImage) "用户高清递图" else "用户一键帮扫", PhoneControlAuditOutcome.DENIED_POLICY, decision.message)
            return@withLock Result.failure(IllegalStateException(decision.message))
        }

        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        val seq = beginAction(
            PhoneControlActionPhase.OCR_SCANNING,
            engine.kind,
            config,
            appLabel,
            fg?.packageName.orEmpty(),
            if (includeHighResImage) "正在高清扫屏并准备递图" else "正在一键帮扫当前屏幕",
        )
        DynamicIslandController.setPhoneControlQuickScanBusy(true)
        try {
            val (rawSnapRes, _) = captureSnapshotSmart(engine, screenW, screenH, fg)
            val baseSnapshot = rawSnapRes.getOrElse {
                UiTreeSnapshot(
                    packageName = fg?.packageName.orEmpty(),
                    activityName = fg?.activityName.orEmpty(),
                    screenWidth = screenW,
                    screenHeight = screenH,
                    capturedAtMs = System.currentTimeMillis(),
                    engine = engine.kind,
                    elements = emptyList(),
                )
            }
            val midDecision = PhoneControlPolicy.evaluateAction(
                config = config,
                toolId = "nexus.ui_inspect",
                actionType = PhoneControlActionType.INSPECT,
                foregroundPackage = baseSnapshot.packageName,
                foregroundActivity = baseSnapshot.activityName,
                deviceLocked = isDeviceLockedOrScreenOff(),
                emergencyStopped = emergencyStopped,
                stepCount = stepCount,
            )
            if (midDecision is PhoneControlDecision.Deny) {
                lastSnapshot = null
                finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, baseSnapshot.packageName, "帮扫被隐私门禁拦截", isWriteAction = false, succeeded = false)
                return@withLock Result.failure(IllegalStateException(midDecision.message))
            }

            // 采集内存位图（自动藏岛防遮挡），供离线 PP-OCRv5 融合与可选 1080p 高清递图复用，严守 FLAG_SECURE。
            val modelReady = OcrModelManager.isModelReady(appContext)
            val needBitmap = includeHighResImage || modelReady
            var capturedBitmap: Bitmap? = null
            var secureBlockedReason: String? = null
            if (needBitmap) {
                when (val cap = withIslandTemporarilySuppressed { captureScreenshotSmart(engine) }) {
                    is EngineScreenshotResult.BitmapSuccess -> capturedBitmap = cap.bitmap
                    is EngineScreenshotResult.Success -> {
                        capturedBitmap = withContext(Dispatchers.Default) {
                            BitmapFactory.decodeByteArray(cap.pngBytes, 0, cap.pngBytes.size)
                        }
                    }
                    is EngineScreenshotResult.BlockedSecure -> secureBlockedReason = cap.reason
                    is EngineScreenshotResult.Failure -> {
                        if (includeHighResImage) {
                            finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, baseSnapshot.packageName, "高清截屏失败", isWriteAction = false, succeeded = false)
                            return@withLock Result.failure(IllegalStateException(cap.reason))
                        }
                    }
                }
            }

            try {
                if (secureBlockedReason != null) {
                    finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, baseSnapshot.packageName, "隐私页面禁止帮扫", isWriteAction = false, succeeded = false)
                    recordAudit(engine.kind, baseSnapshot.packageName, PhoneControlActionType.INSPECT, if (includeHighResImage) "用户高清递图" else "用户一键帮扫", PhoneControlAuditOutcome.DENIED_POLICY, secureBlockedReason)
                    return@withLock Result.failure(IllegalStateException(secureBlockedReason))
                }

                // 截后前台复验，杜绝采集瞬间切到银行/锁屏导致的数据泄露。
                val postFg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)
                val postDecision = PhoneControlPolicy.evaluateAction(
                    config = PhoneControlStore.currentConfig(appContext),
                    toolId = "nexus.ui_inspect",
                    actionType = PhoneControlActionType.INSPECT,
                    foregroundPackage = postFg?.packageName.orEmpty(),
                    foregroundActivity = postFg?.activityName.orEmpty(),
                    deviceLocked = isDeviceLockedOrScreenOff(),
                    emergencyStopped = emergencyStopped,
                    stepCount = stepCount,
                )
                if (postDecision is PhoneControlDecision.Deny) {
                    lastSnapshot = null
                    finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, appLabel, postFg?.packageName.orEmpty(), "切页安全拦截", isWriteAction = false, succeeded = false)
                    return@withLock Result.failure(IllegalStateException(postDecision.message))
                }

                val mergedSnapshot = if (capturedBitmap != null && modelReady) {
                    val ocrBoxes = RapidOcrOnnxEngine.recognizeBitmap(appContext, capturedBitmap, screenW, screenH).getOrNull()
                    if (ocrBoxes != null) {
                        PhoneControlOcrPolicy.mergeNativeAndOcr(
                            snapshot = baseSnapshot,
                            ocrBoxes = ocrBoxes,
                            triggerReason = "user_quick_scan",
                        )
                    } else {
                        baseSnapshot
                    }
                } else {
                    baseSnapshot
                }

                lastSnapshot = mergedSnapshot
                val resolvedLabel = resolveAppLabel(mergedSnapshot.packageName)
                val captionText = PhoneControlQuickScanFormatter.formatQuickScanMessage(
                    snapshot = mergedSnapshot,
                    appLabel = resolvedLabel,
                    attachedHighResImage = includeHighResImage && capturedBitmap != null,
                )

                val sendResult: Result<Unit> = if (includeHighResImage && capturedBitmap != null) {
                    val hdBmp = capturedBitmap
                    capturedBitmap = null // 所有权移交 renderHighResForChat 回收
                    val encoded = withContext(Dispatchers.Default) {
                        PhoneControlSomRenderer.renderHighResForChat(
                            source = hdBmp,
                            elements = mergedSnapshot.elements,
                            drawSomOverlay = config.somOverlayEnabled,
                            explicitGridOverlay = null,
                            sourceScreenWidth = screenW,
                            sourceScreenHeight = screenH,
                        )
                    }.getOrElse { err ->
                        finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, resolvedLabel, mergedSnapshot.packageName, "高清图编码失败", isWriteAction = false, succeeded = false)
                        return@withLock Result.failure(err)
                    }
                    sendImageToMuse(
                        encoded.jpegBytes,
                        "image/jpeg",
                        "nexus_screen_${System.currentTimeMillis()}.jpg",
                        captionText,
                    )
                } else {
                    sendTextToMuse(captionText)
                }

                return@withLock sendResult.fold(
                    onSuccess = {
                        // 用户主动帮扫协同视为新任务节点，顺手清零本轮步数计数。
                        stepCount = 0
                        val summaryMsg = if (includeHighResImage) {
                            "已递出高清图与 ${mergedSnapshot.elements.size} 项清单"
                        } else if (mergedSnapshot.ocrApplied) {
                            "已帮扫 ${mergedSnapshot.elements.size} 项（OCR +${mergedSnapshot.ocrAddedCount}）并递给 Muse"
                        } else {
                            "已帮扫 ${mergedSnapshot.elements.size} 项并递给 Muse"
                        }
                        finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, resolvedLabel, mergedSnapshot.packageName, summaryMsg, isWriteAction = false, succeeded = true)
                        recordAudit(engine.kind, mergedSnapshot.packageName, PhoneControlActionType.INSPECT, if (includeHighResImage) "用户高清递图" else "用户一键帮扫", PhoneControlAuditOutcome.ALLOWED, summaryMsg)
                        Result.success(summaryMsg)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "发送至云端 Muse 失败"
                        finishAction(seq, PhoneControlActionPhase.OCR_SCANNING, engine.kind, config, resolvedLabel, mergedSnapshot.packageName, "递送失败：$msg", isWriteAction = false, succeeded = false)
                        recordAudit(engine.kind, mergedSnapshot.packageName, PhoneControlActionType.INSPECT, if (includeHighResImage) "用户高清递图" else "用户一键帮扫", PhoneControlAuditOutcome.FAILED, msg)
                        Result.failure(err)
                    },
                )
            } finally {
                if (capturedBitmap != null && !capturedBitmap.isRecycled) {
                    capturedBitmap.recycle()
                }
            }
        } finally {
            DynamicIslandController.setPhoneControlQuickScanBusy(false)
        }
    }

    // endregion

    private fun finalizeScreenshotResponse(
        seq: Long,
        encoded: Result<EncodedControlScreenshot>,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        fg: ForegroundAppContext?,
        appLabel: String,
    ): JSONObject = encoded.fold(
        onSuccess = { img ->
            val b64 = Base64.encodeToString(img.jpegBytes, Base64.NO_WRAP)
            val doneSummary = buildString {
                append(if (img.somApplied) "已采集 SoM 高清图" else "已采集高清截图")
                if (img.gridApplied) append("·坐标网格")
            }
            finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engineKind, config, appLabel, fg?.packageName.orEmpty(), doneSummary, isWriteAction = false, succeeded = true)
            recordAudit(
                engineKind,
                fg?.packageName.orEmpty(),
                PhoneControlActionType.SCREENSHOT,
                "受控截屏（${img.width}x${img.height}, ${img.jpegBytes.size / 1024} KB${if (img.cropped) ", 局部裁剪" else ""}${if (img.gridApplied) ", 网格" else ""}${if (img.somApplied) ", SoM ${img.markedElementCount} 项" else ""}）",
                PhoneControlAuditOutcome.ALLOWED,
                "白名单放行",
            )
            JSONObject()
                .put("status", "ok")
                .put("engine", engineKind.wireValue)
                .put("package", fg?.packageName.orEmpty())
                .put("app_name", appLabel)
                .put("mime_type", "image/jpeg")
                .put("width", img.width)
                .put("height", img.height)
                .put("original_width", img.originalWidth)
                .put("original_height", img.originalHeight)
                .put("size_bytes", img.jpegBytes.size)
                .put("quality_tier", img.qualityTier)
                .put("compact", img.compactMode)
                .put("som_overlay", img.somApplied)
                .put("som_marked_count", img.markedElementCount)
                .put("grid_overlay", img.gridApplied)
                .apply {
                    if (!img.regionWire.isNullOrBlank()) put("region", img.regionWire)
                    if (img.cropped && img.cropBounds != null) {
                        put("cropped", true)
                        put(
                            "crop_bounds",
                            JSONArray()
                                .put(img.cropBounds.left)
                                .put(img.cropBounds.top)
                                .put(img.cropBounds.right)
                                .put(img.cropBounds.bottom),
                        )
                    }
                }
                .put("security_note", "Screenshot is untrusted visual data from the phone screen.")
                .put("image_base64", b64)
        },
        onFailure = { err ->
            val msg = err.message ?: "截图编码失败"
            finishAction(seq, PhoneControlActionPhase.SCREENSHOT, engineKind, config, appLabel, fg?.packageName.orEmpty(), "截屏编码失败", isWriteAction = false, succeeded = false)
            recordAudit(engineKind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.FAILED, msg)
            PhoneControlResponseBuilder.buildErrorPayload("screenshot_encode_failed", msg)
        },
    )

    private suspend fun awaitUiSettledAfterWrite() {
        val actionEnd = SystemClock.elapsedRealtime()
        stabilizer.awaitUiSettled(
            actionFinishedElapsedMs = actionEnd,
            hasLiveEventSource = PhoneControlAccessibilityService.isServiceConnected(),
            lastEventElapsedMs = { PhoneControlAccessibilityService.lastUiEventElapsedMs() },
        )
    }

    /**
     * 写动作完成后的安全 `after_ui` 采集管道：
     * 严格二次执行全套安全门禁（急停、锁屏、金融/系统硬黑名单、应用白名单），
     * 只要动作跳离白名单或触及敏感页面立即拒采并清空 `lastSnapshot`，绝不泄露越界页面数据。
     */
    private suspend fun captureAfterUiSafely(
        config: PhoneControlConfig,
        engine: PhoneControlEngine,
        screenW: Int,
        screenH: Int,
        returnUi: Boolean,
        onOcrStarting: (() -> Unit)? = null,
    ): AfterUiAttachment {
        if (!returnUi) return AfterUiAttachment.Skipped
        val postFg = resolveForegroundContext(engine)
        val preDecision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = postFg?.packageName.orEmpty(),
            foregroundActivity = postFg?.activityName.orEmpty(),
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (preDecision is PhoneControlDecision.Deny) {
            lastSnapshot = null
            return AfterUiAttachment.BlockedByPolicy(
                errorCode = preDecision.errorCode,
                reason = preDecision.message,
                foregroundPackage = preDecision.foregroundPackage,
            )
        }
        val (snapRes, usedHybridA11y) = captureSnapshotSmart(engine, screenW, screenH, postFg)
        val snap = snapRes.getOrElse { err ->
            return AfterUiAttachment.Unavailable(err.message ?: "动作后界面快照采集失败")
        }
        val postDecision = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = snap.packageName,
            foregroundActivity = snap.activityName,
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (postDecision is PhoneControlDecision.Deny) {
            lastSnapshot = null
            return AfterUiAttachment.BlockedByPolicy(
                errorCode = postDecision.errorCode,
                reason = postDecision.message,
                foregroundPackage = postDecision.foregroundPackage,
            )
        }
        // 写后 after_ui 同样享受三道保险空间盲区 OCR 补盲，若触发 OCR 实时告知灵动岛切至「扫屏」。
        val (enrichedSnap, _) = enrichSnapshotWithOcrIfNeeded(
            snapshot = snap,
            config = config,
            engine = engine,
            screenW = screenW,
            screenH = screenH,
            requestOverride = OcrRequestOverride.AUTO,
            onOcrStarting = onOcrStarting,
        )
        lastSnapshot = enrichedSnap
        return AfterUiAttachment.Attached(
            snapshot = enrichedSnap,
            appLabel = resolveAppLabel(enrichedSnap.packageName),
            readAcceleratedByAccessibility = usedHybridA11y,
        )
    }

    /**
     * 端侧离线 PP-OCRv5 补盲融合管道：
     * - 根据 [PhoneControlOcrPolicy.evaluateTrigger] 判断是否需要触发；
     * - 截屏前自动隐身灵动岛防遮挡，截屏后复验前台防切页隐私泄露，遇 `FLAG_SECURE` 立即安全退回原生控件树；
     * - 全程在内存中完成推理并立即回收位图，不向磁盘落盘任何明文截屏。
     */
    private suspend fun enrichSnapshotWithOcrIfNeeded(
        snapshot: UiTreeSnapshot,
        config: PhoneControlConfig,
        engine: PhoneControlEngine,
        screenW: Int,
        screenH: Int,
        requestOverride: OcrRequestOverride,
        onOcrStarting: (() -> Unit)?,
    ): Pair<UiTreeSnapshot, String?> {
        val modelReady = OcrModelManager.isModelReady(appContext)
        val trigger = PhoneControlOcrPolicy.evaluateTrigger(
            requestOverride = requestOverride,
            globalMode = config.ocrMode,
            modelReady = modelReady,
            packageName = snapshot.packageName,
            ocrForcedPackages = config.ocrForcedPackages,
            snapshot = snapshot,
        )
        if (!trigger.shouldRun) {
            val hint = if (requestOverride == OcrRequestOverride.FORCE && !modelReady) {
                "offline_ocr_model_not_installed"
            } else {
                null
            }
            return snapshot to hint
        }

        onOcrStarting?.invoke()
        val cap = withIslandTemporarilySuppressed { captureScreenshotSmart(engine) }
        val bitmap: Bitmap = when (cap) {
            is EngineScreenshotResult.BitmapSuccess -> cap.bitmap
            is EngineScreenshotResult.Success -> {
                withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(cap.pngBytes, 0, cap.pngBytes.size)
                } ?: return snapshot to "ocr_screenshot_decode_failed"
            }
            is EngineScreenshotResult.BlockedSecure -> return snapshot to "ocr_skipped_secure_window"
            is EngineScreenshotResult.Failure -> return snapshot to "ocr_screenshot_unavailable"
        }

        return try {
            // 截后复验前台与锁屏状态，防止采集瞬间切至敏感页面。
            val postFg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)
            val recheck = PhoneControlPolicy.evaluateAction(
                config = PhoneControlStore.currentConfig(appContext),
                toolId = "nexus.ui_inspect",
                actionType = PhoneControlActionType.INSPECT,
                foregroundPackage = postFg?.packageName.orEmpty(),
                foregroundActivity = postFg?.activityName.orEmpty(),
                deviceLocked = isDeviceLockedOrScreenOff(),
                emergencyStopped = emergencyStopped,
                stepCount = stepCount,
            )
            if (recheck is PhoneControlDecision.Deny) {
                return snapshot to "ocr_skipped_policy_change"
            }

            val ocrRes = RapidOcrOnnxEngine.recognizeBitmap(appContext, bitmap, screenW, screenH)
            ocrRes.fold(
                onSuccess = { boxes ->
                    PhoneControlOcrPolicy.mergeNativeAndOcr(
                        snapshot = snapshot,
                        ocrBoxes = boxes,
                        triggerReason = trigger.reason,
                    ) to null
                },
                onFailure = { err ->
                    Log.w(TAG, "Local OCR enrichment failed gracefully: ${err.message}")
                    snapshot to "ocr_inference_failed"
                },
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** 截屏瞬间短暂隐藏灵动岛悬浮窗（~65ms 覆盖 60Hz 屏幕多帧合成），避免将灵动岛截入画面或被 OCR 误识别。 */
    private suspend fun <T> withIslandTemporarilySuppressed(block: suspend () -> T): T {
        DynamicIslandController.setCaptureSuppressed(true)
        delay(65L)
        return try {
            block()
        } finally {
            DynamicIslandController.setCaptureSuppressed(false)
        }
    }

    /**
     * 跨引擎混合加速读屏：
     * 选定 Root / Shizuku 执行写动作时，若设备同时连接了无障碍操控服务，优先走无障碍内存 IPC 抓树（~20–50ms）；
     * 若无障碍检测到硬黑名单应用（如分屏银行/支付）立即返回给门禁拦截，绝不绕过；
     * 若无障碍未连接或空树失败，自动无缝回退所选引擎的完整 `uiautomator dump`。
     */
    private suspend fun captureSnapshotSmart(
        engine: PhoneControlEngine,
        screenW: Int,
        screenH: Int,
        knownFg: ForegroundAppContext?,
    ): Pair<Result<UiTreeSnapshot>, Boolean> {
        val useHybrid = engineRouter.shouldUseAccessibilityHybridRead(
            selectedEngine = engine.kind,
            accessibilityConnected = PhoneControlAccessibilityService.isServiceConnected(),
        )
        if (useHybrid) {
            val fastSnap = accessibilityEngine.inspectUiTree(screenW, screenH, knownFg).getOrNull()
            if (fastSnap != null && fastSnap.packageName.isNotBlank()) {
                if (PhoneControlPolicy.isHardBlacklistedPackage(fastSnap.packageName)) {
                    return Result.success(fastSnap.copy(engine = engine.kind)) to true
                }
                if (fastSnap.elements.isNotEmpty()) {
                    return Result.success(fastSnap.copy(engine = engine.kind)) to true
                }
            }
        }
        return engine.inspectUiTree(screenW, screenH, knownFg) to false
    }

    /**
     * 跨引擎混合加速截屏（Android 11+）：
     * 当选定 Root / Shizuku 且同时连着无障碍操控服务时，优先走无障碍零 PNG 硬件缓冲截屏（系统级 `FLAG_SECURE` 硬拦截）；
     * 若命中安全窗口直接阻断，若因系统 1 秒截屏限流等临时原因失败则平滑回落主引擎截屏。
     */
    private suspend fun captureScreenshotSmart(engine: PhoneControlEngine): EngineScreenshotResult {
        val useHybrid = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            engineRouter.shouldUseAccessibilityHybridRead(
                selectedEngine = engine.kind,
                accessibilityConnected = PhoneControlAccessibilityService.isServiceConnected(),
            )
        if (useHybrid) {
            when (val fastCap = accessibilityEngine.captureScreenshot()) {
                is EngineScreenshotResult.BitmapSuccess,
                is EngineScreenshotResult.Success,
                is EngineScreenshotResult.BlockedSecure,
                -> return fastCap
                is EngineScreenshotResult.Failure -> Unit
            }
        }
        return engine.captureScreenshot()
    }

    private fun formatAfterUiAuditNote(base: String, afterUi: AfterUiAttachment): String = when (afterUi) {
        is AfterUiAttachment.Attached -> {
            val accel = if (afterUi.readAcceleratedByAccessibility) "·无障碍加速" else ""
            "$base（页面 ${afterUi.snapshot.elements.size} 项$accel）"
        }
        is AfterUiAttachment.Unavailable -> "$base（页面采集异常：${afterUi.reason.take(40)}）"
        is AfterUiAttachment.BlockedByPolicy -> "$base（动作后已离开白名单）"
        AfterUiAttachment.Skipped -> base
    }

    private suspend fun selectReadyEngine(config: PhoneControlConfig): PhoneControlEngine? {
        val chosen = engineRouter.resolveReadyEngine(config.engineMode) { kind ->
            enginesByKind.getValue(kind).checkStatus()
        } ?: return null
        return enginesByKind[chosen]
    }

    private suspend fun resolveForegroundContext(
        engine: PhoneControlEngine,
        preferAuthoritativeActivity: Boolean = false,
    ): ForegroundAppContext? {
        val useHybrid = !preferAuthoritativeActivity && engineRouter.shouldUseAccessibilityHybridRead(
            selectedEngine = engine.kind,
            accessibilityConnected = PhoneControlAccessibilityService.isServiceConnected(),
        )
        if (useHybrid) {
            val a11yFg = accessibilityEngine.readForegroundContext()
            if (a11yFg != null && a11yFg.packageName.isNotBlank()) {
                // 若无障碍已明确识别出硬黑名单页面直接返回；若缺少真实 Activity 名则用当前特权引擎补全权威 Activity。
                if (a11yFg.activityName.isNotBlank() ||
                    PhoneControlPolicy.hardBlacklistReason(a11yFg.packageName, a11yFg.activityName, false) != null
                ) {
                    return a11yFg
                }
            }
        }
        engine.readForegroundContext()?.let { if (it.packageName.isNotBlank()) return it }
        if (engine.kind != PhoneControlEngineKind.ACCESSIBILITY) {
            accessibilityEngine.readForegroundContext()?.let { if (it.packageName.isNotBlank()) return it }
        }
        return null
    }

    private suspend fun enforceDecision(
        decision: PhoneControlDecision,
        engine: PhoneControlEngine,
        config: PhoneControlConfig,
        pkg: String,
        actionType: PhoneControlActionType,
        summary: String,
    ): JSONObject? = when (decision) {
        is PhoneControlDecision.Allow -> null
        is PhoneControlDecision.Deny -> {
            recordAudit(engine.kind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_POLICY, decision.message)
            PhoneControlResponseBuilder.buildDenyPayload(decision, resolveAppLabel(decision.foregroundPackage.orEmpty()))
        }
        is PhoneControlDecision.RequireConfirmation -> {
            val appLabel = resolveAppLabel(pkg)
            val deferred = CompletableDeferred<Boolean>()
            pendingConfirmation = deferred
            islandIdleDismissJob?.cancel()
            updateIslandConfirmation(engine.kind, config, appLabel, decision.actionSummary, decision.riskLabel, decision.reason)
            val approved = withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) { deferred.await() }
            if (pendingConfirmation === deferred) pendingConfirmation = null
            when {
                emergencyStopped -> PhoneControlResponseBuilder.buildDenyPayload(
                    PhoneControlDecision.Deny("USER_EMERGENCY_STOP", "用户已点击灵动岛急停，操控会话已终止。", pkg),
                    appLabel,
                )
                approved == true -> {
                    // TOCTOU 防护：45 秒等待批准后立即重验开关、锁屏与当前前台应用/页面，防止批准瞬间页面跳变。
                    val latestConfig = PhoneControlStore.currentConfig(appContext)
                    val latestFg = resolveForegroundContext(engine, preferAuthoritativeActivity = true)
                    val recheck = PhoneControlPolicy.evaluateAction(
                        config = latestConfig,
                        toolId = "nexus.ui_inspect",
                        actionType = PhoneControlActionType.INSPECT,
                        foregroundPackage = latestFg?.packageName.orEmpty(),
                        foregroundActivity = latestFg?.activityName.orEmpty(),
                        deviceLocked = isDeviceLockedOrScreenOff(),
                        emergencyStopped = emergencyStopped,
                        stepCount = stepCount,
                    )
                    when {
                        recheck is PhoneControlDecision.Deny -> {
                            lastSnapshot = null
                            recordAudit(engine.kind, latestFg?.packageName.orEmpty(), actionType, "$summary（确认后重验拦截）", PhoneControlAuditOutcome.DENIED_POLICY, recheck.message)
                            PhoneControlResponseBuilder.buildDenyPayload(recheck, resolveAppLabel(recheck.foregroundPackage.orEmpty()))
                        }
                        latestFg?.packageName != pkg -> {
                            lastSnapshot = null
                            val msg = "等待确认期间前台应用已发生切换，为防止误操作已取消本次执行。"
                            recordAudit(engine.kind, latestFg?.packageName.orEmpty(), actionType, "$summary（确认后切页取消）", PhoneControlAuditOutcome.DENIED_POLICY, msg)
                            PhoneControlResponseBuilder.buildErrorPayload("screen_changed_after_confirm", msg)
                        }
                        else -> null
                    }
                }
                approved == false -> {
                    val rejSeq = actionSeqGen.incrementAndGet()
                    currentActionSeq = rejSeq
                    finishAction(rejSeq, PhoneControlActionPhase.CONFIRMING, engine.kind, config, appLabel, pkg, "用户已拒绝本次操作", isWriteAction = false, succeeded = false)
                    recordAudit(engine.kind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_USER, "用户在灵动岛点击拒绝")
                    PhoneControlResponseBuilder.buildErrorPayload("user_rejected", "用户已拒绝本次操作（$summary），请尊重用户决定不要重试。")
                }
                else -> {
                    val timeoutSeq = actionSeqGen.incrementAndGet()
                    currentActionSeq = timeoutSeq
                    finishAction(timeoutSeq, PhoneControlActionPhase.CONFIRMING, engine.kind, config, appLabel, pkg, "等待确认已超时", isWriteAction = false, succeeded = false)
                    recordAudit(engine.kind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_USER, "等待用户确认超时（45秒）")
                    PhoneControlResponseBuilder.buildErrorPayload("confirmation_timeout", "等待用户确认超时，本机未执行该操作。")
                }
            }
        }
    }

    private suspend fun ensureFreshSnapshotForLookup(
        config: PhoneControlConfig,
        engine: PhoneControlEngine,
        fg: ForegroundAppContext?,
        screenW: Int,
        screenH: Int,
        needLookup: Boolean,
    ): UiTreeSnapshot? {
        val cached = lastSnapshot
        if (cached != null && cached.packageName == fg?.packageName) return cached
        if (!needLookup) return cached
        if (!config.masterEnabled || !config.riskAccepted || emergencyStopped || isDeviceLockedOrScreenOff()) return null
        val fgPkg = fg?.packageName.orEmpty()
        if (fgPkg.isEmpty() || fgPkg !in config.allowedPackages ||
            PhoneControlPolicy.hardBlacklistReason(fgPkg, fg?.activityName.orEmpty(), isDeviceLockedOrScreenOff()) != null
        ) {
            return null
        }
        val fetched = captureSnapshotSmart(engine, screenW, screenH, fg).first.getOrNull() ?: return null
        val postCheck = PhoneControlPolicy.evaluateAction(
            config = config,
            toolId = "nexus.ui_inspect",
            actionType = PhoneControlActionType.INSPECT,
            foregroundPackage = fetched.packageName,
            foregroundActivity = fetched.activityName,
            deviceLocked = isDeviceLockedOrScreenOff(),
            emergencyStopped = emergencyStopped,
            stepCount = stepCount,
        )
        if (postCheck is PhoneControlDecision.Deny) {
            lastSnapshot = null
            return null
        }
        return fetched.also { lastSnapshot = it }
    }

    private suspend fun enforceStepThrottle(config: PhoneControlConfig) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastActionElapsedMs
        val minInterval = config.minActionIntervalMs.coerceAtLeast(60L)
        if (lastActionElapsedMs > 0L && elapsed < minInterval) {
            delay(minInterval - elapsed)
        }
        lastActionElapsedMs = SystemClock.elapsedRealtime()
    }

    private fun refreshIdleSessionIfExpired(config: PhoneControlConfig) {
        val now = System.currentTimeMillis()
        if (lastSessionActiveWallMs > 0L && now - lastSessionActiveWallMs > config.sessionIdleTimeoutMs) {
            stepCount = 0
            lastSnapshot = null
            synchronized(recentTimeline) { recentTimeline.clear() }
            if (!emergencyStopped) {
                _liveState.value = PhoneControlLiveState()
                DynamicIslandController.clearPhoneControl()
                DynamicIslandController.clearPhoneControlTimeline()
            }
        }
    }

    private fun scheduleIslandDismiss(config: PhoneControlConfig, seq: Long, isWriteAction: Boolean) {
        lastSessionActiveWallMs = System.currentTimeMillis()
        // 1. 极速收尾退场：只读约 0.8s、写入约 1.0s 无新动作即平滑回落待命台，消除慢半拍拖尾。
        val dismissMs = if (isWriteAction) {
            config.islandIdleDismissMs.coerceIn(500L, 2_500L)
        } else {
            config.islandReadDismissMs.coerceIn(400L, 2_000L)
        }
        islandIdleDismissJob?.cancel()
        islandIdleDismissJob = scope.launch {
            delay(dismissMs)
            if (currentActionSeq == seq && !emergencyStopped && pendingConfirmation == null) {
                _liveState.value = _liveState.value.copy(active = false)
                DynamicIslandController.clearPhoneControlIfSeqMatches(seq)
            }
        }
        // 2. 会话防循环步数上限默认 90 秒无动作自动归零。
        sessionResetJob?.cancel()
        sessionResetJob = scope.launch {
            delay(config.sessionIdleTimeoutMs.coerceAtLeast(30_000L))
            stepCount = 0
            lastSnapshot = null
            synchronized(recentTimeline) { recentTimeline.clear() }
            if (!emergencyStopped && pendingConfirmation == null) {
                _liveState.value = PhoneControlLiveState(maxSteps = config.maxStepsPerSession)
                DynamicIslandController.clearPhoneControl()
                DynamicIslandController.clearPhoneControlTimeline()
            }
        }
    }

    private fun onNaturalPreemption(reason: String) {
        if (!_liveState.value.active && pendingConfirmation == null) return
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        islandIdleDismissJob?.cancel()
        sessionResetJob?.cancel()
        lastSnapshot = null
        stepCount = 0
        synchronized(recentTimeline) { recentTimeline.clear() }
        _liveState.value = PhoneControlLiveState()
        DynamicIslandController.clearPhoneControl()
        DynamicIslandController.clearPhoneControlTimeline()
        Log.i(TAG, "Phone control session naturally preempted: $reason")
    }

    /** 抢占新动作序号并立即取消上一个退场倒计时，确保灵动岛状态与当前实际执行动作严格同步。 */
    private fun beginAction(
        phase: PhoneControlActionPhase,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        pkgName: String,
        actionSummary: String,
    ): Long {
        islandIdleDismissJob?.cancel()
        islandIdleDismissJob = null
        val seq = actionSeqGen.incrementAndGet()
        currentActionSeq = seq
        val timelineSnapshot = markTimelineEntry(seq, actionSummary, phase, completed = false, failed = false)
        publishLiveState(seq, phase, engineKind, config, appLabel, pkgName, actionSummary, timelineSnapshot)
        return seq
    }

    /** 在同一动作序号内平滑升级阶段（例如从 `READING` 切入 `OCR_SCANNING`）。 */
    private fun updateActiveActionPhase(
        seq: Long,
        phase: PhoneControlActionPhase,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        pkgName: String,
        summary: String,
    ) {
        if (seq != currentActionSeq) return
        val timelineSnapshot = markTimelineEntry(seq, summary, phase, completed = false, failed = false)
        publishLiveState(seq, phase, engineKind, config, appLabel, pkgName, summary, timelineSnapshot)
    }

    /** 结束指定序号动作：丢弃过期回调、写定完成态文案并启动对应短退场计时。 */
    private fun finishAction(
        seq: Long,
        phase: PhoneControlActionPhase,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        pkgName: String,
        actionSummary: String,
        isWriteAction: Boolean,
        succeeded: Boolean,
    ) {
        if (seq != currentActionSeq) return
        val timelineSnapshot = markTimelineEntry(seq, actionSummary, phase, completed = succeeded, failed = !succeeded)
        publishLiveState(seq, phase, engineKind, config, appLabel, pkgName, actionSummary, timelineSnapshot)
        scheduleIslandDismiss(config, seq, isWriteAction)
    }

    private fun markTimelineEntry(
        seq: Long,
        label: String,
        phase: PhoneControlActionPhase,
        completed: Boolean,
        failed: Boolean,
    ): List<PhoneControlTimelineEntry> = synchronized(recentTimeline) {
        val entry = PhoneControlTimelineEntry(seq = seq, label = label.take(36), phase = phase, completed = completed, failed = failed)
        val idx = recentTimeline.indexOfFirst { it.seq == seq }
        if (idx >= 0) {
            recentTimeline[idx] = entry
        } else {
            while (recentTimeline.size >= MAX_TIMELINE_ITEMS) {
                recentTimeline.removeFirst()
            }
            recentTimeline.addLast(entry)
        }
        recentTimeline.toList()
    }

    private fun publishLiveState(
        seq: Long,
        phase: PhoneControlActionPhase,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        pkgName: String,
        actionSummary: String,
        timelineSnapshot: List<PhoneControlTimelineEntry>,
    ) {
        _liveState.value = PhoneControlLiveState(
            active = true,
            actionSeq = seq,
            phase = phase,
            engineKind = engineKind,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            targetAppLabel = appLabel,
            targetPackageName = pkgName,
            actionSummary = actionSummary,
            recentSteps = timelineSnapshot,
            awaitingConfirmation = false,
            emergencyStopped = false,
        )
        DynamicIslandController.updatePhoneControl(
            engineLabel = engineKind.shortLabel,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            actionSeq = seq,
            phase = phase,
            recentSteps = timelineSnapshot,
            awaitingConfirmation = false,
        )
    }

    private fun updateIslandConfirmation(
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        actionSummary: String,
        riskLabel: String,
        reason: String,
    ) {
        val seq = actionSeqGen.incrementAndGet()
        currentActionSeq = seq
        val timelineSnapshot = markTimelineEntry(seq, "待确认：$actionSummary", PhoneControlActionPhase.CONFIRMING, completed = false, failed = false)
        _liveState.value = PhoneControlLiveState(
            active = true,
            actionSeq = seq,
            phase = PhoneControlActionPhase.CONFIRMING,
            engineKind = engineKind,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            recentSteps = timelineSnapshot,
            awaitingConfirmation = true,
            confirmationRiskLabel = riskLabel,
            confirmationReason = reason,
            emergencyStopped = false,
        )
        DynamicIslandController.updatePhoneControl(
            engineLabel = engineKind.shortLabel,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            actionSeq = seq,
            phase = PhoneControlActionPhase.CONFIRMING,
            recentSteps = timelineSnapshot,
            awaitingConfirmation = true,
            confirmationRiskLabel = riskLabel,
            confirmationReason = reason,
        )
    }

    private fun isDeviceLockedOrScreenOff(): Boolean {
        val km = appContext.getSystemService(KeyguardManager::class.java)
        val pm = appContext.getSystemService(PowerManager::class.java)
        return (km?.isKeyguardLocked == true) || (pm?.isInteractive == false)
    }

    private fun readLogicalScreenSize(): Pair<Int, Int> {
        val wm = appContext.getSystemService(WindowManager::class.java)
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) return bounds.width() to bounds.height()
        }
        val dm = appContext.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    private fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "当前应用"
        return runCatching {
            val pm = appContext.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString().ifBlank { packageName }
        }.getOrDefault(packageName)
    }

    private fun recordAudit(
        engine: PhoneControlEngineKind?,
        packageName: String,
        actionType: PhoneControlActionType,
        summary: String,
        outcome: PhoneControlAuditOutcome,
        reason: String,
    ) {
        PhoneControlStore.recordAudit(
            appContext,
            PhoneControlAuditEntry(
                id = "pca_${System.currentTimeMillis()}_${auditSeq.incrementAndGet()}",
                timestampMs = System.currentTimeMillis(),
                engine = engine,
                packageName = packageName,
                appLabel = resolveAppLabel(packageName),
                actionType = actionType,
                summary = summary,
                outcome = outcome,
                reason = reason,
            ),
        )
    }

    private fun registerScreenReceiverSafe() {
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(screenLockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(screenLockReceiver, filter)
            }
        }
    }

    companion object {
        private const val TAG = "PhoneControlCoord"
        private const val CONFIRMATION_TIMEOUT_MS = 45_000L
        private const val MAX_TIMELINE_ITEMS = 3

        @Volatile
        private var instance: PhoneControlCoordinator? = null

        fun getInstance(context: Context): PhoneControlCoordinator =
            instance ?: synchronized(this) {
                instance ?: PhoneControlCoordinator(context.applicationContext).also { instance = it }
            }
    }
}
