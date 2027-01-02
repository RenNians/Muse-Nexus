package dev.ringagent.app

import jp.nuits.muse.protocol.AgentStatus
import jp.nuits.muse.protocol.ChatReceipt
import jp.nuits.muse.protocol.MuseTurn
import org.json.JSONObject

/**
 * 云端一轮生成活动的只读快照。
 * active 为 true 时，聊天页展示生成状态；label 是面向用户的简短说明。
 */
data class MuseTurnState(
    val active: Boolean = false,
    val label: String? = null,
    val activityCode: String? = null,
    val awaitingReply: Boolean = false,
)

/**
 * 按官方回执跟踪本机发出的消息，不把全账号的 agent/task 事件当成当前这一轮。
 *
 * 每条回执对应官方 SDK 的 MuseTurn：回复绑定、忙碌态和终态都由官方状态机解释。
 * 回复全部完成且官方不再忙碌、任务明确失败/取消，或官方任务已终态时移除该轮。
 * 官方仍报告忙碌时绝不因为“已经输出了一段文字”而提前隐藏：工具执行和分段回复期间
 * 状态应持续可见，直到官方发出 idle 或终态。只有从未进入忙碌也没产出回复的首帧等待，
 * 以及拿不到回执的异常发送，才使用有限超时兜底。
 */
