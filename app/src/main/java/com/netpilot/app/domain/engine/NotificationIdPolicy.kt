package com.netpilot.app.domain.engine

/**
 * Pure notification identifier and PendingIntent request-code rules.
 *
 * PendingIntent matching ignores extras and only compares action/component/requestCode, so
 * every notification action needs a request code that is unique per notification. Using
 * `id * 2 + actionIndex` keeps the allow/deny (or unlimited) actions of adjacent
 * notification ids from colliding.
 */
object NotificationIdPolicy {

    private const val HASH_MASK = 0xFFFF

    fun newNetworkNotificationId(base: Int, networkKey: String): Int =
        base + hash(networkKey)

    fun anomalyNotificationId(base: Int, packageName: String): Int =
        base + hash(packageName)

    fun packageAlertNotificationId(base: Int, packageId: Long, thresholdPercent: Int): Int =
        base + ((packageId.hashCode() * 31 + thresholdPercent) and HASH_MASK)

    /**
     * Request code for the content intent of a notification. It reuses the notification id
     * so every notification keeps one identity for both its id and its content PendingIntent
     * (PendingIntent matching ignores extras, so two notifications sharing a request code
     * would overwrite each other's content intent).
     */
    fun contentRequestCode(notificationId: Int): Int = notificationId

    /** Request code for an action of a notification; [actionIndex] is 0 for the first action. */
    fun actionRequestCode(notificationId: Int, actionIndex: Int): Int =
        notificationId * 2 + actionIndex

    private fun hash(key: String): Int = key.hashCode() and HASH_MASK
}
