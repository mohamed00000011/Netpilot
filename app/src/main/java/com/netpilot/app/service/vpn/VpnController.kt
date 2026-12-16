package com.netpilot.app.service.vpn

import android.content.Context
import android.content.Intent
import com.netpilot.app.NetpilotApp
import com.netpilot.app.service.tile.NetpilotTileService
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing controller to start/stop NetpilotVpnService and observe its real state.
 */
class VpnController(private val context: Context) {

    val state: StateFlow<VpnRuntimeState> = VpnStateHolder.state

    // In-memory only (docs/02-requirements.md SET-02): prevents auto-start from
    // overriding an explicit user stop during the current app session.
    @Volatile
    var manuallyStoppedInSession: Boolean = false
        private set

    fun start() {
        manuallyStoppedInSession = false
        VpnStateHolder.clearStopReason()
        val intent = Intent(context, NetpilotVpnService::class.java).apply {
            action = NetpilotVpnService.ACTION_START
        }
        try {
            context.startForegroundService(intent)
        } catch (_: RuntimeException) {
            VpnStateHolder.setStopped(VpnStopReason.ERROR)
            NetpilotWidgetProvider.requestUpdate(context)
            NetpilotTileService.requestUpdate(context)
        }
    }

    fun stop() {
        manuallyStoppedInSession = true
        val intent = Intent(context, NetpilotVpnService::class.java).apply {
            action = NetpilotVpnService.ACTION_STOP
        }
        try {
            context.startService(intent)
        } catch (_: RuntimeException) {
            try {
                context.stopService(Intent(context, NetpilotVpnService::class.java))
            } catch (_: RuntimeException) {
                VpnStateHolder.setStopped(VpnStopReason.USER_STOPPED)
                NetpilotWidgetProvider.requestUpdate(context)
                NetpilotTileService.requestUpdate(context)
            }
        }
    }

    companion object {
        fun start(context: Context) {
            val app = context.applicationContext as? NetpilotApp
            if (app != null) {
                app.container.vpnController.start()
            } else {
                VpnController(context.applicationContext).start()
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext as? NetpilotApp
            if (app != null) {
                app.container.vpnController.stop()
            } else {
                VpnController(context.applicationContext).stop()
            }
        }
    }
}
