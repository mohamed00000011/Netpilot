package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.NetworkSpeedRule
import kotlinx.coroutines.flow.Flow

interface NetworkSpeedRuleRepository {
    fun observeRules(): Flow<List<NetworkSpeedRule>>
    suspend fun getRules(): List<NetworkSpeedRule>
    suspend fun getRule(networkKey: String): NetworkSpeedRule?
    suspend fun upsertRule(rule: NetworkSpeedRule)
    suspend fun deleteRule(networkKey: String)
}
