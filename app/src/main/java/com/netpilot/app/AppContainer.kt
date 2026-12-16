package com.netpilot.app

import android.content.Context
import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.prefs.SettingsDataStore
import com.netpilot.app.data.repository.FirewallRepositoryImpl
import com.netpilot.app.data.repository.PackageRepositoryImpl
import com.netpilot.app.data.repository.SpeedRepositoryImpl
import com.netpilot.app.data.repository.TrafficSyncManager
import com.netpilot.app.data.repository.UsageRepositoryImpl
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.data.system.NetworkStateProvider
import com.netpilot.app.data.system.SystemUsageCollector
import com.netpilot.app.data.system.TrafficStatsSampler
import com.netpilot.app.data.update.AppUpdateManager
import com.netpilot.app.domain.repository.FirewallRepository
import com.netpilot.app.domain.repository.PackageRepository
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.SpeedRepository
import com.netpilot.app.domain.repository.UsageRepository
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.service.vpn.VpnController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual DI container (docs/00-plan.md, docs/04-architecture.md).
 * Created once in [NetpilotApp]. Dependencies are added here per milestone.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    val database: NetpilotDatabase by lazy { NetpilotDatabase.create(appContext) }

    private val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(appContext) }

    val settingsRepository: SettingsRepository get() = settingsDataStore

    val appCatalogProvider: AppCatalogProvider by lazy { AppCatalogProvider(appContext) }

    val networkStateProvider: NetworkStateProvider by lazy { NetworkStateProvider(appContext) }

    val systemUsageCollector: SystemUsageCollector by lazy {
        SystemUsageCollector(
            context = appContext,
            networkStateProvider = networkStateProvider,
            appCatalogProvider = appCatalogProvider,
        )
    }

    val trafficStatsSampler: TrafficStatsSampler by lazy { TrafficStatsSampler() }

    val notificationHelper: NotificationHelper by lazy { NotificationHelper(appContext) }

    val usageRepository: UsageRepository by lazy { UsageRepositoryImpl(database) }

    val firewallRepository: FirewallRepository by lazy {
        FirewallRepositoryImpl(
            dao = database.firewallRuleDao(),
            settingsRepository = settingsRepository,
            appCatalogProvider = appCatalogProvider,
        )
    }

    val speedRepository: SpeedRepository by lazy {
        SpeedRepositoryImpl(dao = database.speedPresetDao())
    }

    val packageRepository: PackageRepository by lazy {
        PackageRepositoryImpl(
            packageDao = database.dataPackageDao(),
            alertLogDao = database.packageAlertLogDao(),
        )
    }

    val vpnController: VpnController by lazy { VpnController(appContext) }

    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(appContext) }

    val trafficSyncManager: TrafficSyncManager by lazy {
        TrafficSyncManager(
            context = appContext,
            database = database,
            settingsRepository = settingsRepository,
            usageRepository = usageRepository,
            systemUsageCollector = systemUsageCollector,
            appCatalogProvider = appCatalogProvider,
            notificationHelper = notificationHelper,
        )
    }
}
