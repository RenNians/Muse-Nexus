// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 隔离在 `:feature-root` 模块内的受控手机操控 Root 桥接层。
 *
 * 安全铁律：
 * - 严禁向外部或云端暴露通用 shell 字符串执行方法；
 * - 仅提供固定白名单原子动作：`tap`、`swipe`、`keyEvent`、`clearFocusedText`、`dumpUiHierarchyXml`、`readForegroundComponent`、`captureScreenPng`；
 * - 全部坐标与持续时长经过严格整型范围钳制，按键代码受固定白名单枚举校验；
 * - 临时文件固定落在 `/data/local/tmp/` 专用路径，读取后立即清理，绝不污染相册与外部存储；
 * - 通过同包内受保护的 [PersistentRootShell] 复用持久白名单 `su` 会话，彻底消除每步反复冷启进程。
 */
object RootControlBridge {

    private const val MAX_COORD = 10_000
    private const val MAX_RAW_PNG_BYTES = 16L * 1024L * 1024L
    private const val TMP_UI_DUMP_PATH = "/data/local/tmp/nexus_pc_root_ui.xml"
    private const val TMP_CAP_PNG_PATH = "/data/local/tmp/nexus_pc_root_cap.png"

    /** 仅允许 BACK(4) / HOME(3) / RECENTS(187) / ENTER(66) / PASTE(279) 五个安全按键码。 */
    private val allowedKeyCodes = setOf(4, 3, 187, 66, 279)

    private val focusComponentRegex = Regex(
        """(?:mCurrentFocus|mFocusedApp|topResumedActivity|mResumedActivity)=[^}\n]*\bu\d+\s+([A-Za-z0-9._]+)/([A-Za-z0-9._$]+)""",
    )

    suspend fun checkReady(): RootStatus = RootGuardManager.checkRootStatus()

    /** 主动释放持久 Root 会话（服务销毁或急停重置时调用）。 */
    fun releaseSession() {
        PersistentRootShell.close()
    }

    /** 读取当前前台窗口的 `packageName` 与完整 `activityName`。 */
    suspend fun readForegroundComponent(): Pair<String, String>? = withContext(Dispatchers.IO) {
        val (_, displays) = runWhitelistedCommand("dumpsys window displays")
        parseForegroundComponent(displays)?.let { return@withContext it }
        val (_, activities) = runWhitelistedCommand("dumpsys activity activities")
        parseForegroundComponent(activities)
    }

    /**
     * 检测当前焦点或可见顶层窗口是否声明 `FLAG_SECURE` 隐私保护。
     * 同时读取 `displays`（Android 11+ 权威焦点来源）与 `windows`（窗口属性），
     * 无法明确确认安全时严格 Fail-Closed 返回 `true` 拒绝截屏。
     */
    suspend fun isForegroundWindowSecure(): Boolean = withContext(Dispatchers.IO) {
        val (_, displays) = runWhitelistedCommand("dumpsys window displays", timeoutSec = 5)
        val (_, windows) = runWhitelistedCommand("dumpsys window windows", timeoutSec = 5)
        detectFocusedWindowSecureFlag(windows, displays)
    }

