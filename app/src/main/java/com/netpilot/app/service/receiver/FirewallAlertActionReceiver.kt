package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.netpilot.app.NetpilotApp
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the interactive "Allow" / "Reject" actions of the blocked-app connection alert
 * (docs/02-requirements.md FW-06, docs/05-vpn-engine.md §6.8).
 *
 * - Allow: allows the app on the current network in firewall_rules (and whitelist) so the
 *   running VPN updates immediately, clears any cooldown, and cancels the notification.
 * - Reject: cancels the notification and mutes the same (package, network) for 30 minutes.
 */
class FirewallAlertActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_ALLOW && action != ACTION_REJECT) return
        val packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)?.takeIf { it.isNotBlank() } ?: return
        val networkType = intent.getStringExtra(EXTRA_NETWORK_TYPE)
            ?.let { raw -> runCatching { NetworkType.valueOf(raw) }.getOrNull() }
            ?: return
        val app = context.applicationContext as? NetpilotApp ?: return
        val container = app.container
        container.notificationHelper.cancelFirewallAlertNotification(packageName, networkType)
        val gate = container.blockedAttemptAlertGate
        val now = System.currentTimeMillis()

        when (action) {
            ACTION_REJECT -> {
                gate.muteAfterReject(packageName, networkType, now)
            }
            ACTION_ALLOW -> {
                gate.clear(packageName, networkType)
                val uid = intent.getIntExtra(EXTRA_UID, -1)
                val pendingResult = goAsync()
                container.applicationScope.launch(Dispatchers.IO) {
                    try {
                        val info = container.appCatalogProvider.resolvePackageInfo(packageName)
                        val repo = container.firewallRepository
                        val existing = repo.getRule(packageName)
                        val updated = if (existing != null) {
                            existing.copy(
                                allowWifi = existing.allowWifi || networkType == NetworkType.WIFI,
                                allowMobile = existing.allowMobile || networkType == NetworkType.MOBILE,
                                whitelistAllowed = true,
                                blockBackground = false,
                                updatedAt = now,
                            )
                        } else {
                            FirewallRule(
                                packageName = packageName,
                                uid = info?.uid ?: uid.coerceAtLeast(0),
                                allowWifi = true,
                                allowMobile = true,
                                blockBackground = false,
                                whitelistAllowed = true,
                                isSystemApp = info?.isSystemApp ?: false,
                                updatedAt = now,
                            )
                        }
                        repo.upsertRule(updated)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Never crash in a broadcast receiver.
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_ALLOW = "com.netpilot.app.action.FIREWALL_ALERT_ALLOW"
        const val ACTION_REJECT = "com.netpilot.app.action.FIREWALL_ALERT_REJECT"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_UID = "extra_uid"
        const val EXTRA_NETWORK_TYPE = "extra_network_type"
    }
}
