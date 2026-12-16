package com.netpilot.app

import android.content.Context
import com.netpilot.app.data.local.db.NetpilotDatabase
import com.netpilot.app.data.local.prefs.SettingsDataStore
import com.netpilot.app.data.repository.FirewallRepositoryImpl
import com.netpilot.app.data.repository.NetworkSpeedCoordinator
import com.netpilot.app.data.repository.NetworkSpeedRuleRepositoryImpl
import com.netpilot.app.data.repository.PackageRepositoryImpl
import com.netpilot.app.data.repository.SpeedRepositoryImpl
import com.netpilot.app.data.repository.TrafficSyncManager
import com.netpilot.app.data.repository.UsageRepositoryImpl
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.data.system.NetworkStateProvider
import com.netpilot.app.data.system.SystemUsageCollector
import com.netpilot.app.data.system.TrafficStatsSampler
import com.netpilot.app.data.update.AppUpdateManager
import com.netpilot.app.data.update.TemporaryInstallerBypass
import com.netpilot.app.data.update.UpdateStateHolder
import com.netpilot.app.domain.engine.BlockedAttemptAlertGate
import com.netpilot.app.domain.repository.FirewallRepository
import com.netpilot.app.domain.repository.NetworkSpeedRuleRepository
import com.netpilot.app.domain.repository.PackageRepository
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.SpeedRepository
import com.netpilot.app.domain.repository.UsageRepository
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.service.vpn.VpnController
import com.netpilot.app.service.vpn.VpnStateHolder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/**
 * Manual DI container (docs/00-plan.md, docs/04-architecture.md).
 * Created once in [NetpilotApp]. Dependencies are added here per milestone.
 */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    /**
     * Single-thread FIFO dispatcher for the small VPN lifecycle flags. Launching start/stop
     * flag writes here guarantees a stop's (false, false) can never be overtaken by the
     * earlier start's (true, true) on a multi-threaded IO pool.
     */
    val persistenceDispatcher: CoroutineDispatcher by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "Netpilot-Persist").apply { isDaemon = true }
        }.asCoroutineDispatcher()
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

    val blockedAttemptAlertGate: BlockedAttemptAlertGate by lazy { BlockedAttemptAlertGate() }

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

    val networkSpeedRuleRepository: NetworkSpeedRuleRepository by lazy {
        NetworkSpeedRuleRepositoryImpl(dao = database.networkSpeedRuleDao())
    }

    val networkSpeedCoordinator: NetworkSpeedCoordinator by lazy {
        NetworkSpeedCoordinator(
            networkStateProvider = networkStateProvider,
            ruleRepository = networkSpeedRuleRepository,
            settingsRepository = settingsRepository,
            notificationHelper = notificationHelper,
        )
    }

    val packageRepository: PackageRepository by lazy {
        PackageRepositoryImpl(
            packageDao = database.dataPackageDao(),
            alertLogDao = database.packageAlertLogDao(),
        )
    }

    val vpnController: VpnController by lazy { VpnController(appContext) }

    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(appContext) }

    val temporaryInstallerBypass: TemporaryInstallerBypass by lazy {
        TemporaryInstallerBypass(
            scope = applicationScope,
            isVpnRunning = { VpnStateHolder.state.value.running },
        )
    }

    val updateStateHolder: UpdateStateHolder by lazy { UpdateStateHolder(appUpdateManager) }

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
