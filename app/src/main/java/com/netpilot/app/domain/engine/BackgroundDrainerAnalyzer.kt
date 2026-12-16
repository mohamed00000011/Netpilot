package com.netpilot.app.domain.engine

/**
 * Pure Kotlin analyzer for background data drainers ("سارقي الخلفية")
 * (docs/02-requirements.md MON-12).
 */
data class BackgroundDrainerInput(
    val packageName: String,
    val uid: Int,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
) {
    val totalBytes: Long
        get() = if (rxBytes > Long.MAX_VALUE - txBytes) Long.MAX_VALUE else rxBytes + txBytes
}

data class BackgroundDrainerItem(
    val packageName: String,
    val uid: Int,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val backgroundBytes: Long,
    val totalBytes: Long,
    val backgroundPercent: Double,
    val blockableInFirewall: Boolean,
)

object BackgroundDrainerAnalyzer {

    const val DEFAULT_MIN_BACKGROUND_BYTES = 1L * 1024L * 1024L // 1 MB
    private const val UID_ALL_KEY = "uid:-1"

    fun analyze(
        inputs: List<BackgroundDrainerInput>,
        minBackgroundBytes: Long = DEFAULT_MIN_BACKGROUND_BYTES,
    ): List<BackgroundDrainerItem> {
        val threshold = minBackgroundBytes.coerceAtLeast(0L)
        return inputs
            .asSequence()
            .filter { it.packageName != UID_ALL_KEY }
            .filter { it.backgroundBytes >= threshold && it.backgroundBytes > 0L }
            .map { input ->
                val fg = input.foregroundBytes.coerceAtLeast(0L)
                val bg = input.backgroundBytes.coerceAtLeast(0L)
                val rx = input.rxBytes.coerceAtLeast(0L)
                val tx = input.txBytes.coerceAtLeast(0L)
                val rxTx = if (rx > Long.MAX_VALUE - tx) Long.MAX_VALUE else rx + tx
                val fgBg = if (fg > Long.MAX_VALUE - bg) Long.MAX_VALUE else fg + bg
                val total = maxOf(rxTx, fgBg)
                val percent = if (total > 0L) {
                    (bg.toDouble() / total.toDouble() * 100.0).coerceIn(0.0, 100.0)
                } else {
                    0.0
                }
                val blockable = !input.isDeleted &&
                    !input.packageName.startsWith("uid:") &&
                    input.uid !in FirewallPolicy.DEFAULT_EXEMPT_UIDS &&
                    input.packageName != FirewallPolicy.SELF_PACKAGE_NAME &&
                    input.packageName !in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES
                BackgroundDrainerItem(
                    packageName = input.packageName,
                    uid = input.uid,
                    label = input.label,
                    isSystemApp = input.isSystemApp,
                    isDeleted = input.isDeleted,
                    backgroundBytes = bg,
                    totalBytes = total,
                    backgroundPercent = percent,
                    blockableInFirewall = blockable,
                )
            }
            .sortedWith(
                compareByDescending<BackgroundDrainerItem> { it.backgroundBytes }
                    .thenByDescending { it.backgroundPercent }
                    .thenBy { it.label.lowercase() },
            )
            .toList()
    }
}
