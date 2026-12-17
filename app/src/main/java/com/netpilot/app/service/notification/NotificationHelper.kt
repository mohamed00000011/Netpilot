package com.netpilot.app.service.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import com.netpilot.app.MainActivity
import com.netpilot.app.R
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.engine.NotificationIdPolicy
import com.netpilot.app.domain.model.AnomalyEvent
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.service.receiver.NewNetworkSpeedActionReceiver
import com.netpilot.app.service.receiver.WifiDropGuardActionReceiver
import com.netpilot.app.ui.navigation.Routes

/**
 * Local notification channels and alerts (docs/04-architecture.md, docs/06-ui-screens.md).
 */
class NotificationHelper(private val context: Context) {

    init {
        createChannels()
    }

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val vpnChannel = NotificationChannel(
            CHANNEL_VPN_STATUS,
            "حالة الحماية",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "إشعار صامت أثناء تشغيل الحماية أو تحديد السرعة"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "تنبيهات الاستهلاك",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "تنبيهات الباقات واستهلاك الإنترنت غير المعتاد"
        }
        manager.createNotificationChannel(vpnChannel)
        manager.createNotificationChannel(alertsChannel)
    }

    fun notifyAnomaly(
        appLabel: String,
        event: AnomalyEvent,
        displayUnit: DisplayUnit = DisplayUnit.AUTO,
    ): Boolean {
        if (!canPostNotifications()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notificationId =
            NotificationIdPolicy.anomalyNotificationId(NOTIFICATION_ID_ANOMALY, event.packageName)
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(notificationId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_anomaly_title))
            .setContentText(
                context.getString(
                    R.string.notification_anomaly_body,
                    appLabel,
                    ByteFormatters.formatBytes(event.windowBytes, displayUnit),
                ),
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    fun buildVpnStatusNotification(contentText: String): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(NOTIFICATION_ID_VPN_STATUS),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(context, CHANNEL_VPN_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    /** Updates the ongoing status notification in place (live speed text, docs/05 §6.5). */
    fun postVpnStatusNotification(contentText: String) {
        try {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_ID_VPN_STATUS, buildVpnStatusNotification(contentText))
        } catch (_: RuntimeException) {
            // An update failure must never affect the running VPN.
        }
    }

    fun cancelVpnStatusNotification() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(NOTIFICATION_ID_VPN_STATUS)
    }

    fun notifyVpnStoppedRevoked() {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(NOTIFICATION_ID_VPN_REVOKED),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_vpn_stopped_title))
            .setContentText(context.getString(R.string.firewall_stopped_revoked))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_VPN_REVOKED, notification)
    }

    fun notifyPackageAlert(
        packageId: Long,
        packageName: String,
        thresholdPercent: Int,
        usedBytes: Long,
        limitBytes: Long,
        displayUnit: DisplayUnit = DisplayUnit.AUTO,
    ) {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notificationId = NotificationIdPolicy.packageAlertNotificationId(
            NOTIFICATION_ID_PACKAGE_ALERT,
            packageId,
            thresholdPercent,
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(notificationId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val usedText = ByteFormatters.formatBytes(usedBytes, displayUnit)
        val limitText = ByteFormatters.formatBytes(limitBytes, displayUnit)
        val body = if (thresholdPercent >= 100) {
            context.getString(R.string.notification_package_alert_full, packageName, usedText, limitText)
        } else {
            context.getString(
                R.string.notification_package_alert_body,
                packageName,
                thresholdPercent,
                usedText,
                limitText,
            )
        }
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_package_alert_title))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(
            notificationId,
            notification,
        )
    }

    /** Shown when the system refuses to start the VPN from the background after boot. */
    fun notifyVpnRestoreNeeded() {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(NOTIFICATION_ID_VPN_RESTORE),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_vpn_restore_title))
            .setContentText(context.getString(R.string.notification_vpn_restore_body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_VPN_RESTORE, notification)
    }

    fun notifyNewNetworkSpeed(
        networkKey: String,
        displayName: String,
        networkType: NetworkType,
    ): Boolean {
        if (!canPostNotifications()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val notificationId = newNetworkNotificationId(networkKey)

        val openSpeedIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.SPEED)
        }
        val contentPending = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(notificationId),
            openSpeedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val unlimitedIntent = Intent(context, NewNetworkSpeedActionReceiver::class.java).apply {
            action = NewNetworkSpeedActionReceiver.ACTION_SET_UNLIMITED
            putExtra(NewNetworkSpeedActionReceiver.EXTRA_NETWORK_KEY, networkKey)
            putExtra(NewNetworkSpeedActionReceiver.EXTRA_DISPLAY_NAME, displayName)
            putExtra(NewNetworkSpeedActionReceiver.EXTRA_NETWORK_TYPE, networkType.name)
        }
        val unlimitedPending = PendingIntent.getBroadcast(
            context,
            NotificationIdPolicy.actionRequestCode(notificationId, 0),
            unlimitedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val body = context.getString(R.string.notification_new_network_body, displayName)
        val setSpeedAction = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_notification),
            context.getString(R.string.notification_new_network_action_set),
            contentPending,
        ).build()
        val unlimitedAction = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_notification),
            context.getString(R.string.notification_new_network_action_unlimited),
            unlimitedPending,
        ).build()

        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_new_network_title))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(contentPending)
            .addAction(setSpeedAction)
            .addAction(unlimitedAction)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    fun cancelNewNetworkSpeedNotification(networkKey: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(newNetworkNotificationId(networkKey))
    }

    fun notifyWifiDropGuard() {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val openSpeedIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.SPEED)
        }
        val contentPending = PendingIntent.getActivity(
            context,
            NotificationIdPolicy.contentRequestCode(NOTIFICATION_ID_WIFI_DROP_GUARD),
            openSpeedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disableIntent = Intent(context, WifiDropGuardActionReceiver::class.java).apply {
            action = WifiDropGuardActionReceiver.ACTION_DISABLE_LIMIT
        }
        val disablePending = PendingIntent.getBroadcast(
            context,
            NotificationIdPolicy.actionRequestCode(NOTIFICATION_ID_WIFI_DROP_GUARD, 0),
            disableIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val normalIntent = Intent(context, WifiDropGuardActionReceiver::class.java).apply {
            action = WifiDropGuardActionReceiver.ACTION_NORMAL_MOBILE
        }
        val normalPending = PendingIntent.getBroadcast(
            context,
            NotificationIdPolicy.actionRequestCode(NOTIFICATION_ID_WIFI_DROP_GUARD, 1),
            normalIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val actionIcon = Icon.createWithResource(context, R.drawable.ic_notification)
        val disableAction = Notification.Action.Builder(
            actionIcon,
            context.getString(R.string.notification_wifi_drop_action_disable),
            disablePending,
        ).build()
        val normalAction = Notification.Action.Builder(
            actionIcon,
            context.getString(R.string.notification_wifi_drop_action_normal),
            normalPending,
        ).build()

        val body = context.getString(R.string.notification_wifi_drop_body)
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_wifi_drop_title))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(contentPending)
            .addAction(disableAction)
            .addAction(normalAction)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_WIFI_DROP_GUARD, notification)
    }

    fun cancelWifiDropGuardNotification() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(NOTIFICATION_ID_WIFI_DROP_GUARD)
    }

    /**
     * Removes notifications left by app versions that still had the interactive
     * blocked-app alert: its action receiver no longer exists, so its buttons would be dead.
     */
    fun cancelLegacyFirewallAlerts() {
        try {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.activeNotifications
                .filter { it.id in LEGACY_FIREWALL_ALERT_IDS }
                .forEach { manager.cancel(it.id) }
        } catch (_: RuntimeException) {
            // Startup cleanup must never crash the app; the stale notification can wait.
        }
    }

    private fun newNetworkNotificationId(networkKey: String): Int =
        NotificationIdPolicy.newNetworkNotificationId(NOTIFICATION_ID_NEW_NETWORK, networkKey)

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        // A disabled channel drops notify() silently, so callers would wrongly believe
        // the alert was shown (and stop retrying / record it as delivered).
        val alertsChannel = manager.getNotificationChannel(CHANNEL_ALERTS) ?: return true
        return alertsChannel.importance != NotificationManager.IMPORTANCE_NONE
    }

    companion object {
        const val CHANNEL_VPN_STATUS = "vpn_status"
        const val CHANNEL_ALERTS = "alerts"
        const val NOTIFICATION_ID_VPN_STATUS = 1_001
        private const val NOTIFICATION_ID_VPN_REVOKED = 1_002
        private const val NOTIFICATION_ID_VPN_RESTORE = 1_003
        private const val NOTIFICATION_ID_WIFI_DROP_GUARD = 1_004
        private const val NOTIFICATION_ID_ANOMALY = 200_000
        private const val NOTIFICATION_ID_PACKAGE_ALERT = 300_000
        private const val NOTIFICATION_ID_NEW_NETWORK = 500_000

        // Old base 400_000 plus a 16-bit hash, kept only to clean up after an update.
        private val LEGACY_FIREWALL_ALERT_IDS = 400_000..465_535
    }
}
