package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.FirewallRuleDao
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.domain.engine.FirewallEntryMerger
import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.FirewallRulesView
import com.netpilot.app.domain.repository.FirewallRepository
import com.netpilot.app.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Room + settings + installed-app catalog backed firewall repository.
 */
class FirewallRepositoryImpl(
    private val dao: FirewallRuleDao,
    private val settingsRepository: SettingsRepository,
    private val appCatalogProvider: AppCatalogProvider,
) : FirewallRepository {

    override fun observeRules(): Flow<List<FirewallRule>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeView(): Flow<FirewallRulesView> =
        combine(
            dao.observeAll(),
            settingsRepository.firewallMode,
            appCatalogProvider.catalogVersion,
        ) { entities, mode, _ ->
            val rules = entities.map { it.toDomain() }
            FirewallRulesView(
                mode = mode,
                entries = FirewallEntryMerger.merge(resolveInstalledApps(rules), rules),
            )
        }.flowOn(Dispatchers.Default)

    override suspend fun getRules(): List<FirewallRule> =
        dao.getAll().map { it.toDomain() }

    override suspend fun getRule(packageName: String): FirewallRule? =
        dao.getByPackageName(packageName)?.toDomain()

    override suspend fun upsertRule(rule: FirewallRule) {
        val stamped = rule.copy(
            updatedAt = if (rule.updatedAt > 0L) rule.updatedAt else System.currentTimeMillis(),
        )
        dao.upsert(stamped.toEntity())
    }

    override suspend fun upsertRules(rules: List<FirewallRule>) {
        if (rules.isEmpty()) return
        val now = System.currentTimeMillis()
        dao.upsertAll(
            rules.map { rule ->
                rule.copy(updatedAt = if (rule.updatedAt > 0L) rule.updatedAt else now).toEntity()
            },
        )
    }

    override suspend fun deleteRule(packageName: String) {
        dao.deleteByPackageName(packageName)
    }

    private fun resolveInstalledApps(rules: List<FirewallRule>): List<FirewallAppInfo> {
        val catalog = appCatalogProvider
        catalog.ensureLoaded()
        val installed = catalog.installedApps()
            .filter { app -> app.packageName != catalog.selfPackageName }
            .map { app ->
                FirewallAppInfo(
                    packageName = app.packageName,
                    uid = app.uid,
                    label = app.label,
                    isSystemApp = app.isSystemApp,
                    category = app.category,
                )
            }
        val installedPackages = installed.mapTo(HashSet()) { it.packageName }
        val extras = rules
            .filter { it.packageName !in installedPackages }
            .filter { it.packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES }
            .map { rule ->
                val info = catalog.resolvePackageInfo(rule.packageName)
                if (info != null) {
                    FirewallAppInfo(
                        packageName = info.packageName,
                        uid = info.uid,
                        label = info.label,
                        isSystemApp = true,
                        category = info.category,
                    )
                } else {
                    FirewallAppInfo(
                        packageName = rule.packageName,
                        uid = rule.uid,
                        label = FirewallEntryMerger.DEFAULT_SYSTEM_LABEL,
                        isSystemApp = true,
                    )
                }
            }
        return installed + extras
    }
}
