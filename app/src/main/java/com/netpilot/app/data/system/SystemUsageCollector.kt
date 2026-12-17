package com.netpilot.app.data.system

import android.Manifest
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.netpilot.app.domain.engine.ByteTotals
import com.netpilot.app.domain.engine.UsageAggregator
import com.netpilot.app.domain.engine.UsageSampleReconciler
import com.netpilot.app.domain.engine.UsageSyncWindow
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord
import kotlin.math.roundToLong

/**
 * Reads real per-app usage with NetworkStatsManager.queryDetails() and aligns it to fixed
 * 2-hour buckets (docs/04-architecture.md, docs/03-android-feasibility.md).
 *
 * STATE_FOREGROUND goes to foreground bytes; every other state goes to background bytes.
 * After the detailed read, querySummary() is read for the same window and only the UIDs that
 * queryDetails() never reported are added (for example UID_TETHERING = -5 on devices that
 * omit it from the details). UIDs already present in the details are never added again, so
 * bytes cannot be counted twice.
 *
 * On Android 8-9 (API 26-28) mobile data needs a real subscriberId. When READ_PHONE_STATE
 * is granted, each active SIM is queried with its own subscriberId and stored under
 * "SUB_<subscriptionId>" so both SIMs are separated. On Android 10+ passing null returns the
 * device-wide mobile total and the window is attributed to the active SIM identifier.
 */
