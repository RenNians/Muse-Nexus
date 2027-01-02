// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 引擎 A：零 Root 无障碍受控操控引擎实现。
 *
 * 绑定独立的 [PhoneControlAccessibilityService]，支持：
 * - 实时无障碍节点树采集与密码脱敏；
 * - 优先原生 `ACTION_CLICK`、失败回落 `dispatchGesture` 坐标点击；
 * - 原生 `ACTION_SET_TEXT` 中英文与 Emoji 输入（不污染剪贴板）；
 * - Android 11+ 受控截屏（系统天然屏蔽 `FLAG_SECURE`）。
 */
class AccessibilityControlEngine(
    private val appContext: Context,
) : PhoneControlEngine {

    override val kind: PhoneControlEngineKind = PhoneControlEngineKind.ACCESSIBILITY

    override suspend fun checkStatus(): PhoneControlEngineStatus {
        val connected = PhoneControlAccessibilityService.isServiceConnected()
        val enabledInSettings = PhoneControlAccessibilityService.isEnabledInSettings(appContext)
        return when {
            connected -> PhoneControlEngineStatus(
                kind = kind,
                available = true,
                detail = "无障碍操控服务已连接（零 Root 推荐引擎）",
            )
            enabledInSettings -> PhoneControlEngineStatus(
                kind = kind,
                available = false,
                detail = "系统设置已勾选，但无障碍服务暂未连接，请在系统设置中重新开关一次",
            )
            else -> PhoneControlEngineStatus(
                kind = kind,
                available = false,
                detail = "尚未在系统无障碍中开启「Nexus 实验性手机操控」",
            )
        }
    }

    override suspend fun readForegroundContext(): ForegroundAppContext? = withContext(Dispatchers.Main.immediate) {
        val service = PhoneControlAccessibilityService.activeService.value ?: return@withContext null
        // 严格 Fail-Closed：优先读取当前活动窗口包名，受浮层短暂干扰时才查活跃应用窗；锁屏/系统安全窗返回 null。
        val rootPkg = runCatching { service.resolveActiveApplicationPackage() }.getOrNull().orEmpty()
        if (rootPkg.isEmpty()) return@withContext null
        val cached = PhoneControlAccessibilityService.foregroundContext.value
        ForegroundAppContext(
            packageName = rootPkg,
            activityName = cached?.takeIf { it.packageName == rootPkg }?.activityName.orEmpty(),
        )
    }

    override suspend fun inspectUiTree(
        screenWidth: Int,
        screenHeight: Int,
        knownForeground: ForegroundAppContext?,
    ): Result<UiTreeSnapshot> {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return Result.failure(IllegalStateException("无障碍操控服务未连接"))
        val captured = withContext(Dispatchers.Main.immediate) {
            runCatching { service.captureRawTree() }.getOrNull()
        } ?: return Result.failure(IllegalStateException("当前无法读取活动窗口控件树"))

        val (fg, rawNodes) = captured
        val blacklistedVisible = PhoneControlUiTreeParser.findHardBlacklistedVisiblePackage(rawNodes)
        if (blacklistedVisible != null) {
            return Result.success(
                UiTreeSnapshot(
                    packageName = blacklistedVisible,
                    activityName = "",
                    screenWidth = screenWidth.coerceAtLeast(1),
                    screenHeight = screenHeight.coerceAtLeast(1),
                    capturedAtMs = System.currentTimeMillis(),
                    engine = kind,
                    elements = emptyList(),
                ),
            )
        }
        val resolvedPkg = fg.packageName.ifBlank { knownForeground?.packageName.orEmpty() }
        val resolvedAct = fg.activityName.ifBlank { knownForeground?.activityName.orEmpty() }
        val snapshot = PhoneControlUiTreeParser.buildSnapshot(
            packageName = resolvedPkg,
            activityName = resolvedAct,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            capturedAtMs = System.currentTimeMillis(),
            engine = kind,
            rawNodes = rawNodes,
        )
        return Result.success(snapshot)
    }

    override suspend fun tap(x: Int, y: Int, targetNode: UiNodeElement?): Result<Unit> {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return Result.failure(IllegalStateException("无障碍操控服务未连接"))
        if (targetNode != null && targetNode.clickable) {
            val clicked = withContext(Dispatchers.Main.immediate) {
                runCatching { service.tryClickMatchedNode(targetNode) }.getOrDefault(false)
            }
            if (clicked) return Result.success(Unit)
        }
        val dispatched = service.dispatchTapGesture(x, y)
        return if (dispatched) Result.success(Unit) else Result.failure(IllegalStateException("无障碍点击手势被系统取消"))
    }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return Result.failure(IllegalStateException("无障碍操控服务未连接"))
        val dispatched = service.dispatchSwipeGesture(x1, y1, x2, y2, durationMs)
        return if (dispatched) Result.success(Unit) else Result.failure(IllegalStateException("无障碍滑动手势被系统取消"))
    }

    override suspend fun inputText(
        text: String,
        targetNode: UiNodeElement?,
        clearFirst: Boolean,
        submit: Boolean,
    ): Result<Boolean> {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return Result.failure(IllegalStateException("无障碍操控服务未连接"))
        if (targetNode != null) {
            val (nativeOk, nativeSub) = withContext(Dispatchers.Main.immediate) {
                runCatching { service.tryNativeSetText(text, targetNode, clearFirst, submit) }.getOrDefault(false to false)
            }
            if (nativeOk) return Result.success(nativeSub)
            service.dispatchTapGesture(targetNode.bounds.centerX, targetNode.bounds.centerY)
        }
        val (ok, submitted) = withContext(Dispatchers.Main.immediate) {
            runCatching { service.tryNativeSetText(text, targetNode, clearFirst, submit) }.getOrDefault(false to false)
        }
        return if (ok) Result.success(submitted) else Result.failure(IllegalStateException("未能定位到可编辑的非密码输入框"))
    }

    override suspend fun pressKey(key: PhoneControlSafeKey): Result<Unit> {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return Result.failure(IllegalStateException("无障碍操控服务未连接"))
        val ok = withContext(Dispatchers.Main.immediate) {
            runCatching { service.performSafeGlobalKey(key) }.getOrDefault(false)
        }
        return if (ok) Result.success(Unit) else Result.failure(IllegalStateException("无障碍全局导航动作执行失败"))
    }

    override suspend fun captureScreenshot(): EngineScreenshotResult {
        val service = PhoneControlAccessibilityService.activeService.value
            ?: return EngineScreenshotResult.Failure("无障碍操控服务未连接")
        return service.takeControlledScreenshot()
    }
}
