package com.netpilot.app.service.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.RemoteViews
import com.netpilot.app.MainActivity
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.domain.engine.WidgetSummary
import com.netpilot.app.domain.engine.WidgetSummaryFormatter
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.service.vpn.VpnController
import com.netpilot.app.service.vpn.VpnStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * Home Screen Widget showing live VPN state, today's total usage, and active package summary
 * (docs/02-requirements.md WID-01).
 */
class NetpilotWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val summary = loadSummary(appContext)
                val views = buildRemoteViews(appContext, summary)
                for (widgetId in appWidgetIds) {
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never crash a widget update broadcast.
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE_VPN) {
            val isRunning = VpnStateHolder.state.value.running
            if (isRunning) {
                VpnController.stop(context)
            } else {
                val prepareIntent = try {
                    VpnService.prepare(context)
                } catch (_: RuntimeException) {
                    Intent(context, MainActivity::class.java)
                }
                if (prepareIntent == null) {
                    VpnController.start(context)
                } else {
                    val launchIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    context.startActivity(launchIntent)
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    private suspend fun loadSummary(context: Context): WidgetSummary {
        val vpnRunning = VpnStateHolder.state.value.running
        val app = context.applicationContext as? NetpilotApp
        val now = System.currentTimeMillis()
        if (app == null) {
            return WidgetSummaryFormatter.format(
                vpnRunning = vpnRunning,
                todayTotalBytes = 0L,
                displayUnit = DisplayUnit.AUTO,
                activePackages = emptyList(),
                nowMs = now,
            )
        }
        val container = app.container
        val zone = ZoneId.systemDefault()
        val startOfDayMs = Instant.ofEpochMilli(now)
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()

        val displayUnit = try {
            container.settingsRepository.displayUnit.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DisplayUnit.AUTO
        }
        val todayTotalBytes = try {
            container.usageRepository.queryUsage(startOfDayMs, now + 1L, null)
                .filter { it.packageName != "uid:-1" }
                .sumOf { it.rxBytes + it.txBytes }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            0L
        }
        val activePackages = try {
            container.packageRepository.getActivePackages()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

        return WidgetSummaryFormatter.format(
            vpnRunning = vpnRunning,
            todayTotalBytes = todayTotalBytes,
            displayUnit = displayUnit,
            activePackages = activePackages,
            nowMs = now,
            zoneId = zone,
        )
    }

    private fun buildRemoteViews(context: Context, summary: WidgetSummary): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_netpilot)
        views.setTextViewText(
            R.id.widget_vpn_status,
            context.getString(
                if (summary.vpnRunning) R.string.dashboard_vpn_running else R.string.dashboard_vpn_stopped,
            ),
        )
        views.setImageViewResource(
            R.id.widget_status_dot,
            if (summary.vpnRunning) R.drawable.widget_status_dot_on else R.drawable.widget_status_dot_off,
        )
        views.setTextViewText(
            R.id.widget_toggle_btn,
            context.getString(
                if (summary.vpnRunning) R.string.widget_action_stop else R.string.widget_action_start,
            ),
        )
        views.setInt(
            R.id.widget_toggle_btn,
            "setBackgroundResource",
            if (summary.vpnRunning) R.drawable.widget_toggle_btn_stop else R.drawable.widget_toggle_btn_start,
        )
        views.setTextViewText(R.id.widget_today_usage, summary.todayUsageFormatted)
        views.setTextViewText(R.id.widget_package_summary, summary.packageSummaryText)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, openAppPending)

        val toggleIntent = Intent(context, NetpilotWidgetProvider::class.java).apply {
            action = ACTION_TOGGLE_VPN
        }
        val togglePending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_TOGGLE_VPN,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_toggle_btn, togglePending)

        return views
    }

    companion object {
        const val ACTION_TOGGLE_VPN = "com.netpilot.app.widget.ACTION_TOGGLE_VPN"
        private const val REQUEST_CODE_OPEN_APP = 3201
        private const val REQUEST_CODE_TOGGLE_VPN = 3202

        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext) ?: return
            val component = ComponentName(appContext, NetpilotWidgetProvider::class.java)
            val ids = try {
                manager.getAppWidgetIds(component)
            } catch (_: RuntimeException) {
                return
            }
            if (ids.isEmpty()) return
            val intent = Intent(appContext, NetpilotWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            appContext.sendBroadcast(intent)
        }
    }
}
