package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationContentClassifierTest {
    private fun signal(
        pkg: String = "com.example.app",
        label: String = "示例应用",
        category: String? = null,
        channel: String? = null,
        title: String = "",
        body: String = "",
        messaging: Boolean = false,
        parcel: Boolean = false,
    ) = NotificationSignal(pkg, label, category, channel, title, body, messaging, parcel)

    @Test
    fun weChatMessageIsChat() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.tencent.mm", label = "微信", category = "msg", channel = "message_channel_new_id", body = "晚上吃什么")
        )
        assertEquals(NotificationContentType.CHAT, type)
    }

    @Test
    fun smsWithMessagingStyleIsChat() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.android.mms", label = "信息", messaging = true, body = "到家了记得说一声")
        )
        assertEquals(NotificationContentType.CHAT, type)
    }

    @Test
    fun telegramWithoutCategoryStillRecognizedAsChat() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "org.telegram.messenger", label = "Telegram", channel = "PushNotification", body = "hello")
        )
        assertEquals(NotificationContentType.CHAT, type)
    }

    @Test
    fun chatMessageContainingPromotionWordsStaysChat() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.tencent.mobileqq", label = "QQ", category = "msg", body = "限时优惠，点击查看优惠券")
        )
        assertEquals(NotificationContentType.CHAT, type)
    }

    @Test
    fun bankAppIsFinance() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.bank.client", label = "招商银行", channel = "transaction_notice", body = "尾号1234账户支出10元")
        )
        assertEquals(NotificationContentType.FINANCE, type)
    }

    @Test
    fun alipayLabelIsFinance() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.eg.android.AlipayGphone", label = "支付宝", body = "你有一笔新的账单")
        )
        assertEquals(NotificationContentType.FINANCE, type)
    }

    @Test
    fun systemPromoCategoryIsMarketing() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.shop", label = "示例商城", category = "promo", body = "新品到了")
        )
        assertEquals(NotificationContentType.PROMO, type)
    }

    @Test
    fun promotionChannelHintIsMarketing() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.news", label = "示例资讯", channel = "marketing_push", body = "今日推荐")
        )
        assertEquals(NotificationContentType.PROMO, type)
    }

    @Test
    fun marketingCopyWithoutCategoryIsMarketing() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.shop", label = "示例商城", body = "你有一张优惠券待使用，限时优惠立即抢购")
        )
        assertEquals(NotificationContentType.PROMO, type)
    }

    @Test
    fun parcelPickupStaysServiceEvenFromMessagingApp() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.android.mms", label = "信息", category = "msg", messaging = true, body = "快递已到驿站，取件码 3-2-1001", parcel = true)
        )
        assertEquals(NotificationContentType.SERVICE, type)
    }

    @Test
    fun calendarReminderIsService() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.calendar", label = "日历", category = "reminder", channel = "calendar_reminder", body = "下午三点开会")
        )
        assertEquals(NotificationContentType.SERVICE, type)
    }

    @Test
    fun unknownNotificationFallsBackToOther() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.example.unknown", label = "某应用", channel = "default_channel", title = "你好", body = "今天也要开心")
        )
        assertEquals(NotificationContentType.OTHER, type)
    }

    @Test
    fun unknownKeysAreIgnoredWhenReadingPreferences() {
        assertEquals(null, NotificationContentType.fromKey("removed_type"))
        assertEquals(NotificationContentType.FINANCE, NotificationContentType.fromKey("finance"))
    }
}
