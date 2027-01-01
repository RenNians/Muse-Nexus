package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyRedactorTest {
    @Test
    fun brandNameDoesNotWhitelistLoginOtp() {
        val cases = listOf(
            "菜鸟" to "您的登录验证码 482913，请勿泄露",
            "丰巢" to "安全验证码 771204，5 分钟内有效",
            "顺丰速运" to " verification code 903311",
            "美团外卖" to "登录校验码 552190",
        )
        cases.forEach { (sender, body) ->
            assertTrue(
                "$sender 的登录验证码不应被识别为取件码",
                PrivacyRedactor.inspect(sender, body) is PrivacyRedactor.Decision.Block,
            )
        }
    }

    @Test
    fun explicitPickupCodeIsStillAllowedAndTagged() {
        val decision = PrivacyRedactor.inspect("菜鸟裹裹", "您的包裹已到驿站，取件码 3-2-1024，请及时领取")
        assertTrue(decision is PrivacyRedactor.Decision.Allow)
        assertTrue((decision as PrivacyRedactor.Decision.Allow).isParcelPickup)
    }

    @Test
    fun pickupCodeMixedWithBankKeywordsIsBlocked() {
        val decision = PrivacyRedactor.inspect("快递柜", "取件码 1234，同时提醒您银行卡支付验证码 887766")
        assertEquals(PrivacyRedactor.Decision.Block::class, decision::class)
    }

    @Test
    fun spacedAndZeroWidthOtpCannotBypassFilter() {
        val cases = listOf(
            "银行" to "动态 密码 123456，请勿告知他人",
            "App" to "您的授权\u200B码为 778899",
            "Service" to "Your verification  code is 112233",
        )
        cases.forEach { (sender, body) ->
            assertTrue(
                "$sender 的变形验证码应被拦截",
                PrivacyRedactor.inspect(sender, body) is PrivacyRedactor.Decision.Block,
            )
        }
    }

    @Test
    fun pickupWordCannotExemptRealOtp() {
        val decision = PrivacyRedactor.inspect("菜鸟", "取件码已送达；您的登录验证码 482913，请勿泄露")
        assertTrue(decision is PrivacyRedactor.Decision.Block)
    }
}
