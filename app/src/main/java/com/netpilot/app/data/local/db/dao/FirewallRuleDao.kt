package com.netpilot.app.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.netpilot.app.data.local.db.entities.FirewallRuleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FirewallRuleDao {

    @Query("SELECT * FROM firewall_rules ORDER BY packageName")
    fun observeAll(): Flow<List<FirewallRuleEntity>>

    @Query("SELECT * FROM firewall_rules ORDER BY packageName")
    suspend fun getAll(): List<FirewallRuleEntity>

    @Query("SELECT * FROM firewall_rules WHERE packageName = :packageName")
    suspend fun getByPackageName(packageName: String): FirewallRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: FirewallRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<FirewallRuleEntity>)

    @Query("DELETE FROM firewall_rules WHERE packageName = :packageName")
    suspend fun deleteByPackageName(packageName: String)
}
