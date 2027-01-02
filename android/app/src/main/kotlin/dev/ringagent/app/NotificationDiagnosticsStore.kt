// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 通知诊断记录的处理结果。 */
enum class NotificationDiagnosticOutcome(val label: String) {
    FORWARDED("已转发"),
    BLOCKED("已拦截"),
    FAILED("发送失败"),
}

/** 拦截或失败的结构化归因，供 UI 提供一键开启应用/分类等快捷操作与隐私边界判定。 */
enum class NotificationDiagnosticBlockKind {
    NONE,
    APP_NOT_ALLOWED,
    CHANNEL_DISABLED,
    NOISE_FILTERED,
    PARSE_EMPTY,
    PRIVACY_REDACTED,
    TYPE_DISABLED,
    DUPLICATE_WINDOW,
    SEND_ERROR,
}

/** 单条通知转发诊断记录（仅驻留内存，绝不落盘）。 */
data class NotificationDiagnosticEntry(
    val id: Long,
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val channelId: String?,
    val contentType: NotificationContentType?,
    val outcome: NotificationDiagnosticOutcome,
    val blockKind: NotificationDiagnosticBlockKind,
    val reason: String,
    val preview: String,
)

/**
 * 通知转发内存诊断环形缓冲区。
 *
 * 设计约束：
 * 1. 固定上限 [MAX_ENTRIES] 条（默认 50 条），满额自动淘汰最旧记录，内存占用恒定约 10–20 KB，绝不膨胀；
 * 2. 永不写入磁盘或日志正文，进程重启自动清空；
 * 3. 未授权应用、被噪音/通道提前拦下或命中隐私过滤（验证码/系统隐藏）的通知，一律强制清空预览文本，
 *    确保敏感正文不会经由诊断面板旁路泄露。
 */
object NotificationDiagnosticsStore {
    const val MAX_ENTRIES = 50
    const val MAX_PREVIEW_CHARS = 72

    private val lock = Any()
    private val buffer = ArrayDeque<NotificationDiagnosticEntry>(MAX_ENTRIES)
    private var nextId = 1L

    private val _entries = MutableStateFlow<List<NotificationDiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<NotificationDiagnosticEntry>> = _entries.asStateFlow()

    /** 这些阶段发生在本地隐私脱敏之前或本身即为隐私拦截，禁止保留任何正文预览。 */
    private val previewForbiddenKinds = setOf(
        NotificationDiagnosticBlockKind.APP_NOT_ALLOWED,
        NotificationDiagnosticBlockKind.CHANNEL_DISABLED,
        NotificationDiagnosticBlockKind.NOISE_FILTERED,
        NotificationDiagnosticBlockKind.PARSE_EMPTY,
        NotificationDiagnosticBlockKind.PRIVACY_REDACTED,
    )

    fun record(
        packageName: String,
        appLabel: String,
        channelId: String?,
        contentType: NotificationContentType?,
        outcome: NotificationDiagnosticOutcome,
        blockKind: NotificationDiagnosticBlockKind,
        reason: String,
        sanitizedPreview: String = "",
        timestampMs: Long = System.currentTimeMillis(),
    ): NotificationDiagnosticEntry {
        val safePreview = if (blockKind in previewForbiddenKinds) {
            ""
        } else {
            sanitizedPreview
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
                .take(MAX_PREVIEW_CHARS)
        }
        val entry = synchronized(lock) {
            val created = NotificationDiagnosticEntry(
                id = nextId++,
                timestampMs = timestampMs,
                packageName = packageName.trim(),
                appLabel = appLabel.trim().ifBlank { packageName.trim() },
                channelId = channelId?.trim()?.takeIf { it.isNotEmpty() },
                contentType = contentType,
                outcome = outcome,
                blockKind = blockKind,
                reason = reason.trim().ifBlank { outcome.label },
                preview = safePreview,
            )
            buffer.addFirst(created)
            while (buffer.size > MAX_ENTRIES) {
                buffer.removeLast()
            }
            _entries.value = buffer.toList()
            created
        }
        return entry
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }
}
