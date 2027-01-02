// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Process
import dev.ringagent.root.RootControlBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 引擎 C：Root 受控操控引擎适配器（底层隔离于 `:feature-root` 的 [RootControlBridge]）。
 *
 * - 未 Root 设备安全返回 `available = false`，不影响任何零 Root 功能；
 * - 中文/Unicode 输入复用 [ClipboardPasteHelper] + `KEYCODE_PASTE (279)` 并在粘贴后立即恢复剪贴板。
 */
class RootControlEngine(
    private val appContext: Context,
) : PhoneControlEngine {

    override val kind: PhoneControlEngineKind = PhoneControlEngineKind.ROOT

    override suspend fun checkStatus(): PhoneControlEngineStatus {
        val status = RootControlBridge.checkReady()
        return PhoneControlEngineStatus(
            kind = kind,
            available = status.available,
            detail = if (status.available) {
                "Root 特权已授权就绪（白名单原子操控可用）"
            } else {
                "未获取 Root 权限（无 Root 设备请使用无障碍或 ADB·Shizuku 引擎）"
            },
        )
    }

    override suspend fun readForegroundContext(): ForegroundAppContext? {
        val pair = RootControlBridge.readForegroundComponent() ?: return null
        return ForegroundAppContext(packageName = pair.first, activityName = pair.second)
    }

    override suspend fun inspectUiTree(
        screenWidth: Int,
        screenHeight: Int,
        knownForeground: ForegroundAppContext?,
    ): Result<UiTreeSnapshot> {
        val xml = RootControlBridge.dumpUiHierarchyXml().getOrElse { return Result.failure(it) }
        val (xmlPkg, rawNodes) = PhoneControlUiTreeParser.parseUiAutomatorXml(xml)
        // 同屏存在硬黑名单可见窗口（如分屏银行/支付）直接上浮该包名交由门禁硬拦截。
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
        // 以真实抓回的 xmlPkg 为第一事实源：包名变化时立刻重读实时前台，绝不用陈旧 knownForeground 覆写。
        val fg = if (knownForeground != null && knownForeground.packageName.isNotBlank() &&
            (xmlPkg.isBlank() || xmlPkg == knownForeground.packageName)
        ) {
            knownForeground
        } else {
            readForegroundContext()
        }
        val resolvedPkg = xmlPkg.ifBlank { fg?.packageName.orEmpty() }
        val resolvedAct = if (fg != null && fg.packageName == resolvedPkg) fg.activityName else ""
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

    override suspend fun tap(x: Int, y: Int, targetNode: UiNodeElement?): Result<Unit> =
        RootControlBridge.tap(x, y)

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> =
        RootControlBridge.swipe(x1, y1, x2, y2, durationMs)

    override suspend fun inputText(
        text: String,
        targetNode: UiNodeElement?,
        clearFirst: Boolean,
        submit: Boolean,
    ): Result<Boolean> {
        if (targetNode != null) {
            RootControlBridge.tap(targetNode.bounds.centerX, targetNode.bounds.centerY)
        }
        if (clearFirst) {
            RootControlBridge.clearFocusedText()
        }
        val pasteResult = ClipboardPasteHelper.inputViaClipboardPaste(appContext, text) {
            RootControlBridge.keyEvent(ClipboardPasteHelper.KEYCODE_PASTE)
        }
        if (pasteResult.isFailure) return Result.failure(pasteResult.exceptionOrNull()!!)
        val submitted = if (submit) {
            RootControlBridge.keyEvent(ClipboardPasteHelper.KEYCODE_ENTER).isSuccess
        } else {
            false
        }
        return Result.success(submitted)
    }

    /** 释放持久 Root Shell 会话。 */
    fun releaseSession() {
        RootControlBridge.releaseSession()
    }

    override suspend fun pressKey(key: PhoneControlSafeKey): Result<Unit> =
        RootControlBridge.keyEvent(key.androidKeyCode)

    override suspend fun captureScreenshot(): EngineScreenshotResult = withContext(Dispatchers.IO) {
        val result = RootControlBridge.captureScreenPng(appContext.cacheDir, Process.myUid())
        result.fold(
            onSuccess = { bytes ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                EngineScreenshotResult.Success(
                    pngBytes = bytes,
                    width = bounds.outWidth.coerceAtLeast(1),
                    height = bounds.outHeight.coerceAtLeast(1),
                )
            },
            onFailure = { err ->
                if (err is SecurityException && err.message == "FLAG_SECURE") {
                    EngineScreenshotResult.BlockedSecure("当前页面声明了系统 FLAG_SECURE 隐私保护，Root 引擎已拒绝截屏。")
                } else {
                    EngineScreenshotResult.Failure(err.message ?: "Root 截屏采集失败")
                }
            },
        )
    }
}