    /**
     * 采集当前前台页面 `uiautomator dump` XML 内容，采集完成后立即删除临时文件并保留真实退出码。
     *
     * 根因说明：
     * - 部分大型应用（如微信朋友圈、自定义 RecyclerView）会把交互按钮挂在 `importantForAccessibility=no`
     *   节点下，优先使用 `--compressed` 会把整页过滤成空 `<hierarchy/>`；
     * - 因此默认首选完整 `uiautomator dump` 并要求输出必须真正包含 `<node`；
     * - 若部分 Android 14–16 ROM 拒绝 UID 0 直接调用 `uiautomator`，自动降级尝试 `su 2000`（Shell UID）
     *   与 `--compressed` 兜底，绝不把空 `<hierarchy rotation="0"/>` 误当成有效快照返回。
     */
    suspend fun dumpUiHierarchyXml(): Result<String> = withContext(Dispatchers.IO) {
        val fullCmd =
            "uiautomator dump $TMP_UI_DUMP_PATH >/dev/null 2>&1 && cat $TMP_UI_DUMP_PATH; rc=\$?; rm -f $TMP_UI_DUMP_PATH; (exit \$rc)"
        val (code1, out1) = runWhitelistedCommand(fullCmd, timeoutSec = 9)
        if (code1 == 0 && hasValidHierarchyNodes(out1)) {
            return@withContext Result.success(out1)
        }

        val shellUidCmd =
            "su 2000 -c 'uiautomator dump $TMP_UI_DUMP_PATH' >/dev/null 2>&1 && cat $TMP_UI_DUMP_PATH; rc=\$?; rm -f $TMP_UI_DUMP_PATH; (exit \$rc)"
        val (code2, out2) = runWhitelistedCommand(shellUidCmd, timeoutSec = 8)
        if (code2 == 0 && hasValidHierarchyNodes(out2)) {
            return@withContext Result.success(out2)
        }

        val compressedCmd =
            "uiautomator dump --compressed $TMP_UI_DUMP_PATH >/dev/null 2>&1 && cat $TMP_UI_DUMP_PATH; rc=\$?; rm -f $TMP_UI_DUMP_PATH; (exit \$rc)"
        val (code3, out3) = runWhitelistedCommand(compressedCmd, timeoutSec = 7)
        if (code3 == 0 && hasValidHierarchyNodes(out3)) {
            return@withContext Result.success(out3)
        }

        val emptyHierarchy = out1.contains("<hierarchy") || out2.contains("<hierarchy") || out3.contains("<hierarchy")
        val detail = if (emptyHierarchy) {
            "Root uiautomator 返回空控件树（建议同时开启「受控手机操控」无障碍服务以启用高速读屏）"
        } else {
            "Root uiautomator 控件树采集失败（codes=$code1/$code2/$code3）"
        }
        Result.failure(IllegalStateException(detail))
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

    /** 白名单按键派发（仅允许 BACK / HOME / RECENTS / ENTER / PASTE）。 */
    suspend fun keyEvent(keyCode: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (keyCode !in allowedKeyCodes) {
            return@withContext Result.failure(IllegalArgumentException("拒绝执行非白名单按键码：$keyCode"))
        }
        val (code, err) = runWhitelistedCommand("input keyevent $keyCode", timeoutSec = 6)
        if (code == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("Root 按键执行失败：${err.ifBlank { "exit=$code" }}"))
    }

    /**
     * 安全清空当前已聚焦输入框的内容：
     * Android 12+ 优先尝试 `input keycombination 113 29`（Ctrl+A）+ `DEL`；
     * 低版本或不支持组合键的 ROM 自动回落 `MOVE_END + 连续退格`，跨 Android 9–16 通用且不注入字符。
     */
    suspend fun clearFocusedText(): Result<Unit> = withContext(Dispatchers.IO) {
        val cmd = "(input keycombination 113 29 >/dev/null 2>&1 && input keyevent 67) || " +
            "input keyevent 123 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67 67"
        val (code, err) = runWhitelistedCommand(cmd, timeoutSec = 6)
        if (code == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("Root 清空输入框失败：${err.ifBlank { "exit=$code" }}"))
    }

    /**
     * 受控截屏采集：强制先查 `FLAG_SECURE`，读入内存后立即删除临时文件。
     *
     * 权限与隔离根因修复：
     * - 先由 App 自身进程在私有 `cacheDir` 预创建并设为严格 `0600`（属主为本 App UID + `app_data_file` 上下文）；
     * - Root 侧优先用 `cat >` 原地写入已有 inode，天然保留 App 属主、`0600` 私密权限与 SELinux 上下文，
     *   彻底消除旧版 `cp && chmod 600` 造成 `root:root 0600` 导致 App 读取时报 `EACCES` 的故障；
     * - 若遇内核限制重定向则自动回退 `cp && chown <appUid>:<appUid> && chmod 600`，同样零全局可读暴露。
     */
    suspend fun captureScreenPng(cacheDir: File, appUid: Int = -1): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (isForegroundWindowSecure()) {
            return@withContext Result.failure(SecurityException("FLAG_SECURE"))
        }
        // 清理历史异常中断可能遗留在私有缓存目录的旧临时截屏文件。
        runCatching {
            cacheDir.listFiles { f -> f.isFile && f.name.startsWith("nexus_pc_root_cap_") && f.name.endsWith(".png") }
                ?.forEach { it.delete() }
        }
        val privateTmp = File(cacheDir, "nexus_pc_root_cap_${System.currentTimeMillis()}.png")
        try {
            privateTmp.parentFile?.mkdirs()
            privateTmp.createNewFile()
            privateTmp.setReadable(false, false)
            privateTmp.setWritable(false, false)
            privateTmp.setReadable(true, true)
            privateTmp.setWritable(true, true)

            val safeDst = privateTmp.absolutePath.replace("'", "")
            val writePart = if (appUid >= 0) {
                "(cat $TMP_CAP_PNG_PATH > '$safeDst' 2>/dev/null || (cp $TMP_CAP_PNG_PATH '$safeDst' && chown $appUid:$appUid '$safeDst' && chmod 600 '$safeDst'))"
            } else {
                "cat $TMP_CAP_PNG_PATH > '$safeDst'"
            }
            val cmd =
                "screencap -p $TMP_CAP_PNG_PATH >/dev/null 2>&1 && $writePart; rc=\$?; rm -f $TMP_CAP_PNG_PATH; (exit \$rc)"
            val (code, _) = runWhitelistedCommand(cmd, timeoutSec = 9)
            if (code == 0 && privateTmp.exists() && privateTmp.length() in 1L..MAX_RAW_PNG_BYTES) {
                Result.success(privateTmp.readBytes())
            } else {
                Result.failure(IllegalStateException("Root 截屏采集失败（code=$code, size=${privateTmp.length()}）"))
            }
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            runCatching { privateTmp.delete() }
        }
    }

