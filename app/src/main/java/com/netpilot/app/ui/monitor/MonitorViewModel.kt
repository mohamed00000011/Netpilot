package com.netpilot.app.ui.monitor

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.data.repository.toDomain
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.PackageAttribution
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MonitorNetworkFilter {
    ALL,
    WIFI,
    MOBILE,
}

enum class MonitorRange {
    HOUR,
    DAY,
    WEEK,
    MONTH,
    CURRENT_CYCLE,
}

data class MonitorAppRow(
    val key: String,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val icon: ImageBitmap?,
    val rxBytes: Long,
    val txBytes: Long,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
    val progress: Float,
    val lastConnectedAt: Long?,
    val hasAnomaly: Boolean,
) {
    val totalBytes: Long
        get() = rxBytes + txBytes
}

data class MonitorUiState(
    val hasUsageAccess: Boolean = true,
    val isLoading: Boolean = false,
    val networkFilter: MonitorNetworkFilter = MonitorNetworkFilter.ALL,
    val range: MonitorRange = MonitorRange.DAY,
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val query: String = "",
    val speedRxBytesPerSec: Long = 0L,
    val speedTxBytesPerSec: Long = 0L,
    val totalRxBytes: Long = 0L,
    val totalTxBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val items: List<MonitorAppRow> = emptyList(),
)

class MonitorViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext

    private val _uiState = MutableStateFlow(
        MonitorUiState(hasUsageAccess = PermissionHelper.hasUsageAccess(context)),
    )
    val uiState: StateFlow<MonitorUiState> = _uiState.asStateFlow()

    private var rawInputs: List<MonitorEntryInput> = emptyList()
    private val iconCache = HashMap<String, ImageBitmap?>()
    private var speedJob: Job? = null

    init {
        viewModelScope.launch {
            container.settingsRepository.displayUnit.collect { unit ->
                _uiState.update { it.copy(displayUnit = unit) }
            }
        }
        viewModelScope.launch { loadUsage() }
    }

    fun onScreenResumed() {
        val granted = PermissionHelper.hasUsageAccess(context)
        _uiState.update { it.copy(hasUsageAccess = granted) }
        if (granted) {
            viewModelScope.launch {
                syncThenLoad()
            }
        }
    }

    fun setNetworkFilter(filter: MonitorNetworkFilter) {
        if (_uiState.value.networkFilter == filter) return
        _uiState.update { it.copy(networkFilter = filter) }
        viewModelScope.launch { loadUsage() }
    }

    fun setRange(range: MonitorRange) {
        if (_uiState.value.range == range) return
        _uiState.update { it.copy(range = range) }
        viewModelScope.launch { loadUsage() }
    }

    fun setQuery(query: String) {
        if (_uiState.value.query == query) return
        _uiState.update { it.copy(query = query) }
        rebuild()
    }

    fun setDisplayUnit(unit: DisplayUnit) {
        _uiState.update { it.copy(displayUnit = unit) }
        viewModelScope.launch { container.settingsRepository.setDisplayUnit(unit) }
    }

    fun onLiveSpeedActive(active: Boolean) {
        speedJob?.cancel()
        speedJob = null
        if (!active) {
            container.trafficStatsSampler.reset()
            _uiState.update { it.copy(speedRxBytesPerSec = 0L, speedTxBytesPerSec = 0L) }
            return
        }
        speedJob = viewModelScope.launch {
            while (isActive) {
                val sample = container.trafficStatsSampler.sample()
                _uiState.update {
                    it.copy(
                        speedRxBytesPerSec = sample.rxBytesPerSec,
                        speedTxBytesPerSec = sample.txBytesPerSec,
                    )
                }
                delay(1000L)
            }
        }
    }

    private suspend fun syncThenLoad() {
        try {
            container.trafficSyncManager.sync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep whatever local history exists; the next sync retries.
        }
        loadUsage()
    }

    private suspend fun loadUsage() {
        _uiState.update { it.copy(isLoading = true) }
        try {
            val now = System.currentTimeMillis()
            val state = _uiState.value
            val startMs = computeStartMs(state.range, now)
            val networkType = when (state.networkFilter) {
                MonitorNetworkFilter.ALL -> null
                MonitorNetworkFilter.WIFI -> NetworkType.WIFI
                MonitorNetworkFilter.MOBILE -> NetworkType.MOBILE
            }
            val summaries = container.usageRepository.queryUsage(startMs, now + 1L, networkType)
            val anomalies = container.database.anomalyEventDao().getAll()
                .filter { it.detectedAt >= startMs }
                .map { it.packageName }
                .toSet()
            val lastSeen = container.database.appLastSeenDao().getAll()
                .associate { it.packageName to it.lastConnectedAt }
            val catalog = container.appCatalogProvider
            catalog.ensureLoaded()

            val inputs = withContext(Dispatchers.Default) {
                summaries.map { summary ->
                    val identity = catalog.identityFor(summary.packageName, summary.uid)
                    MonitorEntryInput(
                        key = summary.packageName,
                        label = identity.label,
                        isSystemApp = identity.isSystemApp,
                        isDeleted = identity.isDeleted,
                        rxBytes = summary.rxBytes,
                        txBytes = summary.txBytes,
                        foregroundBytes = summary.foregroundBytes,
                        backgroundBytes = summary.backgroundBytes,
                        lastConnectedAt = lastSeen[summary.packageName],
                        hasAnomaly = summary.packageName in anomalies,
                    )
                }
            }
            rawInputs = inputs

            withContext(Dispatchers.IO) {
                for (input in inputs) {
                    if (input.isDeleted) continue
                    if (iconCache.containsKey(input.key)) continue
                    iconCache[input.key] = catalog.loadIcon(input.key)
                }
            }
            rebuild()
        } finally {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private fun rebuild() {
        val state = _uiState.value
        val result = MonitorListBuilder.build(rawInputs, state.query)
        val rows = result.items.map { item ->
            val input = item.input
            MonitorAppRow(
                key = input.key,
                label = input.label,
                isSystemApp = input.isSystemApp,
                isDeleted = input.isDeleted,
                icon = iconCache[input.key],
                rxBytes = input.rxBytes,
                txBytes = input.txBytes,
                foregroundBytes = input.foregroundBytes,
                backgroundBytes = input.backgroundBytes,
                progress = item.progress,
                lastConnectedAt = input.lastConnectedAt,
                hasAnomaly = input.hasAnomaly,
            )
        }
        _uiState.update {
            it.copy(
                items = rows,
                totalRxBytes = result.totalRxBytes,
                totalTxBytes = result.totalTxBytes,
                totalBytes = result.totalBytes,
            )
        }
    }

    private suspend fun computeStartMs(range: MonitorRange, nowMs: Long): Long {
        val day = 24L * 60 * 60 * 1000
        return when (range) {
            MonitorRange.HOUR -> nowMs - 60L * 60 * 1000
            MonitorRange.DAY -> nowMs - day
            MonitorRange.WEEK -> nowMs - 7L * day
            MonitorRange.MONTH -> nowMs - 30L * day
            MonitorRange.CURRENT_CYCLE -> {
                val active = container.database.dataPackageDao().getActive()
                if (active.isEmpty()) {
                    nowMs - 30L * day
                } else {
                    active.minOf { entity ->
                        PackageAttribution.cycleStartMs(entity.toDomain(), nowMs)
                    }
                }
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MonitorViewModel::class.java)) {
                return MonitorViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
