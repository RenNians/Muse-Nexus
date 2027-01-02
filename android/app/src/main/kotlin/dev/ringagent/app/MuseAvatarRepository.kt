// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import jp.nuits.muse.protocol.AvatarSync
import jp.nuits.muse.protocol.LinkSession
import jp.nuits.muse.protocol.NoiseHeader
import jp.nuits.muse.protocol.NoiseServiceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 云端 Muse 专属官方形象的本机缓存快照（支持浅/深双底色与全部 6 种行为状态动画）。
 *
 * 与用户在 Muse 官方端配置的专属形象实时保持一致：
 * - 云端 `updated_ms` 变更时自动增量更新；
 * - 离线或未同步时优雅回退至本机已有缓存或首字母徽章。
 */
data class MuseAvatarState(
    val ownerKey: String = "",
    val revision: String = "",
    val stillByTone: Map<MuseAvatarTone, String> = emptyMap(),
    val clipsByKind: Map<MuseAvatarClipKind, Map<MuseAvatarTone, String>> = emptyMap(),
    val portraitCrop: NormalizedPortraitCrop? = null,
    val stillVersion: Long = 0L,
    val syncing: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
) {
    /** 兼容旧调用点：返回默认可用的静态立绘路径。 */
    val stillPath: String?
        get() = MuseAvatarPolicy.selectBestStillPath(stillByTone, preferDark = false, fileExists = ::isValidFile)

    /** 兼容旧调用点：返回待机动态短片路径。 */
    val idleClipPath: String?
        get() = MuseAvatarPolicy.selectBestClipPath(
            clipsByKind,
            MuseAvatarClipKind.IDLE,
            preferDark = false,
            fileExists = ::isValidFile,
        )

    /** 兼容旧调用点：返回唤醒动态短片路径。 */
    val wakingClipPath: String?
        get() = clipsByKind[MuseAvatarClipKind.WAKING]?.values?.firstOrNull(::isValidFile)

    /** 兼容旧调用点：返回工作动态短片路径。 */
    val workingClipPath: String?
        get() = clipsByKind[MuseAvatarClipKind.WORKING]?.values?.firstOrNull(::isValidFile)

    val hasStillImage: Boolean
        get() = stillByTone.values.any(::isValidFile)

    val availableClipKinds: Set<MuseAvatarClipKind>
        get() = clipsByKind.filterValues { toneMap -> toneMap.values.any(::isValidFile) }.keys

    val hasAnyClip: Boolean
        get() = availableClipKinds.isNotEmpty()

    val hasAnyMedia: Boolean
        get() = hasStillImage || hasAnyClip

    fun bestStillPath(preferDark: Boolean): String? =
        MuseAvatarPolicy.selectBestStillPath(stillByTone, preferDark = preferDark, fileExists = ::isValidFile)

    fun bestClipPath(desired: MuseAvatarClipKind, preferDark: Boolean): String? =
        MuseAvatarPolicy.selectBestClipPath(clipsByKind, desired, preferDark = preferDark, fileExists = ::isValidFile)

    private fun isValidFile(path: String): Boolean = path.isNotBlank() && File(path).isFile
}

/**
 * 官方 Muse 专属形象同步仓库（直连 `/api/gadget/identity` 全量同步 6 种行为动画与浅/深双底色）。
 *
 * 职责边界：
 * - 启动时立即回读 `noBackupFilesDir/muse_avatar` 中的已缓存素材（兼容旧版 SDK 缓存目录），零等待首屏展示；
 * - 通道注册成功或用户手动刷新时，后台异步拉取静态高清立绘（light/dark）及全部可用行为动画短片；
 * - 自动分析立绘主体包围盒并缓存归一化肖像裁切区域，供静态头像、动态头像与桌面小组件共享；
 * - 同时维护实时 `agent.status` 活动态流，使形象动画跟随 Muse 当前任务自动切换。
 */
object MuseAvatarRepository {

