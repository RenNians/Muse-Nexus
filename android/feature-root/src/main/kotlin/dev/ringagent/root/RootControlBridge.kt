// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * 隔离在 `:feature-root` 模块内的受控手机操控 Root 桥接层。
 *
 * 安全铁律：
 * - 严禁向外部或云端暴露通用 shell 字符串执行方法；
 * - 仅提供固定白名单原子动作：`tap`、`swipe`、`keyEvent`、`dumpUiHierarchyXml`、`readForegroundComponent`、`captureScreenPng`；
 * - 全部坐标与持续时长经过严格整型范围钳制，按键代码受固定白名单枚举校验；
 * - 临时文件固定落在 `/data/local/tmp/` 专用路径，读取后立即清理，绝不污染相册与外部存储。
 */
object RootControlBridge {

    private const val MAX_COORD = 10_000
    private const val MAX_RAW_PNG_BYTES = 16L * 1024L * 1024L
    private const val TMP_UI_DUMP_PATH = "/data/local/tmp/nexus_pc_root_ui.xml"
    private const val TMP_CAP_PNG_PATH = "/data/local/tmp/nexus_pc_root_cap.png"

    /** 仅允许 BACK(4) / HOME(3) / RECENTS(187) / PASTE(279) 四个安全按键码。 */
    private val allowedKeyCodes = setOf(4, 3, 187, 279)

    private val focusComponentRegex = Regex(
        """(?:mCurrentFocus|mFocusedApp|topResumedActivity|mResumedActivity)=[^}\n]*\bu\d+\s+([A-Za-z0-9._]+)/([A-Za-z0-9._$]+)""",
    )

    suspend fun checkReady(): RootStatus = RootGuardManager.checkRootStatus()

    /** 读取当前前台窗口的 `packageName` 与完整 `activityName`。 */
    suspend fun readForegroundComponent(): Pair<String, String>? = withContext(Dispatchers.IO) {
        val (_, displays) = runWhitelistedCommand("dumpsys window displays")
        parseForegroundComponent(displays)?.let { return@withContext it }
        val (_, activities) = runWhitelistedCommand("dumpsys activity activities")
        parseForegroundComponent(activities)
    }

    /** 检测当前焦点窗口是否声明 `FLAG_SECURE` 隐私保护。 */
    suspend fun isForegroundWindowSecure(): Boolean = withContext(Dispatchers.IO) {
        val (_, out) = runWhitelistedCommand("dumpsys window windows")
        detectFocusedWindowSecureFlag(out)
    }

    /** 采集当前前台页面 `uiautomator dump` XML 内容，采集完成后立即删除临时文件。 */
    suspend fun dumpUiHierarchyXml(): Result<String> = withContext(Dispatchers.IO) {
        val cmd = "uiautomator dump $TMP_UI_DUMP_PATH >/dev/null 2>&1 && cat $TMP_UI_DUMP_PATH; rm -f $TMP_UI_DUMP_PATH"
        val (code, out) = runWhitelistedCommand(cmd, timeoutSec = 9)
        if (code == 0 && out.contains("<hierarchy")) {
            Result.success(out)
        } else {
            Result.failure(IllegalStateException("Root uiautomator 控件树采集失败（code=$code）"))
        }
    }

    /** 白名单整型点击指令。 */
    suspend fun tap(x: Int, y: Int): Result<Unit> = withContext(Dispatchers.IO) {
        val sx = x.coerceIn(0, MAX_COORD)
        val sy = y.coerceIn(0, MAX_COORD)
        val (code, err) = runWhitelistedCommand("input tap $sx $sy", timeoutSec = 6)
        if (code == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("Root 点击失败：${err.ifBlank { "exit=$code" }}"))
    }

