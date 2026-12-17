package com.netpilot.app.service.vpn

import android.content.Context
import android.content.Intent
import com.netpilot.app.NetpilotApp
import com.netpilot.app.service.tile.NetpilotTileService
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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
            // Background start restrictions (for example from the widget) can reject ACTION_STOP.
            // Mark the explicit stop before stopService so onDestroy clears persisted state and
            // keeps USER_STOPPED instead of treating it as a system kill (NONE).
            VpnStateHolder.setStopped(VpnStopReason.USER_STOPPED)
            try {
                context.stopService(Intent(context, NetpilotVpnService::class.java))
            } catch (_: RuntimeException) {
                // Ignore: state already reflects the explicit user stop.
            }
            val app = context.applicationContext as? NetpilotApp
            app?.container?.applicationScope?.launch(app.container.persistenceDispatcher) {
                try {
                    app.container.settingsRepository.setVpnWasActive(false)
                    app.container.settingsRepository.setVpnEnabledDesired(false)
                } catch (_: RuntimeException) {
                    // Ignore persistence errors during fallback shutdown.
                }
            }
            NetpilotWidgetProvider.requestUpdate(context)
            NetpilotTileService.requestUpdate(context)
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
