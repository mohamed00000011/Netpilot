package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallRule
import kotlinx.coroutines.flow.Flow

interface FirewallRepository {
    fun observeRules(): Flow<List<FirewallRule>>
    fun observeView(): Flow<List<FirewallAppEntry>>
    suspend fun getRules(): List<FirewallRule>
    suspend fun getRule(packageName: String): FirewallRule?
    suspend fun upsertRule(rule: FirewallRule)
    suspend fun upsertRules(rules: List<FirewallRule>)
    suspend fun deleteRule(packageName: String)
}
