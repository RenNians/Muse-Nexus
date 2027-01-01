package dev.ringagent.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * 透明无闪烁数字助理与快捷键唤醒入口（支持长按电源键 / 蓝牙耳机语音键零耗电唤醒）。
 * 唤醒后直接通过顶部灵动岛胶囊接入云端 Muse 语音通话，绝不弹出多余底栏或边缘流光。
 */
class AssistantWakeupActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
            action = RingAgentForegroundService.ACTION_WAKEUP_TO_ISLAND
            putExtra(RingAgentForegroundService.EXTRA_WAKEUP_SOURCE, "assistant_shortcut")
        }
        ContextCompat.startForegroundService(this, intent)
        finish()
    }
}
