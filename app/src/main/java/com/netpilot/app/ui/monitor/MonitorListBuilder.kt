package com.netpilot.app.ui.monitor

import com.netpilot.app.domain.engine.ByteTotals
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
    val hasAnomaly: Boolean,
    val uid: Int = 0,
    val isCloned: Boolean = false,
    val category: AppCategory = AppCategory.OTHER,
) {
    val totalBytes: Long
        get() = ByteTotals.addSaturated(rxBytes, txBytes)
}

data class MonitorListResult(
    val items: List<MonitorEntryInput>,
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
                    rxBytes = ByteTotals.addSaturated(existing.rxBytes, input.rxBytes),
                    txBytes = ByteTotals.addSaturated(existing.txBytes, input.txBytes),
                    foregroundBytes = ByteTotals.addSaturated(existing.foregroundBytes, input.foregroundBytes),
                    backgroundBytes = ByteTotals.addSaturated(existing.backgroundBytes, input.backgroundBytes),
                    hasAnomaly = existing.hasAnomaly || input.hasAnomaly,
                    isCloned = existing.isCloned || input.isCloned,
                )
            }
        }
        val visibleInputs = merged.values.toList()
        val totalRx = visibleInputs.fold(0L) { acc, input -> ByteTotals.addSaturated(acc, input.rxBytes) }
        val totalTx = visibleInputs.fold(0L) { acc, input -> ByteTotals.addSaturated(acc, input.txBytes) }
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
        return MonitorListResult(
            items = sorted,
            totalRxBytes = totalRx,
            totalTxBytes = totalTx,
            totalBytes = ByteTotals.addSaturated(totalRx, totalTx),
        )
    }
}