    private const val TAG = "MuseAvatar"
    private const val AVATAR_DIR_NAME = "muse_avatar"
    private const val V2_SUBDIR = "v2"
    private const val V2_MANIFEST_NAME = "manifest_v2.json"
    private const val DEFAULT_STILL_EDGE = 512
    private const val RANGE_CHUNK_BYTES = 262_144
    private const val MAX_STILL_BYTES = 4 * 1024 * 1024
    private const val MAX_CLIP_BYTES = 8 * 1024 * 1024
    private val rangeHeaderRegex = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val _state = MutableStateFlow(MuseAvatarState())
    val state: StateFlow<MuseAvatarState> = _state.asStateFlow()

    private val _liveActivity = MutableStateFlow(MuseAvatarLiveActivity())
    val liveActivity: StateFlow<MuseAvatarLiveActivity> = _liveActivity.asStateFlow()

    @Volatile
    private var syncJob: Job? = null

    @Volatile
    private var activeSyncOwnerKey: String? = null

    @Volatile
    private var onAvatarUpdatedListener: ((Context) -> Unit)? = null

    private data class CachedEntry(
        val fileName: String,
        val url: String,
        val etag: String?,
    )

    private data class DiskCacheV2(
        val ownerKey: String,
        val revision: String,
        val entries: Map<String, CachedEntry>,
    )

    /** 注册形象更新后的回调（例如通知 4×2 / 2×2 桌面小组件刷新位图）。 */
    fun setOnAvatarUpdatedListener(listener: ((Context) -> Unit)?) {
        onAvatarUpdatedListener = listener
    }

    /** 构造与配对节点及云端容器绑定的隔离缓存键，切换账号或重新配对时自动替换缓存。 */
    fun buildOwnerKey(nodeId: String, vmId: String?): String {
        val cleanNode = nodeId.trim().ifBlank { "default" }
        val cleanVm = vmId?.trim().orEmpty()
        return if (cleanVm.isBlank()) cleanNode else "$cleanNode:$cleanVm"
    }

    /** 更新云端实时推送的 Muse 行为活动态，驱动动态形象在不同动作短片之间切换。 */
    fun updateLiveActivity(
        activityCode: String?,
        activityText: String?,
        isBusy: Boolean,
        isWaking: Boolean = false,
    ) {
        val next = MuseAvatarLiveActivity(
            activityCode = activityCode?.trim()?.ifBlank { null },
            activityText = activityText?.trim()?.ifBlank { null },
            isBusy = isBusy,
            isWaking = isWaking,
            updatedAtMs = System.currentTimeMillis(),
        )
        if (_liveActivity.value.activityCode == next.activityCode &&
            _liveActivity.value.activityText == next.activityText &&
            _liveActivity.value.isBusy == next.isBusy &&
            _liveActivity.value.isWaking == next.isWaking
        ) {
            return
        }
        _liveActivity.value = next
    }

    /** 连接断开或解绑时重置实时活动态回待机。 */
    fun resetLiveActivity() {
        _liveActivity.value = MuseAvatarLiveActivity()
    }

