package com.netpilot.app.ui.dashboard

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.service.vpn.VpnStopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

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
    val networkType: NetworkType? = null,
    val networkName: String = "",
    val vpnRunning: Boolean = false,
    val vpnStopReason: VpnStopReason = VpnStopReason.NONE,
    val liveRxBytesPerSec: Long = 0L,
    val liveTxBytesPerSec: Long = 0L,
    val todayTotalBytes: Long = 0L,
    val speed: DashboardSpeedSummary = DashboardSpeedSummary(false, 0, 0),
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val packages: List<DashboardPackageCard> = emptyList(),
    val topApps: List<DashboardTopAppUi> = emptyList(),
)

class DashboardViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext
    private val timeTick = MutableStateFlow(System.currentTimeMillis())
    private val iconCache = HashMap<String, ImageBitmap?>()
    private var speedJob: Job? = null

    private val _uiState = MutableStateFlow(
        DashboardUiState(hasUsageAccess = PermissionHelper.hasUsageAccess(context)),
    )
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        val settings = container.settingsRepository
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
                    _uiState.update { it.copy(packages = cards) }
                }
        }
    }

    fun onScreenResumed() {
        val granted = PermissionHelper.hasUsageAccess(context)
        timeTick.value = System.currentTimeMillis()
        refreshNetwork()
        _uiState.update { it.copy(hasUsageAccess = granted) }
        viewModelScope.launch {
            if (granted) {
                syncThenLoadUsage()
            } else {
                _uiState.update {
                    it.copy(isLoading = false, todayTotalBytes = 0L, topApps = emptyList())
                }
            }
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
        try {
            container.trafficSyncManager.sync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep local history visible; the periodic worker retries later.
        }
        loadTodayUsage()
    }

    private suspend fun loadTodayUsage() {
        _uiState.update { it.copy(isLoading = true) }
        try {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val startOfDayMs = Instant.ofEpochMilli(now)
                .atZone(zone)
                .toLocalDate()
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
            val summaries = container.usageRepository.queryUsage(startOfDayMs, now + 1L, null)
            val todayTotal = summaries.sumOf { it.rxBytes + it.txBytes }

            val catalog = container.appCatalogProvider
            catalog.ensureLoaded()
            val entries = withContext(Dispatchers.Default) {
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
            withContext(Dispatchers.IO) {
                for (item in top) {
                    if (item.entry.isDeleted) continue
                    if (iconCache.containsKey(item.entry.key)) continue
                    iconCache[item.entry.key] = catalog.loadIcon(item.entry.key)
                }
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
            _uiState.update {
                it.copy(
                    isLoading = false,
                    todayTotalBytes = todayTotal,
                    topApps = rows,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _uiState.update { it.copy(isLoading = false) }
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
