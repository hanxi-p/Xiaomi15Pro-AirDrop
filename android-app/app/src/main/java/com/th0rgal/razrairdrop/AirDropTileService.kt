package com.th0rgal.razrairdrop

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AirDropTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        AirDropController.attach(applicationContext)
        val cached = AirDropController.readCachedState(Long.MAX_VALUE)
        cached?.let { applyState(it) }
        scope.launch {
            val state = if (cached != null && !cached.rootAvailable) {
                AirDropController.recheckRoot()
            } else {
                AirDropController.getStatus()
            }
            applyState(state)
        }
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile ?: return
        val turningOn = tile.state != Tile.STATE_ACTIVE
        tile.state = if (turningOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (turningOn) "正在开启…" else "正在关闭…"
        tile.updateTile()

        scope.launch {
            val state = AirDropController.toggle(applicationContext)
            applyState(state)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun applyState(state: AirDropState) {
        AirDropBleWake.setDiscoverableActive(applicationContext, state.discoverable)
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_label)
        when {
            !state.rootAvailable -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "请先授权 Root"
            }
            !state.moduleInstalled -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.subtitle = "未安装模块"
            }
            state.discoverable -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = when {
                    state.peers.isNotEmpty() -> "附近 ${state.peers.size} 台设备"
                    state.freq > 3000 -> "已开启 · 5G 极速"
                    else -> "已开启"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = "已关闭"
            }
        }
        tile.updateTile()
    }
}
