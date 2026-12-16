package com.netpilot.app.domain.engine

/**
 * Pure split of 2-hour snapshot buckets into the two windows used by anomaly detection
 * (docs/02-requirements.md MON-11, docs/07-database-privacy.md §1):
 * - last hour: [lastHourStartMs, nowMs)
 * - baseline:   [baselineStartMs, lastHourStartMs) — 7 days before the last hour
 *
 * Partial buckets are weighted by overlap via [BucketWindowEstimator] so a whole bucket is
 * never counted on either side of the boundary.
 */
object AnomalyBaseline {

    data class Split(
        val lastHourBytes: Map<String, Long>,
        val baselineBytes: Map<String, Long>,
    )

    fun split(
        rows: List<BucketWindowEstimator.Row>,
        lastHourStartMs: Long,
        nowMs: Long,
        baselineStartMs: Long,
        bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
    ): Split {
        if (nowMs <= lastHourStartMs || lastHourStartMs <= baselineStartMs) {
            return Split(emptyMap(), emptyMap())
        }
        val lastHour = BucketWindowEstimator.estimateWindowBytes(
            rows = rows,
            windowStartMs = lastHourStartMs,
            windowEndMs = nowMs,
            bucketMs = bucketMs,
            nowMs = nowMs,
        )
        val baseline = BucketWindowEstimator.estimateWindowBytes(
            rows = rows,
            windowStartMs = baselineStartMs,
            windowEndMs = lastHourStartMs,
            bucketMs = bucketMs,
            nowMs = nowMs,
        )
        return Split(lastHourBytes = lastHour, baselineBytes = baseline)
    }
}
