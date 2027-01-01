package dev.ringagent.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * 灵响通知与短信白名单转发服务。
 *
 * 仅监听用户在 App 内勾选的白名单应用通知与短信，经 [PrivacyRedactor] 本地脱敏并彻底拦下
 * 登录/支付验证码后，通过 Muse 官方加密通道异步推送给云端 Muse。
 */
class RingNotificationListenerService : NotificationListenerService() {

    private val recentFingerprints = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || sbn.isOngoing) return
        if (!NotificationForwardingStore.isEnabled(this)) return
        if (!NotificationForwardingStore.isPackageAllowed(this, pkg)) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return

        // 60 秒内相同内容去重，避免系统刷新通知反复推送
        val now = System.currentTimeMillis()
        val fingerprint = "$pkg|$title|$text"
        val prev = recentFingerprints[fingerprint]
        if (prev != null && now - prev < 60_000L) return
        recentFingerprints[fingerprint] = now
        if (recentFingerprints.size > 120) {
            recentFingerprints.entries.removeIf { now - it.value > 120_000L }
        }

        when (val decision = PrivacyRedactor.inspect(title, text)) {
            is PrivacyRedactor.Decision.Block -> {
                NotificationForwardingStore.recordBlocked(this)
                Log.i(TAG, "Blocked sensitive notification from $pkg (${decision.reason})")
            }
            is PrivacyRedactor.Decision.Allow -> {
                val appLabel = resolveAppLabel(pkg)
                val tag = if (decision.isParcelPickup) "快递/外卖提醒" else "手机通知"
                val message = "[$tag · $appLabel]\n${decision.sanitizedText}"
                NotificationForwardingStore.recordSent(this)
                Log.i(TAG, "Forwarding whitelisted notification from $appLabel (parcel=${decision.isParcelPickup})")
                MuseGadgetController.getInstance(this).forwardNotificationToMuse(message)

                if (decision.isParcelPickup) {
                    DynamicIslandController.showAlert(
                        title = "已转发$tag 给 Muse",
                        message = decision.sanitizedText.replace('\n', ' ').take(60),
                        accentHex = 0xFF34D399L,
                        durationMs = 4_500L,
                    )
                }
            }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
    }

    companion object {
        private const val TAG = "RingNotifForward"
    }
}
