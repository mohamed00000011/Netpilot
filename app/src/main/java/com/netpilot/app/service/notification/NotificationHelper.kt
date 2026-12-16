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
import com.netpilot.app.domain.model.AnomalyEvent
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.service.receiver.FirewallAlertActionReceiver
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
        val pendingIntent = PendingIntent.getActivity(
            context,
            event.packageName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("استهلاك غير معتاد")
            .setContentText("$appLabel استهلك ${ByteFormatters.formatBytes(event.windowBytes, displayUnit)} في آخر ساعة.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_ANOMALY + (event.packageName.hashCode() and ID_HASH_MASK), notification)
        return true
    }

    fun buildVpnStatusNotification(contentText: String): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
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
            1,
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
        val pendingIntent = PendingIntent.getActivity(
            context,
            3,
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
            NOTIFICATION_ID_PACKAGE_ALERT + (((packageId.hashCode() * 31) + thresholdPercent) and ID_HASH_MASK),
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
            4,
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

    fun notifyNewAppInstalled(appLabel: String) {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            2,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_new_app_title))
            .setContentText(context.getString(R.string.notification_new_app_body, appLabel))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_NEW_APP + (appLabel.hashCode() and ID_HASH_MASK), notification)
    }

    /**
     * Interactive alert shown when a real app tries to connect while blocked by the
     * firewall (docs/02-requirements.md FW-06, v1.0.10).
     */
    fun notifyBlockedAppAttempt(uid: Int, packageName: String, networkType: NetworkType): Boolean {
        if (!canPostNotifications()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val appLabel = resolveAppLabel(packageName)
        val networkLabel = context.getString(
            when (networkType) {
                NetworkType.WIFI -> R.string.notification_blocked_network_wifi
                NetworkType.MOBILE -> R.string.notification_blocked_network_mobile
            },
        )
        val body = context.getString(R.string.notification_blocked_attempt_body, appLabel, networkLabel)
        val notificationId = blockedAttemptNotificationId(packageName, networkType)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val allowIntent = Intent(context, FirewallAlertActionReceiver::class.java).apply {
            action = FirewallAlertActionReceiver.ACTION_ALLOW
            putExtra(FirewallAlertActionReceiver.EXTRA_PACKAGE_NAME, packageName)
            putExtra(FirewallAlertActionReceiver.EXTRA_UID, uid)
            putExtra(FirewallAlertActionReceiver.EXTRA_NETWORK_TYPE, networkType.name)
        }
        val allowPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId,
            allowIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val rejectIntent = Intent(context, FirewallAlertActionReceiver::class.java).apply {
            action = FirewallAlertActionReceiver.ACTION_REJECT
            putExtra(FirewallAlertActionReceiver.EXTRA_PACKAGE_NAME, packageName)
            putExtra(FirewallAlertActionReceiver.EXTRA_UID, uid)
            putExtra(FirewallAlertActionReceiver.EXTRA_NETWORK_TYPE, networkType.name)
        }
        val rejectPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 1,
            rejectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val actionIcon = Icon.createWithResource(context, R.drawable.ic_notification)
        val allowAction = Notification.Action.Builder(
            actionIcon,
            context.getString(R.string.notification_blocked_allow),
            allowPendingIntent,
        ).build()
        val rejectAction = Notification.Action.Builder(
            actionIcon,
            context.getString(R.string.notification_blocked_reject),
            rejectPendingIntent,
        ).build()
        val notification = Notification.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_blocked_attempt_title))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .addAction(allowAction)
            .addAction(rejectAction)
            .setAutoCancel(true)
            .build()
        manager.notify(notificationId, notification)
        return true
    }

    fun cancelFirewallAlertNotification(packageName: String, networkType: NetworkType) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(blockedAttemptNotificationId(packageName, networkType))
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
            notificationId,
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
            notificationId + 1,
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
            NOTIFICATION_ID_WIFI_DROP_GUARD,
            openSpeedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disableIntent = Intent(context, WifiDropGuardActionReceiver::class.java).apply {
            action = WifiDropGuardActionReceiver.ACTION_DISABLE_LIMIT
        }
        val disablePending = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID_WIFI_DROP_GUARD + 1,
            disableIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val normalIntent = Intent(context, WifiDropGuardActionReceiver::class.java).apply {
            action = WifiDropGuardActionReceiver.ACTION_NORMAL_MOBILE
        }
        val normalPending = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID_WIFI_DROP_GUARD + 2,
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

    private fun newNetworkNotificationId(networkKey: String): Int =
        NOTIFICATION_ID_NEW_NETWORK + (networkKey.hashCode() and ID_HASH_MASK)

    private fun resolveAppLabel(packageName: String): String = try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString().ifBlank { packageName }
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    } catch (_: RuntimeException) {
        packageName
    }

    private fun blockedAttemptNotificationId(packageName: String, networkType: NetworkType): Int {
        val key = "$packageName|${networkType.name}"
        return NOTIFICATION_ID_FIREWALL_ALERT + (key.hashCode() and ID_HASH_MASK)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled()
    }

    companion object {
        const val CHANNEL_VPN_STATUS = "vpn_status"
        const val CHANNEL_ALERTS = "alerts"
        const val NOTIFICATION_ID_VPN_STATUS = 1_001
        private const val NOTIFICATION_ID_VPN_REVOKED = 1_002
        private const val NOTIFICATION_ID_VPN_RESTORE = 1_003
        private const val NOTIFICATION_ID_WIFI_DROP_GUARD = 1_004
        private const val ID_HASH_MASK = 0xFFFF
        private const val NOTIFICATION_ID_NEW_APP = 100_000
        private const val NOTIFICATION_ID_ANOMALY = 200_000
        private const val NOTIFICATION_ID_PACKAGE_ALERT = 300_000
        private const val NOTIFICATION_ID_FIREWALL_ALERT = 400_000
        private const val NOTIFICATION_ID_NEW_NETWORK = 500_000
    }
}