class SystemUsageCollector(
    private val context: Context,
    private val networkStateProvider: NetworkStateProvider,
    private val appCatalogProvider: AppCatalogProvider,
    private val bucketMs: Long = UsageAggregator.DEFAULT_BUCKET_MS,
) {

    /**
     * [failedNetworks] lists the network types whose detailed read threw, so the caller can
     * keep their sync cursor unchanged and retry the same window instead of leaving a gap.
     */
    data class CollectionResult(
        val records: List<UsageSnapshotRecord>,
        val failedNetworks: Set<NetworkType>,
    )

    private data class QueryTarget(
        val subscriberId: String?,
        val identifier: String,
    )

    @Suppress("DEPRECATION")
    fun collect(
        clearedAtMs: Long,
        lastSyncByNetwork: Map<NetworkType, Long?>,
        nowMs: Long,
    ): CollectionResult {
        if (!PermissionHelper.hasUsageAccess(context)) {
            return CollectionResult(emptyList(), NetworkType.values().toSet())
        }
        val statsManager = context.getSystemService(NetworkStatsManager::class.java)
            ?: return CollectionResult(emptyList(), NetworkType.values().toSet())
        val samples = ArrayList<UsageAggregator.RawUsageSample>()
        val failedNetworks = LinkedHashSet<NetworkType>()

        for (type in NetworkType.values()) {
            val startMs = UsageSyncWindow.computeStart(
                clearedAtMs = clearedAtMs,
                lastSyncMs = lastSyncByNetwork[type],
                nowMs = nowMs,
            )
            if (startMs >= nowMs) continue
            val legacyType = when (type) {
                NetworkType.WIFI -> ConnectivityManager.TYPE_WIFI
                NetworkType.MOBILE -> ConnectivityManager.TYPE_MOBILE
            }

            for (target in queryTargets(type)) {
                val detailsTotalsByUid = HashMap<Int, LongArray>()
                val detailsTotalsBySlice = HashMap<Long, HashMap<Int, LongArray>>()
                val stats: NetworkStats? = try {
                    statsManager.queryDetails(legacyType, target.subscriberId, startMs, nowMs)
                } catch (_: SecurityException) {
                    failedNetworks += type
                    null
                } catch (_: RuntimeException) {
                    failedNetworks += type
                    null
                }
                if (stats == null) continue

                try {
                    val bucket = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        if (!stats.getNextBucket(bucket)) break
                        if (bucket.uid == NetworkStats.Bucket.UID_ALL) continue
                        val rx = bucket.rxBytes.takeIf { it > 0L } ?: 0L
                        val tx = bucket.txBytes.takeIf { it > 0L } ?: 0L
                        if (rx == 0L && tx == 0L) continue
                        val isBg = bucket.state != NetworkStats.Bucket.STATE_FOREGROUND
                        val shares = UsageSyncWindow.prorateToBuckets(
                            bucketStartMs = bucket.startTimeStamp,
                            bucketEndMs = bucket.endTimeStamp,
                            windowStartMs = startMs,
                            windowEndMs = nowMs,
                            bucketMs = bucketMs,
                        )
                        for (share in shares) {
                            val rxShare = if (share.overlapMs >= share.totalSpanMs) {
                                rx
                            } else {
                                (rx.toDouble() * share.overlapMs.toDouble() / share.totalSpanMs.toDouble()).roundToLong()
                            }
                            val txShare = if (share.overlapMs >= share.totalSpanMs) {
                                tx
                            } else {
                                (tx.toDouble() * share.overlapMs.toDouble() / share.totalSpanMs.toDouble()).roundToLong()
                            }
                            if (rxShare <= 0L && txShare <= 0L) continue
                            val totalAcc = detailsTotalsByUid.getOrPut(bucket.uid) { LongArray(2) }
                            totalAcc[0] = ByteTotals.addSaturated(totalAcc[0], rxShare)
                            totalAcc[1] = ByteTotals.addSaturated(totalAcc[1], txShare)
                            val sliceMap = detailsTotalsBySlice.getOrPut(share.alignedBucketStart) { HashMap() }
                            val sliceAcc = sliceMap.getOrPut(bucket.uid) { LongArray(2) }
                            sliceAcc[0] = ByteTotals.addSaturated(sliceAcc[0], rxShare)
                            sliceAcc[1] = ByteTotals.addSaturated(sliceAcc[1], txShare)
                            samples += sample(
                                uid = bucket.uid,
                                networkType = type,
                                networkIdentifier = target.identifier,
                                timestampMs = share.alignedBucketStart,
                                isBackground = isBg,
                                rxBytes = rxShare,
                                txBytes = txShare,
                            )
                        }
                    }
                } catch (_: RuntimeException) {
                    // Keep what was read; the summary reconciliation below still adds the
                    // UIDs that the detailed read never reported.
                } finally {
                    closeQuietly(stats)
                }

                val summaryOk = addSummaryOnlyUids(
                    statsManager = statsManager,
                    legacyType = legacyType,
                    subscriberId = target.subscriberId,
                    networkType = type,
                    networkIdentifier = target.identifier,
                    startMs = startMs,
                    nowMs = nowMs,
                    detailsTotalsByUid = detailsTotalsByUid,
                    detailsTotalsBySlice = detailsTotalsBySlice,
                    samples = samples,
                )
                if (!summaryOk) {
                    // Keep the cursor on this window so a later sync can recover any
                    // summary-only UIDs (for example hotspot -5) without losing bytes.
                    failedNetworks += type
                }
            }
        }

        return CollectionResult(
            records = UsageAggregator.aggregate(samples, bucketMs),
            failedNetworks = failedNetworks,
        )
    }

    /**
     * On Android 8-9 mobile stats need a real subscriberId per active SIM. If the permission
     * is missing or no SIM is readable, fall back to the active network identifier.
     */
    private fun queryTargets(type: NetworkType): List<QueryTarget> {
        val current = networkStateProvider.currentIdentifier(type)
        if (type == NetworkType.MOBILE && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val perSim = legacySubscriberTargets()
            if (perSim.isNotEmpty()) return perSim
        }
        return listOf(QueryTarget(subscriberId = null, identifier = current))
    }

    @Suppress("DEPRECATION")
    private fun legacySubscriberTargets(): List<QueryTarget> {
        val granted = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return emptyList()
        return try {
            val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)
                ?: return emptyList()
            val telephonyManager = context.getSystemService(TelephonyManager::class.java)
                ?: return emptyList()
            val subscriptions = subscriptionManager.activeSubscriptionInfoList.orEmpty()
            val targets = ArrayList<QueryTarget>()
            for (info in subscriptions) {
                val subId = info.subscriptionId
                val subscriberId = try {
                    telephonyManager.createForSubscriptionId(subId).subscriberId
                } catch (_: RuntimeException) {
                    null
                }
                if (!subscriberId.isNullOrEmpty()) {
                    targets += QueryTarget(subscriberId = subscriberId, identifier = "SUB_$subId")
                }
            }
            targets
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    /**
     * Adds the UIDs that only `querySummary()` knows about. Long windows (the 7-day initial
     * sync) are read bucket by bucket so the bytes keep their real time distribution instead
     * of being crammed into a single 2-hour bucket.
     */
    @Suppress("DEPRECATION")
    private fun addSummaryOnlyUids(
        statsManager: NetworkStatsManager,
        legacyType: Int,
        subscriberId: String?,
        networkType: NetworkType,
        networkIdentifier: String,
        startMs: Long,
        nowMs: Long,
        detailsTotalsByUid: Map<Int, LongArray>,
        detailsTotalsBySlice: Map<Long, Map<Int, LongArray>>,
        samples: MutableList<UsageAggregator.RawUsageSample>,
    ): Boolean {
        val summary = readSummary(statsManager, legacyType, subscriberId, startMs, nowMs) ?: return false
        val overallDetails = detailsTotalsByUid.mapValues { (uid, bytes) ->
            UsageSampleReconciler.SummaryUsage(uid = uid, rxBytes = bytes[0], txBytes = bytes[1])
        }
        val missing = UsageSampleReconciler.reconcileDeficit(overallDetails, summary)
        if (missing.isEmpty()) return true

        val slices = UsageSyncWindow.slices(startMs, nowMs, bucketMs)
        if (slices.size <= 1) {
            for (entry in missing) {
                samples += sample(
                    uid = entry.uid,
                    networkType = networkType,
                    networkIdentifier = networkIdentifier,
                    timestampMs = startMs,
                    isBackground = false,
                    rxBytes = entry.rxBytes,
                    txBytes = entry.txBytes,
                )
            }
            return true
        }

        val sliceDeficits = ArrayList<UsageSampleReconciler.SliceDeficit>()
        for (slice in slices) {
            val sliceSummary = readSummary(statsManager, legacyType, subscriberId, slice.startMs, slice.endMs)
            if (sliceSummary == null) {
                // Do not silently skip a slice and let the cursor move past its missing
                // summary-only bytes; retry the whole window on the next sync instead.
                return false
            }
            val alignedSliceStart = UsageSyncWindow.alignBucketStart(slice.startMs, bucketMs)
            val sliceDetails = detailsTotalsBySlice[alignedSliceStart].orEmpty().mapValues { (uid, bytes) ->
                UsageSampleReconciler.SummaryUsage(uid = uid, rxBytes = bytes[0], txBytes = bytes[1])
            }
            for (entry in UsageSampleReconciler.reconcileDeficit(sliceDetails, sliceSummary)) {
                sliceDeficits += UsageSampleReconciler.SliceDeficit(
                    bucketStartMs = slice.startMs,
                    usage = entry,
                )
            }
        }
        for (slice in UsageSampleReconciler.applyDeficitBudget(missing, sliceDeficits)) {
            samples += sample(
                uid = slice.usage.uid,
                networkType = networkType,
                networkIdentifier = networkIdentifier,
                timestampMs = slice.bucketStartMs,
                isBackground = false,
                rxBytes = slice.usage.rxBytes,
                txBytes = slice.usage.txBytes,
            )
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun readSummary(
        statsManager: NetworkStatsManager,
        legacyType: Int,
        subscriberId: String?,
        startMs: Long,
        endMs: Long,
    ): List<UsageSampleReconciler.SummaryUsage>? {
        val summary = try {
            statsManager.querySummary(legacyType, subscriberId, startMs, endMs)
        } catch (_: SecurityException) {
            return null
        } catch (_: RuntimeException) {
            return null
        }
        val entries = ArrayList<UsageSampleReconciler.SummaryUsage>()
        try {
            val bucket = NetworkStats.Bucket()
            while (summary.hasNextBucket()) {
                if (!summary.getNextBucket(bucket)) break
                entries += UsageSampleReconciler.SummaryUsage(
                    uid = bucket.uid,
                    rxBytes = bucket.rxBytes.coerceAtLeast(0L),
                    txBytes = bucket.txBytes.coerceAtLeast(0L),
                )
            }
        } catch (_: RuntimeException) {
            // A partial summary must not look like a complete window: return null so the
            // network stays failed and its cursor retries the whole window.
            return null
        } finally {
            closeQuietly(summary)
        }
        return entries
    }

    private fun sample(
        uid: Int,
        networkType: NetworkType,
        networkIdentifier: String,
        timestampMs: Long,
        isBackground: Boolean,
        rxBytes: Long,
        txBytes: Long,
    ): UsageAggregator.RawUsageSample = UsageAggregator.RawUsageSample(
        uid = uid,
        packageName = appCatalogProvider.keyForUid(uid),
        networkType = networkType,
        networkIdentifier = networkIdentifier,
        timestampMs = timestampMs,
        isBackground = isBackground,
        rxBytes = rxBytes,
        txBytes = txBytes,
    )

    private fun closeQuietly(stats: NetworkStats) {
        try {
            stats.close()
        } catch (_: RuntimeException) {
            // Ignore close errors.
        }
    }
}