    /** 白名单整型平滑滑动指令。 */
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> = withContext(Dispatchers.IO) {
        val sx1 = x1.coerceIn(0, MAX_COORD)
        val sy1 = y1.coerceIn(0, MAX_COORD)
        val sx2 = x2.coerceIn(0, MAX_COORD)
        val sy2 = y2.coerceIn(0, MAX_COORD)
        val dur = durationMs.coerceIn(120, 1_200)
        val (code, err) = runWhitelistedCommand("input swipe $sx1 $sy1 $sx2 $sy2 $dur", timeoutSec = 7)
        if (code == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("Root 滑动失败：${err.ifBlank { "exit=$code" }}"))
    }

    /** 白名单按键派发（仅允许 BACK / HOME / RECENTS / PASTE）。 */
    suspend fun keyEvent(keyCode: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (keyCode !in allowedKeyCodes) {
            return@withContext Result.failure(IllegalArgumentException("拒绝执行非白名单按键码：$keyCode"))
        }
        val (code, err) = runWhitelistedCommand("input keyevent $keyCode", timeoutSec = 6)
        if (code == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("Root 按键执行失败：${err.ifBlank { "exit=$code" }}"))
    }

    /** 受控截屏采集：强制先查 `FLAG_SECURE`，读入内存后立即删除临时文件。 */
    suspend fun captureScreenPng(cacheDir: File): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (isForegroundWindowSecure()) {
            return@withContext Result.failure(SecurityException("FLAG_SECURE"))
        }
        val privateTmp = File(cacheDir, "nexus_pc_root_cap_${System.currentTimeMillis()}.png")
        try {
            val safeDst = privateTmp.absolutePath.replace("'", "")
            val cmd = "screencap -p $TMP_CAP_PNG_PATH && cp $TMP_CAP_PNG_PATH '$safeDst' && chmod 644 '$safeDst'; rm -f $TMP_CAP_PNG_PATH"
            val (code, _) = runWhitelistedCommand(cmd, timeoutSec = 9)
            if (code == 0 && privateTmp.exists() && privateTmp.length() in 1L..MAX_RAW_PNG_BYTES) {
                Result.success(privateTmp.readBytes())
            } else {
                Result.failure(IllegalStateException("Root 截屏采集失败（code=$code）"))
            }
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            runCatching { privateTmp.delete() }
        }
    }

    /** 纯函数解析 `dumpsys` 输出中的前台 `packageName` 与完整 `activityName`（便于 JVM 单测）。 */
    fun parseForegroundComponent(dumpsysOutput: String): Pair<String, String>? {
        if (dumpsysOutput.isBlank()) return null
        val match = focusComponentRegex.find(dumpsysOutput) ?: return null
        val pkg = match.groupValues[1].trim()
        val rawAct = match.groupValues[2].trim()
        if (pkg.isEmpty()) return null
        val fullAct = if (rawAct.startsWith(".")) "$pkg$rawAct" else rawAct
        return pkg to fullAct
    }

    /** 纯函数检测 `dumpsys window windows` 输出中当前焦点窗口是否包含 `FLAG_SECURE`。 */
    fun detectFocusedWindowSecureFlag(dumpsysWindows: String): Boolean {
        if (dumpsysWindows.isBlank()) return false
        val focused = focusComponentRegex.find(dumpsysWindows)?.let {
            "${it.groupValues[1]}/${it.groupValues[2]}"
        } ?: return false
        var inFocusedBlock = false
        for (line in dumpsysWindows.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Window #")) {
                inFocusedBlock = trimmed.contains(focused)
            } else if (inFocusedBlock && trimmed.contains("mAttrs=")) {
                if (Regex("""\b(FLAG_SECURE|SECURE)\b""").containsMatchIn(trimmed)) {
                    return true
                }
            }
        }
        return false
    }

    private fun runWhitelistedCommand(command: String, timeoutSec: Long = 8): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder("su").redirectErrorStream(true).start()
            proc.outputStream.bufferedWriter().use { writer ->
                writer.write(command)
                writer.write("\nexit\n")
                writer.flush()
            }
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching -1 to "timeout"
            }
            proc.exitValue() to out
        }.getOrElse { err ->
            -1 to (err.message ?: "su failed")
        }
    }
}
