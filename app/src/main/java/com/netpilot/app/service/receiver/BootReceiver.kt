package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.netpilot.app.NetpilotApp
import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.service.vpn.NetpilotVpnService
import com.netpilot.app.service.worker.TrafficSyncWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Restores periodic usage sync and protection after boot / package update
 * (docs/03-android-feasibility.md §3, docs/04-architecture.md §3).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ALLOWED_ACTIONS) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                TrafficSyncWorker.schedule(appContext)

                val app = appContext as? NetpilotApp ?: return@launch
                val container = app.container
                val settings = container.settingsRepository
                val autoStart = settings.autoStartOnBoot.first()
                val wasActive = settings.vpnWasActive.first()
                val speedEnabled = settings.speedLimitEnabled.first()
                val firewallMode = settings.firewallMode.first()
                val firewallRules = container.firewallRepository.getRules()
                val firewallConfigured = hasActiveFirewallBlocking(firewallMode, firewallRules)
                val protectionConfigured = speedEnabled || firewallConfigured
                val permissionGranted = try {
                    VpnService.prepare(appContext) == null
                } catch (_: RuntimeException) {
                    false
                }

                val decision = BootStartupPolicy.decide(
                    BootStartupInput(
                        autoStartOnBoot = autoStart,
                        vpnWasActive = wasActive,
                        protectionConfigured = protectionConfigured,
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
                scope.cancel()
            }
        }
    }

    private fun hasActiveFirewallBlocking(
        mode: FirewallMode,
        rules: List<FirewallRule>,
    ): Boolean {
        if (mode == FirewallMode.WHITELIST) return true
        return rules.any { rule ->
            if (rule.packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES ||
                rule.uid in FirewallPolicy.DEFAULT_EXEMPT_UIDS
            ) {
                return@any false
            }
            !rule.allowWifi || !rule.allowMobile || rule.blockBackground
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

    private companion object {
        val ALLOWED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
