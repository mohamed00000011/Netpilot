package com.netpilot.app.domain.engine

/**
 * Pure reconciliation between `NetworkStatsManager.queryDetails()` and `querySummary()`.
 *
 * Some devices return the per-app details but silently omit special UIDs such as
 * `UID_TETHERING` (`-5`), even though `querySummary()` reports their bytes for the same
 * window. This helper returns only the UIDs that the detailed read never reported, so the
 * same bytes are never counted twice (docs/03-android-feasibility.md, section Hotspot).
 */
object UsageSampleReconciler {

    /** `NetworkStats.Bucket.UID_ALL` — the device-wide aggregate, never stored per app. */
    const val UID_ALL = -1

    data class SummaryUsage(
        val uid: Int,
        val rxBytes: Long,
        val txBytes: Long,
    )

    /**
     * Merges repeated summary buckets of the same UID and drops the aggregate `UID_ALL`
     * row plus empty buckets.
     */
    fun aggregateByUid(summary: List<SummaryUsage>): List<SummaryUsage> {
        val totals = LinkedHashMap<Int, LongArray>()
        for (entry in summary) {
            if (entry.uid == UID_ALL) continue
            if (entry.rxBytes <= 0L && entry.txBytes <= 0L) continue
            val accumulated = totals.getOrPut(entry.uid) { LongArray(2) }
            accumulated[0] += entry.rxBytes.coerceAtLeast(0L)
            accumulated[1] += entry.txBytes.coerceAtLeast(0L)
        }
        return totals.map { (uid, bytes) -> SummaryUsage(uid, bytes[0], bytes[1]) }
    }

    /**
     * Returns the summary entries whose UID is absent from [detailsUids]. A UID that the
     * detailed read already reported is skipped entirely, so no byte is added twice.
     */
    fun missingUids(
        detailsUids: Set<Int>,
        summary: List<SummaryUsage>,
    ): List<SummaryUsage> = aggregateByUid(summary).filter { it.uid !in detailsUids }
}
