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
    fun parcelPickupStaysDeliveryEvenFromMessagingApp() {
        val type = NotificationContentClassifier.classify(
            signal(pkg = "com.android.mms", label = "信息", category = "msg", messaging = true, body = "快递已到驿站，取件码 3-2-1001", parcel = true)
        )
        assertEquals(NotificationContentType.DELIVERY, type)
    }

    @Test
    fun deliveryAppRealOrderVsPromoCouponAreSeparated() {
        val orderType = NotificationContentClassifier.classify(
            signal(pkg = "com.sankuai.meituan.takeoutnew", label = "美团外卖", body = "骑手已送达，请及时取餐")
        )
        assertEquals(NotificationContentType.DELIVERY, orderType)

        val promoType = NotificationContentClassifier.classify(
            signal(pkg = "com.sankuai.meituan.takeoutnew", label = "美团外卖", body = "满减优惠券待使用，限时特价立即抢购")
        )
        assertEquals(NotificationContentType.PROMO, promoType)
    }

    @Test
    fun bankMarketingCouponIsPromoWhileTransactionIsFinance() {
        val promo = NotificationContentClassifier.classify(
            signal(pkg = "com.example.bank.client", label = "招商银行", body = "会员日限时优惠，领券下单立减")
        )
        assertEquals(NotificationContentType.PROMO, promo)
    }

    @Test
    fun calendarAndMailAreScheduleMail() {
        val calendarType = NotificationContentClassifier.classify(
            signal(pkg = "com.example.calendar", label = "日历", category = "reminder", channel = "calendar_reminder", body = "下午三点开会")
        )
        assertEquals(NotificationContentType.SCHEDULE_MAIL, calendarType)

        val mailType = NotificationContentClassifier.classify(
            signal(pkg = "com.tencent.androidqqmail", label = "QQ邮箱", category = "email", title = "项目周报", body = "发来一封邮件")
        )
        assertEquals(NotificationContentType.SCHEDULE_MAIL, mailType)
    }

    @Test
    fun socialInteractionsAreSocialFeed() {
        val likeType = NotificationContentClassifier.classify(
            signal(pkg = "com.example.community", label = "示例社区", channel = "interact_notice", body = "有位好友赞了你的笔记")
        )
        assertEquals(NotificationContentType.SOCIAL_FEED, likeType)

        val liveType = NotificationContentClassifier.classify(
            signal(pkg = "com.example.video", label = "示例视频", category = "social", body = "你关注的创作者正在直播")
        )
        assertEquals(NotificationContentType.SOCIAL_FEED, liveType)
    }

    @Test
    fun defaultEnabledSetTurnsOffSocialFeedAndPromo() {
        assertEquals(
            setOf(
                NotificationContentType.CHAT,
                NotificationContentType.DELIVERY,
                NotificationContentType.FINANCE,
                NotificationContentType.SCHEDULE_MAIL,
                NotificationContentType.OTHER,
            ),
            NotificationContentType.DEFAULT_ENABLED,
        )
    }

    @Test
    fun schemaUpgradeMigratesServiceAndTurnsOffPromo() {
        val upgraded = NotificationContentType.migrateSavedKeys(
            savedKeys = setOf("chat", "finance", "promo", "service", "other"),
            oldSchemaVersion = 5,
            targetSchemaVersion = 6,
        )
        assertEquals(
            setOf(
                NotificationContentType.CHAT,
                NotificationContentType.DELIVERY,
                NotificationContentType.FINANCE,
                NotificationContentType.SCHEDULE_MAIL,
                NotificationContentType.OTHER,
            ),
            upgraded,
        )

        val fresh = NotificationContentType.migrateSavedKeys(
            savedKeys = null,
            oldSchemaVersion = 0,
            targetSchemaVersion = 6,
        )
        assertEquals(NotificationContentType.DEFAULT_ENABLED, fresh)

        // 已经在新版 schema 上时，用户主动重开推广营销或清空全部类型必须被尊重。
        val userReEnabledPromo = NotificationContentType.migrateSavedKeys(
            savedKeys = setOf("chat", "promo"),
            oldSchemaVersion = 6,
            targetSchemaVersion = 6,
        )
        assertEquals(setOf(NotificationContentType.CHAT, NotificationContentType.PROMO), userReEnabledPromo)

        val userDisabledAll = NotificationContentType.migrateSavedKeys(
            savedKeys = emptySet(),
            oldSchemaVersion = 6,
            targetSchemaVersion = 6,
        )
        assertEquals(emptySet<NotificationContentType>(), userDisabledAll)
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
