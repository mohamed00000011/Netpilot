package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.AppUsageSummary
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UsageSnapshotRecord

interface UsageRepository {
    suspend fun upsertSnapshots(records: List<UsageSnapshotRecord>)
    suspend fun queryUsage(startMs: Long, endMs: Long, networkType: NetworkType?): List<AppUsageSummary>
    suspend fun getLastConnectedAt(packageName: String): Long?
    suspend fun setLastConnectedAt(packageName: String, timestampMs: Long, source: String)
    suspend fun clearAllUsageLogs()
}
