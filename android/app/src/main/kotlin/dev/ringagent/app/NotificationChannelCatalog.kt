package dev.ringagent.app

import android.app.NotificationManager

/**
 * 一个可管理的系统通知通道。通道名称来自系统；observedOnly 表示系统没有列出，
 * 但监听服务确实收到过该通道的通知，用实际收到的通道号补全列表。
 */
data class NotificationChannelInfo(
    val id: String,
    val name: String,
    val description: String? = null,
    val importance: Int = NotificationManager.IMPORTANCE_UNSPECIFIED,
    val observedOnly: Boolean = false,
)

object NotificationChannelCatalog {
    /**
     * 合并系统返回的通道和本机实际观察到的通道号：
     * 系统列表优先；已观察但不在系统列表中的通道追加在后面，系统未返回任何通道时仍可管理。
     */
    fun merge(
        systemChannels: List<NotificationChannelInfo>,
        observedIds: Set<String>,
    ): List<NotificationChannelInfo> {
        val knownIds = systemChannels.mapTo(mutableSetOf()) { it.id }
        val extra = observedIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in knownIds }
            .distinct()
            .sorted()
            .map { id ->
                NotificationChannelInfo(
                    id = id,
                    name = "实际收到的通知通道",
                    description = "系统未列出此通道，但本机确实收到过它。",
                    observedOnly = true,
                )
            }
            .toList()
        return systemChannels
            .filter { it.id.isNotBlank() }
            .sortedWith(compareByDescending<NotificationChannelInfo> { it.importance }.thenBy { it.name.lowercase() }.thenBy { it.id })
            .distinctBy { it.id } + extra
    }

    /** 系统优先级只用于帮助用户辨认通道，最终是否送达仍由 Android 与目标应用决定。 */
    fun importanceLabel(importance: Int): String = when (importance) {
        NotificationManager.IMPORTANCE_NONE -> "系统已关闭"
        NotificationManager.IMPORTANCE_MIN -> "最低优先级"
        NotificationManager.IMPORTANCE_LOW -> "低优先级（可能静默）"
        NotificationManager.IMPORTANCE_DEFAULT -> "默认优先级"
        NotificationManager.IMPORTANCE_HIGH -> "高优先级"
        NotificationManager.IMPORTANCE_MAX -> "最高优先级"
        else -> "优先级未知"
    }
}
