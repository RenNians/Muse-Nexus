// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.root

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * 隔离在 `:feature-root` 内部的白名单持久 Root Shell 会话池。
 *
 * 性能与安全设计：
 * - 仅供同包内 [RootControlBridge] 调用，绝不向外部模块暴露任意 shell 字符串执行能力；
 * - 复用单个受互斥锁保护的 `su` 子进程，消除每步操控冷启 4~5 次 `su` 的耗时；
 * - 每次会话绑定独立可销毁的守护读线程，避免异常孙进程继承 stdout fd 时拖垮后续重建会话；
 * - 新会话启动时主动清理 `/data/local/tmp/nexus_pc_root_*` 遗留临时文件，防止超时残留屏幕快照。
 */
internal object PersistentRootShell {

    private val sessionLock = Any()
    private val seq = AtomicLong(0L)

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    private var sessionReaderExec: ExecutorService? = null

    fun exec(command: String, timeoutMs: Long = 8_000L): Pair<Int, String> {
        synchronized(sessionLock) {
            val first = runOnceLocked(command, timeoutMs)
            if (first != null) return first
            destroySessionLocked()
            return runOnceLocked(command, timeoutMs) ?: (-1 to "root_shell_unavailable")
        }
    }

    fun close() {
        synchronized(sessionLock) {
            destroySessionLocked()
        }
    }

    private fun runOnceLocked(command: String, timeoutMs: Long): Pair<Int, String>? {
        val activeProc = ensureSessionLocked() ?: return null
        val outWriter = writer ?: return null
        val inReader = reader ?: return null
        val exec = sessionReaderExec ?: return null

        val sentinel = "__NX_END_${seq.incrementAndGet()}_${System.nanoTime()}__"
        val written = runCatching {
            outWriter.write(command)
            outWriter.write("\nprintf '\\n%s:%d\\n' '$sentinel' \"\$?\"\n")
            outWriter.flush()
            true
        }.getOrDefault(false)
        if (!written) {
            destroySessionLocked()
            return null
        }

        val future = exec.submit(
            Callable<Pair<Int, String>?> {
                val sb = StringBuilder(256)
                while (true) {
                    val line = inReader.readLine() ?: return@Callable null
                    val exitCode = parseSentinelLine(line, sentinel)
                    if (exitCode != null) {
                        return@Callable exitCode to sb.toString().trimEnd('\r', '\n')
                    }
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(line)
                }
                @Suppress("UNREACHABLE_CODE")
                null
            },
        )

        return try {
            val result = future.get(timeoutMs.coerceAtLeast(500L), TimeUnit.MILLISECONDS)
            if (result == null || !activeProc.isAlive) {
                destroySessionLocked()
                null
            } else {
                result
            }
        } catch (_: TimeoutException) {
            future.cancel(true)
            destroySessionLocked()
            -1 to "timeout"
        } catch (_: Throwable) {
            future.cancel(true)
            destroySessionLocked()
            null
        }
    }

    private fun ensureSessionLocked(): Process? {
        val cur = process
        if (cur != null && cur.isAlive && writer != null && reader != null && sessionReaderExec?.isShutdown == false) {
            return cur
        }
        destroySessionLocked()
        return runCatching {
            val started = ProcessBuilder("su").redirectErrorStream(true).start()
            val w = BufferedWriter(OutputStreamWriter(started.outputStream, Charsets.UTF_8))
            val r = BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8))
            val exec = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "nexus-root-shell-${seq.incrementAndGet()}").apply { isDaemon = true }
            }
            // 会话冷启时顺手清理可能因上次强杀遗留的临时 XML/PNG 文件。
            runCatching {
                w.write("rm -f /data/local/tmp/nexus_pc_root_ui.xml /data/local/tmp/nexus_pc_root_cap.png 2>/dev/null\n")
                w.flush()
            }
            process = started
            writer = w
            reader = r
            sessionReaderExec = exec
            started
        }.getOrNull()
    }

    private fun destroySessionLocked() {
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        runCatching { process?.destroyForcibly() }
        runCatching { sessionReaderExec?.shutdownNow() }
        writer = null
        reader = null
        process = null
        sessionReaderExec = null
    }

    internal fun parseSentinelLine(line: String, sentinel: String): Int? {
        if (!line.startsWith(sentinel)) return null
        if (line.length <= sentinel.length || line[sentinel.length] != ':') return null
        return line.substring(sentinel.length + 1).trim().toIntOrNull()
    }
}
