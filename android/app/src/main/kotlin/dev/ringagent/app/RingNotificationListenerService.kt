package dev.ringagent.app

import android.app.Notification
import android.app.Person
import android.os.Bundle
import android.os.Build
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Nexus 通知与短信转发服务。
 *
 * 处理顺序：排除自身/常驻通知与群组汇总 → 按用户授权的应用决定是否处理 → 解析最新消息
 * → 本地隐私过滤 → 转发。验证码拦截先于任何转发，被拦截的正文不离开设备。
 */
class RingNotificationListenerService : NotificationListenerService() {

    private val recentFingerprints = ConcurrentHashMap<String, Long>()
    private val appLabelCache = ConcurrentHashMap<String, String>()

    // 系统回调线程只负责投递快照；解析、正则过滤、PackageManager 查询和转发全部串行在后台线程，
    // 既避免阻塞其它应用发通知，也保证同一应用的连续通知按到达顺序处理。
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RingNotifForward").apply { isDaemon = true }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connectedInstance = this
    }

    override fun onListenerDisconnected() {
        if (connectedInstance === this) connectedInstance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            worker.execute { handleNotificationPosted(sbn) }
        } catch (e: RejectedExecutionException) {
            Log.w(TAG, "Notification worker is shutting down, dropped ${sbn.packageName}")
        }
    }

    override fun onDestroy() {
        if (connectedInstance === this) connectedInstance = null
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || sbn.isOngoing) return
        val notification = sbn.notification ?: return
        val channelId = notification.channelId
        // 只记通道号，不读取或保存正文；放在授权判断之前，未开启的应用也能逐步补全真实通道。
        NotificationForwardingStore.recordObservedChannel(this, pkg, channelId)
        // 先判断应用授权，未授权的第三方通知不解析内容、不占用去重指纹。
        if (!NotificationForwardingStore.isForwardAllowed(this, pkg)) return
        if (!NotificationForwardingStore.isChannelAllowed(this, pkg, channelId)) {
            Log.i(TAG, "Skipped notification by user channel from $pkg")
            return
        }
        val extras = notification.extras ?: return

        val parsed = parseNotification(notification, extras) ?: return

        when (val decision = PrivacyRedactor.inspect(parsed.sender, parsed.body)) {
            is PrivacyRedactor.Decision.Block -> {
                NotificationForwardingStore.recordBlocked(this)
                Log.i(TAG, "Blocked sensitive notification from $pkg (${decision.reason})")
            }
            is PrivacyRedactor.Decision.Allow -> {
                val appLabel = resolveAppLabel(pkg)
                val contentType = NotificationContentClassifier.classify(
                    NotificationSignal(
                        packageName = pkg,
                        appLabel = appLabel,
                        category = notification.category,
                        channelId = channelId,
                        title = parsed.sender,
                        body = parsed.body,
                        isMessaging = extras.containsKey(Notification.EXTRA_MESSAGES),
                        isParcelPickup = decision.isParcelPickup,
                    )
                )
                // 隐私拦截永远先执行；这里只做用户主动选择的类型过滤，被过滤的通知不计数、不进入去重表。
                if (!NotificationForwardingStore.isTypeAllowed(this, contentType)) {
                    Log.i(TAG, "Skipped notification by user content type=${contentType.key} from $pkg channel=$channelId")
                    return
                }
                // 去重放在授权、隐私与类型判定之后，避免被拦截、未开启或未勾选的类别吞掉后续合法提醒。
                val now = System.currentTimeMillis()
                val fingerprint = NotificationForwardPolicy.eventFingerprint(
                    packageName = pkg,
                    notificationKey = sbn.key,
                    postTime = sbn.postTime,
                    channelId = channelId,
                    sender = parsed.sender,
                    body = parsed.body,
                )
                val prev = recentFingerprints[fingerprint]
                if (prev != null && now - prev < NotificationForwardPolicy.DUPLICATE_WINDOW_MS) return
                recentFingerprints[fingerprint] = now
                if (recentFingerprints.size > NotificationForwardPolicy.MAX_TRACKED_EVENTS) {
                    recentFingerprints.entries.removeIf { now - it.value > NotificationForwardPolicy.CLEANUP_AFTER_MS }
                }
                val tag = if (decision.isParcelPickup) "快递/外卖提醒" else contentType.messageTag
                val message = "[$tag · $appLabel]\n${decision.sanitizedText}"
                Log.i(TAG, "Submitting allowed notification from $appLabel channel=$channelId type=${contentType.key} parcel=${decision.isParcelPickup}")
                if (decision.isParcelPickup) {
                    DynamicIslandController.showAlert(
                        title = "收到$tag",
                        // 本地预览也只用脱敏后的正文，避免银行卡号/身份证号从灵动岛旁路展示。
                        message = decision.sanitizedText.replace('\n', ' ').take(60),
                        accentHex = 0xFF34D399L,
                        durationMs = 4_500L,
                    )
                }
                MuseGadgetController.getInstance(this).forwardNotificationToMuse(message) { ok ->
                    if (ok) {
                        NotificationForwardingStore.recordSent(this)
                    } else {
                        // 提交失败时释放指纹并计入失败统计，允许同一条提醒稍后重试。
                        recentFingerprints.remove(fingerprint)
                        NotificationForwardingStore.recordFailed(this)
                        Log.w(TAG, "Notification was not accepted by Muse channel from $pkg")
                    }
                }
            }
        }
    }

    private fun parseNotification(notification: Notification, extras: Bundle): ParsedNotification? {
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            extras.getBoolean("android.isGroupSummary", false)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it?.toString().orEmpty() }.orEmpty()

        // MessagingStyle 的消息记录可能包含整段对话，仅抽取元数据交给纯逻辑解析器取最新一条。
        val messages = mutableListOf<NotificationMessageParser.MessageItem>()
        runCatching {
            val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return@runCatching
            raw.forEachIndexed { index, item ->
                val bundle = item as? Bundle ?: return@forEachIndexed
                val messageText = bundle.getCharSequence("text")?.toString().orEmpty()
                if (messageText.isBlank()) return@forEachIndexed
                @Suppress("DEPRECATION")
                val senderPerson = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) bundle.getParcelable<Person>("sender_person") else null
                val sender = senderPerson?.name?.toString()?.takeIf { it.isNotBlank() }
                    ?: bundle.getCharSequence("sender")?.toString()?.takeIf { it.isNotBlank() }
                    ?: ""
                val timestamp = bundle.getLong("timestamp", 0L).takeIf { it > 0L } ?: index.toLong()
                messages += NotificationMessageParser.MessageItem(sender, messageText, timestamp)
            }
        }
        return NotificationMessageParser.parse(
            title = title,
            conversationTitle = conversationTitle,
            textLines = lines,
            bigText = bigText,
            text = text,
            messages = messages,
            isGroupSummary = isGroupSummary,
        )
    }

    private fun resolveAppLabel(pkg: String): String {
        return appLabelCache.getOrPut(pkg) {
            runCatching {
                val info = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)
        }
    }

    companion object {
        private const val TAG = "RingNotifForward"

        @Volatile
        private var connectedInstance: RingNotificationListenerService? = null

        /**
         * 查询指定应用在系统中登记的通知通道。必须在 IO 线程调用；部分厂商系统可能返回空列表或拒绝访问，
         * 调用方应把失败当作“暂无系统通道信息”，再与本机实际观察到的通道号合并，不能因此禁止开启应用。
         */
        fun queryChannels(pkg: String): Result<List<NotificationChannelInfo>> {
            val service = connectedInstance
                ?: return Result.failure(IllegalStateException("通知使用权服务尚未连接"))
            return runCatching {
                service.getNotificationChannels(pkg, Process.myUserHandle())
                    .orEmpty()
                    .map { channel ->
                        NotificationChannelInfo(
                            id = channel.id,
                            name = channel.name?.toString()?.trim().orEmpty().ifBlank { channel.id },
                            description = channel.description?.trim()?.takeIf { it.isNotEmpty() },
                            importance = channel.importance,
                        )
                    }
            }.onFailure { err ->
                // 厂商可能拒绝向第三方监听服务暴露通道元数据；详细原因只进日志，不把 Binder 信息展示给用户。
                Log.w(TAG, "queryChannels failed for $pkg: ${err.javaClass.simpleName}: ${err.message}")
            }
        }
    }
}
