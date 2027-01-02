// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** 手机震动反馈预设波形（纯领域枚举，无 Android Framework 依赖）。 */
enum class VibratePattern(
    val wireValue: String,
    val label: String,
    val timingsMs: LongArray,
    val amplitudes: IntArray,
) {
    TAP(
        wireValue = "tap",
        label = "轻敲提示",
        timingsMs = longArrayOf(0L, 45L),
        amplitudes = intArrayOf(0, 150),
    ),
    DOUBLE(
        wireValue = "double",
        label = "双震提醒",
        timingsMs = longArrayOf(0L, 90L, 90L, 110L),
        amplitudes = intArrayOf(0, 190, 0, 210),
    ),
    URGENT(
        wireValue = "urgent",
        label = "紧急三连震",
        timingsMs = longArrayOf(0L, 180L, 100L, 180L, 100L, 260L),
        amplitudes = intArrayOf(0, 255, 0, 255, 0, 255),
    ),
    FIND_PHONE(
        wireValue = "find_phone",
        label = "找手机强震节奏",
        timingsMs = longArrayOf(0L, 400L, 180L, 400L, 180L, 400L, 180L, 500L),
        amplitudes = intArrayOf(0, 255, 0, 255, 0, 255, 0, 255),
    );

    companion object {
        fun parse(raw: String?): VibratePattern {
            val key = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return entries.firstOrNull { it.wireValue == key } ?: DOUBLE
        }
    }
}

/** 手电筒控制动作。 */
enum class FlashlightAction(val wireValue: String, val label: String) {
    ON("on", "打开"),
    OFF("off", "关闭"),
    TOGGLE("toggle", "切换"),
    BLINK("blink", "闪烁提示");

    companion object {
        fun parse(raw: String?): FlashlightAction? {
            val key = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return entries.firstOrNull { it.wireValue == key }
        }
    }
}

/** 系统媒体播放控制动作。 */
enum class MediaControlAction(val wireValue: String, val label: String) {
    PLAY_PAUSE("play_pause", "播放/暂停"),
    PLAY("play", "播放"),
    PAUSE("pause", "暂停"),
    NEXT("next", "下一首"),
    PREVIOUS("previous", "上一首");

    companion object {
        fun parse(raw: String?): MediaControlAction? {
            val key = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return when (key) {
                "play_pause", "toggle" -> PLAY_PAUSE
                "play", "resume" -> PLAY
                "pause", "stop" -> PAUSE
                "next", "skip" -> NEXT
                "previous", "prev" -> PREVIOUS
                else -> null
            }
        }
    }
}

/** 校验通过的 HTTPS 网址结果。 */
data class ValidatedHttpsUrl(
    val normalizedUrl: String,
    val host: String,
)

/** 解析通过的日历时间区间（UTC 毫秒时间戳）。 */
data class ParsedCalendarRange(
    val startMs: Long,
    val endMs: Long,
    val durationMinutes: Int,
)

/** 音量计算结果。 */
data class VolumeComputation(
    val targetIndex: Int,
    val resultingPercent: Int,
)

/** 通用地图导航解析结果。 */
data class ValidatedGeoNavigation(
    val geoUri: String,
    val displayLabel: String,
)

/**
 * 阶段 6A 新增手机原生工具的纯 Kotlin 参数校验、安全边界与计算策略（零 Android Framework 依赖）。
 */
object ButlerDeviceActionPolicy {

    const val MIN_TIMER_SECONDS = 1
    const val MAX_TIMER_SECONDS = 86_400 // 24 小时
    const val MIN_EVENT_DURATION_MINUTES = 5
    const val MAX_EVENT_DURATION_MINUTES = 1_440
    const val DEFAULT_EVENT_DURATION_MINUTES = 60
    const val MAX_URL_LENGTH = 2_048

