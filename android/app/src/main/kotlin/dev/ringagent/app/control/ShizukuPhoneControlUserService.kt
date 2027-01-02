// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.Context
import android.os.Process
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * 运行在 Shizuku 特权进程（通常为 `UID 2000` ADB Shell）内的白名单受控服务。
 *
 * 安全设计：
 * - 不接受外部命令字符串，所有子进程均通过固定参数数组的 `ProcessBuilder` 启动，彻底杜绝 shell 注入；
 * - 坐标、滑动时长强制整型边界校验，按键严格限制在 `BACK(4) / HOME(3) / RECENTS(187) / PASTE(279)` 白名单；
 * - 截屏前主动校验当前焦点窗口是否声明 `FLAG_SECURE`，命中隐私窗口立即拒绝；临时文件读取后立刻删除。
 */
class ShizukuPhoneControlUserService : IPhoneControlShellService.Stub {

    constructor() : super()

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun readForegroundComponent(): String {
        val displays = execArgs(listOf("dumpsys", "window", "displays"), timeoutSec = 4).second
        parseComponentFromDumpsys(displays)?.let { return it }
        val activities = execArgs(listOf("dumpsys", "activity", "activities"), timeoutSec = 4).second
        return parseComponentFromDumpsys(activities).orEmpty()
    }

    override fun isForegroundWindowSecure(): Boolean {
        val displays = execArgs(listOf("dumpsys", "window", "displays"), timeoutSec = 4).second
        val windows = execArgs(listOf("dumpsys", "window", "windows"), timeoutSec = 4).second
        return detectFocusedWindowSecureFlag(windows, displays)
    }

    override fun dumpUiHierarchyXml(): String {
        val tmpFile = File("/data/local/tmp/nexus_pc_shizuku_ui.xml")
        return try {
            // 默认首选完整 uiautomator dump（保留微信等应用的非重要标记交互节点），且强制校验包含 <node。
            val (code1, _) = execArgs(listOf("uiautomator", "dump", tmpFile.absolutePath), timeoutSec = 8)
            if (code1 == 0 && tmpFile.exists() && tmpFile.length() > 0L) {
                val full = tmpFile.readText(Charsets.UTF_8)
                if (full.contains("<hierarchy") && full.contains("<node")) return full
            }
            val (code2, _) = execArgs(listOf("uiautomator", "dump", "--compressed", tmpFile.absolutePath), timeoutSec = 7)
            if (code2 == 0 && tmpFile.exists() && tmpFile.length() > 0L) {
                val compressed = tmpFile.readText(Charsets.UTF_8)
                if (compressed.contains("<hierarchy") && compressed.contains("<node")) return compressed
            }
            ""
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    override fun tap(x: Int, y: Int): Boolean {
        val safeX = x.coerceIn(0, MAX_COORD)
        val safeY = y.coerceIn(0, MAX_COORD)
        return execArgs(listOf("input", "tap", safeX.toString(), safeY.toString()), timeoutSec = 5).first == 0
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val sx1 = x1.coerceIn(0, MAX_COORD)
        val sy1 = y1.coerceIn(0, MAX_COORD)
        val sx2 = x2.coerceIn(0, MAX_COORD)
        val sy2 = y2.coerceIn(0, MAX_COORD)
        val safeDur = durationMs.coerceIn(120, 1_200)
        return execArgs(
            listOf("input", "swipe", sx1.toString(), sy1.toString(), sx2.toString(), sy2.toString(), safeDur.toString()),
            timeoutSec = 6,
        ).first == 0
    }

    override fun keyEvent(keyCode: Int): Boolean {
        if (keyCode !in ALLOWED_KEYCODES) return false
        return execArgs(listOf("input", "keyevent", keyCode.toString()), timeoutSec = 5).first == 0
    }

    override fun clearFocusedText(): Boolean {
        // Android 12+ 优先 Ctrl+A + DEL；低版本自动回落 MOVE_END + 批量退格，跨版本兼容且绝不误打字。
        val ctrlAOk = execArgs(listOf("input", "keycombination", "113", "29"), timeoutSec = 4).first == 0
        if (ctrlAOk) {
            return execArgs(listOf("input", "keyevent", "67"), timeoutSec = 4).first == 0
        }
        val fallbackArgs = buildList(28) {
            add("input")
            add("keyevent")
            add("123")
            repeat(24) { add("67") }
        }
        return execArgs(fallbackArgs, timeoutSec = 5).first == 0
    }

    override fun captureScreenPng(): ByteArray {
        if (isForegroundWindowSecure()) return ByteArray(0)
        val tmpFile = File("/data/local/tmp/nexus_pc_shizuku_cap.png")
        return try {
            val (code, _) = execArgs(listOf("screencap", "-p", tmpFile.absolutePath), timeoutSec = 8)
            if (code == 0 && tmpFile.exists() && tmpFile.length() in 1L..MAX_RAW_PNG_BYTES) {
                tmpFile.readBytes()
            } else {
                ByteArray(0)
            }
        } catch (_: Throwable) {
            ByteArray(0)
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    /**
     * 限时执行固定参数数组子进程：使用独立守护线程异步消费标准输出流，
     * 彻底修复旧版同步 `readText()` 阻塞导致 `waitFor(timeoutSec)` 沦为死代码的挂死隐患。
     */
    private fun execArgs(args: List<String>, timeoutSec: Long): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder(args).redirectErrorStream(true).start()
            val outBuffer = StringBuilder(256)
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { br ->
                        val chunk = CharArray(2048)
                        while (true) {
                            val n = br.read(chunk)
                            if (n < 0) break
                            if (outBuffer.length < MAX_CMD_OUTPUT_CHARS) {
                                outBuffer.append(chunk, 0, minOf(n, MAX_CMD_OUTPUT_CHARS - outBuffer.length))
                            }
                        }
                    }
                }
            }.apply {
                name = "nexus-shizuku-reader"
                isDaemon = true
                start()
            }
            val finished = proc.waitFor(timeoutSec.coerceAtLeast(1L), TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                runCatching { proc.inputStream.close() }
                runCatching { readerThread.join(300L) }
                return@runCatching -1 to ""
            }
            runCatching { readerThread.join(500L) }
            proc.exitValue() to outBuffer.toString()
        }.getOrDefault(-1 to "")
    }

