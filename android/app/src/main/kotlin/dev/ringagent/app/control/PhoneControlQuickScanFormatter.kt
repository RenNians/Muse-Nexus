// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

/**
 * 灵动岛「一键帮扫 / 高清递图」纯 Kotlin 文本摘要构造器（零 Android 依赖，供 JVM 单测直接覆盖）。
 *
 * 将用户主动触发的本机无障碍 + 离线 OCR 融合结果压缩为紧凑、脱敏、可直接复用 `ref` 编号的提示文本，
 * 通过官方聊天通道递送给云端 Muse，严禁泄漏任何密码或受保护敏感字段原文。
 */
object PhoneControlQuickScanFormatter {

    private const val MAX_ELEMENTS_IN_TEXT = 24
    private const val MAX_MESSAGE_CHARS = 1_500

    fun formatQuickScanMessage(
        snapshot: UiTreeSnapshot,
        appLabel: String,
        attachedHighResImage: Boolean,
    ): String {
        val safeApp = appLabel.ifBlank { snapshot.packageName.ifBlank { "当前前台应用" } }
        val summary = snapshot.buildVisibleTextSummary(maxItems = 14)
        val selectable = snapshot.elements
            .filter { !it.password && !it.sensitiveMasked }
            .filter { it.text.isNotBlank() || it.contentDesc.isNotBlank() || it.isInteractiveOrSensitive }
            .take(MAX_ELEMENTS_IN_TEXT)

        val sb = StringBuilder()
        if (attachedHighResImage) {
            sb.appendLine("[Nexus 一键高清递图] 我主动把当前页面高清截图与识别清单递给你。")
        } else {
            sb.appendLine("[Nexus 一键帮扫] 我主动帮你扫了当前页面，直接用下面最新 ref 编号或坐标继续操作即可。")
        }
        sb.append("当前应用：").append(safeApp)
        if (snapshot.packageName.isNotBlank()) {
            sb.append("（").append(snapshot.packageName).append("）")
        }
        sb.append(" · 屏幕 ").append(snapshot.screenWidth).append('x').append(snapshot.screenHeight)
        sb.append(" · 共 ").append(snapshot.elements.size).append(" 项")
        if (snapshot.ocrApplied) {
            sb.append("（含本地离线 OCR 补盲 ").append(snapshot.ocrAddedCount).append(" 项）")
        }
        sb.appendLine()

        if (summary.isNotEmpty()) {
            sb.append("可见文字：").append(summary.joinToString(" / ")).appendLine()
        }

        if (selectable.isNotEmpty()) {
            sb.appendLine("可用元素（可直接 nexus.ui_tap(ref=...)）：")
            for (el in selectable) {
                val label = el.displayLabel.replace('\n', ' ').take(28)
                val tag = if (el.source == UiNodeElement.SOURCE_OCR) "[OCR]" else ""
                val line = "#${el.ref} $tag$label (${el.bounds.centerX},${el.bounds.centerY})"
                if (sb.length + line.length + 2 > MAX_MESSAGE_CHARS) {
                    sb.appendLine("…（其余元素已缓存在本机，可直接按 ref 或文字继续）")
                    break
                }
                sb.appendLine(line)
            }
        } else {
            sb.appendLine("当前页面未检测到可读文字元素（可能是纯图标或画布），建议参考附带高清截图坐标继续。")
        }
        return sb.toString().trim()
    }
}
