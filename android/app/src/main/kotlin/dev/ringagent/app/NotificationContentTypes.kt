package dev.ringagent.app

/**
 * 通知转发的可选内容类型。
 *
 * 普通通知监听器无法枚举其它应用的通道，因此这里使用通知到达时的系统类别、通道标识、来源应用与正文特征
 * 在本机做启发式分拣。它是用户可调的转发过滤器，不是系统级权限，也不承诺对所有应用都判断准确。
 */
enum class NotificationContentType(
    val key: String,
    val label: String,
    val description: String,
    val messageTag: String,
) {
    CHAT("chat", "聊天与短信", "微信、QQ、Telegram、短信等对话", "聊天消息"),
    FINANCE("finance", "金融与支付", "银行、支付、证券、保险等", "金融支付"),
    PROMO("promo", "推广与营销", "促销广告、商品推荐、营销推送", "推广营销"),
    SERVICE("service", "生活与系统", "快递、日程、出行、系统与下载提醒", "生活服务"),
    OTHER("other", "其他通知", "未命中以上类型的不确定通知", "手机通知");

    companion object {
        fun fromKey(key: String?): NotificationContentType? = entries.firstOrNull { it.key == key }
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

    private val CHAT_CATEGORIES = setOf("msg", "email", "call")
    private val SERVICE_CATEGORIES = setOf(
        "event", "alarm", "reminder", "progress", "system", "transport",
        "service", "navigation", "status", "stopwatch", "work",
    )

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

    private val FINANCE_APP_HINTS = listOf(
        "银行", "bank", "支付宝", "alipay", "云闪付", "unionpay", "财付通", "tenpay",
        "信用卡", "credit", "证券", "securities", "基金", "fund", "保险", "insur",
        "理财", "贷款", "借呗", "花呗", "金融", "finance", "钱包", "wallet",
        "记账", "股票", "stock", "东方财富", "同花顺", "雪球", "掌上生活",
        "平安", "人保", "众安", "cmbchina", "icbc", "abchina", "psbc", "spdb", "cgbchina",
    )
    private val FINANCE_HINTS = listOf(
        "finance", "bank", "transaction", "repay", "credit", "财富", "理财", "账单",
        "交易", "支付", "还款", "到账", "收支", "余额", "额度",
    )
    private val FINANCE_CONTENT_HINTS = listOf(
        "尾号", "消费", "支出", "收入", "转账", "还款", "账单", "余额", "额度", "验证码",
    )

    private val PROMO_HINTS = listOf(
        "promo", "marketing", "market", "advert", "ads", "offer", "recommend", "campaign",
        "coupon", "discount", "commercial", "推广", "营销", "广告", "优惠", "促销", "福利",
    )
    private val PROMO_CONTENT_HINTS = listOf(
        "限时优惠", "立即抢购", "优惠券", "领券", "满减", "促销", "会员日", "新品上市",
        "直播中", "抽奖", "秒杀", "专享", "折扣", "下单立减", "待使用", "点击查看",
    )

    private val SERVICE_HINTS = listOf(
        "express", "delivery", "parcel", "logistic", "order", "shipping", "schedule",
        "calendar", "reminder", "alarm", "system", "service", "notice", "trip", "travel",
        "weather", "health", "download", "progress", "upload", "battery", "device",
        "生活", "快递", "物流", "订单", "日程", "提醒", "系统", "出行", "服务", "通知", "健康",
    )
    private val SERVICE_CONTENT_HINTS = listOf(
        "取件码", "取件", "驿站", "快递", "包裹", "已签收", "派送", "外卖",
        "航班", "车次", "登机", "检票", "酒店", "预约", "挂号", "会议提醒",
    )

    fun classify(signal: NotificationSignal): NotificationContentType {
        val pkg = signal.packageName.trim()
        val category = signal.category?.trim()?.lowercase().orEmpty()
        val hints = "${signal.channelId.orEmpty()} $category".lowercase()
        val appKey = "${signal.appLabel} $pkg".lowercase()
        val content = "${signal.title} ${signal.body}".lowercase()

        // 快递/外卖取件码已经过独立隐私判定，优先归入生活服务，避免被短信或聊天应用身份覆盖。
        if (signal.isParcelPickup) return NotificationContentType.SERVICE

        if (signal.isMessaging || category in CHAT_CATEGORIES ||
            pkg in CHAT_PACKAGES || CHAT_PACKAGE_PREFIXES.any { pkg.startsWith(it) }
        ) {
            return NotificationContentType.CHAT
        }

        if (FINANCE_APP_HINTS.any { it in appKey } || FINANCE_HINTS.any { it in hints } ||
            FINANCE_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.FINANCE
        }

        if (category == "promo" || category == "recommendation" ||
            PROMO_HINTS.any { it in hints } || PROMO_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.PROMO
        }

        if (category in SERVICE_CATEGORIES || SERVICE_HINTS.any { it in hints } ||
            SERVICE_CONTENT_HINTS.any { it in content }
        ) {
            return NotificationContentType.SERVICE
        }

        return NotificationContentType.OTHER
    }
}