class MuseTurnActivityTracker(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private class TrackedTurn(
        val receipt: ChatReceipt,
        val turn: MuseTurn,
        val startedAtMs: Long,
    ) {
        var activityDetail: String? = null
    }

    private val turns = mutableListOf<TrackedTurn>()
    private var fallbackUntilMs: Long = 0L

    val state: MuseTurnState
        get() = synchronized(this) {
            val now = nowMs()
            prune(now)
            snapshot(now)
        }

    /**
     * 官方通道或互动控件已返回回执。只有同一个会话里、指向这条用户消息的回复才会推进状态。
     * SDK 抛出的非法回执不进入跟踪，避免坏数据留下永不消失的角标。
     */
    @Synchronized
    fun onReceiptAccepted(receipt: ChatReceipt): MuseTurnState {
        val now = nowMs()
        fallbackUntilMs = 0L
        prune(now)
        if (receipt.messageId.isBlank() || receipt.sessionId.isNullOrBlank()) {
            return snapshot(now)
        }
        val duplicate = turns.any {
            it.receipt.messageId == receipt.messageId && it.receipt.sessionId == receipt.sessionId
        }
        if (!duplicate) {
            val turn = runCatching { MuseTurn(receipt) }.getOrNull()
            if (turn != null) {
                turns += TrackedTurn(receipt, turn, now)
            }
        }
        return snapshot(now)
    }

    /**
     * 极少数官方响应没有携带可用回执时的有限兜底。
     * 有回执的正常发送不依赖它，因此不会出现账号里其他会话把状态反复点亮的问题。
     */
    @Synchronized
    fun onLocalSendAccepted(): MuseTurnState {
        val now = nowMs()
        prune(now)
        if (turns.isEmpty()) {
            fallbackUntilMs = now + INITIAL_RESPONSE_TIMEOUT_MS
        }
        return snapshot(now)
    }

    /** 输入原始实时事件，由官方 MuseTurn 过滤会话、绑定回复并更新状态。 */
    @Synchronized
    fun consumeEvent(event: JSONObject): MuseTurnState {
        val now = nowMs()
        val eventName = event.optString("event")
        val payload = event.optJSONObject("payload")
        val rawSession = payload?.optString("session_id").orEmpty()
        val iterator = turns.iterator()
        while (iterator.hasNext()) {
            val tracked = iterator.next()
            val emitted = try {
                tracked.turn.feed(event)
            } catch (_: RuntimeException) {
                // 单轮收到畸形或超额事件时只淘汰该轮，不让其他有效轮次或订阅一起失效。
                iterator.remove()
                continue
            }
            val status = emitted.filterIsInstance<AgentStatus>().lastOrNull()
            if (status != null) {
                tracked.activityDetail = sanitizeDetail(status.activityText)
            }
            if (eventName == "agent.status" && (rawSession.isBlank() || rawSession == tracked.turn.sessionId)) {
                // 官方只在状态已关联到回复时返回 AgentStatus；首帧尚未关联时，文本仍可按当前回执的会话展示。
                val rawText = sanitizeDetail(payload?.optString("activity_text"))
                tracked.activityDetail = if (tracked.turn.busy) rawText else null
            }
            if (isFinished(tracked, now)) {
                iterator.remove()
            }
        }
        return snapshot(now)
    }

    /**
     * 距离下一次必须重新计算状态还有多久；null 表示只需等待下一条网络事件。
     * 控制器据此安排一次轻量唤醒，避免没有新推送时界面永远停在上一个快照。
     */
    @Synchronized
    fun nextDeadlineDelayMs(): Long? {
        val now = nowMs()
        prune(now)
        val deadlines = mutableListOf<Long>()
        if (fallbackUntilMs > now) deadlines += fallbackUntilMs
        for (tracked in turns) {
            val turn = tracked.turn
            if (turn.replies.any { !it.done }) continue
            if (turn.replies.isEmpty() && !turn.busy) {
                deadlines += tracked.startedAtMs + INITIAL_RESPONSE_TIMEOUT_MS
            }
        }
        return deadlines.minOrNull()?.minus(now)?.takeIf { it >= 0L }
    }

    /** 订阅断开或用户主动断开时清空瞬时状态，重连后由新的回执和官方事件重新建立。 */
    @Synchronized
    fun reset(): MuseTurnState {
        turns.clear()
        fallbackUntilMs = 0L
        return MuseTurnState()
    }

    private fun prune(now: Long) {
        turns.removeAll { isFinished(it, now) }
        if (now >= fallbackUntilMs) fallbackUntilMs = 0L
    }

    private fun isFinished(tracked: TrackedTurn, now: Long): Boolean {
        val turn = tracked.turn
        val terminal = turn.terminalStatus
        val replies = turn.replies
        val hasPendingReply = replies.any { !it.done }

        // 失败、出错、取消都是明确结束；不再让残留的忙碌快照把角标挂住。
        if (terminal != null && terminal != "completed") return true
        if (hasPendingReply) return false
        if (terminal == "completed") return true
        if (replies.isNotEmpty()) return !turn.busy
        if (turn.busy) return false
        // 只收到在线广播、迟迟没有进入忙碌或产出回复：有限等待，防止网络丢事件造成常驻。
        return now - tracked.startedAtMs >= INITIAL_RESPONSE_TIMEOUT_MS
    }

    private fun snapshot(now: Long): MuseTurnState {
        // 优先展示真正忙碌的那一轮；只是等待收尾的轮次不能遮盖另一个正在执行的任务。
        val focus = turns.lastOrNull { it.turn.busy } ?: turns.lastOrNull()
        if (focus != null) {
            val turn = focus.turn
            val label = when {
                turn.busy -> activityLabel(focus)
                turn.replies.any { !it.done } -> "正在回复"
                else -> "正在思考"
            }
            return MuseTurnState(
                active = true,
                label = label,
                activityCode = turn.activityCode,
                awaitingReply = turn.replies.isEmpty(),
            )
        }
        if (now < fallbackUntilMs) {
            return MuseTurnState(active = true, label = "正在思考", awaitingReply = true)
        }
        return MuseTurnState()
    }

    private fun activityLabel(tracked: TrackedTurn): String {
        val turn = tracked.turn
        val code = turn.activityCode
        val detail = tracked.activityDetail
        // 官方有时把通用状态放在 activity_text 里（如 “is working”），而不是只放进 code。
        // 先按完整短语识别，避免把界面中心状态直接暴露成英文；带实际任务信息的细节仍原样保留。
        val generic = detail
            ?.trim()
            ?.trimEnd('.', '…', '。')
            ?.replace(Regex("""\s+"""), " ")
            ?.lowercase()
        if (generic != null) {
            ACTIVITY_LABELS[generic]?.let { return it }
        }
        if (!detail.isNullOrBlank() && !detail.equals(code, ignoreCase = true)) return detail
        if (code == null) return "正在执行任务"
        return ACTIVITY_LABELS[code] ?: "正在处理中"
    }

    private fun sanitizeDetail(raw: String?): String? {
        if (raw == null) return null
        val cleaned = buildString {
            for (ch in raw) {
                when {
                    ch == '\n' || ch == '\r' || ch == '\t' -> append(' ')
                    ch.isISOControl() -> Unit
                    else -> append(ch)
                }
            }
        }.replace(Regex("""\s+"""), " ").trim()
        return cleaned.take(MAX_DETAIL_LENGTH).takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val MAX_DETAIL_LENGTH = 80
        const val INITIAL_RESPONSE_TIMEOUT_MS = 45_000L
        val ACTIVITY_LABELS = mapOf(
            "working" to "正在处理中",
            "responding" to "正在回复",
            "thinking" to "正在思考",
            "researching" to "正在查资料",
            "planning" to "正在规划",
            "listening" to "正在聆听",
            "speaking" to "正在说话",
            "processing" to "正在处理中",
            "generating" to "正在生成",
            "executing" to "正在执行",
            "other" to "正在处理中",
            "is working" to "正在处理中",
            "is responding" to "正在回复",
            "is thinking" to "正在思考",
            "is researching" to "正在查资料",
            "is planning" to "正在规划",
            "is listening" to "正在聆听",
            "is speaking" to "正在说话",
            "is processing" to "正在处理中",
            "is generating" to "正在生成",
            "is executing" to "正在执行",
        )
    }
}
