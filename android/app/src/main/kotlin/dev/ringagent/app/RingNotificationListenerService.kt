package dev.ringagent.app

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Build
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Nexus 通知与短信转发服务。
 *
 * 处理顺序：排除自身通知 → 记录应用与通道活跃 → 总开关与应用/通道授权判断 → 系统噪音剥离
 * → 智能群组汇总与多字段正文解析 → 本地隐私脱敏/验证码拦截 → 7 类内容筛选 → 事件去重 → 串行转发。
 * 所有环节都会写入固定上限 50 条的内存环形诊断表，未授权或敏感拦截通知绝不留存正文。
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
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        if (connectedInstance === this) {
            connectedInstance = null
            _isConnected.value = false
        }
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
        if (connectedInstance === this) {
            connectedInstance = null
            _isConnected.value = false
        }
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val notification = sbn.notification ?: return
        val channelId = notification.channelId

        // 即使尚未开启应用转发，也记录应用包名与通道号（不读正文），
        // 方便用户在「应用管理」的「近期收到」中快速定位并授权。
        if (!sbn.isOngoing) {
            NotificationForwardingStore.recordObservedActivity(this, pkg, channelId)
        } else {
            NotificationForwardingStore.recordObservedChannel(this, pkg, channelId)
        }

        // 总开关关闭时保持安静，不解析正文也不刷诊断列表。
        if (!NotificationForwardingStore.isEnabled(this)) return

        val appLabel = resolveAppLabel(pkg)
        if (!NotificationForwardingStore.isAppEnabled(this, pkg)) {
            // 未授权应用的常驻后台/播放控制条不刷屏诊断表，其余普通通知记录一条不含正文的诊断以支持一键开启。
            if (!sbn.isOngoing) {
                NotificationDiagnosticsStore.record(
                    packageName = pkg,
                    appLabel = appLabel,
                    channelId = channelId,
                    contentType = null,
                    outcome = NotificationDiagnosticOutcome.BLOCKED,
                    blockKind = NotificationDiagnosticBlockKind.APP_NOT_ALLOWED,
                    reason = "应用未开启转发",
                )
            }
            return
        }

        if (!NotificationForwardingStore.isChannelAllowed(this, pkg, channelId)) {
            NotificationDiagnosticsStore.record(
                packageName = pkg,
                appLabel = appLabel,
                channelId = channelId,
                contentType = null,
                outcome = NotificationDiagnosticOutcome.BLOCKED,
                blockKind = NotificationDiagnosticBlockKind.CHANNEL_DISABLED,
                reason = "该通知通道已手动关闭（${channelId ?: "默认"}）",
            )
            Log.i(TAG, "Skipped notification by user channel from $pkg")
            return
        }

        val extras = notification.extras ?: Bundle.EMPTY
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val rawBody = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

        val noiseReason = NotificationNoiseFilter.detectNoise(
            NotificationNoiseSignal(
                isOngoing = sbn.isOngoing,
                category = notification.category,
                template = extras.getString(Notification.EXTRA_TEMPLATE),
                hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
                progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
                progressIndeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false),
                channelId = channelId,
                title = rawTitle,
                body = rawBody,
            )
        )
        if (noiseReason != null) {
            NotificationDiagnosticsStore.record(
                packageName = pkg,
                appLabel = appLabel,
                channelId = channelId,
                contentType = null,
                outcome = NotificationDiagnosticOutcome.BLOCKED,
                blockKind = NotificationDiagnosticBlockKind.NOISE_FILTERED,
                reason = noiseReason,
            )
            return
        }

        val parseOutcome = parseNotification(sbn, notification, extras, appLabel)
        val parsed = when (parseOutcome) {
            is NotificationMessageParser.ParseOutcome.Parsed -> parseOutcome.notification
            is NotificationMessageParser.ParseOutcome.Skipped -> {
                NotificationDiagnosticsStore.record(
                    packageName = pkg,
                    appLabel = appLabel,
                    channelId = channelId,
                    contentType = null,
                    outcome = NotificationDiagnosticOutcome.BLOCKED,
                    blockKind = NotificationDiagnosticBlockKind.PARSE_EMPTY,
                    reason = parseOutcome.reason,
                )
                return
            }
        }

        when (val decision = PrivacyRedactor.inspect(parsed.sender, parsed.body)) {
            is PrivacyRedactor.Decision.Block -> {
                NotificationForwardingStore.recordBlocked(this)
                NotificationDiagnosticsStore.record(
                    packageName = pkg,
                    appLabel = appLabel,
                    channelId = channelId,
                    contentType = null,
                    outcome = NotificationDiagnosticOutcome.BLOCKED,
                    blockKind = NotificationDiagnosticBlockKind.PRIVACY_REDACTED,
                    reason = decision.reason,
                )
                Log.i(TAG, "Blocked sensitive notification from $pkg (${decision.reason})")
            }
            is PrivacyRedactor.Decision.Allow -> {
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
                    NotificationDiagnosticsStore.record(
                        packageName = pkg,
                        appLabel = appLabel,
                        channelId = channelId,
                        contentType = contentType,
                        outcome = NotificationDiagnosticOutcome.BLOCKED,
                        blockKind = NotificationDiagnosticBlockKind.TYPE_DISABLED,
                        reason = "已关闭「${contentType.label}」类型",
                        sanitizedPreview = decision.sanitizedText,
                    )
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
                if (prev != null && now - prev < NotificationForwardPolicy.DUPLICATE_WINDOW_MS) {
                    NotificationDiagnosticsStore.record(
                        packageName = pkg,
                        appLabel = appLabel,
                        channelId = channelId,
                        contentType = contentType,
                        outcome = NotificationDiagnosticOutcome.BLOCKED,
                        blockKind = NotificationDiagnosticBlockKind.DUPLICATE_WINDOW,
                        reason = "60 秒内重复回调，已自动去重",
                        sanitizedPreview = decision.sanitizedText,
                    )
                    return
                }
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
                MuseGadgetController.getInstance(this).forwardNotificationToMuse(message) { ok, errorReason ->
                    if (ok) {
                        NotificationForwardingStore.recordSent(this)
                        NotificationDiagnosticsStore.record(
                            packageName = pkg,
                            appLabel = appLabel,
                            channelId = channelId,
                            contentType = contentType,
                            outcome = NotificationDiagnosticOutcome.FORWARDED,
                            blockKind = NotificationDiagnosticBlockKind.NONE,
                            reason = "已送达云端 Muse 通道",
                            sanitizedPreview = decision.sanitizedText,
                        )
                    } else {
                        // 提交失败时释放指纹并计入失败统计，允许同一条提醒稍后重试。
                        recentFingerprints.remove(fingerprint)
                        NotificationForwardingStore.recordFailed(this)
                        NotificationDiagnosticsStore.record(
                            packageName = pkg,
                            appLabel = appLabel,
                            channelId = channelId,
                            contentType = contentType,
                            outcome = NotificationDiagnosticOutcome.FAILED,
                            blockKind = NotificationDiagnosticBlockKind.SEND_ERROR,
                            reason = errorReason ?: "云端通道暂不可用",
                            sanitizedPreview = decision.sanitizedText,
                        )
                        Log.w(TAG, "Notification was not accepted by Muse channel from $pkg: $errorReason")
                    }
                }
            }
        }
    }

    private fun parseNotification(
        sbn: StatusBarNotification,
        notification: Notification,
        extras: Bundle,
        appLabel: String,
    ): NotificationMessageParser.ParseOutcome {
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
            extras.getBoolean("android.isGroupSummary", false)
        val hasActiveSiblingContent = if (isGroupSummary) hasActiveSiblingWithContent(sbn) else false
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val tickerText = notification.tickerText?.toString()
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
        return NotificationMessageParser.parseWithReason(
            title = title,
            conversationTitle = conversationTitle,
            textLines = lines,
            bigText = bigText,
            text = text,
            messages = messages,
            isGroupSummary = isGroupSummary,
            hasActiveSiblingContent = hasActiveSiblingContent,
            subText = subText,
            tickerText = tickerText,
            appLabel = appLabel,
        )
    }

    /**
     * 判断当前群组汇总通知之外，通知栏里是否已有同应用、同分组键且带正文的独立子通知。
     * 仅在确有独立子通知时才跳过汇总外壳，避免漏转只发单条汇总通知的第三方/厂商推送。
     */
    private fun hasActiveSiblingWithContent(summarySbn: StatusBarNotification): Boolean {
        val groupKey = summarySbn.groupKey?.takeIf { it.isNotBlank() } ?: return false
        val pkg = summarySbn.packageName ?: return false
        val actives = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
        return actives.any { other ->
            if (other.key == summarySbn.key || other.packageName != pkg || other.groupKey != groupKey) {
                return@any false
            }
            val n = other.notification ?: return@any false
            val otherExtras = n.extras ?: Bundle.EMPTY
            val otherIsSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 ||
                otherExtras.getBoolean("android.isGroupSummary", false)
            if (otherIsSummary) return@any false
            !otherExtras.getCharSequence(Notification.EXTRA_BIG_TEXT).isNullOrBlank() ||
                !otherExtras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() ||
                !otherExtras.getCharSequence(Notification.EXTRA_SUB_TEXT).isNullOrBlank() ||
                !otherExtras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).isNullOrEmpty() ||
                !otherExtras.getParcelableArray(Notification.EXTRA_MESSAGES).isNullOrEmpty()
        }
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

        private val _isConnected = MutableStateFlow(false)
        /** 监听服务是否与系统 NotificationManagerService 处于活跃绑定态。 */
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        /** 在已获得通知使用权但系统回收/断开监听服务时，请求系统重新绑定监听服务。 */
        fun requestRebindSafe(context: Context): Boolean {
            return runCatching {
                val cn = ComponentName(context.applicationContext, RingNotificationListenerService::class.java)
                requestRebind(cn)
                true
            }.onFailure { err ->
                Log.w(TAG, "requestRebind failed: ${err.javaClass.simpleName}: ${err.message}")
            }.getOrDefault(false)
        }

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
