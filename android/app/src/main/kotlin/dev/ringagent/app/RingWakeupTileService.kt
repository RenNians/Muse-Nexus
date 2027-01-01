package dev.ringagent.app

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/**
 * 系统下拉控制中心「呼叫 Muse」快捷磁贴。
 * 点一下即可在任意界面直接展开顶部灵动岛并接通云端 Muse 实时语音，再次点击可挂断。
 */
class RingWakeupTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val isActive = RingAgentForegroundService.museCallActive.value
        val serviceIntent = Intent(this, RingAgentForegroundService::class.java).apply {
            action = if (isActive) {
                RingAgentForegroundService.ACTION_HANGUP_ACTIVE_CALL
            } else {
                RingAgentForegroundService.ACTION_WAKEUP_TO_ISLAND
            }
            putExtra(RingAgentForegroundService.EXTRA_WAKEUP_SOURCE, "qs_tile")
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        syncTileState()
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val active = RingAgentForegroundService.museCallActive.value
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "通话中·点此挂断" else "呼叫 Muse"
        tile.updateTile()
    }
}
