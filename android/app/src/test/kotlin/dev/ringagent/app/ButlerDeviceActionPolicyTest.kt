// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ButlerDeviceActionPolicyTest {

    @Test
    fun vibratePatternParsesKnownValuesAndFallsBackToDouble() {
        assertEquals(VibratePattern.TAP, VibratePattern.parse("tap"))
        assertEquals(VibratePattern.DOUBLE, VibratePattern.parse("DOUBLE"))
        assertEquals(VibratePattern.URGENT, VibratePattern.parse(" urgent "))
        assertEquals(VibratePattern.FIND_PHONE, VibratePattern.parse("find_phone"))
        assertEquals(VibratePattern.DOUBLE, VibratePattern.parse("unknown"))
        assertEquals(VibratePattern.DOUBLE, VibratePattern.parse(null))
    }

    @Test
    fun timerDurationRejectsOutOfBoundsAndFormatsHumanReadableChinese() {
        assertNull(ButlerDeviceActionPolicy.formatTimerDuration(0))
        assertNull(ButlerDeviceActionPolicy.formatTimerDuration(-10))
        assertNull(ButlerDeviceActionPolicy.formatTimerDuration(86_401))

        assertEquals("45 秒", ButlerDeviceActionPolicy.formatTimerDuration(45))
        assertEquals("1 分 30 秒", ButlerDeviceActionPolicy.formatTimerDuration(90))
        assertEquals("15 分钟", ButlerDeviceActionPolicy.formatTimerDuration(900))
        assertEquals("1 小时", ButlerDeviceActionPolicy.formatTimerDuration(3_600))
        assertEquals("1 小时 1 分 1 秒", ButlerDeviceActionPolicy.formatTimerDuration(3_661))
        assertEquals("24 小时", ButlerDeviceActionPolicy.formatTimerDuration(86_400))
    }

    @Test
    fun flashlightAndMediaActionsParseExpectedAliasesAndRejectInvalid() {
        assertEquals(FlashlightAction.ON, FlashlightAction.parse("on"))
        assertEquals(FlashlightAction.OFF, FlashlightAction.parse("OFF"))
        assertEquals(FlashlightAction.TOGGLE, FlashlightAction.parse("toggle"))
        assertEquals(FlashlightAction.BLINK, FlashlightAction.parse("blink"))
        assertNull(FlashlightAction.parse("strobe"))

        assertEquals(MediaControlAction.PLAY_PAUSE, MediaControlAction.parse("play_pause"))
        assertEquals(MediaControlAction.PLAY_PAUSE, MediaControlAction.parse("toggle"))
        assertEquals(MediaControlAction.PLAY, MediaControlAction.parse("resume"))
        assertEquals(MediaControlAction.PAUSE, MediaControlAction.parse("stop"))
        assertEquals(MediaControlAction.NEXT, MediaControlAction.parse("skip"))
        assertEquals(MediaControlAction.PREVIOUS, MediaControlAction.parse("prev"))
        assertNull(MediaControlAction.parse("rewind"))
    }

    @Test
    fun computeTargetVolumeHandlesMutePercentDeltaAndMinimumStep() {
        // 无参数或非法上限返回 null
        assertNull(ButlerDeviceActionPolicy.computeTargetVolume(5, 15, null, null, null))
        assertNull(ButlerDeviceActionPolicy.computeTargetVolume(5, 0, 50, null, null))

        // 静音优先
        val muted = ButlerDeviceActionPolicy.computeTargetVolume(10, 15, 80, null, true)
        assertEquals(VolumeComputation(0, 0), muted)

        // 绝对百分比截断到 0..100
        assertEquals(VolumeComputation(15, 100), ButlerDeviceActionPolicy.computeTargetVolume(5, 15, 150, null, null))
        assertEquals(VolumeComputation(0, 0), ButlerDeviceActionPolicy.computeTargetVolume(5, 15, -20, null, null))

        // 微小增量在低档位设备上至少移动 1 档
        val bumped = ButlerDeviceActionPolicy.computeTargetVolume(5, 15, null, 2, null)
        assertEquals(6, bumped?.targetIndex)
        val lowered = ButlerDeviceActionPolicy.computeTargetVolume(5, 15, null, -2, null)
        assertEquals(4, lowered?.targetIndex)

        // 从 0 取消静音恢复到安全可听水平
        val unmuted = ButlerDeviceActionPolicy.computeTargetVolume(0, 15, null, null, false)
        assertTrue((unmuted?.targetIndex ?: 0) >= 1)
    }

    @Test
    fun parseCalendarRangeSupportsLocalIsoAndEpochAndClampsDuration() {
        val zone = ZoneId.of("Asia/Shanghai")
        val local = ButlerDeviceActionPolicy.parseCalendarRange("2027-01-05 15:00", 45, zone)
        assertNotNull(local)
        assertEquals(45, local!!.durationMinutes)
        assertEquals(45 * 60_000L, local.endMs - local.startMs)

        val iso = ButlerDeviceActionPolicy.parseCalendarRange("2027-01-05T15:00:00+08:00", 2, zone)
        assertNotNull(iso)
        assertEquals(ButlerDeviceActionPolicy.MIN_EVENT_DURATION_MINUTES, iso!!.durationMinutes)
        assertEquals(local.startMs, iso.startMs)

        val epochSec = ButlerDeviceActionPolicy.parseCalendarRange("1800000000", 9999, zone)
        assertNotNull(epochSec)
        assertEquals(1_800_000_000_000L, epochSec!!.startMs)
        assertEquals(ButlerDeviceActionPolicy.MAX_EVENT_DURATION_MINUTES, epochSec.durationMinutes)

        assertNull(ButlerDeviceActionPolicy.parseCalendarRange("", 60, zone))
        assertNull(ButlerDeviceActionPolicy.parseCalendarRange("明天下午三点", 60, zone))
    }

    @Test
    fun validateSafeHttpsUrlAllowsPublicHttpsAndBlocksUnsafeSchemesOrPrivateHosts() {
        val ok = ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://github.com/meta/muse-gadget-sdk?tab=readme")
        assertNotNull(ok)
        assertEquals("github.com", ok!!.host)

        // 严格拒绝非 HTTPS 与高危协议
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("http://example.com"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("javascript:alert(1)"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("file:///etc/passwd"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("intent://scan/#Intent;end"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("content://com.android.contacts/data"))

        // 严格拒绝本机回环、局域网与裸 IPv6
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://localhost/admin"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://127.0.0.1:8080/"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://192.168.1.1/"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://10.0.0.8/"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://172.16.0.2/"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://[::1]/"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://example.com/has space"))
        assertNull(ButlerDeviceActionPolicy.validateSafeHttpsUrl("https://example.com/" + "a".repeat(2100)))
    }

    @Test
    fun buildGeoNavigationUriSupportsDestinationAndCoordinatesAndRejectsInvalid() {
        val byName = ButlerDeviceActionPolicy.buildGeoNavigationUri("上海虹桥火车站", null, null)
        assertNotNull(byName)
        assertTrue(byName!!.geoUri.startsWith("geo:0,0?q="))
        assertEquals("上海虹桥火车站", byName.displayLabel)

        val byCoordsAndName = ButlerDeviceActionPolicy.buildGeoNavigationUri("目标餐厅", 31.2304, 121.4737)
        assertNotNull(byCoordsAndName)
        assertTrue(byCoordsAndName!!.geoUri.startsWith("geo:31.230400,121.473700?q=31.230400,121.473700("))

        val byCoordsOnly = ButlerDeviceActionPolicy.buildGeoNavigationUri("", 35.6812, 139.7671)
        assertNotNull(byCoordsOnly)
        assertEquals("geo:35.681200,139.767100?q=35.681200,139.767100", byCoordsOnly!!.geoUri)

        assertNull(ButlerDeviceActionPolicy.buildGeoNavigationUri("", null, null))
        assertNull(ButlerDeviceActionPolicy.buildGeoNavigationUri("", 95.0, 120.0))
        assertNull(ButlerDeviceActionPolicy.buildGeoNavigationUri("", Double.NaN, 120.0))
    }
}