    /** 应用冷启动时同步读取本机磁盘缓存，确保聊天顶栏、通话页与小组件首帧即可显示头像。 */
    fun warmLoadCached(context: Context, ownerKey: String) {
        if (ownerKey.isBlank()) return
        val app = context.applicationContext
        runCatching {
            val v2 = loadDiskCacheV2(app, ownerKey)
            if (v2 != null && v2.entries.isNotEmpty()) {
                publishFromDiskCacheV2(app, v2, syncing = false, updatedNow = false)
                return
            }
            // 平滑兼容旧版 AvatarSync 缓存，避免升级首帧闪烁空头像。
            val legacy = AvatarSync.loadCached(avatarRootDir(app), ownerKey)
            if (legacy.hasAnyMedia) {
                val stillMap = legacy.stillFile?.takeIf { it.isFile }?.let {
                    mapOf(MuseAvatarTone.LIGHT to it.absolutePath)
                }.orEmpty()
                val clipMap = buildMap<MuseAvatarClipKind, Map<MuseAvatarTone, String>> {
                    legacy.idleClip?.takeIf { it.isFile }?.let {
                        put(MuseAvatarClipKind.IDLE, mapOf(MuseAvatarTone.LIGHT to it.absolutePath))
                    }
                    legacy.wakingClip?.takeIf { it.isFile }?.let {
                        put(MuseAvatarClipKind.WAKING, mapOf(MuseAvatarTone.LIGHT to it.absolutePath))
                    }
                    legacy.workingClip?.takeIf { it.isFile }?.let {
                        put(MuseAvatarClipKind.WORKING, mapOf(MuseAvatarTone.LIGHT to it.absolutePath))
                    }
                }
                val crop = stillMap.values.firstOrNull()?.let(::detectPortraitCropFromStill)
                _state.value = MuseAvatarState(
                    ownerKey = legacy.ownerKey,
                    revision = legacy.revision,
                    stillByTone = stillMap,
                    clipsByKind = clipMap,
                    portraitCrop = crop,
                    stillVersion = legacy.stillVersion.coerceAtLeast(1L),
                    syncing = false,
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "warmLoadCached failed: ${err.message}")
        }
    }

    /**
     * 通过已认证的官方 Noise XX 会话异步同步 Muse 全部最新专属形象（6 种行为动画 × 浅/深双底色）。
     */
    fun syncFromSession(
        context: Context,
        link: LinkSession,
        ownerKey: String,
    ) {
        if (ownerKey.isBlank() || !link.isReadyAndOpen) return
        // 同一个账号/VM 的同步任务正在进行时直接复用，避免连续 Registered 事件无谓取消并重下。
        if (syncJob?.isActive == true && activeSyncOwnerKey == ownerKey) {
            return
        }
        val app = context.applicationContext
        syncJob?.cancel()
        activeSyncOwnerKey = ownerKey
        syncJob = scope.launch {
            syncMutex.withLock {
                _state.value = _state.value.copy(syncing = true)
                try {
                    val v2Dir = v2Dir(app).apply { mkdirs() }
                    clearV2UnlessOwner(app, ownerKey)
                    val previous = loadDiskCacheV2(app, ownerKey) ?: DiskCacheV2(ownerKey, "", emptyMap())

                    val (status, body) = link.request(
                        method = "GET",
                        path = MuseAvatarPolicy.IDENTITY_PATH,
                        body = ByteArray(0),
                        headers = gadgetHeaders(),
                        service = NoiseServiceType.GADGET,
                        timeoutMs = 15_000L,
                    )
                    if (status !in 200..299) {
                        _state.value = _state.value.copy(syncing = false)
                        Log.w(TAG, "Identity fetch returned HTTP $status")
                        return@withLock
                    }

                    val jsonText = body.decodeToString(throwOnInvalidSequence = true)
                    val parsed = MuseAvatarPolicy.parseIdentityManifest(jsonText, targetStillEdge = DEFAULT_STILL_EDGE)
                    if (parsed == null) {
                        _state.value = _state.value.copy(syncing = false)
                        Log.w(TAG, "Identity payload missing valid avatar manifest")
                        return@withLock
                    }

                    val desiredEntries = linkedMapOf<String, Pair<String, Boolean>>() // key -> (url, isStill)
                    parsed.stillUrls.forEach { (tone, url) ->
                        desiredEntries[stillSlotKey(tone)] = url to true
                    }
                    parsed.clipUrls.forEach { (kind, toneMap) ->
                        toneMap.forEach { (tone, url) ->
                            desiredEntries[clipSlotKey(kind, tone)] = url to false
                        }
                    }

                    val nextEntries = previous.entries.toMutableMap()
                    // 移除云端已下线的旧变体条目
                    nextEntries.keys.retainAll(desiredEntries.keys)
                    var anyChanged = nextEntries.size != previous.entries.size || parsed.revision != previous.revision

                    // 先优先同步静态图（让头像与桌面小组件最快更新），再逐个增量拉取全部动态短片
                    val orderedTasks = desiredEntries.entries.sortedByDescending { it.value.second }
                    for ((slotKey, urlAndType) in orderedTasks) {
                        if (!link.isReadyAndOpen) break
                        val (url, isStill) = urlAndType
                        val old = previous.entries[slotKey]
                        val oldFile = old?.let { File(v2Dir, it.fileName) }
                        val needFetch = old == null ||
                            oldFile == null ||
                            !oldFile.isFile ||
                            oldFile.length() <= 0L ||
                            old.url != url ||
                            parsed.revision.isEmpty() ||
                            parsed.revision != previous.revision

                        if (!needFetch) continue

                        val ext = if (isStill) "webp" else "mp4"
                        val maxBytes = if (isStill) MAX_STILL_BYTES else MAX_CLIP_BYTES
                        val target = File(v2Dir, "${slotKey}_${UUID.randomUUID().toString().take(8)}.$ext")
                        val downloaded = try {
                            downloadAsset(link, url, target, maxBytes, old)
                        } catch (ce: CancellationException) {
                            runCatching { target.delete() }
                            throw ce
                        } catch (err: Throwable) {
                            runCatching { target.delete() }
                            Log.w(TAG, "Avatar asset $slotKey sync failed: ${err.message}")
                            null
                        }

                        if (downloaded != null) {
                            nextEntries[slotKey] = downloaded
                            anyChanged = true
                            // 静态图刚落地就先发布一次，让界面和桌面小组件秒速刷新，无需等所有 MP4 下完
                            if (isStill) {
                                val partial = DiskCacheV2(ownerKey, parsed.revision, nextEntries.toMap())
                                saveDiskCacheV2(app, partial)
                                publishFromDiskCacheV2(app, partial, syncing = true, updatedNow = true)
                                notifyAvatarUpdated(app)
                            }
                        }
                    }

                    val finalCache = DiskCacheV2(ownerKey, parsed.revision, nextEntries)
                    if (anyChanged) {
                        saveDiskCacheV2(app, finalCache)
                        pruneOrphanFiles(v2Dir, finalCache)
                    }
                    publishFromDiskCacheV2(app, finalCache, syncing = false, updatedNow = anyChanged)
                    if (anyChanged) {
                        notifyAvatarUpdated(app)
                    }
                    val snap = _state.value
                    Log.i(
                        TAG,
                        "Avatar synced rev=${snap.revision} stills=${snap.stillByTone.keys.map { it.wireKey }} " +
                            "clips=${snap.clipsByKind.entries.joinToString { "${it.key.wireKey}:${it.value.keys.map { t -> t.wireKey }}" }}",
                    )
                } catch (ce: CancellationException) {
                    _state.value = _state.value.copy(syncing = false)
                    throw ce
                } catch (err: Throwable) {
                    _state.value = _state.value.copy(syncing = false)
                    Log.w(TAG, "Avatar sync failed: ${err.message}")
                } finally {
                    if (activeSyncOwnerKey == ownerKey) {
                        activeSyncOwnerKey = null
                    }
                }
            }
        }
    }

    /** 解除配对时清除所有已缓存的官方形象素材并重置内存状态。 */
    fun clear(context: Context) {
        syncJob?.cancel()
        syncJob = null
        activeSyncOwnerKey = null
        val app = context.applicationContext
        runCatching { AvatarSync.clearCache(avatarRootDir(app)) }
        runCatching { v2Dir(app).deleteRecursively() }
        _state.value = MuseAvatarState()
        _liveActivity.value = MuseAvatarLiveActivity()
        notifyAvatarUpdated(app)
    }

    private fun avatarRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, AVATAR_DIR_NAME)

