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

    // 只有出现明确的“取/取餐码”字样才按生活取件码放行；不能因为短信来自快递或外卖品牌就放行其登录验证码。
    private val pickupCodeKeywords = listOf("取件码", "取货码", "取餐码", "凭取件码")

    private val sensitiveOtpKeywords = listOf(
        "验证码", "校验码", "动态码", "动态密码", "登录码", "安全码", "确认码", "授权码", "交易码",
        "动态口令", "一次性密码", "支付密码", "交易密码", "切勿泄露", "勿告知他人",
        "不要告诉他人", "verification code", "one-time password", "passcode",
        "security code", "login code", "auth code", "access code", "confirmation code", "2fa", "otp",
    )

    // Android 15/16 系统的敏感通知保护会将验证码等通知替换成系统脱敏占位文本，
    // 这类占位字符串无实质信息且明确代表敏感内容，直接在本地拦截而不外发。
    private val systemRedactedSubstrings = listOf(
        "sensitivenotificationcontenthidden",
        "sensitivecontenthidden",
        "notificationcontenthidden",
        "已隐藏敏感通知内容",
        "敏感通知内容已隐藏",
        "隐藏了敏感通知内容",
        "敏感内容已隐藏",
        "系统已隐藏敏感通知内容",
        "通知内容已隐藏",
    )
    private val systemRedactedExactBodies = setOf(
        "contenthidden",
        "contentshidden",
    )

    private val bankCardRegex = Regex("""(?<!\d)\d{16,19}(?!\d)""")
    private val cnIdCardRegex = Regex("""(?<!\d)[1-9]\d{5}(19|20)\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])\d{3}[\dXx](?!\d)""")

    fun inspect(title: String, body: String): Decision {
        val combined = "$title\n$body".trim()
        if (combined.isBlank()) {
            return Decision.Block("空通知内容")
        }
        // 部分短信会在关键词中插入空格或零宽字符规避规则；检测用去空白副本，展示仍用原文脱敏。
        val normalized = combined.replace(Regex("[\\s\\u200B-\\u200D\\uFEFF]+"), "").lowercase()
        val normalizedBody = body.replace(Regex("[\\s\\u200B-\\u200D\\uFEFF]+"), "").lowercase()

        if (systemRedactedSubstrings.any { normalized.contains(it) } ||
            normalizedBody in systemRedactedExactBodies ||
            normalized in systemRedactedExactBodies
        ) {
            return Decision.Block("系统已隐藏敏感通知内容")
        }

        val hasPickupCode = pickupCodeKeywords.any { normalized.contains(it) }
        val isParcel = hasPickupCode || parcelKeywords.any { normalized.contains(it) }
        val hasSensitiveOtp = sensitiveOtpKeywords.any { keyword ->
            normalized.contains(keyword.replace(" ", ""))
        }

        // 命中任何验证码/密码关键词一律本地拦截，品牌词或“取件”字样都不能作为 OTP 豁免。
        if (hasSensitiveOtp) {
            return Decision.Block("命中本地敏感验证码拦截规则")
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
