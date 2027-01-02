package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceStatusPermissionsTest {
    private val raw = mapOf<DeviceStatusField, Any>(
        DeviceStatusField.BATTERY to 80,
        DeviceStatusField.CHARGING to true,
        DeviceStatusField.SCREEN_ON to true,
        DeviceStatusField.DEVICE_LOCKED to false,
        DeviceStatusField.NETWORK to "Wi-Fi",
        DeviceStatusField.RINGER_MODE to "勿扰",
        DeviceStatusField.AUDIO_OUTPUT to "蓝牙音频",
        DeviceStatusField.MEDIA_PLAYING to true,
        DeviceStatusField.MODEL to "TEST",
        DeviceStatusField.ANDROID_VERSION to "16",
        DeviceStatusField.NOTIF_FORWARDED_TOTAL to 5,
    )
    private val message = "帮我看看现在适不适合出门"

    @Test
    fun unauthorizedOrUnknownFieldsAreNeverIncluded() {
        val result = DeviceStatusPermissions.composeStatusPrefix(emptySet(), raw, message)
        assertEquals(message, result)
        val filtered = DeviceStatusPermissions.filteredEntries(setOf(DeviceStatusField.BATTERY), raw)
        assertEquals(listOf(DeviceStatusField.BATTERY), filtered.map { it.first })
    }

    @Test
    fun batteryDoesNotLeakChargingWhenOnlyBatteryAuthorized() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.BATTERY), raw, message,
        )
        assertTrue(result.contains("电量 80%"))
        assertFalse(result.contains("充电"))
        assertTrue(result.endsWith("\n$message"))
    }

    @Test
    fun chargingDoesNotLeakBatteryPercentageWhenOnlyChargingAuthorized() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.CHARGING), raw, message,
        )
        assertTrue(result.contains("正在充电"))
        assertFalse(result.contains("电量"))
        assertFalse(result.contains("80"))
    }

    @Test
    fun batteryAndChargingBothAuthorizedCanBeCombined() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.BATTERY, DeviceStatusField.CHARGING), raw, message,
        )
        assertTrue(result.contains("电量 80%（正在充电）"))
    }

    @Test
    fun screenAuthorizationDoesNotLeakLockState() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.SCREEN_ON), raw, message,
        )
        assertTrue(result.contains("屏幕点亮"))
        assertFalse(result.contains("解锁"))
        assertFalse(result.contains("锁屏"))
    }

    @Test
    fun lockAuthorizationDoesNotLeakScreenPowerState() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.DEVICE_LOCKED), raw, message,
        )
        assertTrue(result.contains("已解锁"))
        assertFalse(result.contains("屏幕"))
    }

    @Test
    fun metadataAndCountersAreNeverAutoAttached() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.MODEL, DeviceStatusField.ANDROID_VERSION, DeviceStatusField.NOTIF_FORWARDED_TOTAL),
            raw,
            message,
        )
        assertEquals(message, result)
    }

    @Test
    fun missingRawValueIsOmittedGracefully() {
        val result = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.BATTERY, DeviceStatusField.NETWORK),
            mapOf(DeviceStatusField.NETWORK to "5G"),
            message,
        )
        assertTrue(result.contains("网络 5G"))
        assertFalse(result.contains("电量"))
    }

    @Test
    fun splitStatusPrefixExtractsNexusHeaderAndCleanBody() {
        val prefixed = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.BATTERY, DeviceStatusField.NETWORK),
            raw,
            message,
        )
        val split = DeviceStatusPermissions.splitStatusPrefix(prefixed)
        assertEquals("电量 80%；网络 Wi-Fi", split.statusSummary)
        assertEquals(message, split.body)
    }

    @Test
    fun splitStatusPrefixLeavesPlainAndManualBracketMessagesUntouched() {
        val plain = DeviceStatusPermissions.splitStatusPrefix("普通消息")
        assertEquals(null, plain.statusSummary)
        assertEquals("普通消息", plain.body)

        val customBracket = "[备注：自定义]\n正文内容"
        val custom = DeviceStatusPermissions.splitStatusPrefix(customBracket)
        assertEquals(null, custom.statusSummary)
        assertEquals(customBracket, custom.body)
    }

    @Test
    fun scenarioContextFieldsRespectIndividualAuthorizationAndClassifiers() {
        val onlyRinger = DeviceStatusPermissions.composeStatusPrefix(
            setOf(DeviceStatusField.RINGER_MODE),
            raw,
            message,
        )
        assertTrue(onlyRinger.contains("勿扰模式"))
        assertFalse(onlyRinger.contains("蓝牙"))
        assertFalse(onlyRinger.contains("媒体"))

        val allScenario = DeviceStatusPermissions.composeStatusPrefix(
            setOf(
                DeviceStatusField.RINGER_MODE,
                DeviceStatusField.AUDIO_OUTPUT,
                DeviceStatusField.MEDIA_PLAYING,
            ),
            raw,
            message,
        )
        assertTrue(allScenario.contains("勿扰模式"))
        assertTrue(allScenario.contains("音频出口：蓝牙音频"))
        assertTrue(allScenario.contains("媒体播放中"))

        // 勿扰与铃声纯分类测试（使用 Android 标准常量整数值，JVM 单测零依赖）
        assertEquals("勿扰", DeviceStatusPermissions.classifyRingerMode(interruptionFilter = 2, ringerMode = 2))
        assertEquals("静音", DeviceStatusPermissions.classifyRingerMode(interruptionFilter = 1, ringerMode = 0))
        assertEquals("震动", DeviceStatusPermissions.classifyRingerMode(interruptionFilter = 1, ringerMode = 1))
        assertEquals("响铃", DeviceStatusPermissions.classifyRingerMode(interruptionFilter = 1, ringerMode = 2))

        // 音频出口纯分类测试
        assertEquals("蓝牙音频", DeviceStatusPermissions.classifyAudioOutput(listOf(8))) // TYPE_BLUETOOTH_A2DP
        assertEquals("有线耳机", DeviceStatusPermissions.classifyAudioOutput(listOf(3))) // TYPE_WIRED_HEADSET
        assertEquals("扬声器", DeviceStatusPermissions.classifyAudioOutput(listOf(2))) // TYPE_BUILTIN_SPEAKER
    }
}
