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
        val out = execArgs(listOf("dumpsys", "window", "windows"), timeoutSec = 4).second
        return detectFocusedWindowSecureFlag(out)
    }

    override fun dumpUiHierarchyXml(): String {
        val tmpFile = File("/data/local/tmp/nexus_pc_shizuku_ui.xml")
        return try {
            val (code, _) = execArgs(listOf("uiautomator", "dump", tmpFile.absolutePath), timeoutSec = 8)
            if (code == 0 && tmpFile.exists() && tmpFile.length() > 0L) {
                tmpFile.readText(Charsets.UTF_8)
            } else {
                ""
            }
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

    private fun execArgs(args: List<String>, timeoutSec: Long): Pair<Int, String> {
        return runCatching {
            val proc = ProcessBuilder(args).redirectErrorStream(true).start()
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching -1 to ""
            }
            proc.exitValue() to out
        }.getOrDefault(-1 to "")
    }

    companion object {
        private const val MAX_COORD = 10_000
        private const val MAX_RAW_PNG_BYTES = 16L * 1024L * 1024L
        private val ALLOWED_KEYCODES = setOf(
            PhoneControlSafeKey.BACK.androidKeyCode,
            PhoneControlSafeKey.HOME.androidKeyCode,
            PhoneControlSafeKey.RECENTS.androidKeyCode,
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

        internal fun detectFocusedWindowSecureFlag(dumpsysWindows: String): Boolean {
            if (dumpsysWindows.isBlank()) return false
            val focusedName = focusComponentRegex.find(dumpsysWindows)?.let {
                "${it.groupValues[1]}/${it.groupValues[2]}"
            }
            val lines = dumpsysWindows.lineSequence().toList()
            var inFocusedBlock = false
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("Window #")) {
                    inFocusedBlock = focusedName != null && trimmed.contains(focusedName)
                } else if (inFocusedBlock && trimmed.contains("mAttrs=")) {
                    if (Regex("""\b(FLAG_SECURE|SECURE)\b""").containsMatchIn(trimmed)) {
                        return true
                    }
                }
            }
            return false
        }
    }
}
