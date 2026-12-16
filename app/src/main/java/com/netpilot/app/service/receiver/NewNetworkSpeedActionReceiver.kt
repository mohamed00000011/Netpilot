package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.netpilot.app.NetpilotApp
import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the "Unlimited" action on the new-network speed notification
 * (docs/02-requirements.md SPD-08). Exported = false.
 */
class NewNetworkSpeedActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SET_UNLIMITED) return
        val networkKey = intent.getStringExtra(EXTRA_NETWORK_KEY)?.takeIf { it.isNotBlank() } ?: return
        val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME)?.takeIf { it.isNotBlank() } ?: networkKey
        val networkType = intent.getStringExtra(EXTRA_NETWORK_TYPE)
            ?.let { raw -> runCatching { NetworkType.valueOf(raw) }.getOrNull() }
            ?: return
        val app = context.applicationContext as? NetpilotApp ?: return
        val container = app.container
        container.notificationHelper.cancelNewNetworkSpeedNotification(networkKey)

        val pendingResult = goAsync()
        container.applicationScope.launch(Dispatchers.IO) {
            try {
                container.networkSpeedRuleRepository.upsertRule(
                    NetworkSpeedRule(
                        networkKey = networkKey,
                        displayName = displayName,
                        networkType = networkType,
                        speedLimitEnabled = false,
                        downloadLimitKbps = 0,
                        uploadLimitKbps = 0,
                        configuredByUser = true,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                container.networkSpeedCoordinator.onNetworkChanged(forceReevaluate = true)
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
        const val ACTION_SET_UNLIMITED = "com.netpilot.app.action.NEW_NETWORK_SET_UNLIMITED"
        const val EXTRA_NETWORK_KEY = "extra_network_key"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_NETWORK_TYPE = "extra_network_type"
    }
}