    private val LOCAL_DATE_TIME_FORMATS = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US),
        DateTimeFormatter.ISO_LOCAL_DATE_TIME,
    )

    /** 校验倒计时秒数并生成人类可读的中文时长标签。 */
    fun formatTimerDuration(seconds: Int): String? {
        if (seconds !in MIN_TIMER_SECONDS..MAX_TIMER_SECONDS) return null
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 && m > 0 && s > 0 -> "${h} 小时 ${m} 分 ${s} 秒"
            h > 0 && m > 0 -> "${h} 小时 ${m} 分钟"
            h > 0 && s > 0 -> "${h} 小时 ${s} 秒"
            h > 0 -> "${h} 小时"
            m > 0 && s > 0 -> "${m} 分 ${s} 秒"
            m > 0 -> "${m} 分钟"
            else -> "${s} 秒"
        }
    }

    /**
     * 按百分比、增量或静音计算安全的目标音量档位。
     * 优先遵循 `mute = true`，其次 `levelPercent`，再其次 `deltaPercent`。
     */
    fun computeTargetVolume(
        currentIndex: Int,
        maxIndex: Int,
        levelPercent: Int?,
        deltaPercent: Int?,
        mute: Boolean?,
    ): VolumeComputation? {
        if (maxIndex <= 0) return null
        val clampedCurrent = currentIndex.coerceIn(0, maxIndex)
        val target = when {
            mute == true -> 0
            levelPercent != null -> {
                val pct = levelPercent.coerceIn(0, 100)
                ((pct / 100.0) * maxIndex).roundToInt().coerceIn(0, maxIndex)
            }
            deltaPercent != null -> {
                val currentPct = ((clampedCurrent.toDouble() / maxIndex) * 100.0).roundToInt()
                val nextPct = (currentPct + deltaPercent.coerceIn(-100, 100)).coerceIn(0, 100)
                var nextIdx = ((nextPct / 100.0) * maxIndex).roundToInt().coerceIn(0, maxIndex)
                // 当音量总档位较少（如 15 档）且用户要求微调时，确保非零增量至少移动 1 档。
                if (deltaPercent > 0 && nextIdx == clampedCurrent && clampedCurrent < maxIndex) {
                    nextIdx = clampedCurrent + 1
                } else if (deltaPercent < 0 && nextIdx == clampedCurrent && clampedCurrent > 0) {
                    nextIdx = clampedCurrent - 1
                }
                nextIdx
            }
            mute == false -> if (clampedCurrent == 0) ((0.35 * maxIndex).roundToInt().coerceAtLeast(1)) else clampedCurrent
            else -> return null
        }
        val resultingPercent = ((target.toDouble() / maxIndex) * 100.0).roundToInt().coerceIn(0, 100)
        return VolumeComputation(targetIndex = target, resultingPercent = resultingPercent)
    }

    /**
     * 解析日历日程时间：支持 ISO-8601（带或不带时区）、`yyyy-MM-dd HH:mm` 或毫秒时间戳。
     */
    fun parseCalendarRange(
        startTimeRaw: String?,
        durationMinutesRaw: Int?,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ParsedCalendarRange? {
        val raw = startTimeRaw?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val startMs = parseTimestampMs(raw, zoneId) ?: return null
        val duration = (durationMinutesRaw ?: DEFAULT_EVENT_DURATION_MINUTES)
            .coerceIn(MIN_EVENT_DURATION_MINUTES, MAX_EVENT_DURATION_MINUTES)
        val endMs = startMs + duration * 60_000L
        return ParsedCalendarRange(
            startMs = startMs,
            endMs = endMs,
            durationMinutes = duration,
        )
    }

    private fun parseTimestampMs(raw: String, zoneId: ZoneId): Long? {
        raw.toLongOrNull()?.let { epoch ->
            if (epoch in 946_684_800_000L..4_102_444_800_000L) return epoch
            if (epoch in 946_684_800L..4_102_444_800L) return epoch * 1000L
        }
        runCatching { return Instant.parse(raw).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        for (fmt in LOCAL_DATE_TIME_FORMATS) {
            runCatching {
                val local = LocalDateTime.parse(raw, fmt)
                return local.atZone(zoneId).toInstant().toEpochMilli()
            }
        }
        return null
    }

    /**
     * 严格校验待打开的网页地址：
     * - 仅允许 `https://` 协议，拒绝 `http://`、`javascript:`、`file:`、`intent:`、`content:`、`tel:` 等任意高危协议；
     * - 拒绝空白、含控制字符或超过长度上限的链接；
     * - 拒绝指向本机回环或局域网私有网段的主机（防内网探针与本地服务滥用）。
     */
    fun validateSafeHttpsUrl(raw: String?): ValidatedHttpsUrl? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!"https".equals(uri.scheme, ignoreCase = true)) return null
        val host = uri.host?.trim()?.lowercase(Locale.US).orEmpty()
        if (host.isEmpty() || !host.contains('.') || host.startsWith('.') || host.endsWith('.')) return null
        if (isDisallowedPrivateOrLoopbackHost(host)) return null
        return ValidatedHttpsUrl(normalizedUrl = uri.toASCIIString(), host = host)
    }

    private fun isDisallowedPrivateOrLoopbackHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost")) return true
        if (host.startsWith("[") || host.contains(':')) return true // 拒绝裸 IPv6 地址，避免绕过私有网段检查
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            if (a == 0 || a == 10 || a == 127) return true
            if (a == 169 && b == 254) return true
            if (a == 172 && b in 16..31) return true
            if (a == 192 && b == 168) return true
            if (a == 100 && b in 64..127) return true
        }
        return false
    }

    /**
     * 构造 Android 跨厂商通用的 `geo:` 地图导航 URI。
     * 不绑定特定地图厂商，自动交由手机已安装的任意地图应用（高德/百度/腾讯/Google 等）解析。
     */
    fun buildGeoNavigationUri(
        destination: String?,
        latitude: Double?,
        longitude: Double?,
    ): ValidatedGeoNavigation? {
        val cleanDest = destination?.trim().orEmpty().take(120)
        val hasValidCoords = latitude != null && longitude != null &&
            latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0

        return when {
            hasValidCoords -> {
                val latStr = String.format(Locale.US, "%.6f", latitude)
                val lngStr = String.format(Locale.US, "%.6f", longitude)
                val query = if (cleanDest.isNotEmpty()) {
                    val encoded = URLEncoder.encode(cleanDest, "UTF-8")
                    "$latStr,$lngStr($encoded)"
                } else {
                    "$latStr,$lngStr"
                }
                ValidatedGeoNavigation(
                    geoUri = "geo:$latStr,$lngStr?q=$query",
                    displayLabel = cleanDest.ifEmpty { "$latStr, $lngStr" },
                )
            }
            cleanDest.isNotEmpty() -> {
                val encoded = URLEncoder.encode(cleanDest, "UTF-8")
                ValidatedGeoNavigation(
                    geoUri = "geo:0,0?q=$encoded",
                    displayLabel = cleanDest,
                )
            }
            else -> null
        }
    }
}
