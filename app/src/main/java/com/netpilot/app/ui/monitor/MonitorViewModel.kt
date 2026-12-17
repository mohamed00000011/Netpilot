package com.netpilot.app.ui.monitor

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.BackgroundDrainerAnalyzer
import com.netpilot.app.domain.engine.BackgroundDrainerInput
import com.netpilot.app.domain.engine.ByteTotals
import com.netpilot.app.domain.engine.CycleRangeResolver
import com.netpilot.app.domain.engine.DayRangeResolver
import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

enum class MonitorSortMode {
    TOTAL_USAGE,
    BACKGROUND_DRAINERS,
}

data class MonitorDrainerRow(
    val packageName: String,
    val uid: Int,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val isCloned: Boolean = false,
    val icon: ImageBitmap?,
    val backgroundBytes: Long,
    val blockableInFirewall: Boolean,
    val isBlockedInBackground: Boolean,
)

data class MonitorAppRow(
    val key: String,
    val label: String,
    val isSystemApp: Boolean,
    val isDeleted: Boolean,
    val isCloned: Boolean = false,
    val icon: ImageBitmap?,
    val rxBytes: Long,
    val txBytes: Long,
    val hasAnomaly: Boolean,
) {
    val totalBytes: Long
        get() = ByteTotals.addSaturated(rxBytes, txBytes)
}

data class MonitorUiState(
    val hasUsageAccess: Boolean = true,
    val isLoading: Boolean = false,
    val networkFilter: MonitorNetworkFilter = MonitorNetworkFilter.ALL,
    val range: MonitorRange = MonitorRange.DAY,
    val sortMode: MonitorSortMode = MonitorSortMode.TOTAL_USAGE,
    val selectedCategory: AppCategory? = null,
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val loadError: Boolean = false,
    val query: String = "",
    val speedRxBytesPerSec: Long = 0L,
    val speedTxBytesPerSec: Long = 0L,
    val totalRxBytes: Long = 0L,
    val totalTxBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val items: List<MonitorAppRow> = emptyList(),
    val drainers: List<MonitorDrainerRow> = emptyList(),
)

class MonitorViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext

    private val _uiState = MutableStateFlow(
        MonitorUiState(hasUsageAccess = PermissionHelper.hasUsageAccess(context)),
    )
    val uiState: StateFlow<MonitorUiState> = _uiState.asStateFlow()

    private var rawInputs: List<MonitorEntryInput> = emptyList()
    private var firewallRulesByPackage: Map<String, FirewallRule> = emptyMap()
    private val iconCache = HashMap<String, ImageBitmap?>()
    private val backgroundToggleMutex = Mutex()
    private var speedJob: Job? = null
    private var loadJob: Job? = null
    private var rebuildJob: Job? = null
    private var loadGeneration = 0L
    private var rebuildGeneration = 0L

    init {
        viewModelScope.launch {
            container.settingsRepository.displayUnit.collect { unit ->
                _uiState.update { it.copy(displayUnit = unit) }
            }
        }
        viewModelScope.launch {
            container.firewallRepository.observeRules().collect { rules ->
                firewallRulesByPackage = rules.associateBy { it.packageName }
                if (rawInputs.isNotEmpty()) {
                    rebuild()
                }
            }
        }
        viewModelScope.launch {
            container.networkStateProvider.observeNetworkChanges().drop(1).collect {
                if (_uiState.value.hasUsageAccess) {
                    launchLoad { loadUsage() }
                }
            }
        }
        launchLoad { loadUsage() }
    }

    fun onScreenResumed() {
        val granted = PermissionHelper.hasUsageAccess(context)
        _uiState.update { it.copy(hasUsageAccess = granted) }
        if (granted) {
            launchLoad { syncThenLoad() }
        } else {
            loadGeneration++
            loadJob?.cancel()
            rebuildJob?.cancel()
            rebuildGeneration++
            rawInputs = emptyList()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    totalRxBytes = 0L,
                    totalTxBytes = 0L,
                    totalBytes = 0L,
                    items = emptyList(),
                    drainers = emptyList(),
                )
            }
        }
    }

    fun setNetworkFilter(filter: MonitorNetworkFilter) {
        if (_uiState.value.networkFilter == filter) return
        _uiState.update { it.copy(networkFilter = filter) }
        if (_uiState.value.hasUsageAccess) {
            launchLoad { loadUsage() }
        }
    }

    fun setRange(range: MonitorRange) {
        if (_uiState.value.range == range) return
        _uiState.update { it.copy(range = range) }
        if (_uiState.value.hasUsageAccess) {
            launchLoad { loadUsage() }
        }
    }

    fun setQuery(query: String) {
        if (_uiState.value.query == query) return
        _uiState.update { it.copy(query = query) }
        rebuild()
    }

    fun setSortMode(mode: MonitorSortMode) {
        if (_uiState.value.sortMode == mode) return
        _uiState.update { it.copy(sortMode = mode) }
    }

    fun setCategory(category: AppCategory?) {
        if (_uiState.value.selectedCategory == category) return
        _uiState.update { it.copy(selectedCategory = category) }
        rebuild()
    }

    fun toggleBackgroundBlock(packageName: String, uid: Int, isSystemApp: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            // Serialize read-modify-write so a quick double tap cannot write the same value twice.
            backgroundToggleMutex.withLock {
                val existing = container.firewallRepository.getRule(packageName)
                val updated = existing?.copy(
                    blockBackground = !existing.blockBackground,
                    updatedAt = System.currentTimeMillis(),
                ) ?: FirewallRule(
                    packageName = packageName,
                    uid = uid,
                    allowWifi = true,
                    allowMobile = true,
                    blockBackground = true,
                    whitelistAllowed = false,
                    isSystemApp = isSystemApp,
                    updatedAt = System.currentTimeMillis(),
                )
                try {
                    container.firewallRepository.upsertRule(updated)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed write must never crash the screen; the next database
                    // emission (or reopening the screen) shows the real stored rule.
                }
            }
        }
    }

    private fun launchLoad(block: suspend () -> Unit) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { block() }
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
        val myGen = ++loadGeneration
        _uiState.update { it.copy(isLoading = true, loadError = false) }
        try {
            container.trafficSyncManager.sync()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep whatever local history exists; the next sync retries.
        }
        loadUsage(existingGen = myGen)
    }

    private suspend fun loadUsage(existingGen: Long? = null) {
        val myGen = existingGen ?: ++loadGeneration
        _uiState.update { it.copy(isLoading = true, loadError = false) }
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
            val anomalies = container.database.anomalyEventDao().getPackageNamesSince(startMs).toSet()
            val catalog = container.appCatalogProvider

            val inputs = withContext(Dispatchers.Default) {
                catalog.ensureLoaded()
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
                        hasAnomaly = summary.packageName in anomalies,
                        uid = summary.uid,
                        isCloned = identity.isCloned,
                        category = identity.category,
                    )
                }
            }
            if (myGen != loadGeneration) return
            rawInputs = inputs

            val missingKeys = inputs
                .asSequence()
                .filter { !it.isDeleted && !iconCache.containsKey(it.key) }
                .map { it.key }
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
            if (myGen != loadGeneration) return
            rebuildJob?.cancel()
            val generation = ++rebuildGeneration
            rebuildAsync(generation)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the last shown rows if a read fails instead of crashing the screen.
            if (myGen == loadGeneration) {
                _uiState.update { it.copy(loadError = true) }
            }
        } finally {
            if (myGen == loadGeneration) {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    private fun rebuild() {
        rebuildJob?.cancel()
        val generation = ++rebuildGeneration
        rebuildJob = viewModelScope.launch {
            rebuildAsync(generation)
        }
    }

    private suspend fun rebuildAsync(generation: Long) {
        val state = _uiState.value
        val snapshotInputs = rawInputs
        val snapshotRules = firewallRulesByPackage
        val snapshotIcons = HashMap(iconCache)
        val computed = withContext(Dispatchers.Default) {
            val categoryFiltered = state.selectedCategory?.let { cat ->
                snapshotInputs.filter { it.category == cat }
            } ?: snapshotInputs
            val result = MonitorListBuilder.build(categoryFiltered, state.query)
            val rows = result.items.map { input ->
                MonitorAppRow(
                    key = input.key,
                    label = input.label,
                    isSystemApp = input.isSystemApp,
                    isDeleted = input.isDeleted,
                    isCloned = input.isCloned,
                    icon = snapshotIcons[input.key],
                    rxBytes = input.rxBytes,
                    txBytes = input.txBytes,
                    hasAnomaly = input.hasAnomaly,
                )
            }
            val needle = state.query.trim()
            val drainerInputs = categoryFiltered
                .filter { needle.isEmpty() || it.label.contains(needle, ignoreCase = true) }
                .map { input ->
                    BackgroundDrainerInput(
                        packageName = input.key,
                        uid = input.uid,
                        label = input.label,
                        isSystemApp = input.isSystemApp,
                        isDeleted = input.isDeleted,
                        rxBytes = input.rxBytes,
                        txBytes = input.txBytes,
                        foregroundBytes = input.foregroundBytes,
                        backgroundBytes = input.backgroundBytes,
                    )
                }
            val clonedByKey = categoryFiltered.associateBy { it.key }
            val drainers = BackgroundDrainerAnalyzer.analyze(drainerInputs).map { item ->
                val cloned = clonedByKey[item.packageName]?.isCloned == true
                MonitorDrainerRow(
                    packageName = item.packageName,
                    uid = item.uid,
                    label = item.label,
                    isSystemApp = item.isSystemApp,
                    isDeleted = item.isDeleted,
                    isCloned = cloned,
                    icon = snapshotIcons[item.packageName],
                    backgroundBytes = item.backgroundBytes,
                    blockableInFirewall = item.blockableInFirewall && !cloned,
                    isBlockedInBackground = snapshotRules[item.packageName]?.blockBackground == true,
                )
            }
            Quad(rows, drainers, result.totalRxBytes, result.totalTxBytes to result.totalBytes)
        }
        if (generation != rebuildGeneration) return
        _uiState.update {
            it.copy(
                items = computed.first,
                drainers = computed.second,
                totalRxBytes = computed.third,
                totalTxBytes = computed.fourth.first,
                totalBytes = computed.fourth.second,
            )
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private suspend fun computeStartMs(range: MonitorRange, nowMs: Long): Long {
        val day = 24L * 60 * 60 * 1000
        return when (range) {
            MonitorRange.HOUR -> nowMs - 60L * 60 * 1000
            MonitorRange.DAY -> DayRangeResolver.startOfDayMs(nowMs)
            MonitorRange.WEEK -> nowMs - 7L * day
            MonitorRange.MONTH -> nowMs - 30L * day
            MonitorRange.CURRENT_CYCLE -> {
                val active = container.packageRepository.getActivePackages()
                CycleRangeResolver.currentCycleStartMs(active, nowMs)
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