    private fun v2Dir(context: Context): File =
        File(avatarRootDir(context), V2_SUBDIR)

    private fun v2ManifestFile(context: Context): File =
        File(v2Dir(context), V2_MANIFEST_NAME)

    private fun stillSlotKey(tone: MuseAvatarTone): String = "still_${tone.wireKey}"

    private fun clipSlotKey(kind: MuseAvatarClipKind, tone: MuseAvatarTone): String =
        "clip_${kind.wireKey}_${tone.wireKey}"

    private fun gadgetHeaders(extra: List<NoiseHeader> = emptyList()): List<NoiseHeader> = extra + listOf(
        NoiseHeader("x-request-id", UUID.randomUUID().toString()),
        NoiseHeader("x-app-id", "musegadget"),
    )

    private fun strongEtag(value: String?): String? = value?.takeIf { tag ->
        tag.length in 2..95 &&
            tag.first() == '"' &&
            tag.last() == '"' &&
            tag.substring(1, tag.lastIndex).all { it in '!'..'~' && it != '"' && it != '\\' }
    }

    private suspend fun downloadAsset(
        session: LinkSession,
        path: String,
        target: File,
        maxBytes: Int,
        previous: CachedEntry?,
    ): CachedEntry {
        val knownEtag = if (previous?.url == path) strongEtag(previous.etag) else null
        var total: Int? = null
        var etag: String? = null
        var retries = 0
        var offset = 0

        target.outputStream().use { out ->
            while (offset < maxBytes) {
                val end = minOf(offset + RANGE_CHUNK_BYTES, total ?: maxBytes) - 1
                val headers = mutableListOf(NoiseHeader("Range", "bytes=$offset-$end"))
                if (offset == 0 && knownEtag != null) {
                    headers.add(NoiseHeader("If-None-Match", knownEtag))
                }
                var retryAfterSec = 0L
                val status = withTimeoutOrNull(20_000L) {
                    val stream = session.openStreamRequest(
                        "GET",
                        path,
                        gadgetHeaders(headers),
                        NoiseServiceType.GADGET,
                        maxBytes,
                        coalesce = true,
                    )
                    try {
                        stream.halfClose()
                        val code = stream.awaitStatus()
                        fun header(key: String): String? =
                            stream.responseHeaders.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.trim()

                        val tag = header("ETag")
                        if (code == 304 && offset == 0 && knownEtag != null && (tag == null || tag == knownEtag)) {
                            return@withTimeoutOrNull code
                        }
                        if (code == 202 && offset == 0) {
                            retryAfterSec = (header("Retry-After")?.toLongOrNull()?.takeIf { it > 0 } ?: 5L)
                                .coerceIn(2L, 60L)
                            return@withTimeoutOrNull code
                        }
                        if (offset == 0) {
                            etag = tag
                        } else if (etag != tag) {
                            throw IOException("Avatar ETag changed mid-transfer")
                        }
                        val range = header("Content-Range")
                        val expected = when {
                            code == 206 -> {
                                val parts = rangeHeaderRegex.matchEntire(range.orEmpty())?.groupValues
                                    ?: throw IOException("Missing avatar Content-Range")
                                val size = parts[3].toIntOrNull() ?: throw IOException("Invalid avatar size")
                                val last = minOf(end, size - 1)
                                if (size !in (offset + 1)..maxBytes ||
                                    (total != null && total != size) ||
                                    parts[1].toIntOrNull() != offset ||
                                    parts[2].toIntOrNull() != last
                                ) {
                                    throw IOException("Inconsistent avatar range")
                                }
                                total = size
                                last - offset + 1
                            }
                            code == 200 && offset == 0 && range == null -> null
                            else -> throw IOException("Unexpected avatar HTTP status $code")
                        }
                        var received = 0
                        while (true) {
                            val chunk = stream.readChunk() ?: break
                            if (chunk.size > (expected ?: maxBytes) - received) {
                                throw IOException("Avatar asset exceeds limit")
                            }
                            out.write(chunk)
                            received += chunk.size
                        }
                        if (received == 0 || (expected != null && received != expected)) {
                            throw IOException("Incomplete avatar chunk")
                        }
                        offset += received
                        code
                    } finally {
                        stream.close()
                    }
                } ?: throw IOException("Timed out downloading avatar asset")

                if (status == 304 && previous != null) {
                    runCatching { target.delete() }
                    return previous
                }
                if (status == 202) {
                    if (++retries > 3) throw IOException("Avatar asset still pending on server")
                    delay(retryAfterSec * 1_000L)
                } else if (status == 200 || offset == total) {
                    break
                }
            }
            out.fd.sync()
        }
        return CachedEntry(fileName = target.name, url = path, etag = strongEtag(etag))
    }

