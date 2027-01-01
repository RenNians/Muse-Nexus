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
        val isActive = NexusForegroundService.museCallActive.value
        val serviceIntent = Intent(this, NexusForegroundService::class.java).apply {
            action = if (isActive) {
                NexusForegroundService.ACTION_HANGUP_ACTIVE_CALL
            } else {
                NexusForegroundService.ACTION_WAKEUP_TO_ISLAND
            }
            putExtra(NexusForegroundService.EXTRA_WAKEUP_SOURCE, "qs_tile")
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        syncTileState()
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val active = NexusForegroundService.museCallActive.value
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "通话中·点此挂断" else "呼叫 Muse"
        tile.updateTile()
    }
}
