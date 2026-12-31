package dev.ringagent.wakeup

/**
 * 可插拔唤醒提供者统一接口（WakeupProvider）。
 *
 * 设计理念：唤醒源（快捷键、蓝牙耳机按键、通知栏磁贴、或未来接入的本地离线 KWS 关键词门卫）
 * 只负责“按门铃”发出唤醒事件，绝不承担对话推理；触发后统一移交给主服务拉起后端大脑与自定义音色。
 */
data class WakeupEvent(
    val source: String,
    val keyword: String? = null,
)

interface WakeupProvider {
    /** 唤醒方式标识，如 shortcut / kws_sherpa_onnx。 */
    val providerId: String

    /** 启动监听，并在命中唤醒条件时回调 onTriggered。 */
    fun start(onTriggered: (WakeupEvent) -> Unit)

    /** 停止监听并释放麦克风或系统监听器资源。 */
    fun stop()
}
