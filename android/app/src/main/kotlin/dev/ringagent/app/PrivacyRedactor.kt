package dev.ringagent.app

/**
 * 端侧通知/短信隐私过滤器（所有过滤均在手机本地完成，敏感验证码绝不出手机）。
 *
 * 策略：
 * 1. 严格拦截登录/支付/银行/交易类 OTP 验证码与密码通知；
 * 2. 精准识别并放行快递取件码、丰巢/菜鸟驿站、外卖送达等生活提醒；
 * 3. 对放行内容自动脱敏疑似银行卡号与 18 位身份证号。
 */
object PrivacyRedactor {

    sealed interface Decision {
        data class Allow(val sanitizedText: String, val isParcelPickup: Boolean) : Decision
        data class Block(val reason: String) : Decision
    }

    private val parcelKeywords = listOf(
        "取件码", "菜鸟", "丰巢", "驿站", "快递柜", "包裹已到达", "凭取件码",
        "取货码", "顺丰", "中通", "圆通", "韵达", "申通", "极兔", "京东快递",
        "美团外卖", "饿了么", "骑手已送达", "外卖已送达", "取餐码",
    )

    private val sensitiveOtpKeywords = listOf(
        "验证码", "校验码", "动态码", "登录码", "安全码", "确认码",
        "动态口令", "一次性密码", "支付密码", "交易密码", "切勿泄露", "勿告知他人",
        "不要告诉他人", "verification code", "one-time password", "passcode",
        "security code", "login code", "auth code", "2fa", "otp",
    )

    private val bankCardRegex = Regex("""(?<!\d)\d{16,19}(?!\d)""")
    private val cnIdCardRegex = Regex("""(?<!\d)[1-9]\d{5}(19|20)\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)""")

    fun inspect(title: String, body: String): Decision {
        val combined = "$title\n$body".trim()
        if (combined.isBlank()) {
            return Decision.Block("空通知内容")
        }
        val lower = combined.lowercase()

        val isParcel = parcelKeywords.any { combined.contains(it, ignoreCase = true) }
        val hasSensitiveOtp = sensitiveOtpKeywords.any { lower.contains(it) }

        // 只要包含敏感 OTP 验证码关键词，且不是纯快递/外卖取件码，一律本地拦截
        if (hasSensitiveOtp && !isParcel) {
            return Decision.Block("命中本地敏感验证码拦截规则")
        }

        // 即使提到快递，若同时出现支付/银行/交易类字样也坚决拦截
        if (hasSensitiveOtp && (combined.contains("支付") || combined.contains("银行") || combined.contains("转账"))) {
            return Decision.Block("命中金融交易验证码拦截规则")
        }

        var sanitized = combined
        sanitized = bankCardRegex.replace(sanitized) { m ->
            val raw = m.value
            "${raw.take(4)}****${raw.takeLast(4)}"
        }
        sanitized = cnIdCardRegex.replace(sanitized) { m ->
            val raw = m.value
            "${raw.take(3)}***********${raw.takeLast(4)}"
        }
        return Decision.Allow(sanitizedText = sanitized.take(500), isParcelPickup = isParcel)
    }
}
