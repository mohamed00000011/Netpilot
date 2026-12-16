package com.netpilot.app.service.tile

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.netpilot.app.MainActivity
import com.netpilot.app.R
import com.netpilot.app.service.vpn.VpnController
import com.netpilot.app.service.vpn.VpnRuntimeState
import com.netpilot.app.service.vpn.VpnStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Quick Settings Tile for one-tap VPN/firewall protection toggle (docs/02-requirements.md QS-01).
 */
class NetpilotTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listenJob?.cancel()
        listenJob = tileScope.launch {
            VpnStateHolder.state.collectLatest { runtimeState ->
                renderTile(runtimeState)
            }
        }
    }

    override fun onStopListening() {
        listenJob?.cancel()
        listenJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val isRunning = VpnStateHolder.state.value.running
        if (isRunning) {
            VpnController.stop(this)
            return
        }
        val prepareIntent = try {
            VpnService.prepare(this)
        } catch (_: RuntimeException) {
            Intent(this, MainActivity::class.java)
        }
        if (prepareIntent == null) {
            VpnController.start(this)
        } else {
            openMainActivity()
        }
    }

    private fun renderTile(runtimeState: VpnRuntimeState) {
        val tile = qsTile ?: return
        tile.state = if (runtimeState.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_notification)
        tile.label = getString(R.string.tile_netpilot_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(
                if (runtimeState.running) R.string.dashboard_vpn_running else R.string.dashboard_vpn_stopped,
            )
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        private const val REQUEST_CODE_OPEN_APP = 3101

        fun requestUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, NetpilotTileService::class.java),
                )
            } catch (_: RuntimeException) {
                // Ignore if tile is not added or system restricts listening request.
            }
        }
    }
}
