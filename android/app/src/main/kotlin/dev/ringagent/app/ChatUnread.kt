package dev.ringagent.app

/** 聊天流未读计数纯逻辑：只统计用户离开底部后新到达的对方消息。 */
object ChatUnread {
    const val MAX_BADGE_COUNT = 99

    /**
     * [newestFirst] 为界面使用的反序消息列表，[anchorId] 为用户离开底部前已看到的最新消息 id。
     * 仅统计锚点之后（更新）的助手消息；自己发的消息与系统提示不计入对方新消息。
     * 流式回复的正文持续增长但 id 不变，因此只会计一条，不会重复累加。
     */
    fun countNewerIncoming(newestFirst: List<ChatUiMessage>, anchorId: String?): Int {
        if (anchorId == null) return 0
        val anchorIndex = newestFirst.indexOfFirst { it.id == anchorId }
        if (anchorIndex <= 0) return 0
        return newestFirst.subList(0, anchorIndex).count { it.role == ChatRole.ASSISTANT }
    }

    /** 灵动岛/悬浮按钮上的未读角标文案；0 条不显示，超过 99 条折叠为 99+。 */
    fun badgeText(count: Int): String? = when {
        count <= 0 -> null
        count > MAX_BADGE_COUNT -> "$MAX_BADGE_COUNT+"
        else -> count.toString()
    }
}
