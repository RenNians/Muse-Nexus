// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

/**
 * 6B 手机操控三引擎短路路由器与 TTL 状态缓存（纯 Kotlin，零 Android Framework 依赖）。
 *
 * 解决痛点：
 * 1. 旧版每执行一步操作都会串行探活全部 3 个引擎（包含冷启 `su` 进程），严重拖慢速度；
 * 2. 本路由器按 [PhoneControlEngineMode] 仅探活必要引擎并在首个就绪引擎处立刻短路；
 * 3. 对探活结果做短时 TTL 缓存（默认 15 秒），并在模式切换、动作失败或权限变更时立即失效；
 * 4. 统一裁决「混合加速读屏」：选定 Root / Shizuku 执行操作但无障碍恰好在线时，优先用无障碍只读抓树（~20-50ms）。
 */
class PhoneControlEngineRouter(
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class CachedStatus(
        val status: PhoneControlEngineStatus,
        val fetchedAtMs: Long,
    )

    private val cacheLock = Any()
    private val statusCache = HashMap<PhoneControlEngineKind, CachedStatus>(4)

    /**
     * 按用户所选引擎模式返回需要按顺序尝试的最小候选引擎列表（短路顺序）。
     */
    fun candidateOrder(mode: PhoneControlEngineMode): List<PhoneControlEngineKind> = when (mode) {
        PhoneControlEngineMode.ACCESSIBILITY_ONLY -> listOf(PhoneControlEngineKind.ACCESSIBILITY)
        PhoneControlEngineMode.SHIZUKU_ONLY -> listOf(PhoneControlEngineKind.SHIZUKU)
        PhoneControlEngineMode.ROOT_ONLY -> listOf(PhoneControlEngineKind.ROOT)
        PhoneControlEngineMode.AUTO -> listOf(
            PhoneControlEngineKind.ACCESSIBILITY,
            PhoneControlEngineKind.SHIZUKU,
            PhoneControlEngineKind.ROOT,
        )
    }

    /**
     * 短路解析当前首个就绪引擎：
     * - 无障碍服务本身是纯内存状态检查，始终实时核验不走过期缓存；
     * - Shizuku / Root 在 TTL 内命中可用缓存时直接复用，彻底避免每步触发 Binder / `su` 探活。
     */
    suspend fun resolveReadyEngine(
        mode: PhoneControlEngineMode,
        probe: suspend (PhoneControlEngineKind) -> PhoneControlEngineStatus,
    ): PhoneControlEngineKind? {
        for (kind in candidateOrder(mode)) {
            val status = getOrProbeStatus(kind, forceRefresh = kind == PhoneControlEngineKind.ACCESSIBILITY, probe = probe)
            if (status.available) return kind
        }
        return null
    }

    /** 探测全部三个引擎状态并刷新缓存（供 6B 设置页展示全部引擎健康度）。 */
    suspend fun probeAllStatuses(
        forceRefresh: Boolean = true,
        probe: suspend (PhoneControlEngineKind) -> PhoneControlEngineStatus,
    ): List<PhoneControlEngineStatus> {
        val kinds = listOf(
            PhoneControlEngineKind.ACCESSIBILITY,
            PhoneControlEngineKind.SHIZUKU,
            PhoneControlEngineKind.ROOT,
        )
        return kinds.map { kind ->
            getOrProbeStatus(kind, forceRefresh = forceRefresh, probe = probe)
        }
    }

    /**
     * 判断是否应启用「跨引擎混合加速读屏」：
     * 当执行引擎为 Root 或 Shizuku、且零 Root 无障碍操控服务当前已连接时，
     * 读前台上下文与抓控件树优先走无障碍内存 IPC（~20–50ms），写动作依然 100% 走所选特权引擎。
     */
    fun shouldUseAccessibilityHybridRead(
        selectedEngine: PhoneControlEngineKind,
        accessibilityConnected: Boolean,
    ): Boolean = accessibilityConnected && selectedEngine != PhoneControlEngineKind.ACCESSIBILITY

    /** 使指定引擎缓存立即失效（用于单引擎执行失败或权限状态变更）。 */
    fun invalidate(kind: PhoneControlEngineKind) {
        synchronized(cacheLock) {
            statusCache.remove(kind)
        }
    }

    /** 清空全部探活缓存（用于切换模式、释放连接或设置页强制刷新）。 */
    fun invalidateAll() {
        synchronized(cacheLock) {
            statusCache.clear()
        }
    }

    private suspend fun getOrProbeStatus(
        kind: PhoneControlEngineKind,
        forceRefresh: Boolean,
        probe: suspend (PhoneControlEngineKind) -> PhoneControlEngineStatus,
    ): PhoneControlEngineStatus {
        val now = nowMs()
        if (!forceRefresh) {
            val cached = synchronized(cacheLock) { statusCache[kind] }
            if (cached != null && now - cached.fetchedAtMs in 0L until cacheTtlMs) {
                return cached.status
            }
        }
        val fresh = probe(kind)
        synchronized(cacheLock) {
            statusCache[kind] = CachedStatus(status = fresh, fetchedAtMs = nowMs())
        }
        return fresh
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MS = 15_000L
    }
}
