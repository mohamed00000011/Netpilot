package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.netpilot.app.NetpilotApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles quick actions on the Wi-Fi Drop -> Mobile Guard notification
 * (docs/02-requirements.md SPD-09). Exported = false.
 */
class WifiDropGuardActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_DISABLE_LIMIT && action != ACTION_NORMAL_MOBILE) return

        val app = context.applicationContext as? NetpilotApp ?: return
        val container = app.container
        container.notificationHelper.cancelWifiDropGuardNotification()

        val pendingResult = goAsync()
        container.applicationScope.launch(Dispatchers.IO) {
            try {
                when (action) {
                    ACTION_DISABLE_LIMIT -> container.networkSpeedCoordinator.disableGuardLimit()
                    ACTION_NORMAL_MOBILE -> container.networkSpeedCoordinator.switchToNormalMobileMode()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never crash in a broadcast receiver.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_DISABLE_LIMIT = "com.netpilot.app.action.WIFI_DROP_DISABLE_LIMIT"
        const val ACTION_NORMAL_MOBILE = "com.netpilot.app.action.WIFI_DROP_NORMAL_MOBILE"
    }
}
