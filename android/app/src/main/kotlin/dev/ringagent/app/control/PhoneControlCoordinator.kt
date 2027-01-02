// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.WindowManager
import dev.ringagent.app.DynamicIslandController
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
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * 6B 实验性受控手机操控中央协调器。
 *
 * 统一编排：
 * 1. 三引擎管理（无障碍 / ADB·Shizuku / Root）与用户切换策略实时解析；
 * 2. 所有写/读操作执行前的纯领域安全门禁（[PhoneControlPolicy]）强校验；
 * 3. 灵动岛实时监控台状态联动、高危/审慎/每步弹窗挂起确认与红色一键急停（Kill Switch）；
 * 4. 锁屏/息屏自然抢占熔断、步间最小节流（>=300ms）、动作后画面稳定等待（~360ms）及 `ref` 缓存自动失效；
 * 5. 本地 100 条环形脱敏审计日志写入。
 */
class PhoneControlCoordinator private constructor(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val actionMutex = Mutex()
    private val auditSeq = AtomicLong(0L)

    private val accessibilityEngine = AccessibilityControlEngine(appContext)
    private val shizukuEngine = ShizukuControlEngine(appContext)
    private val rootEngine = RootControlEngine(appContext)
    private val allEngines: List<PhoneControlEngine> = listOf(accessibilityEngine, shizukuEngine, rootEngine)

    private val tapFeedback = TapFeedbackOverlay(appContext)

    private val _liveState = MutableStateFlow(PhoneControlLiveState())
    val liveState: StateFlow<PhoneControlLiveState> = _liveState.asStateFlow()

    @Volatile
    private var lastSnapshot: UiTreeSnapshot? = null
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

    private var idleReleaseJob: Job? = null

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

    /** 探测全部三个引擎的实时就绪状态，供设置页卡片与自动选引擎使用。 */
    suspend fun probeEngineStatuses(): List<PhoneControlEngineStatus> =
        allEngines.map { it.checkStatus() }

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
        idleReleaseJob?.cancel()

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
        PhoneControlStore.recordAudit(
            appContext,
            PhoneControlAuditEntry(
                id = nextAuditId(),
                timestampMs = System.currentTimeMillis(),
                engine = cur.engineKind,
                packageName = "",
                appLabel = cur.targetAppLabel.ifBlank { "当前会话" },
                actionType = PhoneControlActionType.KEY,
                summary = "触发紧急停止",
                outcome = PhoneControlAuditOutcome.EMERGENCY_STOP,
                reason = reason,
            ),
        )
        Log.w(TAG, "Emergency stop triggered: $reason")
    }

    /** 由用户在 6B 设置页主动解除急停锁定并重置步数。 */
    fun clearEmergencyStop() {
        emergencyStopped = false
        emergencyReason = ""
        stepCount = 0
        lastSnapshot = null
        _liveState.value = PhoneControlLiveState()
        DynamicIslandController.clearPhoneControl()
    }

    /** 用户在灵动岛确认条点击「允许本次」或「拒绝」。 */
    fun resolvePendingConfirmation(approved: Boolean) {
        pendingConfirmation?.complete(approved)
    }

    /** 仅释放当前活动的 Shizuku 绑定与等待中的确认，便于前台服务重启后复用协调器单例。 */
    fun releaseEngineConnections() {
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        idleReleaseJob?.cancel()
        shizukuEngine.unbind()
    }

    /** 释放非活跃资源（应用彻底销毁时调用）。 */
    fun shutdown() {
        releaseEngineConnections()
        runCatching { appContext.unregisterReceiver(screenLockReceiver) }
    }

    // region 6 个原子操控工具执行入口

    suspend fun executeInspect(): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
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
            return@withLock buildDenyPayload(decision)
        }

        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, "正在读取界面结构")
        val result = engine.inspectUiTree(screenW, screenH)
        return@withLock result.fold(
            onSuccess = { snapshot ->
                // 二次校验实际 dump 出来的包名（防止 dumpsys 与 uiautomator 切换瞬间不一致）。
                val postDecision = PhoneControlPolicy.evaluateAction(
                    config = config,
                    toolId = "nexus.ui_inspect",
                    actionType = PhoneControlActionType.INSPECT,
                    foregroundPackage = snapshot.packageName,
                    foregroundActivity = snapshot.activityName,
                    deviceLocked = isDeviceLockedOrScreenOff(),
                    emergencyStopped = emergencyStopped,
                    stepCount = stepCount,
                )
                if (postDecision is PhoneControlDecision.Deny) {
                    lastSnapshot = null
                    recordAudit(engine.kind, snapshot.packageName, PhoneControlActionType.INSPECT, "读取当前界面", PhoneControlAuditOutcome.DENIED_POLICY, postDecision.message)
                    return@fold buildDenyPayload(postDecision)
                }
                lastSnapshot = snapshot
                touchSessionActivity(config)
                val resolvedLabel = resolveAppLabel(snapshot.packageName)
                updateIslandLive(engine.kind, config, resolvedLabel, "已读取 ${snapshot.elements.size} 个界面元素")
                recordAudit(engine.kind, snapshot.packageName, PhoneControlActionType.INSPECT, "读取界面（${snapshot.elements.size} 项）", PhoneControlAuditOutcome.ALLOWED, "白名单放行")
                snapshot.toCompactJson(appLabel = resolvedLabel)
            },
            onFailure = { err ->
                val msg = err.message ?: "控件树采集失败"
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INSPECT, "读取当前界面", PhoneControlAuditOutcome.FAILED, msg)
                buildErrorPayload("inspect_failed", msg)
            },
        )
    }

    suspend fun executeTap(
        ref: Int?,
        targetText: String?,
        targetId: String?,
        rawX: Double?,
        rawY: Double?,
    ): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        // 若传入 text / id 但当前没有快照，先在安全前提下补采一次快照以支持语义点击。
        val activeSnapshot = ensureFreshSnapshotForLookup(
            config = config,
            engine = engine,
            fg = fg,
            screenW = screenW,
            screenH = screenH,
            needLookup = ref == null && (!targetText.isNullOrBlank() || !targetId.isNullOrBlank()),
        )
        val matchedNode = PhoneControlUiTreeParser.findTargetElement(
            snapshot = activeSnapshot,
            ref = ref,
            targetText = targetText,
            targetId = targetId,
        )
        if (ref != null && matchedNode == null) {
            return@withLock buildErrorPayload(
                "stale_or_invalid_ref",
                "未找到编号 ref=$ref 对应的控件（页面可能已变化），请先重新调用 nexus.ui_inspect 获取最新界面。",
            )
        }
        val coords = matchedNode?.let { it.bounds.centerX to it.bounds.centerY }
            ?: PhoneControlPolicy.resolvePoint(rawX, rawY, screenW, screenH)
            ?: return@withLock buildErrorPayload(
                "target_not_found",
                "未能定位点击目标，请提供有效的 ref、text、resource_id 或 x/y 坐标。",
            )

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
        val gateError = enforceDecision(decision, engine.kind, config, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」")
        if (gateError != null) return@withLock gateError

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, "正在点击「$label」")
        if (config.tapFeedbackEnabled) {
            tapFeedback.showTapRipple(coords.first, coords.second)
        }

        val result = engine.tap(coords.first, coords.second, matchedNode)
        lastSnapshot = null // 写动作后立即作废旧 ref 缓存，防止误点旧坐标。
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                touchSessionActivity(config)
                delay(STABILIZATION_DELAY_MS)
                updateIslandLive(engine.kind, config, appLabel, "已点击「$label」")
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」", PhoneControlAuditOutcome.ALLOWED, "已执行")
                JSONObject()
                    .put("status", "ok")
                    .put("engine", engine.kind.wireValue)
                    .put("action", "tap")
                    .put("target", label)
                    .put("x", coords.first)
                    .put("y", coords.second)
                    .put("step", stepCount)
                    .put("max_steps", config.maxStepsPerSession)
            },
            onFailure = { err ->
                val msg = err.message ?: "点击执行失败"
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.TAP, "点击「$label」", PhoneControlAuditOutcome.FAILED, msg)
                buildErrorPayload("tap_failed", msg)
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
    ): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        val dirClean = direction?.trim().orEmpty()
        val points = if (dirClean.isNotEmpty()) {
            PhoneControlPolicy.resolveDirectionSwipe(dirClean, screenW, screenH)
        } else {
            val p1 = PhoneControlPolicy.resolvePoint(startX, startY, screenW, screenH)
            val p2 = PhoneControlPolicy.resolvePoint(endX, endY, screenW, screenH)
            if (p1 != null && p2 != null) intArrayOf(p1.first, p1.second, p2.first, p2.second) else null
        } ?: return@withLock buildErrorPayload("invalid_swipe", "请提供 direction（up/down/left/right）或完整的起止坐标。")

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
        val gateError = enforceDecision(decision, engine.kind, config, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）")
        if (gateError != null) return@withLock gateError

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, "正在$dirLabel")
        if (config.tapFeedbackEnabled) {
            tapFeedback.showSwipeTrail(points[0], points[1], points[2], points[3], safeDur)
        }

        val result = engine.swipe(points[0], points[1], points[2], points[3], safeDur)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                touchSessionActivity(config)
                delay(STABILIZATION_DELAY_MS)
                updateIslandLive(engine.kind, config, appLabel, "已完成$dirLabel")
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）", PhoneControlAuditOutcome.ALLOWED, "已执行")
                JSONObject()
                    .put("status", "ok")
                    .put("engine", engine.kind.wireValue)
                    .put("action", "swipe")
                    .put("direction", dirLabel)
                    .put("duration_ms", safeDur)
                    .put("step", stepCount)
                    .put("max_steps", config.maxStepsPerSession)
            },
            onFailure = { err ->
                val msg = err.message ?: "滑动执行失败"
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SWIPE, "滑动（$dirLabel）", PhoneControlAuditOutcome.FAILED, msg)
                buildErrorPayload("swipe_failed", msg)
            },
        )
    }

    suspend fun executeInput(
        rawText: String,
        ref: Int?,
        targetText: String?,
        targetId: String?,
    ): JSONObject = actionMutex.withLock {
        val text = PhoneControlPolicy.sanitizeInputText(rawText)
        if (text.isEmpty()) {
            return@withLock buildErrorPayload("empty_text", "输入文本不能为空。")
        }
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

        val activeSnapshot = ensureFreshSnapshotForLookup(
            config = config,
            engine = engine,
            fg = fg,
            screenW = screenW,
            screenH = screenH,
            needLookup = ref == null && (!targetText.isNullOrBlank() || !targetId.isNullOrBlank()),
        )
        val matchedNode = PhoneControlUiTreeParser.findTargetElement(
            snapshot = activeSnapshot,
            ref = ref,
            targetText = targetText,
            targetId = targetId,
        )
        if (ref != null && matchedNode == null) {
            return@withLock buildErrorPayload(
                "stale_or_invalid_ref",
                "未找到编号 ref=$ref 对应的输入框，请先重新调用 nexus.ui_inspect。",
            )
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
        )
        val summary = PhoneControlPolicy.buildActionSummary(PhoneControlActionType.INPUT, label, text)
        val gateError = enforceDecision(decision, engine.kind, config, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary)
        if (gateError != null) return@withLock gateError

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, summary)
        if (config.tapFeedbackEnabled && matchedNode != null) {
            tapFeedback.showTapRipple(matchedNode.bounds.centerX, matchedNode.bounds.centerY)
        }

        val result = engine.inputText(text, matchedNode)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                touchSessionActivity(config)
                delay(STABILIZATION_DELAY_MS)
                updateIslandLive(engine.kind, config, appLabel, "已输入 ${text.length} 字")
                // 审计日志仅记字数与脱敏目标，绝不落盘输入原文。
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary, PhoneControlAuditOutcome.ALLOWED, "已执行（原文已脱敏不留存）")
                JSONObject()
                    .put("status", "ok")
                    .put("engine", engine.kind.wireValue)
                    .put("action", "input")
                    .put("length", text.length)
                    .put("step", stepCount)
                    .put("max_steps", config.maxStepsPerSession)
            },
            onFailure = { err ->
                val msg = err.message ?: "输入文本失败"
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.INPUT, summary, PhoneControlAuditOutcome.FAILED, msg)
                buildErrorPayload("input_failed", msg)
            },
        )
    }

    suspend fun executeKey(rawKey: String): JSONObject = actionMutex.withLock {
        val safeKey = PhoneControlSafeKey.fromWire(rawKey)
            ?: return@withLock buildErrorPayload("invalid_key", "仅支持安全导航键：back、home、recents。")
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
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
        val gateError = enforceDecision(decision, engine.kind, config, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」")
        if (gateError != null) return@withLock gateError

        enforceStepThrottle(config)
        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, "正在执行「${safeKey.label}」")
        val result = engine.pressKey(safeKey)
        lastSnapshot = null
        return@withLock result.fold(
            onSuccess = {
                stepCount++
                touchSessionActivity(config)
                delay(STABILIZATION_DELAY_MS)
                updateIslandLive(engine.kind, config, appLabel, "已执行「${safeKey.label}」")
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」", PhoneControlAuditOutcome.ALLOWED, "已执行")
                JSONObject()
                    .put("status", "ok")
                    .put("engine", engine.kind.wireValue)
                    .put("action", "key")
                    .put("key", safeKey.wireValue)
                    .put("step", stepCount)
                    .put("max_steps", config.maxStepsPerSession)
            },
            onFailure = { err ->
                val msg = err.message ?: "系统导航键执行失败"
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.KEY, "导航键「${safeKey.label}」", PhoneControlAuditOutcome.FAILED, msg)
                buildErrorPayload("key_failed", msg)
            },
        )
    }

    suspend fun executeScreenshot(includeSom: Boolean?): JSONObject = actionMutex.withLock {
        val config = PhoneControlStore.currentConfig(appContext)
        refreshIdleSessionIfExpired(config)
        val engine = selectReadyEngine(config) ?: return@withLock buildNoEnginePayload(config)
        val (screenW, screenH) = readLogicalScreenSize()
        val fg = resolveForegroundContext(engine)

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
            return@withLock buildDenyPayload(decision)
        }

        val appLabel = resolveAppLabel(fg?.packageName.orEmpty())
        updateIslandLive(engine.kind, config, appLabel, "正在采集受控截图")
        val wantSom = includeSom ?: config.somOverlayEnabled
        // 若开启 SoM 视觉标号，先补采当前控件树使截图上的数字编号与 `ref` 严格一致。
        val somElements = if (wantSom) {
            val freshTree = engine.inspectUiTree(screenW, screenH).getOrNull()
            if (freshTree != null && freshTree.packageName == fg?.packageName) {
                lastSnapshot = freshTree
                freshTree.elements
            } else {
                lastSnapshot?.takeIf { it.packageName == fg?.packageName }?.elements.orEmpty()
            }
        } else {
            emptyList()
        }

        return@withLock when (val cap = engine.captureScreenshot()) {
            is EngineScreenshotResult.BlockedSecure -> {
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.DENIED_POLICY, cap.reason)
                buildErrorPayload("secure_window_blocked", cap.reason)
            }
            is EngineScreenshotResult.Failure -> {
                recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.FAILED, cap.reason)
                buildErrorPayload("screenshot_failed", cap.reason)
            }
            is EngineScreenshotResult.Success -> {
                val encoded = PhoneControlSomRenderer.renderAndCompress(
                    rawPngBytes = cap.pngBytes,
                    elements = somElements,
                    drawSomOverlay = wantSom,
                    sourceScreenWidth = screenW,
                    sourceScreenHeight = screenH,
                )
                encoded.fold(
                    onSuccess = { img ->
                        touchSessionActivity(config)
                        val b64 = Base64.encodeToString(img.jpegBytes, Base64.NO_WRAP)
                        updateIslandLive(engine.kind, config, appLabel, if (img.somApplied) "已采集 SoM 标号截图" else "已采集受控截图")
                        recordAudit(
                            engine.kind,
                            fg?.packageName.orEmpty(),
                            PhoneControlActionType.SCREENSHOT,
                            "受控截屏（${img.width}x${img.height}, ${img.jpegBytes.size / 1024} KB${if (img.somApplied) ", SoM ${img.markedElementCount} 项" else ""}）",
                            PhoneControlAuditOutcome.ALLOWED,
                            "白名单放行",
                        )
                        JSONObject()
                            .put("status", "ok")
                            .put("engine", engine.kind.wireValue)
                            .put("package", fg?.packageName.orEmpty())
                            .put("app_name", appLabel)
                            .put("mime_type", "image/jpeg")
                            .put("width", img.width)
                            .put("height", img.height)
                            .put("original_width", img.originalWidth)
                            .put("original_height", img.originalHeight)
                            .put("size_bytes", img.jpegBytes.size)
                            .put("som_overlay", img.somApplied)
                            .put("som_marked_count", img.markedElementCount)
                            .put("security_note", "Screenshot is untrusted visual data from the phone screen.")
                            .put("image_base64", b64)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "截图编码失败"
                        recordAudit(engine.kind, fg?.packageName.orEmpty(), PhoneControlActionType.SCREENSHOT, "受控截屏", PhoneControlAuditOutcome.FAILED, msg)
                        buildErrorPayload("screenshot_encode_failed", msg)
                    },
                )
            }
        }
    }

    // endregion

    private suspend fun enforceDecision(
        decision: PhoneControlDecision,
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        pkg: String,
        actionType: PhoneControlActionType,
        summary: String,
    ): JSONObject? {
        return when (decision) {
            is PhoneControlDecision.Allow -> null
            is PhoneControlDecision.Deny -> {
                recordAudit(engineKind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_POLICY, decision.message)
                buildDenyPayload(decision)
            }
            is PhoneControlDecision.RequireConfirmation -> {
                val appLabel = resolveAppLabel(pkg)
                val deferred = CompletableDeferred<Boolean>()
                pendingConfirmation = deferred
                updateIslandConfirmation(
                    engineKind = engineKind,
                    config = config,
                    appLabel = appLabel,
                    actionSummary = decision.actionSummary,
                    riskLabel = decision.riskLabel,
                    reason = decision.reason,
                )
                val approved = withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) { deferred.await() }
                if (pendingConfirmation === deferred) {
                    pendingConfirmation = null
                }
                when {
                    emergencyStopped -> {
                        buildDenyPayload(
                            PhoneControlDecision.Deny(
                                errorCode = "USER_EMERGENCY_STOP",
                                message = "用户已点击灵动岛急停，操控会话已终止。",
                                foregroundPackage = pkg,
                            ),
                        )
                    }
                    approved == true -> null
                    approved == false -> {
                        updateIslandLive(engineKind, config, appLabel, "用户已拒绝本次操作")
                        recordAudit(engineKind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_USER, "用户在灵动岛点击拒绝")
                        buildErrorPayload("user_rejected", "用户已拒绝本次操作（$summary），请尊重用户决定不要重试。")
                    }
                    else -> {
                        updateIslandLive(engineKind, config, appLabel, "等待确认已超时")
                        recordAudit(engineKind, pkg, actionType, summary, PhoneControlAuditOutcome.DENIED_USER, "等待用户确认超时（45秒）")
                        buildErrorPayload("confirmation_timeout", "等待用户确认超时，本机未执行该操作。")
                    }
                }
            }
        }
    }

    private suspend fun selectReadyEngine(config: PhoneControlConfig): PhoneControlEngine? {
        val statuses = probeEngineStatuses()
        val chosen = PhoneControlPolicy.resolveEngine(config.engineMode, statuses) ?: return null
        return allEngines.firstOrNull { it.kind == chosen }
    }

    private suspend fun resolveForegroundContext(engine: PhoneControlEngine): ForegroundAppContext? {
        engine.readForegroundContext()?.let { if (it.packageName.isNotBlank()) return it }
        // 若所选引擎暂未读到焦点包名，且无障碍服务恰好在线，做只读兜底补全。
        if (engine.kind != PhoneControlEngineKind.ACCESSIBILITY) {
            accessibilityEngine.readForegroundContext()?.let { if (it.packageName.isNotBlank()) return it }
        }
        return null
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
        val fgPkg = fg?.packageName.orEmpty()
        if (fgPkg.isEmpty() || fgPkg !in config.allowedPackages || PhoneControlPolicy.hardBlacklistReason(fgPkg, fg?.activityName.orEmpty(), isDeviceLockedOrScreenOff()) != null) {
            return null
        }
        return engine.inspectUiTree(screenW, screenH).getOrNull()?.also { lastSnapshot = it }
    }

    private suspend fun enforceStepThrottle(config: PhoneControlConfig) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastActionElapsedMs
        val minInterval = config.minActionIntervalMs.coerceAtLeast(100L)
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
            if (!emergencyStopped) {
                _liveState.value = PhoneControlLiveState()
                DynamicIslandController.clearPhoneControl()
            }
        }
    }

    private fun touchSessionActivity(config: PhoneControlConfig) {
        lastSessionActiveWallMs = System.currentTimeMillis()
        idleReleaseJob?.cancel()
        idleReleaseJob = scope.launch {
            delay(config.sessionIdleTimeoutMs)
            stepCount = 0
            lastSnapshot = null
            if (!emergencyStopped && pendingConfirmation == null) {
                _liveState.value = PhoneControlLiveState()
                DynamicIslandController.clearPhoneControl()
            }
        }
    }

    private fun onNaturalPreemption(reason: String) {
        if (!_liveState.value.active && pendingConfirmation == null) return
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        lastSnapshot = null
        stepCount = 0
        _liveState.value = PhoneControlLiveState()
        DynamicIslandController.clearPhoneControl()
        Log.i(TAG, "Phone control session naturally preempted: $reason")
    }

    private fun updateIslandLive(
        engineKind: PhoneControlEngineKind,
        config: PhoneControlConfig,
        appLabel: String,
        actionSummary: String,
    ) {
        val next = PhoneControlLiveState(
            active = true,
            engineKind = engineKind,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            awaitingConfirmation = false,
            emergencyStopped = false,
        )
        _liveState.value = next
        DynamicIslandController.updatePhoneControl(
            engineLabel = engineKind.shortLabel,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            awaitingConfirmation = false,
            confirmationRiskLabel = "",
            confirmationReason = "",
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
        val next = PhoneControlLiveState(
            active = true,
            engineKind = engineKind,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            awaitingConfirmation = true,
            confirmationRiskLabel = riskLabel,
            confirmationReason = reason,
            emergencyStopped = false,
        )
        _liveState.value = next
        DynamicIslandController.updatePhoneControl(
            engineLabel = engineKind.shortLabel,
            targetAppLabel = appLabel,
            actionSummary = actionSummary,
            stepCount = stepCount,
            maxSteps = config.maxStepsPerSession,
            awaitingConfirmation = true,
            confirmationRiskLabel = riskLabel,
            confirmationReason = reason,
        )
    }

    private fun isDeviceLockedOrScreenOff(): Boolean {
        val km = appContext.getSystemService(KeyguardManager::class.java)
        val pm = appContext.getSystemService(PowerManager::class.java)
        val locked = km?.isKeyguardLocked == true
        val screenOff = pm?.isInteractive == false
        return locked || screenOff
    }

    private fun readLogicalScreenSize(): Pair<Int, Int> {
        val wm = appContext.getSystemService(WindowManager::class.java)
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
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
                id = nextAuditId(),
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

    private fun nextAuditId(): String = "pca_${System.currentTimeMillis()}_${auditSeq.incrementAndGet()}"

    private fun buildNoEnginePayload(config: PhoneControlConfig): JSONObject {
        val hint = when (config.engineMode) {
            PhoneControlEngineMode.ACCESSIBILITY_ONLY -> "尚未开启「Nexus 实验性手机操控」无障碍服务"
            PhoneControlEngineMode.SHIZUKU_ONLY -> "ADB (Shizuku) 服务未运行或未授权"
            PhoneControlEngineMode.ROOT_ONLY -> "未检测到 Root 超级用户授权"
            PhoneControlEngineMode.AUTO -> "无障碍、ADB (Shizuku) 与 Root 三引擎当前均未就绪"
        }
        return JSONObject()
            .put("status", "engine_unavailable")
            .put("error", "engine_not_ready")
            .put("engine_mode", config.engineMode.wireValue)
            .put("message", "$hint，请先前往 Nexus「设置 → 实验性手机操控」完成任意一种引擎授权。")
    }

    private fun buildDenyPayload(deny: PhoneControlDecision.Deny): JSONObject = JSONObject().apply {
        put("status", "blocked")
        put("error", deny.errorCode)
        put("message", deny.message)
        if (!deny.foregroundPackage.isNullOrBlank()) {
            put("foreground_package", deny.foregroundPackage)
            put("foreground_app", resolveAppLabel(deny.foregroundPackage))
        }
    }

    private fun buildErrorPayload(code: String, message: String): JSONObject = JSONObject()
        .put("status", "error")
        .put("error", code)
        .put("message", message)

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
        private const val STABILIZATION_DELAY_MS = 360L
        private const val CONFIRMATION_TIMEOUT_MS = 45_000L

        @Volatile
        private var instance: PhoneControlCoordinator? = null

        fun getInstance(context: Context): PhoneControlCoordinator =
            instance ?: synchronized(this) {
                instance ?: PhoneControlCoordinator(context.applicationContext).also { instance = it }
            }
    }
}
