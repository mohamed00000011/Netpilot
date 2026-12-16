package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.NetworkSpeedRuleDao
import com.netpilot.app.data.local.db.entities.NetworkSpeedRuleEntity
import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.repository.NetworkSpeedRuleRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class NetworkSpeedRuleRepositoryImpl(
    private val dao: NetworkSpeedRuleDao,
) : NetworkSpeedRuleRepository {

    override fun observeRules(): Flow<List<NetworkSpeedRule>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getRules(): List<NetworkSpeedRule> =
        dao.getAll().map { it.toDomain() }

    override suspend fun getRule(networkKey: String): NetworkSpeedRule? =
        dao.getByKey(networkKey)?.toDomain()

    override suspend fun upsertRule(rule: NetworkSpeedRule) {
        dao.upsert(rule.toEntity())
    }

    override suspend fun deleteRule(networkKey: String) {
        dao.deleteByKey(networkKey)
    }

    private fun NetworkSpeedRuleEntity.toDomain(): NetworkSpeedRule = NetworkSpeedRule(
        networkKey = networkKey,
        displayName = displayName,
        networkType = runCatching { NetworkType.valueOf(networkType) }.getOrDefault(NetworkType.WIFI),
        speedLimitEnabled = speedLimitEnabled,
        downloadLimitKbps = downloadLimitKbps,
        uploadLimitKbps = uploadLimitKbps,
        configuredByUser = configuredByUser,
        updatedAt = updatedAt,
    )

    private fun NetworkSpeedRule.toEntity(): NetworkSpeedRuleEntity = NetworkSpeedRuleEntity(
        networkKey = networkKey,
        displayName = displayName,
        networkType = networkType.name,
        speedLimitEnabled = speedLimitEnabled,
        downloadLimitKbps = downloadLimitKbps,
        uploadLimitKbps = uploadLimitKbps,
        configuredByUser = configuredByUser,
        updatedAt = updatedAt,
    )
}