    companion object {
        private const val MAX_COORD = 10_000
        private const val MAX_RAW_PNG_BYTES = 16L * 1024L * 1024L
        private const val MAX_CMD_OUTPUT_CHARS = 2 * 1024 * 1024
        private val ALLOWED_KEYCODES = setOf(
            PhoneControlSafeKey.BACK.androidKeyCode,
            PhoneControlSafeKey.HOME.androidKeyCode,
            PhoneControlSafeKey.RECENTS.androidKeyCode,
            ClipboardPasteHelper.KEYCODE_ENTER,
            ClipboardPasteHelper.KEYCODE_PASTE,
        )

        private val focusComponentRegex = Regex(
            """(?:mCurrentFocus|mFocusedApp|topResumedActivity|mResumedActivity)=[^}\n]*\bu\d+\s+([A-Za-z0-9._]+)/([A-Za-z0-9._$]+)""",
        )

        internal fun parseComponentFromDumpsys(output: String): String? {
            if (output.isBlank()) return null
            val match = focusComponentRegex.find(output) ?: return null
            val pkg = match.groupValues[1].trim()
            val rawAct = match.groupValues[2].trim()
            val fullAct = if (rawAct.startsWith(".")) "$pkg$rawAct" else rawAct
            return "$pkg/$fullAct"
        }

        internal fun detectFocusedWindowSecureFlag(
            dumpsysWindows: String,
            dumpsysDisplays: String = "",
        ): Boolean {
            if (dumpsysWindows.isBlank()) return true
            val focusMatch = focusComponentRegex.find(dumpsysDisplays)
                ?: focusComponentRegex.find(dumpsysWindows)
            val focusedName = focusMatch?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }
            val focusedPkg = focusMatch?.groupValues?.get(1)?.trim().orEmpty()

            var inWindowBlock = false
            var blockMatchesFocus = false
            var blockHasSecure = false
            var blockIsVisible = false
            var sawMatchedBlock = false

            fun flushBlock(): Boolean {
                if (!inWindowBlock) return false
                if (blockMatchesFocus) {
                    sawMatchedBlock = true
                    if (blockHasSecure) return true
                }
                if (blockIsVisible && blockHasSecure) return true
                return false
            }

            for (line in dumpsysWindows.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("Window #")) {
                    if (flushBlock()) return true
                    inWindowBlock = true
                    blockMatchesFocus = (focusedName != null && trimmed.contains(focusedName)) ||
                        (focusedPkg.isNotEmpty() && trimmed.contains(" $focusedPkg/"))
                    blockHasSecure = false
                    blockIsVisible = false
                } else if (inWindowBlock) {
                    if (trimmed.contains("mAttrs=") && Regex("""\b(FLAG_SECURE|SECURE)\b""").containsMatchIn(trimmed)) {
                        blockHasSecure = true
                    }
                    if (trimmed.contains("mViewVisibility=0x0") &&
                        (trimmed.contains("mHasSurface=true") || trimmed.contains("isOnScreen=true"))
                    ) {
                        blockIsVisible = true
                    }
                    if (trimmed.contains("isVisible=true")) {
                        blockIsVisible = true
                    }
                }
            }
            if (flushBlock()) return true
            return focusedName == null || !sawMatchedBlock
        }
    }
}
