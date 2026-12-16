package com.netpilot.app.data.system

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import com.netpilot.app.domain.engine.UsageAggregator
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord

/**
 * Reads real per-app usage with NetworkStatsManager.queryDetails() and aligns it to fixed
 * 2-hour buckets (docs/04-architecture.md, docs/03-android-feasibility.md).
 *
 * STATE_FOREGROUND goes to foreground bytes; STATE_DEFAULT goes to background bytes.
 */
class SystemUsageCollector(
    private val context: Context,
    private val networkStateProvider: NetworkStateProvider,
    private val appCatalogProvider: AppCatalogProvider,
    private val bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
) {

    @Suppress("DEPRECATION")
    fun collect(
        clearedAtMs: Long,
        lastSyncByNetwork: Map<NetworkType, Long?>,
        nowMs: Long,
    ): List<UsageSnapshotRecord> {
        val statsManager = context.getSystemService(NetworkStatsManager::class.java)
            ?: return emptyList()
        val samples = ArrayList<UsageAggregator.RawUsageSample>()

        for (type in NetworkType.values()) {
            val startMs = computeStart(clearedAtMs, lastSyncByNetwork[type], nowMs)
            if (startMs >= nowMs) continue
            val legacyType = when (type) {
                NetworkType.WIFI -> ConnectivityManager.TYPE_WIFI
                NetworkType.MOBILE -> ConnectivityManager.TYPE_MOBILE
            }
            val identifier = networkStateProvider.currentIdentifier(type)
            val stats: NetworkStats = try {
                statsManager.queryDetails(legacyType, null, startMs, nowMs)
            } catch (_: SecurityException) {
                continue
            } catch (_: RuntimeException) {
                continue
            }

            try {
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    if (!stats.getNextBucket(bucket)) break
                    val rx = bucket.rxBytes.takeIf { it > 0L } ?: 0L
                    val tx = bucket.txBytes.takeIf { it > 0L } ?: 0L
                    if (rx == 0L && tx == 0L) continue
                    val timestamp = if (bucket.startTimeStamp > 0L) bucket.startTimeStamp else startMs
                    val isBackground = bucket.state != NetworkStats.Bucket.STATE_FOREGROUND
                    samples += UsageAggregator.RawUsageSample(
                        uid = bucket.uid,
                        packageName = appCatalogProvider.keyForUid(bucket.uid),
                        networkType = type,
                        networkIdentifier = identifier,
                        timestampMs = timestamp,
                        isBackground = isBackground,
                        rxBytes = rx,
                        txBytes = tx,
                    )
                }
            } catch (_: RuntimeException) {
                // Skip a failed network type; other types still sync.
            } finally {
                try {
                    stats.close()
                } catch (_: RuntimeException) {
                    // Ignore close errors.
                }
            }
        }

        return UsageAggregator.aggregate(samples, bucketMs)
    }

    private fun computeStart(clearedAtMs: Long, lastSyncMs: Long?, nowMs: Long): Long {
        val lookbackStart = nowMs - LOOKBACK_MS
        val base = maxOf(clearedAtMs, lookbackStart)
        return if (lastSyncMs != null && lastSyncMs > 0L && lastSyncMs <= nowMs) {
            maxOf(base, lastSyncMs - OVERLAP_MS)
        } else {
            base
        }
    }

    companion object {
        const val LOOKBACK_MS = 24L * 60 * 60 * 1000
        const val OVERLAP_MS = 5L * 60 * 1000
    }
}
