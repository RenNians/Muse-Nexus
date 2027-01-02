// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * ADB (Shizuku) 与 Root 引擎共用的中文/Unicode 安全粘贴输入工具。
 *
 * 原生 `input text` 仅支持基础 ASCII 字符且极易因空格或转义出错；
 * 本工具采用「暂存原剪贴板 → 写入目标文本 → 派发系统 `KEYCODE_PASTE` (279) → 立即清空恢复剪贴板」方案，
 * 避免依赖第三方输入法，同时尽量减少对用户原有剪贴板的长期污染。
 */
object ClipboardPasteHelper {

    const val KEYCODE_ENTER = 66
    const val KEYCODE_PASTE = 279

    suspend fun inputViaClipboardPaste(
        context: Context,
        text: String,
        dispatchPasteKey: suspend () -> Result<Unit>,
    ): Result<Unit> {
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return Result.failure(IllegalStateException("无法访问系统剪贴板服务"))

        // 在主线程读取并暂存原有纯文本剪贴板，便于粘贴完成后尽快恢复。
        val previousClip: ClipData? = withContext(Dispatchers.Main.immediate) {
            runCatching {
                if (cm.hasPrimaryClip()) cm.primaryClip else null
            }.getOrNull()
        }

        val writeResult = withContext(Dispatchers.Main.immediate) {
            runCatching {
                cm.setPrimaryClip(ClipData.newPlainText("NexusPhoneControl", text))
            }
        }
        if (writeResult.isFailure) {
            return Result.failure(writeResult.exceptionOrNull() ?: IllegalStateException("写入临时剪贴板失败"))
        }

        // 给目标应用一点时间感知剪贴板更新，随后通过底层引擎触发系统粘贴键。
        delay(55L)
        val pasteResult = dispatchPasteKey()
        delay(95L)

        // 无论粘贴成功与否，立即恢复原剪贴板或清空本次输入内容，减少敏感文本残留。
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                if (previousClip != null) {
                    cm.setPrimaryClip(previousClip)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    cm.clearPrimaryClip()
                } else {
                    cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }
        return pasteResult
    }
}
