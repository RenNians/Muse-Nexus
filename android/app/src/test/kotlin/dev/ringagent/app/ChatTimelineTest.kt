package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

class ChatTimelineTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = ts(2027, 1, 15, 12, 0)

    private fun ts(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    private fun msg(id: String, timestampMs: Long, role: ChatRole = ChatRole.USER) =
        ChatUiMessage(id = id, role = role, text = id, timestampMs = timestampMs)

    @Test
    fun firstMessageAlwaysShowsDividerAndShortGapDoesNot() {
        val messages = listOf(
            msg("a", ts(2027, 1, 15, 9, 0, 0)),
            msg("b", ts(2027, 1, 15, 9, 1, 30)),
            msg("c", ts(2027, 1, 15, 9, 4, 59)),
        )
        val marks = ChatTimeline.markers(messages, now, zone)
        assertTrue(marks[0].showDivider)
        assertEquals("09:00", marks[0].label)
        assertFalse(marks[1].showDivider)
        assertFalse(marks[2].showDivider)
    }

    @Test
    fun gapOfFiveMinutesShowsNewDivider() {
        val messages = listOf(
            msg("a", ts(2027, 1, 15, 9, 0, 0)),
            msg("b", ts(2027, 1, 15, 9, 4, 59)),
            msg("c", ts(2027, 1, 15, 9, 9, 59)),
        )
        val marks = ChatTimeline.markers(messages, now, zone)
        assertFalse(marks[1].showDivider)
        assertTrue(marks[2].showDivider)
        assertEquals("09:09", marks[2].label)
    }

    @Test
    fun midnightAlwaysCreatesSeparatorEvenWhenGapIsSmall() {
        val messages = listOf(
            msg("a", ts(2027, 1, 14, 23, 59)),
            msg("b", ts(2027, 1, 15, 0, 1)),
        )
        val marks = ChatTimeline.markers(messages, now, zone)
        assertTrue(marks[0].showDivider)
        assertEquals("昨天 23:59", marks[0].label)
        assertTrue(marks[1].showDivider)
        assertEquals("00:01", marks[1].label)
    }

    @Test
    fun labelsUseYesterdayWeekdayMonthDayAndYearForOlderMessages() {
        val messages = listOf(
            msg("old-year", ts(2025, 12, 31, 23, 50)),
            msg("last-year", ts(2026, 12, 31, 23, 50)),
            msg("older-this-year", ts(2027, 1, 5, 9, 0)),
            msg("two-days", ts(2027, 1, 13, 23, 50)),
            msg("yesterday", ts(2027, 1, 14, 23, 50)),
            msg("today", ts(2027, 1, 15, 8, 5)),
        )
        val labels = ChatTimeline.markers(messages, now, zone).map { it.label }
        assertEquals(
            listOf(
                "2025年12月31日 23:50",
                "2026年12月31日 23:50",
                "1月5日 09:00",
                "星期三 23:50",
                "昨天 23:50",
                "08:05",
            ),
            labels,
        )
    }

    @Test
    fun systemMessagesParticipateInGroupingAndMarksMapById() {
        val messages = listOf(
            msg("call", ts(2027, 1, 1, 9, 0), ChatRole.SYSTEM),
            msg("reply", ts(2027, 1, 1, 9, 2), ChatRole.ASSISTANT),
        )
        val marks = ChatTimeline.markers(messages, now, zone)
        val byId = ChatTimeline.marksById(messages, marks)
        assertTrue(byId.getValue("call").showDivider)
        assertFalse(byId.getValue("reply").showDivider)
        assertTrue(ChatTimeline.marksById(messages, marks.dropLast(1)).isEmpty())
    }

    @Test
    fun streamingTextAndDeliveryStatusReuseWholeSnapshot() {
        val messages = listOf(
            msg("a", ts(2027, 1, 15, 9, 0)),
            msg("b", ts(2027, 1, 15, 9, 2), ChatRole.ASSISTANT),
        )
        val first = ChatTimeline.updateSnapshot(null, messages, now, zone)

        // 流式回复：只有末尾正文变化，时间戳、id 不变，不应重建标记或索引。
        val streaming = messages.toMutableList().apply {
            this[1] = this[1].copy(text = "正在流式输出的更长正文", streaming = true)
        }
        val afterText = ChatTimeline.updateSnapshot(first, streaming, now + 1_000, zone)
        assertSame(first, afterText)
        assertEquals(first.marksById, ChatTimeline.marksById(streaming, ChatTimeline.markers(streaming, now, zone)))

        // 外发状态：发送中 → 已发送，同样不影响任何分隔位置。
        val sent = streaming.map { it.copy(deliveryStatus = ChatDeliveryStatus.SENT) }
        assertSame(first, ChatTimeline.updateSnapshot(first, sent, now + 2_000, zone))
    }

    @Test
    fun appendOnlyComputesNewTailAndMatchesFullRecompute() {
        val base = listOf(
            msg("a", ts(2027, 1, 15, 9, 0)),
            msg("b", ts(2027, 1, 15, 9, 1)),
            msg("c", ts(2027, 1, 15, 9, 9)),
        )
        val first = ChatTimeline.updateSnapshot(null, base, now, zone)
        val appended = base + listOf(
            msg("d", ts(2027, 1, 15, 9, 10), ChatRole.ASSISTANT),
            msg("e", ts(2027, 1, 15, 10, 0)),
            msg("f", ts(2027, 1, 16, 0, 1)),
        )
        val next = ChatTimeline.updateSnapshot(first, appended, now, zone)
        assertEquals(ChatTimeline.markers(appended, now, zone), next.marks)
        assertEquals(ChatTimeline.marksById(appended, ChatTimeline.markers(appended, now, zone)), next.marksById)
        assertFalse(next.marksById.getValue("d").showDivider)
        assertTrue(next.marksById.getValue("e").showDivider)
        assertEquals("10:00", next.marksById.getValue("e").label)
        // f 的时间比注入的 nowMs 还晚（跨到次日），按现有规则显示具体月日。
        assertEquals("1月16日 00:01", next.marksById.getValue("f").label)
    }

    @Test
    fun crossDayOrEditedTimestampInvalidatesAffectedMarks() {
        val messages = listOf(
            msg("a", ts(2027, 1, 15, 9, 20)),
            msg("b", ts(2027, 1, 15, 9, 22)),
            msg("c", ts(2027, 1, 15, 9, 23)),
        )
        val first = ChatTimeline.updateSnapshot(null, messages, now, zone)

        // 中间消息的时间被修正到更早：它及之后的标记需重算，整体仍与全量一致。
        val edited = messages.toMutableList().apply {
            this[1] = this[1].copy(timestampMs = ts(2027, 1, 15, 9, 0))
            this[2] = this[2].copy(timestampMs = ts(2027, 1, 15, 9, 3))
        }
        val afterEdit = ChatTimeline.updateSnapshot(first, edited, now, zone)
        assertEquals(ChatTimeline.markers(edited, now, zone), afterEdit.marks)
        assertTrue(afterEdit.marksById.getValue("b").showDivider)
        assertEquals("09:00", afterEdit.marksById.getValue("b").label)
        assertFalse(afterEdit.marksById.getValue("c").showDivider)

        // 过了午夜，“今天”变成“昨天”，即便消息没变也要刷新相对日期文案。
        val nextDay = ts(2027, 1, 16, 0, 5)
        val afterMidnight = ChatTimeline.updateSnapshot(afterEdit, edited, nextDay, zone)
        assertNotSame(afterEdit, afterMidnight)
        assertEquals("昨天 09:20", afterMidnight.marksById.getValue("a").label)
        assertEquals(ChatTimeline.markers(edited, nextDay, zone), afterMidnight.marks)
    }

    @Test
    fun incrementalSnapshotMatchesFullRecomputeAcrossMutations() {
        val random = Random(20270101)
        val since = ts(2027, 1, 14, 8, 0)
        var current = emptyList<ChatUiMessage>()
        var snapshot: ChatTimelineSnapshot? = null
        var nextId = 0
        repeat(160) { step ->
            val roll = random.nextInt(100)
            current = when {
                current.isEmpty() || roll < 26 -> {
                    val tail = current.lastOrNull()?.timestampMs ?: since
                    current + msg("m${nextId++}", tail + random.nextLong(0, 8 * 60 * 1000))
                }
                roll < 55 -> current.mapIndexed { i, m ->
                    if (i == current.lastIndex) m.copy(text = "stream-$step", streaming = true) else m
                }
                roll < 75 -> current.toMutableList().apply {
                    val i = random.nextInt(size)
                    this[i] = this[i].copy(timestampMs = this[i].timestampMs + random.nextLong(-9 * 60 * 1000, 9 * 60 * 1000))
                }
                roll < 88 -> current.dropLast(1)
                roll < 94 -> current.drop(random.nextInt(minOf(2, current.size)) + 1)
                else -> emptyList()
            }
            val nowForStep = now + random.nextLong(0, 36 * 60 * 60 * 1000L)
            snapshot = ChatTimeline.updateSnapshot(snapshot, current, nowForStep, zone)
            val expectedMarks = ChatTimeline.markers(current, nowForStep, zone)
            assertEquals("marks mismatch at step $step", expectedMarks, snapshot.marks)
            assertEquals("id map mismatch at step $step", ChatTimeline.marksById(current, expectedMarks), snapshot.marksById)
        }
    }
}
