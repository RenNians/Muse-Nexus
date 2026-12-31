package dev.ringagent.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person

/**
 * Android 14/16 高优先级来电通知与锁屏全屏唤醒（fullScreenIntent）工具类。
 */
object CallNotificationHelper {
    // 升级渠道 ID 以确保新配置（锁屏公开、绕过勿扰、静音交由 CallRinger 统一控铃）立即生效
    const val CHANNEL_INCOMING_CALL = "ringagent_incoming_call_v2"
    const val NOTIFICATION_ID_CALL = 2001

    /** 注册最高重要级的来电通知渠道，确保锁屏状态下能够触发全屏界面。 */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_INCOMING_CALL) != null) return

        val channel = NotificationChannel(
            CHANNEL_INCOMING_CALL,
            "灵响来电提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "用于 AI 主动来电时的锁屏全屏弹屏与响铃提醒"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            // 声音和震动交由 CallRinger 精确控制，避免双响铃冲突
            setSound(null, null)
            enableVibration(false)
            setBypassDnd(true)
        }
        manager.createNotificationChannel(channel)
    }

    /** 构造拉起全屏来电界面的 Intent，供通知 fullScreenIntent 与前台直接启动复用。 */
    fun buildFullScreenIntent(
        context: Context,
        callId: String,
        callerName: String,
        mode: String,
        greetingText: String?,
        autoAnswered: Boolean = false,
    ): Intent = Intent(context, IncomingCallActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(IncomingCallActivity.EXTRA_CALL_ID, callId)
        putExtra(IncomingCallActivity.EXTRA_CALLER_NAME, callerName)
        putExtra(IncomingCallActivity.EXTRA_CALL_MODE, mode)
        putExtra(IncomingCallActivity.EXTRA_GREETING_TEXT, greetingText ?: "")
        putExtra(IncomingCallActivity.EXTRA_AUTO_ANSWERED, autoAnswered)
    }

    /** 展示带 fullScreenIntent 与 contentIntent 的系统来电通知。 */
    fun showIncomingCallNotification(
        context: Context,
        callId: String,
        callerName: String,
        mode: String,
        greetingText: String?,
        acceptIntent: PendingIntent,
        rejectIntent: PendingIntent,
    ) {
        ensureChannel(context)

        val fullScreenIntent = buildFullScreenIntent(
            context = context,
            callId = callId,
            callerName = callerName,
            mode = mode,
            greetingText = greetingText,
        )

        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            callId.hashCode(),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val callerPerson = Person.Builder().setName(callerName).build()

        val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING_CALL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(callerName)
            .setContentText(if (mode == "alarm_wakeup") "强力叫醒来电（点击展开全屏）" else "灵响 AI 来电")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(fullScreenPendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    callerPerson,
                    rejectIntent,
                    acceptIntent,
                )
            )
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID_CALL, notification)
    }

    /** 接听、拒接或挂断后清除来电通知。 */
    fun cancelCallNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.cancel(NOTIFICATION_ID_CALL)
    }
}
