package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.DataPackageDao
import com.netpilot.app.data.local.db.dao.PackageAlertLogDao
import com.netpilot.app.data.local.db.entities.PackageAlertLogEntity
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.repository.PackageRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-backed implementation of [PackageRepository] (docs/07-database-privacy.md §1).
 */
class PackageRepositoryImpl(
    private val packageDao: DataPackageDao,
    private val alertLogDao: PackageAlertLogDao,
) : PackageRepository {

    override fun observePackages(): Flow<List<DataPackage>> =
        packageDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getPackages(): List<DataPackage> =
        packageDao.getAll().map { it.toDomain() }

    override suspend fun getActivePackages(): List<DataPackage> =
        packageDao.getActive().map { it.toDomain() }

    override suspend fun upsertPackage(pkg: DataPackage): Long =
        packageDao.upsert(pkg.toEntity())

    override suspend fun deletePackage(id: Long) {
        packageDao.deleteById(id)
    }

    override suspend fun getAlertedThresholds(packageId: Long, cycleKey: String): List<Int> =
        alertLogDao.getAlertedThresholds(packageId, cycleKey)

    override suspend fun insertAlertLog(
        packageId: Long,
        cycleKey: String,
        thresholdPercent: Int,
        triggeredAt: Long,
    ) {
        alertLogDao.insert(
            PackageAlertLogEntity(
                packageId = packageId,
                cycleKey = cycleKey,
                thresholdPercent = thresholdPercent,
                triggeredAt = triggeredAt,
            ),
        )
    }
}
