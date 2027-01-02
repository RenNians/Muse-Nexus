package dev.ringagent.app

import jp.nuits.muse.protocol.ChatReceipt
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseTurnActivityTrackerTest {
    private val receipt = ChatReceipt("user-1", "session-1")

    private fun event(name: String, payload: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put("event", name)
        .put("payload", payload)

    private fun agentStatus(
        code: String,
        text: String = code,
        session: String = "session-1",
    ): JSONObject = event(
        "agent.status",
        JSONObject()
            .put("session_id", session)
            .put("activity_code", code)
            .put("activity_text", text),
    )

    private fun taskStatus(taskId: String, status: String, session: String = "session-1"): JSONObject = event(
        "task.status",
        JSONObject()
            .put("session_id", session)
            .put("task_id", taskId)
            .put("status", status),
    )

    /** 官方实时增量格式；reply_to_message_id 必须指向本机发出的用户消息才会绑定到这一轮。 */
    private fun reply(
        name: String,
        messageId: String = "assistant-1",
        text: String = "",
        parent: String = "user-1",
        session: String = "session-1",
    ): JSONObject = event(
        name,
        JSONObject()
            .put("session_id", session)
            .put("message_id", messageId)
            .put("reply_to_message_id", parent)
            .put("role", "assistant")
            .put("text", text)
            .put("display_text", text)
            .put("display_text_ready", name == "delta.message_done" || name == "message.assistant"),
    )

    @Test
    fun receiptStartsThinkingAndOfficialIdleClearsAfterReplyDone() {
        var now = 1_000L
        val tracker = MuseTurnActivityTracker { now }
        assertEquals(MuseTurnState(), tracker.state)

        val waiting = tracker.onReceiptAccepted(receipt)
        assertTrue(waiting.active)
        assertEquals("正在思考", waiting.label)
        assertTrue(waiting.awaitingReply)

        val working = tracker.consumeEvent(agentStatus("working", "  检查脚本\n并生成语音\u0007  "))
        assertTrue(working.active)
        assertEquals("working", working.activityCode)
        assertEquals("检查脚本 并生成语音", working.label)
        assertTrue(working.awaitingReply)

        val streaming = tracker.consumeEvent(reply("delta.text_append", text = "第一段"))
        assertTrue(streaming.active)
        assertEquals("检查脚本 并生成语音", streaming.label)
        assertFalse(streaming.awaitingReply)

        // 单个回复完整落地只结束回复态；官方仍在处理任务时角标继续显示。
        val replyDone = tracker.consumeEvent(reply("delta.message_done", text = "第一段完成"))
        assertTrue(replyDone.active)
        assertEquals("检查脚本 并生成语音", replyDone.label)

        val idle = tracker.consumeEvent(agentStatus("idle"))
        assertFalse(idle.active)
        assertNull(idle.label)
        assertNull(idle.activityCode)
    }

    @Test
    fun foreignSessionAndForeignParentCannotTouchThisTurn() {
        var now = 0L
        val tracker = MuseTurnActivityTracker { now }
        tracker.onReceiptAccepted(receipt)

        val beforeForeign = tracker.state
        val otherStatus = tracker.consumeEvent(agentStatus("working", "别处正在生成", session = "session-2"))
        assertEquals("其他会话的状态不能改变本轮快照", beforeForeign, otherStatus)

        tracker.consumeEvent(reply("delta.message_done", messageId = "assistant-x", text = "别处的回复", parent = "user-2"))
        tracker.consumeEvent(agentStatus("idle", session = "session-2"))
        assertEquals("正在思考", tracker.state.label)

        // 其他会话的忙碌不能延长本轮的等首帧时限。
        now = 45_000L
        assertFalse(tracker.state.active)
    }

    @Test
    fun interimDoneReplyDoesNotHideStatusWhileOfficialTaskStillBusy() {
        var now = 10_000L
        val tracker = MuseTurnActivityTracker { now }
        tracker.onReceiptAccepted(receipt)
        tracker.consumeEvent(agentStatus("working", "正在写长稿"))

        now = 150_000L
        val final = tracker.consumeEvent(reply("delta.message_done", text = "稿子已经写完"))
        assertTrue("回复落地但官方仍忙碌时保留生成态", final.active)
        assertEquals("正在写长稿", final.label)

        now += 7_999L
        assertTrue("等待官方 idle 时不能按固定秒数提前隐藏", tracker.state.active)

        now += 600_000L
        assertEquals("仍在执行长任务时持续显示", final, tracker.state)

        val afterIdle = tracker.consumeEvent(agentStatus("idle"))
        assertFalse(afterIdle.active)
        assertNull(afterIdle.label)
    }

    @Test
    fun pendingReplyStaysActiveEvenWhenAgentLooksIdle() {
        var now = 0L
        val tracker = MuseTurnActivityTracker { now }
        tracker.onReceiptAccepted(receipt)
        tracker.consumeEvent(agentStatus("working", "正在生成回复"))
        tracker.consumeEvent(reply("delta.text_append", text = "还没写完"))

        val idle = tracker.consumeEvent(agentStatus("idle"))
        assertTrue("流式回复未 done 不能因 idle 提前清掉", idle.active)
        assertEquals("正在回复", idle.label)

        now = 120_000L
        assertTrue("未完成回复不受忙碌收尾窗口限制", tracker.state.active)

        // 这里 idle 已经先到；最后一条回复 done 后应立刻结束。
        // done 先于 idle 的情况由上一个用例覆盖，官方忙碌时仍保留到 idle。
        val finished = tracker.consumeEvent(reply("delta.message_done", text = "写完了"))
        assertFalse(finished.active)
        assertNull(finished.label)
    }

    @Test
    fun officialRunningTaskKeepsBusyAndTerminalFailureClearsImmediately() {
        var now = 0L
        val tracker = MuseTurnActivityTracker { now }
        tracker.onReceiptAccepted(receipt)

        val running = tracker.consumeEvent(taskStatus("tts-1", "running"))
        assertTrue(running.active)
        assertEquals("正在执行任务", running.label)

        // agent 暂时空闲时官方仍因 running 任务保持 busy，不应误收角标。
        val idle = tracker.consumeEvent(agentStatus("idle"))
        assertTrue(idle.active)

        val failed = tracker.consumeEvent(taskStatus("tts-1", "failed"))
        assertFalse("明确失败必须立即收尾", failed.active)
        assertNull(failed.label)
    }

    @Test
    fun completedTaskWithoutRepliesAlsoClears() {
        val tracker = MuseTurnActivityTracker { 0L }
        tracker.onReceiptAccepted(receipt)
        assertTrue(tracker.consumeEvent(taskStatus("job-1", "running")).active)
        val done = tracker.consumeEvent(taskStatus("job-1", "completed"))
        assertFalse(done.active)
        assertNull(done.label)
    }

    @Test
    fun resetDropsTrackedTurnAndUnknownActivityFallsBackToGenericLabel() {
        var now = 0L
        val tracker = MuseTurnActivityTracker { now }
        tracker.onReceiptAccepted(receipt)
        val active = tracker.consumeEvent(agentStatus("custom_stage", "  "))
        assertTrue(active.active)
        assertEquals("other", active.activityCode)
        assertEquals("正在处理中", active.label)

        val reset = tracker.reset()
        assertFalse(reset.active)
        assertNull(reset.activityCode)
        assertNull(reset.label)
        assertEquals(MuseTurnState(), tracker.state)
    }

    @Test
    fun genericEnglishActivityTextIsLocalizedWithoutHidingSpecificProgress() {
        val tracker = MuseTurnActivityTracker { 0L }
        tracker.onReceiptAccepted(receipt)

        // 真机官方会把通用状态放进 activity_text，而不是只放进 activity_code。
        val working = tracker.consumeEvent(agentStatus("working", "is working..."))
        assertTrue(working.active)
        assertEquals("正在处理中", working.label)

        val responding = tracker.consumeEvent(agentStatus("responding", "  is responding  "))
        assertTrue(responding.active)
        assertEquals("正在回复", responding.label)

        val researching = tracker.consumeEvent(agentStatus("researching", "researching"))
        assertTrue(researching.active)
        assertEquals("正在查资料", researching.label)

        // 带具体任务信息的细节仍原样保留，不能被通用中文覆盖成空泛的状态。
        val specific = tracker.consumeEvent(agentStatus("working", "Checking script lengths"))
        assertTrue(specific.active)
        assertEquals("Checking script lengths", specific.label)
    }

    @Test
    fun missingReceiptFallbackExpiresAndNeverBlocksARealReceipt() {
        var now = 500L
        val tracker = MuseTurnActivityTracker { now }
        assertTrue(tracker.onLocalSendAccepted().active)
        assertEquals("正在思考", tracker.state.label)

        now = 45_499L
        assertTrue(tracker.state.active)
        now = 45_500L
        assertFalse(tracker.state.active)

        val malformed = tracker.onReceiptAccepted(ChatReceipt("user-x", "  "))
        assertFalse("无会话回执不能开启跨会话常驻状态", malformed.active)

        val real = tracker.onReceiptAccepted(receipt)
        assertTrue(real.active)
        assertEquals("正在思考", real.label)
    }
}
