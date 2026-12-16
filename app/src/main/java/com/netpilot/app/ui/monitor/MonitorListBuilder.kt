package com.netpilot.app.ui.monitor

import com.netpilot.app.domain.model.AppCategory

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
    val uid: Int = 0,
    val isCloned: Boolean = false,
    val category: AppCategory = AppCategory.OTHER,
) {
    val totalBytes: Long
        get() = if (rxBytes > Long.MAX_VALUE - txBytes) Long.MAX_VALUE else rxBytes + txBytes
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

    private const val UID_ALL_KEY = "uid:-1"

    fun build(inputs: List<MonitorEntryInput>, query: String): MonitorListResult {
        val merged = LinkedHashMap<String, MonitorEntryInput>()
        for (input in inputs) {
            if (input.key == UID_ALL_KEY) continue
            val existing = merged[input.key]
            merged[input.key] = if (existing == null) {
                input
            } else {
                existing.copy(
                    label = existing.label.ifBlank { input.label },
                    isSystemApp = existing.isSystemApp || input.isSystemApp,
                    isDeleted = existing.isDeleted || input.isDeleted,
                    rxBytes = safeAdd(existing.rxBytes, input.rxBytes),
                    txBytes = safeAdd(existing.txBytes, input.txBytes),
                    foregroundBytes = safeAdd(existing.foregroundBytes, input.foregroundBytes),
                    backgroundBytes = safeAdd(existing.backgroundBytes, input.backgroundBytes),
                    lastConnectedAt = maxOfNullable(existing.lastConnectedAt, input.lastConnectedAt),
                    hasAnomaly = existing.hasAnomaly || input.hasAnomaly,
                    isCloned = existing.isCloned || input.isCloned,
                )
            }
        }
        val visibleInputs = merged.values.toList()
        val totalRx = visibleInputs.fold(0L) { acc, input -> safeAdd(acc, input.rxBytes) }
        val totalTx = visibleInputs.fold(0L) { acc, input -> safeAdd(acc, input.txBytes) }
        val needle = query.trim()
        val filtered = if (needle.isEmpty()) {
            visibleInputs
        } else {
            visibleInputs.filter { it.label.contains(needle, ignoreCase = true) }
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
            totalBytes = safeAdd(totalRx, totalTx),
        )
    }

    private fun maxOfNullable(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    private fun safeAdd(a: Long, b: Long): Long =
        if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
}
