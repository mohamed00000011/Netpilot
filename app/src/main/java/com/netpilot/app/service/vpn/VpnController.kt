package com.netpilot.app.service.vpn

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.StateFlow

/**
 * UI-facing controller to start/stop NetpilotVpnService and observe its real state.
 */
class VpnController(private val context: Context) {

    val state: StateFlow<VpnRuntimeState> = VpnStateHolder.state

    fun start() {
        VpnStateHolder.clearStopReason()
        val intent = Intent(context, NetpilotVpnService::class.java).apply {
            action = NetpilotVpnService.ACTION_START
        }
        try {
            context.startForegroundService(intent)
        } catch (_: RuntimeException) {
            VpnStateHolder.setStopped(VpnStopReason.ERROR)
        }
    }

    fun stop() {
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
            }
        }
    }
}
