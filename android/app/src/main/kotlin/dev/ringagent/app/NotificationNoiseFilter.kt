// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

/**
 * 通知噪音识别信号（纯 Kotlin 模型，不依赖 Android Framework，便于 JVM 单测）。
 */
data class NotificationNoiseSignal(
    val isOngoing: Boolean = false,
    val category: String? = null,
    val template: String? = null,
    val hasMediaSession: Boolean = false,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val channelId: String? = null,
    val title: String = "",
    val body: String = "",
)

/**
 * 系统噪音通知过滤器。
 *
 * 将媒体播放控制栏、下载进度条、常驻后台保活通知等非消息类系统噪音从业务分类中剥离，
 * 避免它们被误归入生活服务或刷屏消耗云端通道。
 */
object NotificationNoiseFilter {
    private val backgroundChannelHints = listOf(
        "foreground", "keep_alive", "keepalive", "daemon", "running_service", "bg_service",
    )
    private val backgroundTextHints = listOf(
        "正在后台运行", "正在运行", "保持后台运行", "running in background", "is running",
    )

    /** 若命中噪音特征则返回面向用户的中文跳过原因，否则返回 null 表示可继续处理。 */
    fun detectNoise(signal: NotificationNoiseSignal): String? {
        if (signal.isOngoing) {
            return "系统常驻或后台进行中通知"
        }

        val category = signal.category?.trim()?.lowercase().orEmpty()
        val template = signal.template?.trim().orEmpty()

        if (category == "transport" ||
            signal.hasMediaSession ||
            template.contains("MediaStyle", ignoreCase = true) ||
            template.contains("DecoratedMediaCustomViewStyle", ignoreCase = true)
        ) {
            return "媒体播放控制栏"
        }

        if (category == "progress" || signal.progressIndeterminate || signal.progressMax > 0) {
            return "下载或传输进度通知"
        }

        if (category == "service" || category == "stopwatch") {
            return "应用后台运行或计时通知"
        }

        val channel = signal.channelId?.trim()?.lowercase().orEmpty()
        val combined = "${signal.title} ${signal.body}".lowercase()
        if (backgroundChannelHints.any { it in channel } &&
            backgroundTextHints.any { it in combined }
        ) {
            return "应用后台运行状态通知"
        }

        return null
    }
}
