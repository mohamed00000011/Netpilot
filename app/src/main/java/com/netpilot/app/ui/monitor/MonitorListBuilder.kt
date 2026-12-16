package com.netpilot.app.ui.monitor

/**
 * Pure Kotlin filtering, sorting and progress calculation for the Monitor list.
 * Used by MonitorViewModel and unit tested on the JVM.
 */
data class MonitorEntryInput(
    val key: String,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
    val lastConnectedAt: Long?,
    val hasAnomaly: Boolean,
) {
    val totalBytes: Long
        get() = rxBytes + txBytes
}

data class MonitorListItem(
    val input: MonitorEntryInput,
    val progress: Float,
)

data class MonitorListResult(
    val items: List<MonitorListItem>,
    val totalRxBytes: Long,
    val totalTxBytes: Long,
    val totalBytes: Long,
)

object MonitorListBuilder {

    fun build(inputs: List<MonitorEntryInput>, query: String): MonitorListResult {
        val totalRx = inputs.sumOf { it.rxBytes }
        val totalTx = inputs.sumOf { it.txBytes }
        val needle = query.trim()
        val filtered = if (needle.isEmpty()) {
            inputs
        } else {
            inputs.filter { it.label.contains(needle, ignoreCase = true) }
        }
        val sorted = filtered.sortedWith(
            compareByDescending<MonitorEntryInput> { it.totalBytes }
                .thenBy { it.label.lowercase() },
        )
        val maxTotal = sorted.maxOfOrNull { it.totalBytes } ?: 0L
        val items = sorted.map { entry ->
            val progress = if (maxTotal > 0L) entry.totalBytes.toFloat() / maxTotal.toFloat() else 0f
            MonitorListItem(input = entry, progress = progress)
        }
        return MonitorListResult(
            items = items,
            totalRxBytes = totalRx,
            totalTxBytes = totalTx,
            totalBytes = totalRx + totalTx,
        )
    }
}
