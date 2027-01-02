// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import org.json.JSONObject

/**
 * 写动作执行后的 `after_ui` 快照附带状态，明确区分正常附带、主动跳过与安全门禁拦截。
 */
sealed interface AfterUiAttachment {
    /** 仍在白名单安全页面内，成功采集最新精简控件树并刷新 `ref` 缓存。 */
    data class Attached(
        val snapshot: UiTreeSnapshot,
        val appLabel: String,
        val readAcceleratedByAccessibility: Boolean = false,
    ) : AfterUiAttachment

    /** 调用方显式传入 `return_ui = false` 主动跳过采集。 */
    data object Skipped : AfterUiAttachment

    /** 动作后跳离白名单、命中锁屏/金融硬黑名单或被急停，绝不附带任何界面内容。 */
    data class BlockedByPolicy(
        val errorCode: String,
        val reason: String,
        val foregroundPackage: String? = null,
    ) : AfterUiAttachment

    /** 本次顺手采集失败，不阻断主动作成功回执，提示模型按需再调 `nexus.ui_inspect`。 */
    data class Unavailable(val reason: String) : AfterUiAttachment
}

/**
 * 6B 手机操控工具 JSON 响应构建器（纯 Kotlin，便于 JVM 单元测试验证安全字段与载荷瘦身）。
 */
object PhoneControlResponseBuilder {

    const val AFTER_UI_MAX_ELEMENTS = 60

    fun buildWriteActionOk(
        engine: PhoneControlEngineKind,
        action: String,
        stepCount: Int,
        maxSteps: Int,
        extraFields: JSONObject.() -> Unit = {},
        afterUi: AfterUiAttachment = AfterUiAttachment.Skipped,
    ): JSONObject = JSONObject().apply {
        put("status", "ok")
        put("engine", engine.wireValue)
        put("action", action)
        extraFields()
        put("step", stepCount)
        put("max_steps", maxSteps)
        appendAfterUi(afterUi)
    }

    fun buildNoEnginePayload(config: PhoneControlConfig): JSONObject {
        val hint = when (config.engineMode) {
            PhoneControlEngineMode.ACCESSIBILITY_ONLY -> "尚未开启「Nexus 实验性手机操控」无障碍服务"
            PhoneControlEngineMode.SHIZUKU_ONLY -> "ADB (Shizuku) 服务未运行或未授权"
            PhoneControlEngineMode.ROOT_ONLY -> "未检测到 Root 超级用户授权"
            PhoneControlEngineMode.AUTO -> "无障碍、ADB (Shizuku) 与 Root 三引擎当前均未就绪"
        }
        return JSONObject()
            .put("status", "engine_unavailable")
            .put("error", "engine_not_ready")
            .put("engine_mode", config.engineMode.wireValue)
            .put("message", "$hint，请先前往 Nexus「设置 → 实验性手机操控」完成任意一种引擎授权。")
    }

    fun buildDenyPayload(
        deny: PhoneControlDecision.Deny,
        foregroundAppLabel: String? = null,
    ): JSONObject = JSONObject().apply {
        put("status", "blocked")
        put("error", deny.errorCode)
        put("message", deny.message)
        if (!deny.foregroundPackage.isNullOrBlank()) {
            put("foreground_package", deny.foregroundPackage)
            if (!foregroundAppLabel.isNullOrBlank()) {
                put("foreground_app", foregroundAppLabel)
            }
        }
    }

    fun buildErrorPayload(code: String, message: String): JSONObject = JSONObject()
        .put("status", "error")
        .put("error", code)
        .put("message", message)

    internal fun attachAfterUiTo(target: JSONObject, afterUi: AfterUiAttachment) {
        target.appendAfterUi(afterUi)
    }

    private fun JSONObject.appendAfterUi(afterUi: AfterUiAttachment) {
        when (afterUi) {
            is AfterUiAttachment.Attached -> {
                put("after_ui_status", "ok")
                if (afterUi.readAcceleratedByAccessibility) {
                    put("read_accel", "accessibility")
                }
                put(
                    "after_ui",
                    afterUi.snapshot.toAfterUiJson(
                        appLabel = afterUi.appLabel,
                        maxElements = AFTER_UI_MAX_ELEMENTS,
                    ),
                )
            }
            AfterUiAttachment.Skipped -> {
                put("after_ui_status", "skipped")
            }
            is AfterUiAttachment.BlockedByPolicy -> {
                put("after_ui_status", "blocked_or_left_whitelist")
                put("after_ui_error", afterUi.errorCode)
                put("after_ui_note", afterUi.reason)
                if (!afterUi.foregroundPackage.isNullOrBlank()) {
                    put("after_ui_package", afterUi.foregroundPackage)
                }
            }
            is AfterUiAttachment.Unavailable -> {
                put("after_ui_status", "unavailable")
                put("after_ui_note", afterUi.reason)
            }
        }
    }
}