    private fun clearV2UnlessOwner(context: Context, ownerKey: String) {
        val mf = v2ManifestFile(context)
        if (!mf.isFile) return
        val cachedOwner = runCatching { JSONObject(mf.readText()).optString("owner_key", "") }.getOrDefault("")
        if (cachedOwner != ownerKey) {
            runCatching { v2Dir(context).deleteRecursively() }
        }
    }

    private fun loadDiskCacheV2(context: Context, ownerKey: String): DiskCacheV2? {
        val mf = v2ManifestFile(context)
        if (!mf.isFile) return null
        val dir = v2Dir(context)
        return runCatching {
            val root = JSONObject(mf.readText())
            if (root.optString("owner_key", "") != ownerKey) return null
            val revision = root.optString("revision", "")
            val entriesObj = root.optJSONObject("entries") ?: return null
            val map = linkedMapOf<String, CachedEntry>()
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = entriesObj.optJSONObject(key) ?: continue
                val fileName = item.optString("file", "")
                val url = item.optString("url", "")
                val etag = item.optString("etag", "").ifBlank { null }
                val file = File(dir, fileName)
                if (fileName.isNotBlank() && url.isNotBlank() && file.isFile && file.length() > 0L) {
                    map[key] = CachedEntry(fileName = fileName, url = url, etag = etag)
                }
            }
            DiskCacheV2(ownerKey = ownerKey, revision = revision, entries = map)
        }.getOrNull()
    }

    private fun saveDiskCacheV2(context: Context, cache: DiskCacheV2) {
        val dir = v2Dir(context).apply { mkdirs() }
        val entriesJson = JSONObject()
        cache.entries.forEach { (key, entry) ->
            entriesJson.put(
                key,
                JSONObject()
                    .put("file", entry.fileName)
                    .put("url", entry.url)
                    .put("etag", entry.etag ?: ""),
            )
        }
        val payload = JSONObject()
            .put("owner_key", cache.ownerKey)
            .put("revision", cache.revision)
            .put("entries", entriesJson)
        val tmp = File(dir, "$V2_MANIFEST_NAME.tmp")
        tmp.writeText(payload.toString())
        val target = v2ManifestFile(context)
        if (!tmp.renameTo(target)) {
            target.writeText(payload.toString())
            runCatching { tmp.delete() }
        }
    }

    private fun pruneOrphanFiles(dir: File, active: DiskCacheV2) {
        val keep = active.entries.values.mapTo(HashSet()) { it.fileName }
        keep += V2_MANIFEST_NAME
        dir.listFiles()?.forEach { f ->
            if (f.name !in keep) {
                runCatching { f.delete() }
            }
        }
    }

    private fun publishFromDiskCacheV2(
        context: Context,
        cache: DiskCacheV2,
        syncing: Boolean,
        updatedNow: Boolean,
    ) {
        val dir = v2Dir(context)
        val stillByTone = linkedMapOf<MuseAvatarTone, String>()
        for (tone in MuseAvatarTone.entries) {
            val entry = cache.entries[stillSlotKey(tone)] ?: continue
            val file = File(dir, entry.fileName)
            if (file.isFile && file.length() > 0L) {
                stillByTone[tone] = file.absolutePath
            }
        }

        val clipsByKind = linkedMapOf<MuseAvatarClipKind, Map<MuseAvatarTone, String>>()
        for (kind in MuseAvatarClipKind.entries) {
            val toneMap = linkedMapOf<MuseAvatarTone, String>()
            for (tone in MuseAvatarTone.entries) {
                val entry = cache.entries[clipSlotKey(kind, tone)] ?: continue
                val file = File(dir, entry.fileName)
                if (file.isFile && file.length() > 0L) {
                    toneMap[tone] = file.absolutePath
                }
            }
            if (toneMap.isNotEmpty()) {
                clipsByKind[kind] = toneMap
            }
        }

        val prev = _state.value
        val sampleStill = stillByTone[MuseAvatarTone.LIGHT] ?: stillByTone[MuseAvatarTone.DARK]
        val crop = if (sampleStill != null && (updatedNow || prev.portraitCrop == null || prev.revision != cache.revision)) {
            detectPortraitCropFromStill(sampleStill)
        } else {
            prev.portraitCrop
        }
        val nextVersion = if (updatedNow) prev.stillVersion + 1L else prev.stillVersion.coerceAtLeast(1L)

        _state.value = MuseAvatarState(
            ownerKey = cache.ownerKey,
            revision = cache.revision,
            stillByTone = stillByTone,
            clipsByKind = clipsByKind,
            portraitCrop = crop,
            stillVersion = nextVersion,
            syncing = syncing,
            lastSyncedAtMs = if (updatedNow) System.currentTimeMillis() else prev.lastSyncedAtMs,
        )
    }

    /**
     * 采样立绘四角背景色并扫描非背景主体包围盒，推导出通用的上半身肖像归一化裁切框。
     * 仅在下采样小图（<= 160px）上扫描，耗时 < 3ms，不占用 UI 线程。
     */
    private fun detectPortraitCropFromStill(path: String): NormalizedPortraitCrop? = runCatching {
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > 160 && bounds.outHeight / sample > 160) {
            sample *= 2
        }
        val bmp = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null

        try {
            val w = bmp.width
            val h = bmp.height
            if (w < 8 || h < 8) return null
            val corners = listOf(
                bmp.getPixel(1, 1),
                bmp.getPixel(w - 2, 1),
                bmp.getPixel(1, h - 2),
                bmp.getPixel(w - 2, h - 2),
            )
            // 使用左上角与右上角平均色作为均匀背景参考（立绘顶部两角几乎恒为背景）
            val bgR = (((corners[0] shr 16) and 0xFF) + ((corners[1] shr 16) and 0xFF)) / 2
            val bgG = (((corners[0] shr 8) and 0xFF) + ((corners[1] shr 8) and 0xFF)) / 2
            val bgB = ((corners[0] and 0xFF) + (corners[1] and 0xFF)) / 2

            var minX = w
            var minY = h
            var maxX = 0
            var maxY = 0
            var foregroundCount = 0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val px = bmp.getPixel(x, y)
                    val a = (px ushr 24) and 0xFF
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    if (!MuseAvatarPolicy.isNearBackgroundColor(r, g, b, a, bgR, bgG, bgB)) {
                        foregroundCount++
                        if (x < minX) minX = x
                        if (y < minY) minY = y
                        if (x > maxX) maxX = x
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (foregroundCount < 24 || maxX <= minX || maxY <= minY) {
                return NormalizedPortraitCrop(0f, 0f, 1f, 1f)
            }
            val rect = MuseAvatarPolicy.computePortraitCrop(
                imageWidth = w,
                imageHeight = h,
                subjectLeft = minX,
                subjectTop = minY,
                subjectRight = maxX + 1,
                subjectBottom = maxY + 1,
            )
            MuseAvatarPolicy.toNormalizedCrop(w, h, rect).takeIf { it.isValid }
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    private fun notifyAvatarUpdated(context: Context) {
        runCatching { onAvatarUpdatedListener?.invoke(context) }
    }
}
