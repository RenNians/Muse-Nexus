package dev.ringagent.app

/**
 * 通知转发去重的纯逻辑规则。
 *
 * 以“同一条系统通知事件”为去重单位，而不是以正文内容为单位：
 * 联系人连续发两次“好的”属于两条新通知（postTime/key 已变化），必须分别转发；
 * 系统因监听器重连、排序刷新而重复回调同一个 StatusBarNotification 时才应忽略。
 */
object NotificationForwardPolicy {
    fun eventFingerprint(
        packageName: String,
        notificationKey: String,
        postTime: Long,
        channelId: String?,
        sender: String,
        body: String,
    ): String = "$packageName|$notificationKey|$postTime|$channelId|$sender|$body"

    const val DUPLICATE_WINDOW_MS = 60_000L
    const val CLEANUP_AFTER_MS = 120_000L
    const val MAX_TRACKED_EVENTS = 160
}
