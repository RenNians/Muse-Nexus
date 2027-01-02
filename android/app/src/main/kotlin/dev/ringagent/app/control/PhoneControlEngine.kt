// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.graphics.Bitmap

/** 当前前台应用与窗口上下文，用于执行前硬黑名单与白名单校验。 */
data class ForegroundAppContext(
    val packageName: String,
    val activityName: String = "",
    val isSecureWindow: Boolean = false,
)

/** 底层引擎截屏采集结果。 */
sealed interface EngineScreenshotResult {
    /** 经由 PNG 字节返回（Shizuku / Root 引擎 `screencap -p` 通路）。 */
    data class Success(
        val pngBytes: ByteArray,
        val width: Int,
        val height: Int,
    ) : EngineScreenshotResult

    /**
     * 直接返回软件 [Bitmap]（Android 11+ 无障碍零 PNG 中转快通路）。
     * 调用方消费后必须负责调用 `bitmap.recycle()` 释放像素内存。
     */
    data class BitmapSuccess(
        val bitmap: Bitmap,
        val width: Int,
        val height: Int,
    ) : EngineScreenshotResult

    /** 命中系统 `FLAG_SECURE` 隐私窗口保护，硬拒绝采集。 */
    data class BlockedSecure(val reason: String) : EngineScreenshotResult

    data class Failure(val reason: String) : EngineScreenshotResult
}

/**
 * 统一的受控手机操控底层引擎契约。
 *
 * 无障碍（零 Root 默认）、ADB (Shizuku，UID 2000) 与 Root（UID 0）三大引擎实现同一套原子接口，
 * 上层安全策略、灵动岛监控台、急停熔断与云端工具协议均与具体引擎实现解耦，便于自由切换与后续扩展。
 */
interface PhoneControlEngine {
    val kind: PhoneControlEngineKind

    /** 检测当前引擎权限、服务连接与运行就绪状态。 */
    suspend fun checkStatus(): PhoneControlEngineStatus

    /** 读取当前前台包名与窗口类名（用于白名单/硬黑名单判定与用户抢占检测）。 */
    suspend fun readForegroundContext(): ForegroundAppContext?

    /**
     * 采集并清洗当前前台页面的轻量 `ref` 脱敏控件树。
     * 传入外层已读取的 [knownForeground] 时，Shizuku/Root 引擎直接复用，彻底免去第二次重复 `dumpsys`。
     */
    suspend fun inspectUiTree(
        screenWidth: Int,
        screenHeight: Int,
        knownForeground: ForegroundAppContext? = null,
    ): Result<UiTreeSnapshot>

    /** 点击目标控件或指定逻辑像素坐标。 */
    suspend fun tap(x: Int, y: Int, targetNode: UiNodeElement? = null): Result<Unit>

    /** 从起点到终点执行平滑滑动手势。 */
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit>

    /**
     * 向当前或目标非密码输入框输入文本（完整支持中文与 Unicode）。
     * 返回 `Result<Boolean>`，其中布尔值如实指示本次是否实际触发了输入法提交/回车（`submitted`）。
     */
    suspend fun inputText(
        text: String,
        targetNode: UiNodeElement? = null,
        clearFirst: Boolean = false,
        submit: Boolean = false,
    ): Result<Boolean>

    /** 执行白名单安全系统导航键（back / home / recents）。 */
    suspend fun pressKey(key: PhoneControlSafeKey): Result<Unit>

    /** 采集受控截图（须遵守 `FLAG_SECURE` 隐私页面保护）。 */
    suspend fun captureScreenshot(): EngineScreenshotResult
}
