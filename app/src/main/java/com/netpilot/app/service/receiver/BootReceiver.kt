package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.netpilot.app.NetpilotApp
import com.netpilot.app.service.vpn.NetpilotVpnService
import com.netpilot.app.service.worker.TrafficSyncWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Restores periodic usage sync and protection after boot / package update
 * (docs/03-android-feasibility.md §3, docs/04-architecture.md §3).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Before the first unlock the credential-encrypted DataStore is unavailable;
        // BOOT_COMPLETED will be delivered after unlock and run the real restore.
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                TrafficSyncWorker.schedule(appContext)

                val app = appContext as? NetpilotApp ?: return@launch
                val container = app.container
                val settings = container.settingsRepository
                val autoStart = settings.autoStartOnBoot.first()
                val wasActive = settings.vpnWasActive.first()
                val speedEnabled = settings.speedLimitEnabled.first()
                val permissionGranted = try {
                    VpnService.prepare(appContext) == null
                } catch (_: RuntimeException) {
                    false
                }

                val decision = BootStartupPolicy.decide(
                    BootStartupInput(
                        autoStartOnBoot = autoStart,
                        vpnWasActive = wasActive,
                        protectionConfigured = speedEnabled,
                        vpnPermissionGranted = permissionGranted,
                    ),
                )
                when {
                    decision.startVpn -> {
                        // System may reject background FGS starts (Android 12+);
                        // fall back to one-tap notification instead of crashing.
                        if (!startVpnService(appContext)) {
                            container.notificationHelper.notifyVpnRestoreNeeded()
                        }
                    }
                    decision.notifyManualStart -> container.notificationHelper.notifyVpnRestoreNeeded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Boot handling must never crash the process.
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun startVpnService(context: Context): Boolean {
        return try {
            val intent = Intent(context, NetpilotVpnService::class.java).apply {
                action = NetpilotVpnService.ACTION_START
            }
            context.startForegroundService(intent)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
