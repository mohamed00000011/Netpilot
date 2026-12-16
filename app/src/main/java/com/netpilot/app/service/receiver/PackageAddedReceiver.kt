package com.netpilot.app.service.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.netpilot.app.NetpilotApp
import com.netpilot.app.domain.model.FirewallMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the app catalog, firewall rules and user notifications in sync with package
 * installations/removals (docs/02-requirements.md FW-05, docs/07-database-privacy.md §1).
 * Package replacement updates are ignored.
 */
class PackageAddedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_PACKAGE_ADDED && action != Intent.ACTION_PACKAGE_REMOVED) return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val packageName = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        val app = context.applicationContext as? NetpilotApp ?: return
        val pendingResult = goAsync()
        app.container.applicationScope.launch(Dispatchers.IO) {
            try {
                val container = app.container
                val catalog = container.appCatalogProvider

                if (action == Intent.ACTION_PACKAGE_ADDED) {
                    val info = catalog.resolvePackageInfo(packageName) ?: return@launch
                    catalog.invalidate()
                    val existing = container.firewallRepository.getRule(packageName)
                    if (existing != null) {
                        container.firewallRepository.upsertRule(
                            existing.copy(
                                uid = info.uid,
                                isSystemApp = info.isSystemApp,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    val mode = container.settingsRepository.firewallMode.first()
                    if (mode == FirewallMode.WHITELIST) {
                        container.notificationHelper.notifyNewAppInstalled(info.label)
                    }
                } else {
                    val stillInstalled = try {
                        context.packageManager.getPackageInfo(packageName, 0)
                        true
                    } catch (_: PackageManager.NameNotFoundException) {
                        false
                    } catch (_: RuntimeException) {
                        false
                    }
                    if (!stillInstalled) {
                        catalog.invalidate()
                        container.firewallRepository.deleteRule(packageName)
                    }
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
}
