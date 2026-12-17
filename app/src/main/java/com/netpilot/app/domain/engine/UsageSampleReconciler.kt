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

    data class SliceDeficit(
        val bucketStartMs: Long,
        val usage: SummaryUsage,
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
            accumulated[0] = ByteTotals.addSaturated(accumulated[0], entry.rxBytes)
            accumulated[1] = ByteTotals.addSaturated(accumulated[1], entry.txBytes)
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

    /**
     * Reconciles per-UID totals from `queryDetails()` against `querySummary()`.
     *
     * In addition to completely absent UIDs (such as `UID_TETHERING = -5`), some devices report
     * only part of a special UID's traffic in `queryDetails()` while `querySummary()` contains
     * the full total. Whenever `summary > details` for a UID, only the positive deficit
     * `(summary - details)` is emitted so no bytes are lost or double-counted.
     */
    fun reconcileDeficit(
        detailsTotalsByUid: Map<Int, SummaryUsage>,
        summary: List<SummaryUsage>,
    ): List<SummaryUsage> {
        val result = ArrayList<SummaryUsage>()
        for (entry in aggregateByUid(summary)) {
            val reported = detailsTotalsByUid[entry.uid]
            val deficitRx = (entry.rxBytes - (reported?.rxBytes ?: 0L)).coerceAtLeast(0L)
            val deficitTx = (entry.txBytes - (reported?.txBytes ?: 0L)).coerceAtLeast(0L)
            if (deficitRx > 0L || deficitTx > 0L) {
                result += SummaryUsage(uid = entry.uid, rxBytes = deficitRx, txBytes = deficitTx)
            }
        }
        return result
    }

    /**
     * Caps the sum of per-slice deficits by the overall deficit of each UID and direction.
     * Without this cap, a slice where details exceed summary (for example rounding across bucket
     * boundaries) can make the positive deficits of other slices add up to more than the
     * real overall deficit `(summary - details)`.
     */
    fun applyDeficitBudget(
        overallDeficits: List<SummaryUsage>,
        sliceDeficits: List<SliceDeficit>,
    ): List<SliceDeficit> {
        val remaining = HashMap<Int, LongArray>()
        for (entry in aggregateByUid(overallDeficits)) {
            remaining[entry.uid] = longArrayOf(entry.rxBytes, entry.txBytes)
        }
        val result = ArrayList<SliceDeficit>()
        for (slice in sliceDeficits) {
            val budget = remaining[slice.usage.uid] ?: continue
            val rx = minOf(slice.usage.rxBytes.coerceAtLeast(0L), budget[0])
            val tx = minOf(slice.usage.txBytes.coerceAtLeast(0L), budget[1])
            if (rx <= 0L && tx <= 0L) continue
            budget[0] -= rx
            budget[1] -= tx
            result += SliceDeficit(
                bucketStartMs = slice.bucketStartMs,
                usage = SummaryUsage(uid = slice.usage.uid, rxBytes = rx, txBytes = tx),
            )
        }
        return result
    }
}
