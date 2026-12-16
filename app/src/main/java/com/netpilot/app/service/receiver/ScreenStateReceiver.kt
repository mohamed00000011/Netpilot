package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Dynamic receiver for ACTION_SCREEN_ON / ACTION_SCREEN_OFF
 * (registered inside NetpilotVpnService via ForegroundAppTracker).
 */
class ScreenStateReceiver(
    private val onScreenStateChanged: (Boolean) -> Unit,
) : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_ON -> onScreenStateChanged(true)
            Intent.ACTION_SCREEN_OFF -> onScreenStateChanged(false)
        }
    }
}
