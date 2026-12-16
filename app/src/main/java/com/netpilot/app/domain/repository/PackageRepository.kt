package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.DataPackage
import kotlinx.coroutines.flow.Flow

interface PackageRepository {
    fun observePackages(): Flow<List<DataPackage>>
    suspend fun getPackages(): List<DataPackage>
    suspend fun getActivePackages(): List<DataPackage>
    suspend fun upsertPackage(pkg: DataPackage): Long
    suspend fun deletePackage(id: Long)
    suspend fun getAlertedThresholds(packageId: Long, cycleKey: String): List<Int>
    suspend fun insertAlertLog(
        packageId: Long,
        cycleKey: String,
        thresholdPercent: Int,
        triggeredAt: Long,
    )
}
