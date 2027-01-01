package dev.ringagent.app

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 时间线标记：在消息流中按需插入居中的日期时间分隔，避免每条气泡下都挂一行时间。 */
data class ChatTimelineMark(
    val showDivider: Boolean,
    val label: String? = null,
)

/**
 * 时间线渲染缓存。
 *
 * 流式回复只会改写末尾消息的正文，发送状态变化也只改某条消息的状态；这两类更新
 * 都不影响分隔位置。缓存保留上一次的结构键（id + 时间戳），只从第一处变化的位置
 * 重算，并复用其余标记与 id 索引，避免每个流式增量都重新解析整段历史的时间。
 */
class ChatTimelineSnapshot internal constructor(
    internal val source: List<ChatUiMessage>,
    internal val marks: List<ChatTimelineMark>,
    internal val labelDay: java.time.LocalDate,
    internal val zone: ZoneId,
) {
    val marksById: Map<String, ChatTimelineMark> = buildMap {
        for (i in source.indices) put(source[i].id, marks[i])
    }
}

/**
 * 聊天时间线的纯逻辑。规则参考主流即时通讯软件：
 * 1. 日期变化必须分隔；
 * 2. 同一天内间隔达到 5 分钟才分隔；
 * 3. 分隔时间只在需要时显示一次，消息本身不再重复显示时间。
 */
object ChatTimeline {
    const val GROUP_GAP_MS = 5 * 60 * 1000L

    private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
    private val monthDayFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.getDefault())
    private val yearMonthDayFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.getDefault())
    private val weekdays = arrayOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

    /**
     * 按时间正序返回与消息一一对应的标记。界面使用反序列表时按消息 id 回查即可。
     * [nowMs] 与 [zone] 可注入，便于跨日、跨年边界测试。
     */
    fun markers(
        messages: List<ChatUiMessage>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<ChatTimelineMark> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        var previousTimestamp: Long? = null
        var previousDate = today
        return messages.mapIndexed { index, message ->
            val date = Instant.ofEpochMilli(message.timestampMs).atZone(zone).toLocalDate()
            val first = index == 0
            val newDay = first || date != previousDate
            val gap = previousTimestamp?.let { kotlin.math.abs(message.timestampMs - it) } ?: Long.MAX_VALUE
            val show = first || newDay || gap >= GROUP_GAP_MS
            val mark = if (show) {
                ChatTimelineMark(showDivider = true, label = formatLabel(message.timestampMs, today, zone, date))
            } else {
                ChatTimelineMark(showDivider = false)
            }
            previousTimestamp = message.timestampMs
            previousDate = date
            mark
        }
    }

   /** 将正序标记转换为按消息 id 查询的映射，供反序 LazyColumn 使用。 */
    fun marksById(messages: List<ChatUiMessage>, marks: List<ChatTimelineMark>): Map<String, ChatTimelineMark> {
        if (messages.size != marks.size) return emptyMap()
        return buildMap {
            for (i in messages.indices) {
                put(messages[i].id, marks[i])
            }
        }
    }

    /**
     * 基于旧快照增量更新。返回值与 [markers] 在相同输入下逐项一致；当消息列表结构
     * 完全没变（例如仅流式正文变化）时直接复用旧标记。
     */
    fun updateSnapshot(
        previous: ChatTimelineSnapshot?,
        messages: List<ChatUiMessage>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ChatTimelineSnapshot {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        // 跨天（或跨时区）会改变“今天 / 昨天 / 星期几”的文案，必须整表刷新；
        // 同一日期内不同时刻的 nowMs 不影响标签。
        if (previous != null && previous.zone == zone && previous.labelDay == today) {
            if (previous.source === messages) return previous
            val old = previous.source
            val commonLimit = minOf(old.size, messages.size)
            var firstDiff = 0
            while (
                firstDiff < commonLimit &&
                old[firstDiff].id == messages[firstDiff].id &&
                old[firstDiff].timestampMs == messages[firstDiff].timestampMs
            ) {
                firstDiff++
            }
            if (firstDiff == messages.size) {
                // 同长的结构完全相同（流式正文、发送状态等变化）时整个快照都可复用，
                // 连 id 索引也不必重建。这里保留旧消息引用只用于下次结构比较，不会渲染它。
                if (messages.size == old.size) return previous
                // 截断：新列表是旧列表的结构前缀，标记可直接复用前缀。
                return ChatTimelineSnapshot(
                    source = messages,
                    marks = previous.marks.subList(0, messages.size),
                    labelDay = today,
                    zone = zone,
                )
            }
            val merged = ArrayList<ChatTimelineMark>(messages.size)
            if (firstDiff > 0) merged.addAll(previous.marks.subList(0, firstDiff))
            var previousTimestamp = if (firstDiff > 0) messages[firstDiff - 1].timestampMs else null
            var previousDate = if (firstDiff > 0) {
                Instant.ofEpochMilli(messages[firstDiff - 1].timestampMs).atZone(zone).toLocalDate()
            } else {
                today
            }
            for (i in firstDiff until messages.size) {
                val message = messages[i]
                val date = Instant.ofEpochMilli(message.timestampMs).atZone(zone).toLocalDate()
                val first = i == 0
                val newDay = first || date != previousDate
                val gap = previousTimestamp?.let { kotlin.math.abs(message.timestampMs - it) } ?: Long.MAX_VALUE
                val show = first || newDay || gap >= GROUP_GAP_MS
                merged += if (show) {
                    ChatTimelineMark(showDivider = true, label = formatLabel(message.timestampMs, today, zone, date))
                } else {
                    ChatTimelineMark(showDivider = false)
                }
                previousTimestamp = message.timestampMs
                previousDate = date
            }
            return ChatTimelineSnapshot(source = messages, marks = merged, labelDay = today, zone = zone)
        }
        return ChatTimelineSnapshot(
            source = messages,
            marks = markers(messages, nowMs, zone),
            labelDay = today,
            zone = zone,
        )
    }

    private fun formatLabel(
        timestampMs: Long,
        today: java.time.LocalDate,
        zone: ZoneId,
        date: java.time.LocalDate,
    ): String {
        val time = clockFormatter.format(Instant.ofEpochMilli(timestampMs).atZone(zone))
        val dayDelta = java.time.temporal.ChronoUnit.DAYS.between(date, today)
        return when {
            dayDelta == 0L -> time
            dayDelta == 1L -> "昨天 $time"
            dayDelta in 2L..6L -> "${weekdays[date.dayOfWeek.value - 1]} $time"
            date.year == today.year -> "${monthDayFormatter.format(date)} $time"
            else -> "${yearMonthDayFormatter.format(date)} $time"
        }
    }
}
