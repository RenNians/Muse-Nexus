package dev.ringagent.app

/**
 * 通知转发的可选业务内容类型（7 类精细分拣）。
 *
 * 普通通知监听器无法可靠预枚举全部第三方应用通道，因此这里结合通知到达时的系统类别、
 * 通道标识、来源应用与正文特征在本机做启发式分拣。
 * 隐私过滤永远先于分类执行，关闭任意分类不会放行被本地拦截的敏感验证码。
 */
enum class NotificationContentType(
    val key: String,
    val label: String,
    val description: String,
    val messageTag: String,
    val defaultEnabled: Boolean,
) {
    CHAT("chat", "聊天社交", "微信、QQ、Telegram、短信等私聊与群聊", "聊天消息", defaultEnabled = true),
    DELIVERY("delivery", "快递外卖", "取件码、包裹物流、外卖配送与取餐提醒", "快递外卖", defaultEnabled = true),
    FINANCE("finance", "支付账单", "银行动账、消费扣款、转账收款与还款提醒", "支付账单", defaultEnabled = true),
    SCHEDULE_MAIL("schedule_mail", "日程与邮件", "日历日程、闹钟、会议、出行与邮件提醒", "日程邮件", defaultEnabled = true),
    SOCIAL_FEED("social_feed", "社区动态", "点赞、评论、关注、开播与内容更新推送", "社区动态", defaultEnabled = false),
    PROMO("promo", "推广营销", "促销广告、优惠券、商品推荐与营销活动", "推广营销", defaultEnabled = false),
    OTHER("other", "其他通知", "未命中以上分类的其余常规通知", "手机通知", defaultEnabled = true);

    companion object {
        /** 新安装用户默认开启的 5 类高频高价值通知（社区动态与推广营销默认关闭）。 */
        val DEFAULT_ENABLED: Set<NotificationContentType> = entries.filter { it.defaultEnabled }.toSet()

        fun fromKey(key: String?): NotificationContentType? = entries.firstOrNull { it.key == key }

        /**
         * 迁移已保存的通知类型偏好：
         * - 首次安装（savedKeys == null）直接采用 5 开 2 关推荐集；
         * - 从旧版 5 分类（schema < targetSchemaVersion）升级时，将旧 `service` 平滑拆分为
         *   `delivery` + `schedule_mail`，并顺手关闭旧版默认开启的 `promo`（推广营销），
         *   新增的 `social_feed` 保持默认关闭；
         * - 已在新版 schema 上的配置完全尊重用户手动开关状态（包括主动重开推广营销或全部关闭）。
         */
        fun migrateSavedKeys(
            savedKeys: Set<String>?,
            oldSchemaVersion: Int,
            targetSchemaVersion: Int,
        ): Set<NotificationContentType> {
            if (savedKeys == null) return DEFAULT_ENABLED
            val result = mutableSetOf<NotificationContentType>()
            savedKeys.forEach { rawKey ->
                when (rawKey) {
                    "service" -> {
                        result += DELIVERY
                        result += SCHEDULE_MAIL
                    }
                    else -> fromKey(rawKey)?.let { result += it }
                }
            }
            if (oldSchemaVersion < targetSchemaVersion) {
                result -= PROMO
            }
            return result
        }
    }
}

data class NotificationSignal(
    val packageName: String,
    val appLabel: String,
    val category: String?,
    val channelId: String?,
    val title: String,
    val body: String,
    val isMessaging: Boolean,
    val isParcelPickup: Boolean = false,
)

object NotificationContentClassifier {

    private val CHAT_CATEGORIES = setOf("msg", "call")
    private val SCHEDULE_MAIL_CATEGORIES = setOf("event", "alarm", "reminder", "email", "navigation")

    private val CHAT_PACKAGES = setOf(
        "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim", "com.tencent.qqlite",
        "com.tencent.wework", "com.alibaba.android.rimet", "com.ss.android.lark", "com.ss.android.lark.kami",
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thoughtcrime.securesms",
        "com.whatsapp", "com.whatsapp.w4b", "com.facebook.orca", "jp.naver.line.android",
        "com.kakao.talk", "com.discord", "com.Slack", "com.microsoft.teams",
        "com.android.mms", "com.android.messaging", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "com.coloros.mms", "com.vivo.messaging", "com.textra",
    )
    private val CHAT_PACKAGE_PREFIXES = listOf("org.telegram.", "com.oplus.mms")

    private val DELIVERY_CHANNEL_HINTS = listOf(
        "express", "delivery", "parcel", "logistic", "shipping", "takeaway", "rider",
        "快递", "物流", "包裹", "外卖", "骑手", "派送", "取件",
    )
    private val DELIVERY_CONTENT_HINTS = listOf(
        "取件码", "取货码", "取餐码", "驿站", "快递柜", "丰巢", "菜鸟驿站",
        "包裹已到达", "已签收", "派送中", "正在派送", "快递已到", "快递员",
        "骑手已接单", "骑手已取餐", "骑手正在配送", "骑手已送达", "外卖已送达", "已送达至",
    )
    private val DELIVERY_APP_HINTS = listOf(
        "菜鸟", "丰巢", "顺丰", "中通", "圆通", "韵达", "申通", "极兔", "邮政", "快递",
        "美团外卖", "饿了么", "达达", "闪送", "cainiao", "sfexpress", "eleme",
    )

