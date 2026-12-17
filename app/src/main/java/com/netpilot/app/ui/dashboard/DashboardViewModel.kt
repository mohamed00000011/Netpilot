package com.netpilot.app.ui.dashboard

import android.net.VpnService
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.BuildConfig
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.data.update.InstallOutcome
import com.netpilot.app.data.update.TemporaryInstallerBypass
import com.netpilot.app.data.update.UpdateDownloadFailure
import com.netpilot.app.data.update.UpdateDownloadResult
import com.netpilot.app.domain.engine.AutoStartVpnInput
import com.netpilot.app.domain.engine.CycleRangeResolver
import com.netpilot.app.domain.engine.DayRangeResolver
import com.netpilot.app.domain.engine.QuickSetupPlanner
import com.netpilot.app.domain.engine.SetupPermissionState
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.UpdateInfo
import com.netpilot.app.service.vpn.VpnStopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DashboardTopAppUi(
    val key: String,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val totalBytes: Long,
    val progress: Float,
    val icon: ImageBitmap?,
)

data class DashboardUiState(
    val hasUsageAccess: Boolean = true,
    val isLoading: Boolean = true,
    val setupPermission: SetupPermissionState = SetupPermissionState(
        hasNotificationPermission = true,
        ignoresBatteryOptimizations = true,
        hasVpnPermission = true,
        hasUsageAccess = true,
        hasLocationPermission = true,
    ),
    val autoStartEnabled: Boolean = true,
    val networkType: NetworkType? = null,
    val networkName: String = "",
    val vpnRunning: Boolean = false,
    val vpnStopReason: VpnStopReason = VpnStopReason.NONE,
    val liveRxBytesPerSec: Long = 0L,
    val liveTxBytesPerSec: Long = 0L,
    val todayTotalBytes: Long = 0L,
    val cycleTotalBytes: Long = 0L,
    val speed: DashboardSpeedSummary = DashboardSpeedSummary(false, 0, 0),
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val packages: List<DashboardPackageCard> = emptyList(),
    val topApps: List<DashboardTopAppUi> = emptyList(),
    val availableUpdate: UpdateInfo? = null,
    val updateDownloading: Boolean = false,
    val updateProgress: Float = 0f,
    val updateError: Boolean = false,
    val updatePermissionNeeded: Boolean = false,
)

class DashboardViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext
    private val timeTick = MutableStateFlow(System.currentTimeMillis())
    private val iconCache = HashMap<String, ImageBitmap?>()
    private var speedJob: Job? = null
    private var usageLoadJob: Job? = null
    private var usageLoadGeneration = 0L
    private var installLaunchInProgress = false

    private val _uiState = MutableStateFlow(
        DashboardUiState(
            hasUsageAccess = PermissionHelper.hasUsageAccess(context),
            setupPermission = readSetupPermissions(),
            availableUpdate = container.updateStateHolder.availableUpdate.value,
        ),
    )
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        val settings = container.settingsRepository
        viewModelScope.launch {
            settings.autoStartOnBoot.collect { enabled ->
                _uiState.update { it.copy(autoStartEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            combine(
                settings.speedLimitEnabled,
                settings.downloadLimitKbps,
                settings.uploadLimitKbps,
            ) { enabled, download, upload ->
                DashboardSummaryBuilder.speedSummary(enabled, download, upload)
            }.collect { summary ->
                _uiState.update { it.copy(speed = summary) }
            }
        }
        viewModelScope.launch {
            settings.displayUnit.collect { unit ->
                _uiState.update { it.copy(displayUnit = unit) }
            }
        }
        viewModelScope.launch {
            container.networkStateProvider.observeNetworkChanges().drop(1).collect {
                refreshNetwork()
                if (_uiState.value.hasUsageAccess) {
                    usageLoadJob?.cancel()
                    usageLoadJob = viewModelScope.launch { syncThenLoadUsage() }
                }
            }
        }
        viewModelScope.launch {
            container.vpnController.state.collect { vpn ->
                _uiState.update {
                    it.copy(vpnRunning = vpn.running, vpnStopReason = vpn.stopReason)
                }
            }
        }
        viewModelScope.launch {
            combine(
                container.packageRepository.observePackages(),
                timeTick,
            ) { packages, now -> DashboardSummaryBuilder.activePackageCards(packages, now) }
                .collect { cards ->
                    _uiState.update {
                        it.copy(packages = cards)
                    }
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            container.updateStateHolder.checkSilentlyIfNeeded(BuildConfig.VERSION_CODE)
        }
        viewModelScope.launch {
            container.updateStateHolder.availableUpdate.collect { info ->
                _uiState.update {
                    it.copy(
                        availableUpdate = info,
                        updateError = false,
                        updatePermissionNeeded = false,
                        updateProgress = if (it.updateDownloading) it.updateProgress else 0f,
                    )
                }
            }
        }
    }

    fun dismissUpdateBanner() {
        _uiState.update {
            it.copy(
                updateError = false,
                updatePermissionNeeded = false,
                updateProgress = 0f,
            )
        }
        container.updateStateHolder.dismiss()
    }

    fun downloadAndInstallUpdate() {
        val info = _uiState.value.availableUpdate ?: return
        if (_uiState.value.updateDownloading) return
        container.updateStateHolder.setPendingInstallUpdate(info)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateDownloading = true,
                    updateProgress = 0f,
                    updateError = false,
                    updatePermissionNeeded = false,
                )
            }
            val result = try {
                container.appUpdateManager.downloadUpdate(info) { progress ->
                    _uiState.update { state ->
                        if (state.updateDownloading) {
                            state.copy(updateProgress = progress)
                        } else {
                            state
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UpdateDownloadResult.Failed(UpdateDownloadFailure.IO)
            }
            when (result) {
                is UpdateDownloadResult.Success -> launchInstall(info)
                is UpdateDownloadResult.Failed -> {
                    container.updateStateHolder.setPendingInstallUpdate(null)
                    _uiState.update { it.copy(updateDownloading = false, updateError = true) }
                }
            }
        }
    }

    /**
     * Serializes installer launches. A screen resume can race the download coroutine
     * that just completed, and two concurrent installs would activate the temporary
     * installer bypass twice.
     */
    private fun launchInstall(info: UpdateInfo?) {
        if (installLaunchInProgress) return
        installLaunchInProgress = true
        viewModelScope.launch {
            try {
                finishInstall(info)
            } finally {
                installLaunchInProgress = false
            }
        }
    }

    private suspend fun finishInstall(info: UpdateInfo?) {
        val outcome = withContext(Dispatchers.IO) {
            val packages = TemporaryInstallerBypass.discoverInstalledPackages(context)
            if (packages.isNotEmpty()) {
                val generation = container.temporaryInstallerBypass.activateAndAwaitApplied(packages)
                container.temporaryInstallerBypass.markInstallerLaunched(generation)
            }
            container.appUpdateManager.installDownloadedUpdate(info?.sha256)
        }
        when (outcome) {
            InstallOutcome.INSTALLER_OPENED -> {
                container.updateStateHolder.setPendingInstallUpdate(null)
                _uiState.update {
                    it.copy(updateDownloading = false, updateProgress = 1f, updatePermissionNeeded = false)
                }
                // Keep the banner visible: cancelling the system installer must
                // not hide the update for the rest of the session.
            }
            InstallOutcome.PERMISSION_SETTINGS_OPENED -> {
                _uiState.update {
                    it.copy(updateDownloading = false, updatePermissionNeeded = true)
                }
            }
            InstallOutcome.FAILED -> {
                container.updateStateHolder.setPendingInstallUpdate(null)
                _uiState.update { it.copy(updateDownloading = false, updateError = true) }
            }
        }
    }

    fun onScreenResumed() {
        val pending = container.updateStateHolder.pendingInstallUpdate.value
        if (pending != null &&
            container.appUpdateManager.hasDownloadedUpdate() &&
            container.appUpdateManager.canRequestPackageInstalls()
        ) {
            launchInstall(pending)
        }
        refreshPermissions()
        timeTick.value = System.currentTimeMillis()
        refreshNetwork()
        maybeAutoStartVpn()
        viewModelScope.launch(Dispatchers.IO) {
            container.updateStateHolder.checkSilentlyIfNeeded(BuildConfig.VERSION_CODE)
        }
        usageLoadJob?.cancel()
        usageLoadJob = null
        if (_uiState.value.hasUsageAccess) {
            usageLoadJob = viewModelScope.launch {
                syncThenLoadUsage()
            }
        } else {
            usageLoadGeneration++
            _uiState.update {
                it.copy(
                    isLoading = false,
                    todayTotalBytes = 0L,
                    cycleTotalBytes = 0L,
                    topApps = emptyList(),
                )
            }
        }
    }

    fun refreshPermissions() {
        val granted = PermissionHelper.hasUsageAccess(context)
        _uiState.update {
            it.copy(
                hasUsageAccess = granted,
                setupPermission = readSetupPermissions(granted),
            )
        }
    }

    private fun readSetupPermissions(
        hasUsageAccess: Boolean = PermissionHelper.hasUsageAccess(context),
    ): SetupPermissionState = SetupPermissionState(
        hasNotificationPermission = PermissionHelper.hasNotificationPermission(context),
        ignoresBatteryOptimizations = PermissionHelper.isIgnoringBatteryOptimizations(context),
        hasVpnPermission = hasVpnPermission(),
        hasUsageAccess = hasUsageAccess,
        hasLocationPermission = PermissionHelper.hasFineLocationPermission(context),
    )

    private fun hasVpnPermission(): Boolean = try {
        VpnService.prepare(context) == null
    } catch (_: RuntimeException) {
        false
    }

    private fun maybeAutoStartVpn() {
        viewModelScope.launch {
            val autoStart = try {
                container.settingsRepository.autoStartOnBoot.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            val vpnState = container.vpnController.state.value
            val shouldStart = QuickSetupPlanner.shouldAutoStartVpn(
                AutoStartVpnInput(
                    autoStartEnabled = autoStart,
                    vpnPermissionGranted = hasVpnPermission(),
                    vpnRunning = vpnState.running,
                    manuallyStoppedInSession = container.vpnController.manuallyStoppedInSession,
                    stoppedByUser = vpnState.stopReason == VpnStopReason.USER_STOPPED,
                    revokedByAnotherVpn = vpnState.stopReason == VpnStopReason.REVOKED_BY_OTHER_VPN,
                ),
            )
            if (shouldStart) startVpn()
        }
    }

    fun onLiveSpeedActive(active: Boolean) {
        speedJob?.cancel()
        speedJob = null
        if (!active) {
            container.trafficStatsSampler.reset()
            _uiState.update { it.copy(liveRxBytesPerSec = 0L, liveTxBytesPerSec = 0L) }
            return
        }
        speedJob = viewModelScope.launch {
            var tick = 0
            while (isActive) {
                val sample = container.trafficStatsSampler.sample()
                _uiState.update {
                    it.copy(
                        liveRxBytesPerSec = sample.rxBytesPerSec,
                        liveTxBytesPerSec = sample.txBytesPerSec,
                    )
                }
                if (tick % 5 == 0) refreshNetwork()
                tick++
                delay(1000L)
            }
        }
    }

    fun startVpn() {
        container.vpnController.start()
    }

    fun stopVpn() {
        container.vpnController.stop()
    }

    private fun refreshNetwork() {
        val type = container.networkStateProvider.currentType()
        val name = when (type) {
            NetworkType.WIFI -> container.networkStateProvider.wifiSsid()
            NetworkType.MOBILE -> container.networkStateProvider.mobileCarrierName().orEmpty()
            null -> ""
        }
        _uiState.update { it.copy(networkType = type, networkName = name) }
    }

    private suspend fun syncThenLoadUsage() {
        val myGen = ++usageLoadGeneration
        _uiState.update { it.copy(isLoading = true) }
        try {
            container.trafficSyncManager.sync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep local history visible; the periodic worker retries later.
        }
        loadTodayUsage(existingGen = myGen)
    }

    private suspend fun loadTodayUsage(existingGen: Long? = null) {
        val myGen = existingGen ?: ++usageLoadGeneration
        _uiState.update { it.copy(isLoading = true) }
        try {
            val now = System.currentTimeMillis()
            val startOfDayMs = DayRangeResolver.startOfDayMs(now)
            val summaries = container.usageRepository.queryUsage(startOfDayMs, now + 1L, null)
            val todayTotal = DashboardSummaryBuilder.deviceTotalBytes(summaries)
            val activePackages = container.packageRepository.getActivePackages()
            val cycleStartMs = CycleRangeResolver.currentCycleStartMs(activePackages, now)
            val cycleSummaries = container.usageRepository.queryUsage(cycleStartMs, now + 1L, null)
            val cycleTotal = DashboardSummaryBuilder.deviceTotalBytes(cycleSummaries)

            val catalog = container.appCatalogProvider
            val entries = withContext(Dispatchers.Default) {
                catalog.ensureLoaded()
                summaries.map { summary ->
                    val identity = catalog.identityFor(summary.packageName, summary.uid)
                    DashboardAppEntry(
                        key = summary.packageName,
                        label = identity.label,
                        isSystemApp = identity.isSystemApp,
                        isDeleted = identity.isDeleted,
                        rxBytes = summary.rxBytes,
                        txBytes = summary.txBytes,
                    )
                }
            }
            val top = DashboardSummaryBuilder.topApps(entries)
            val missingKeys = top
                .asSequence()
                .filter { !it.entry.isDeleted && !iconCache.containsKey(it.entry.key) }
                .map { it.entry.key }
                .distinct()
                .toList()
            val loadedIcons = withContext(Dispatchers.IO) {
                missingKeys.mapNotNull { key ->
                    catalog.loadIcon(key)?.let { key to it }
                }
            }
            for ((key, bitmap) in loadedIcons) {
                iconCache[key] = bitmap
            }
            val rows = top.map { item ->
                DashboardTopAppUi(
                    key = item.entry.key,
                    label = item.entry.label,
                    isSystemApp = item.entry.isSystemApp,
                    isDeleted = item.entry.isDeleted,
                    totalBytes = item.entry.totalBytes,
                    progress = item.progress,
                    icon = iconCache[item.entry.key],
                )
            }
            if (myGen == usageLoadGeneration) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        todayTotalBytes = todayTotal,
                        cycleTotalBytes = cycleTotal,
                        topApps = rows,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (myGen == usageLoadGeneration) {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(DashboardViewModel::class.java)) {
                return DashboardViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
