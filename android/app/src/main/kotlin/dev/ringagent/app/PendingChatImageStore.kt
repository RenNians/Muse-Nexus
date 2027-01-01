package dev.ringagent.app

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * 输入栏待发送图片的本机仓库。
 *
 * 选图后只在应用私有目录准备压缩副本，不写消息库、不启动外发任务；
 * 用户点移除只删除尚未发送的副本，点发送才把待发项原子移交给消息发送链路。
 * 已准备完成的列表会落盘，配置变化或进程重建后仍可继续编辑；处理中/失败的临时状态不持久化。
 */
object PendingChatImageStore {
    private const val PREFS_NAME = "pending_chat_images_v1"
    private const val KEY_READY_ITEMS = "ready_items"
    private const val MEDIA_DIR_NAME = "chat_images"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sequence = AtomicLong(0L)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _images = MutableStateFlow<List<PendingChatImage>>(emptyList())
    val images: StateFlow<List<PendingChatImage>> = _images.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices = _notices.asSharedFlow()

    @Volatile
    private var appContext: Context? = null

    private data class PreparedFile(
        val path: String,
        val mime: String,
        val timestampMs: Long,
        val wasCompressed: Boolean,
        val wasAnimated: Boolean,
    )

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val dir = File(ctx.filesDir, MEDIA_DIR_NAME).apply { mkdirs() }
        val loaded = runCatching {
            val array = JSONArray(
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_READY_ITEMS, "[]").orEmpty().ifBlank { "[]" },
            )
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val path = item.optString("path")
                    val file = File(path)
                    val validPath = file.parentFile?.canonicalFile == dir.canonicalFile
                    val mime = ChatImagePreparer.normalizeMime(item.optString("mime"))
                    if (file.isFile && file.length() > 0L && validPath && mime != null) {
                        add(
                            PendingChatImage(
                                id = item.optString("id").ifBlank { "pending_${sequence.incrementAndGet()}" },
                                state = PendingChatImageState.READY,
                                localPath = file.absolutePath,
                                mime = mime,
                                timestampMs = item.optLong("timestampMs", System.currentTimeMillis()),
                                wasCompressed = item.optBoolean("wasCompressed", false),
                                wasAnimated = item.optBoolean("wasAnimated", false),
                            ),
                        )
                    }
                }
            }.take(ChatAttachmentPolicy.MAX_PENDING_IMAGES)
        }.getOrDefault(emptyList())
        _images.value = loaded
        val known = loaded.mapNotNull { it.localPath }.toSet()
        // 上次进程在准备途中结束时可能留下未登记的临时副本，启动时顺手清理。
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("pending_") && it.absolutePath !in known }
            ?.forEach { it.delete() }
    }

    /** 接收系统多选结果并逐个在 IO 线程准备；重复调用会追加到现有待发送区。 */
    fun add(uris: List<Uri>) {
        val ctx = appContext ?: return
        if (uris.isEmpty()) return
        val current = _images.value
        val slots = (ChatAttachmentPolicy.MAX_PENDING_IMAGES - current.size).coerceAtLeast(0)
        if (slots == 0) {
            _notices.tryEmit("最多保留 ${ChatAttachmentPolicy.MAX_PENDING_IMAGES} 张待发送图片，请先移除或发送已有图片")
            return
        }
        if (uris.size > slots) {
            _notices.tryEmit("一次最多发送 ${ChatAttachmentPolicy.MAX_PENDING_IMAGES} 张图片，已保留前 $slots 张")
        }
        uris.take(slots).forEach { uri ->
            val now = System.currentTimeMillis()
            val id = "pending_${now}_${sequence.incrementAndGet()}"
            _images.value = _images.value + PendingChatImage(id = id, state = PendingChatImageState.PREPARING, timestampMs = now)
            val job = scope.launch(start = CoroutineStart.LAZY) { prepareOne(ctx, id, uri) }
            jobs[id] = job
            job.invokeOnCompletion { jobs.remove(id, job) }
            job.start()
        }
    }

    /** 叉掉一张尚未发送的图片；准备中的任务会被取消，已写入的私有副本同步删除。 */
    @Synchronized
    fun remove(id: String) {
        val item = _images.value.firstOrNull { it.id == id } ?: return
        jobs.remove(id)?.cancel()
        _images.value = _images.value.filterNot { it.id == id }
        if (item.state == PendingChatImageState.READY) item.localPath?.let { runCatching { File(it).delete() } }
        persistReady()
    }

    /**
     * 发送时原子取走已就绪项，并把临时文件改成正式聊天图片副本名。
     * 调用方仍可像以前一样按 localImagePath 重试失败消息；未被取走的失败项继续留在输入栏。
     */
    @Synchronized
    fun takeReady(ids: List<String>): List<PendingChatImage> {
        val ctx = appContext ?: return emptyList()
        if (ids.isEmpty()) return emptyList()
        val wanted = ids.toSet()
        val dir = File(ctx.filesDir, MEDIA_DIR_NAME)
        val current = _images.value
        val taken = mutableListOf<PendingChatImage>()
        for (item in current) {
            if (item.id !in wanted || item.state != PendingChatImageState.READY) continue
            val source = item.localPath?.let(::File) ?: continue
            if (!source.isFile || source.length() == 0L) continue
            val ext = ChatImagePreparer.extensionFor(item.mime ?: "image/jpeg")
            val finalFile = File(dir, "chat_${item.timestampMs}_${sequence.incrementAndGet()}.$ext")
            val finalPath = if (source.parentFile?.canonicalFile == dir.canonicalFile && source.renameTo(finalFile)) {
                finalFile.absolutePath
            } else {
                source.absolutePath
            }
            taken.add(item.copy(localPath = finalPath))
        }
        val consumed = taken.map { it.id }.toSet()
        if (consumed.isNotEmpty()) {
            _images.value = current.filterNot { it.id in consumed }
            persistReady()
        }
        return taken
    }

    private suspend fun prepareOne(ctx: Context, id: String, uri: Uri) {
        var createdPath: String? = null
        try {
            val prepared = withContext(Dispatchers.IO) {
                val resolver = ctx.contentResolver
                val declaredSize = runCatching {
                    resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                }.getOrDefault(-1L)
                if (declaredSize >= ChatImagePreparer.LARGE_FILE_WARN_BYTES) {
                    _notices.tryEmit(
                        "大文件提醒：这张图片约 ${declaredSize / (1024 * 1024)} MB，处理可能需要一些时间",
                    )
                }
                val mime = resolver.getType(uri) ?: throw IllegalArgumentException("无法识别图片格式")
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("无法读取所选图片")
                val ready = ChatImagePreparer.prepare(bytes, mime)
                val dir = File(ctx.filesDir, MEDIA_DIR_NAME).apply { mkdirs() }
                val file = File(dir, "pending_${id}.${ChatImagePreparer.extensionFor(ready.mime)}")
                createdPath = file.absolutePath
                file.writeBytes(ready.bytes)
                // 只轮转正式聊天副本；输入栏里尚未发送的 pending_* 不参与淘汰。
                dir.listFiles()
                    ?.filter { it.isFile && it.name.startsWith("chat_") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(79)
                    ?.forEach { it.delete() }
                PreparedFile(
                    path = file.absolutePath,
                    mime = ready.mime,
                    timestampMs = System.currentTimeMillis(),
                    wasCompressed = ready.wasCompressed,
                    wasAnimated = ready.wasAnimated,
                )
            }
            coroutineContext.ensureActive()
            if (_images.value.none { it.id == id }) {
                createdPath?.let { File(it).delete() }
                return
            }
            _images.value = _images.value.map { item ->
                if (item.id == id) {
                    item.copy(
                        state = PendingChatImageState.READY,
                        localPath = prepared.path,
                        mime = prepared.mime,
                        timestampMs = prepared.timestampMs,
                        wasCompressed = prepared.wasCompressed,
                        wasAnimated = prepared.wasAnimated,
                        error = null,
                    )
                } else {
                    item
                }
            }
            persistReady()
            if (prepared.wasCompressed) {
                _notices.tryEmit(
                    if (prepared.wasAnimated) "原图超过官方 2 MB 上限，已转为静态图片；动图不会保留动画"
                    else "原图超过官方 2 MB 上限，已自动压缩；发送前仍可点叉移除",
                )
            }
        } catch (cancel: CancellationException) {
            createdPath?.let { runCatching { File(it).delete() } }
            throw cancel
        } catch (error: Throwable) {
            if (_images.value.any { it.id == id }) {
                _images.value = _images.value.map { item ->
                    if (item.id == id) {
                        item.copy(
                            state = PendingChatImageState.FAILED,
                            error = ChatAttachmentPolicy.describePickFailure(error),
                        )
                    } else {
                        item
                    }
                }
            }
        }
    }

    private fun persistReady() {
        val ctx = appContext ?: return
        val array = JSONArray()
        for (item in _images.value) {
            if (item.state != PendingChatImageState.READY || item.localPath.isNullOrBlank()) continue
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("path", item.localPath)
                    .put("mime", item.mime ?: "image/jpeg")
                    .put("timestampMs", item.timestampMs)
                    .put("wasCompressed", item.wasCompressed)
                    .put("wasAnimated", item.wasAnimated),
            )
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_READY_ITEMS, array.toString())
            .apply()
    }
}