    private val SCHEDULE_MAIL_APP_HINTS = listOf(
        "邮箱", "邮件", "日历", "闹钟", "时钟", "铁路12306", "航旅纵横", "飞常准", "滴答清单",
        "mail", "gmail", "outlook", "calendar", "deskclock", "clock", "12306",
    )
    private val SCHEDULE_MAIL_CHANNEL_HINTS = listOf(
        "schedule", "calendar", "reminder", "alarm", "email", "mail", "inbox", "trip", "travel",
        "日程", "日历", "闹钟", "会议", "邮件", "收件箱", "行程", "出行", "航班",
    )
    private val SCHEDULE_MAIL_CONTENT_HINTS = listOf(
        "会议提醒", "日程提醒", "闹钟", "航班", "登机口", "检票口", "车次", "高铁",
        "酒店预订", "预约成功", "挂号成功", "门诊", "新邮件", "发来一封邮件",
    )

    private val PROMO_HINTS = listOf(
        "promo", "marketing", "market", "advert", "ads", "offer", "recommend", "campaign",
        "coupon", "discount", "commercial", "activity", "ad_push",
        "推广", "营销", "广告", "优惠", "促销", "福利", "活动推送",
    )
    private val PROMO_CONTENT_HINTS = listOf(
        "限时优惠", "立即抢购", "优惠券", "领券", "满减", "促销", "会员日", "新品上市",
        "抽奖", "秒杀", "专享折扣", "下单立减", "待使用", "立减", "特惠", "大促",
        "好物推荐", "限时特价", "低至", "免费领",
    )

    private val FINANCE_APP_HINTS = listOf(
        "银行", "bank", "支付宝", "alipay", "云闪付", "unionpay", "财付通", "tenpay",
        "信用卡", "credit", "证券", "securities", "基金", "fund", "保险", "insur",
        "理财", "贷款", "借呗", "花呗", "金融", "finance", "钱包", "wallet",
        "记账", "股票", "stock", "东方财富", "同花顺", "雪球", "掌上生活",
        "平安", "人保", "众安", "cmbchina", "icbc", "abchina", "psbc", "spdb", "cgbchina",
    )
    private val FINANCE_HINTS = listOf(
        "finance", "bank", "transaction", "repay", "credit", "billing", "payment",
        "动账", "交易", "支付", "还款", "到账", "收支", "账单",
    )
    private val FINANCE_CONTENT_HINTS = listOf(
        "尾号", "动账", "扣款", "付款成功", "支付成功", "入账", "到账", "转账",
        "收款", "还款提醒", "账单已出", "账单", "账户余额", "消费人民币", "支出",
    )

    private val SOCIAL_FEED_CHANNEL_HINTS = listOf(
        "social", "like", "comment", "follow", "fans", "feed", "moment", "live_push", "interact",
        "点赞", "评论", "关注", "粉丝", "互动", "动态", "开播", "直播",
    )
    private val SOCIAL_FEED_CONTENT_HINTS = listOf(
        "赞了你", "点赞了", "评论了你", "回复了你的评论", "关注了你", "新增粉丝",
        "正在直播", "开播了", "更新了视频", "发布了新动态", "发布了新笔记", "转发了你的", "收藏了你的",
    )

    fun classify(signal: NotificationSignal): NotificationContentType {
        val pkg = signal.packageName.trim()
        val category = signal.category?.trim()?.lowercase().orEmpty()
        val hints = "${signal.channelId.orEmpty()} $category".lowercase()
        val appKey = "${signal.appLabel} $pkg".lowercase()
        val content = "${signal.title} ${signal.body}".lowercase()

        val looksPromo = category == "promo" || category == "recommendation" ||
            PROMO_HINTS.any { it in hints } || PROMO_CONTENT_HINTS.any { it in content }

        // 1. 快递/外卖取件码与真实物流配送优先归入快递外卖，避免被短信应用身份覆盖；
        //    外卖/快递应用发来的纯促销券广告不按物流放行，交由下方推广营销拦截。
        if (signal.isParcelPickup ||
            DELIVERY_CONTENT_HINTS.any { it in content } ||
            DELIVERY_CHANNEL_HINTS.any { it in hints } ||
            (!looksPromo && DELIVERY_APP_HINTS.any { it in appKey })
        ) {
            return NotificationContentType.DELIVERY
        }

        // 2. 私聊/群聊/短信优先保持聊天分类，避免联系人聊天里提到“优惠券”“账单”等词被误拦。
        if (signal.isMessaging || category in CHAT_CATEGORIES ||
            pkg in CHAT_PACKAGES || CHAT_PACKAGE_PREFIXES.any { pkg.startsWith(it) }
        ) {
            return NotificationContentType.CHAT
        }

        // 3. 推广营销早于泛化的金融/日程应用名检查，防止银行/商城/邮箱的营销推送混入高优先级分类。
        if (looksPromo) {
            return NotificationContentType.PROMO
        }

        // 4. 日程、闹钟、出行与邮件。
        if (category in SCHEDULE_MAIL_CATEGORIES ||
            SCHEDULE_MAIL_APP_HINTS.any { it in appKey } ||
            SCHEDULE_MAIL_CHANNEL_HINTS.any { it in hints } ||
            SCHEDULE_MAIL_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.SCHEDULE_MAIL
        }

        // 5. 银行动账、支付扣款与账单提醒。
        if (FINANCE_APP_HINTS.any { it in appKey } ||
            FINANCE_HINTS.any { it in hints } ||
            FINANCE_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.FINANCE
        }

        // 6. 社区互动与内容动态（点赞、评论、关注、开播）。
        if (category == "social" ||
            SOCIAL_FEED_CHANNEL_HINTS.any { it in hints } ||
            SOCIAL_FEED_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.SOCIAL_FEED
        }

        return NotificationContentType.OTHER
    }
}
