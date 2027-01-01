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
}