    /** 校验 `uiautomator dump` XML 是否真实包含有效 `<node` 元素（拒绝空 `<hierarchy rotation="0"/>`）。 */
    fun hasValidHierarchyNodes(xml: String): Boolean =
        xml.contains("<hierarchy") && xml.contains("<node")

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

    /**
     * 纯函数检测焦点窗口或当前可见窗口是否声明 `FLAG_SECURE`（Fail-Closed）。
     * - 支持同时传入 `dumpsys window windows` 与 `dumpsys window displays`（兼容 Android 11–16）；
     * - 当输出为空、无法解析任何可见/焦点窗口归属，或任意可见窗口带 `FLAG_SECURE`/`SECURE` 时，
     *   一律返回 `true` 拒绝截屏，杜绝 Fail-Open。
     */
    fun detectFocusedWindowSecureFlag(
        dumpsysWindows: String,
        dumpsysDisplays: String = "",
    ): Boolean {
        if (dumpsysWindows.isBlank()) return true
        val focusMatch = focusComponentRegex.find(dumpsysDisplays)
            ?: focusComponentRegex.find(dumpsysWindows)
        val focusedComponent = focusMatch?.let { "${it.groupValues[1]}/${it.groupValues[2]}" }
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
            // 同屏任意当前可见的覆盖窗口（如隐私弹窗、安全键盘、分屏银行窗）含 SECURE 即拦截。
            if (blockIsVisible && blockHasSecure) return true
            return false
        }

        for (line in dumpsysWindows.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Window #")) {
                if (flushBlock()) return true
                inWindowBlock = true
                blockMatchesFocus = (focusedComponent != null && trimmed.contains(focusedComponent)) ||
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
        // 未能匹配到任何焦点窗口块时 Fail-Closed，防止未知安全弹窗绕过。
        return focusedComponent == null || !sawMatchedBlock
    }

    private fun runWhitelistedCommand(command: String, timeoutSec: Long = 8): Pair<Int, String> =
        PersistentRootShell.exec(command = command, timeoutMs = timeoutSec.coerceAtLeast(1L) * 1_000L)
}
