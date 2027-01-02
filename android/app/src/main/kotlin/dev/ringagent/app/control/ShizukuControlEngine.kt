// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import dev.ringagent.app.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * 引擎 B：ADB / Shizuku 免 Root 特权操控引擎（通过官方 `Shizuku.bindUserService` 运行在 `UID 2000`）。
 *
 * 兼容性与零强依赖保证：
 * - 未安装或未启动 Shizuku 的设备上绝不崩溃，[checkStatus] 返回清晰引导文案供自动模式无缝降级；
 * - 仅绑定白名单化的 [IPhoneControlShellService]，不传递任意 shell 命令；
 * - 中文/Unicode 输入复用 [ClipboardPasteHelper] 完成安全粘贴并即时清空恢复剪贴板。
 */
class ShizukuControlEngine(
    private val appContext: Context,
) : PhoneControlEngine {

    override val kind: PhoneControlEngineKind = PhoneControlEngineKind.SHIZUKU

    private val bindMutex = Mutex()
    @Volatile
    private var boundService: IPhoneControlShellService? = null
    @Volatile
    private var activeConnection: ServiceConnection? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuPhoneControlUserService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("phone_control_shizuku")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    /** 检测设备上是否已安装 Shizuku 客户端应用。 */
    fun isShizukuAppInstalled(): Boolean = runCatching {
        appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    /** 触发 Shizuku 系统授权弹窗（供 6B 设置页按钮调用）。 */
    fun requestShizukuPermission(requestCode: Int = SHIZUKU_PERMISSION_REQUEST_CODE): Boolean = runCatching {
        if (!Shizuku.pingBinder()) return@runCatching false
        if (Shizuku.isPreV11()) return@runCatching false
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return@runCatching true
        Shizuku.requestPermission(requestCode)
        true
    }.getOrDefault(false)

    override suspend fun checkStatus(): PhoneControlEngineStatus = withContext(Dispatchers.IO) {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            val installed = isShizukuAppInstalled()
            return@withContext PhoneControlEngineStatus(
                kind = kind,
                available = false,
                detail = if (installed) {
                    "已安装 Shizuku，但服务尚未启动（请先在 Shizuku 内通过无线调试激活）"
                } else {
                    "未检测到 Shizuku（可按需安装并通过无线调试免 Root 启用 ADB 引擎）"
                },
            )
        }
        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(true)
        if (preV11) {
            return@withContext PhoneControlEngineStatus(
                kind = kind,
                available = false,
                detail = "Shizuku 版本过旧，请升级至 v11 及以上版本",
            )
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            return@withContext PhoneControlEngineStatus(
                kind = kind,
                available = false,
                detail = "Shizuku 运行中，点击下方「授权 Shizuku」即可启用免 Root ADB 引擎",
            )
        }
        val uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        val uidLabel = when (uid) {
            2000 -> "ADB Shell (UID 2000)"
            0 -> "Root (UID 0)"
            else -> "UID $uid"
        }
        PhoneControlEngineStatus(
            kind = kind,
            available = true,
            detail = "Shizuku 已授权就绪（$uidLabel）",
        )
    }

    override suspend fun readForegroundContext(): ForegroundAppContext? = withContext(Dispatchers.IO) {
        val svc = ensureBoundService() ?: return@withContext null
        val comp = runCatching { svc.readForegroundComponent() }.getOrNull().orEmpty().trim()
        if (comp.isEmpty()) return@withContext null
        val pkg = comp.substringBefore('/').trim()
        val act = comp.substringAfter('/', "").trim()
        if (pkg.isEmpty()) null else ForegroundAppContext(packageName = pkg, activityName = act)
    }

    override suspend fun inspectUiTree(
        screenWidth: Int,
        screenHeight: Int,
        knownForeground: ForegroundAppContext?,
    ): Result<UiTreeSnapshot> =
        withContext(Dispatchers.IO) {
            val svc = ensureBoundService()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 操控服务尚未连接或未授权"))
            val xml = runCatching { svc.dumpUiHierarchyXml() }.getOrNull().orEmpty()
            if (xml.isBlank()) {
                return@withContext Result.failure(IllegalStateException("ADB (Shizuku) uiautomator 控件树采集为空"))
            }
            val (xmlPkg, rawNodes) = PhoneControlUiTreeParser.parseUiAutomatorXml(xml)
            // 同屏检测到硬黑名单可见窗口（如分屏银行/支付/安全设置）直接上浮该黑名单包名交由门禁硬拦截。
            val blacklistedVisible = PhoneControlUiTreeParser.findHardBlacklistedVisiblePackage(rawNodes)
            if (blacklistedVisible != null) {
                return@withContext Result.success(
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
            // 以真实抓回的 xmlPkg 为第一事实源：若与传入 knownForeground 不一致，立即重读实时前台避免陈旧包名架空 postDecision。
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
            Result.success(snapshot)
        }

    override suspend fun tap(x: Int, y: Int, targetNode: UiNodeElement?): Result<Unit> =
        withContext(Dispatchers.IO) {
            val svc = ensureBoundService()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 操控服务未连接"))
            val ok = runCatching { svc.tap(x, y) }.getOrDefault(false)
            if (ok) Result.success(Unit) else Result.failure(IllegalStateException("ADB (Shizuku) 点击执行失败"))
        }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<Unit> =
        withContext(Dispatchers.IO) {
            val svc = ensureBoundService()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 操控服务未连接"))
            val ok = runCatching { svc.swipe(x1, y1, x2, y2, durationMs) }.getOrDefault(false)
            if (ok) Result.success(Unit) else Result.failure(IllegalStateException("ADB (Shizuku) 滑动执行失败"))
        }

    override suspend fun inputText(
        text: String,
        targetNode: UiNodeElement?,
        clearFirst: Boolean,
        submit: Boolean,
    ): Result<Boolean> {
        val svc = ensureBoundService()
            ?: return Result.failure(IllegalStateException("Shizuku 操控服务未连接"))
        if (targetNode != null) {
            withContext(Dispatchers.IO) {
                runCatching { svc.tap(targetNode.bounds.centerX, targetNode.bounds.centerY) }
            }
        }
        if (clearFirst) {
            withContext(Dispatchers.IO) {
                runCatching { svc.clearFocusedText() }
            }
        }
        val pasteResult = ClipboardPasteHelper.inputViaClipboardPaste(appContext, text) {
            withContext(Dispatchers.IO) {
                val ok = runCatching { svc.keyEvent(ClipboardPasteHelper.KEYCODE_PASTE) }.getOrDefault(false)
                if (ok) Result.success(Unit) else Result.failure(IllegalStateException("ADB (Shizuku) 粘贴键派发失败"))
            }
        }
        if (pasteResult.isFailure) return Result.failure(pasteResult.exceptionOrNull()!!)
        val submitted = if (submit) {
            withContext(Dispatchers.IO) {
                runCatching { svc.keyEvent(ClipboardPasteHelper.KEYCODE_ENTER) }.getOrDefault(false)
            }
        } else {
            false
        }
        return Result.success(submitted)
    }

    override suspend fun pressKey(key: PhoneControlSafeKey): Result<Unit> =
        withContext(Dispatchers.IO) {
            val svc = ensureBoundService()
                ?: return@withContext Result.failure(IllegalStateException("Shizuku 操控服务未连接"))
            val ok = runCatching { svc.keyEvent(key.androidKeyCode) }.getOrDefault(false)
            if (ok) Result.success(Unit) else Result.failure(IllegalStateException("ADB (Shizuku) 导航键执行失败"))
        }

    override suspend fun captureScreenshot(): EngineScreenshotResult = withContext(Dispatchers.IO) {
        val svc = ensureBoundService()
            ?: return@withContext EngineScreenshotResult.Failure("Shizuku 操控服务未连接")
        val isSecure = runCatching { svc.isForegroundWindowSecure() }.getOrDefault(false)
        if (isSecure) {
            return@withContext EngineScreenshotResult.BlockedSecure(
                "当前页面声明了系统 FLAG_SECURE 隐私保护，ADB (Shizuku) 引擎已拒绝截屏。",
            )
        }
        val bytes = runCatching { svc.captureScreenPng() }.getOrNull() ?: ByteArray(0)
        if (bytes.isEmpty()) {
            return@withContext EngineScreenshotResult.Failure("ADB (Shizuku) 截屏返回空数据")
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        EngineScreenshotResult.Success(
            pngBytes = bytes,
            width = bounds.outWidth.coerceAtLeast(1),
            height = bounds.outHeight.coerceAtLeast(1),
        )
    }

    /** 释放已绑定的 Shizuku UserService，用于退出或停止操控服务时回收进程。 */
    fun unbind() {
        val conn = activeConnection ?: return
        activeConnection = null
        boundService = null
        runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
    }

    private suspend fun ensureBoundService(): IPhoneControlShellService? = bindMutex.withLock {
        val existing = boundService
        if (existing != null && runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
            return@withLock existing
        }
        val ready = runCatching {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!ready) return@withLock null

        val deferred = CompletableDeferred<IPhoneControlShellService?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val iface = if (service != null && service.pingBinder()) {
                    IPhoneControlShellService.Stub.asInterface(service)
                } else {
                    null
                }
                boundService = iface
                if (!deferred.isCompleted) deferred.complete(iface)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                boundService = null
                activeConnection = null
            }
        }

        val bindOk = runCatching {
            Shizuku.bindUserService(userServiceArgs, conn)
            true
        }.onFailure { err ->
            Log.w(TAG, "Shizuku bindUserService failed: ${err.message}")
        }.getOrDefault(false)
        if (!bindOk) return@withLock null

        activeConnection = conn
        val resolved = withTimeoutOrNull(5_000L) { deferred.await() }
        if (resolved == null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
            activeConnection = null
        }
        resolved
    }

    companion object {
        private const val TAG = "ShizukuControl"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 6821
    }
}
