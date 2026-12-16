package com.netpilot.app.service.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.netpilot.app.MainActivity
import com.netpilot.app.R
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.model.AnomalyEvent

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
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "إشعار دائم أثناء تشغيل الحماية أو تحديد السرعة"
            setShowBadge(false)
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

    fun notifyAnomaly(appLabel: String, event: AnomalyEvent) {
        if (!canPostNotifications()) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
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
            .setContentText("$appLabel استهلك ${ByteFormatters.formatBytes(event.windowBytes)} في آخر ساعة.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID_ANOMALY + event.packageName.hashCode(), notification)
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
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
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
        val usedText = ByteFormatters.formatBytes(usedBytes)
        val limitText = ByteFormatters.formatBytes(limitBytes)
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
        manager.notify(NOTIFICATION_ID_PACKAGE_ALERT + (packageId.hashCode() * 31) + thresholdPercent, notification)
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
        manager.notify(NOTIFICATION_ID_NEW_APP + appLabel.hashCode(), notification)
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
        private const val NOTIFICATION_ID_NEW_APP = 1_100
        private const val NOTIFICATION_ID_ANOMALY = 20_000
        private const val NOTIFICATION_ID_PACKAGE_ALERT = 40_000
    }
}
