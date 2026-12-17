package com.netpilot.app.ui.packages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.R
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.engine.PackageInputValidator
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.PackageForecast
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class PackageCardUi(
    val pkg: DataPackage,
    val forecast: PackageForecast,
    val today: LocalDate,
    val networkDisplayName: String = "",
)

data class PackagesUiState(
    val isLoading: Boolean = true,
    val loadError: Boolean = false,
    val hasUsageAccess: Boolean = true,
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val packages: List<PackageCardUi> = emptyList(),
    val messageRes: Int? = null,
)

class PackagesViewModel(private val container: AppContainer) : ViewModel() {

    private val timeTick = MutableStateFlow(System.currentTimeMillis())

    private val _uiState = MutableStateFlow(
        PackagesUiState(hasUsageAccess = PermissionHelper.hasUsageAccess(container.appContext)),
    )
    val uiState: StateFlow<PackagesUiState> = _uiState.asStateFlow()
    private var observeJob: Job? = null

    init {
        startObservingPackages()
    }

    private fun startObservingPackages() {
        observeJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = false) }
        observeJob = viewModelScope.launch {
            try {
                combine(
                    container.packageRepository.observePackages(),
                    container.settingsRepository.displayUnit,
                    timeTick,
                ) { packages, displayUnit, now ->
                    val zone = ZoneId.systemDefault()
                    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                    val cards = packages.map { pkg ->
                        val readableId = pkg.networkIdentifier?.let { id ->
                            container.networkStateProvider.readableIdentifier(pkg.networkType, id)
                        }.orEmpty()
                        PackageCardUi(
                            pkg = pkg,
                            forecast = PackageCalculator.calculate(pkg, now, zone),
                            today = today,
                            networkDisplayName = readableId,
                        )
                    }
                    displayUnit to cards
                }.flowOn(Dispatchers.IO)
                    .collect { (displayUnit, rows) ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadError = false,
                            displayUnit = displayUnit,
                            packages = rows,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, loadError = true) }
            }
        }
    }

    fun retryLoad() {
        startObservingPackages()
    }

    fun onScreenResumed() {
        val granted = PermissionHelper.hasUsageAccess(container.appContext)
        _uiState.update { it.copy(hasUsageAccess = granted) }
        timeTick.value = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                container.trafficSyncManager.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep local data visible; the periodic worker retries later.
            }
            timeTick.value = System.currentTimeMillis()
        }
    }

    fun savePackage(
        existing: DataPackage?,
        name: String,
        networkType: NetworkType,
        networkIdentifier: String,
        limitBytes: Long,
        initialUsedBytes: Long,
        cycleStartDay: Int,
        alertPercent: Int,
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val identifier = networkIdentifier.trim().ifEmpty { null }
            val thresholds = listOf(alertPercent.coerceIn(1, 100))
            val safeLimitBytes = limitBytes.coerceAtLeast(1L)
            val pkg = if (existing != null) {
                existing.copy(
                    name = name.trim(),
                    networkType = networkType,
                    networkIdentifier = identifier,
                    limitBytes = safeLimitBytes,
                    initialUsedBytes = PackageInputValidator.clampInitialUsed(
                        existing.initialUsedBytes,
                        safeLimitBytes,
                    ),
                    cycleStartDay = cycleStartDay,
                    alertThresholds = thresholds,
                )
            } else {
                DataPackage(
                    name = name.trim(),
                    networkType = networkType,
                    networkIdentifier = identifier,
                    limitBytes = safeLimitBytes,
                    initialUsedBytes = PackageInputValidator.clampInitialUsed(
                        initialUsedBytes,
                        safeLimitBytes,
                    ),
                    cycleStartDay = cycleStartDay,
                    alertThresholds = thresholds,
                    isActive = true,
                    createdAt = now,
                )
            }
            try {
                container.packageRepository.upsertPackage(pkg)
                syncNow()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(messageRes = R.string.packages_save_failed) }
            }
        }
    }

    fun resetCycle(pkg: DataPackage) {
        viewModelScope.launch {
            try {
                container.packageRepository.upsertPackage(
                    pkg.copy(
                        cycleResetAt = System.currentTimeMillis(),
                        trackedDeltaBytes = 0L,
                        trackedCycleKey = "",
                    ),
                )
                syncNow()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(messageRes = R.string.packages_save_failed) }
            }
        }
    }

    private suspend fun syncNow() {
        try {
            withContext(Dispatchers.IO) {
                container.trafficSyncManager.sync()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the saved package visible; the periodic worker retries later.
        }
        timeTick.value = System.currentTimeMillis()
    }

    fun deletePackage(id: Long) {
        viewModelScope.launch {
            try {
                container.packageRepository.deletePackage(id)
                // The widget shows the active package summary; refresh it without waiting for a sync.
                NetpilotWidgetProvider.requestUpdate(container.appContext)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(messageRes = R.string.packages_delete_failed) }
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(messageRes = null) }
    }

    fun suggestCurrentNetwork(): Pair<NetworkType?, String> {
        val type = container.networkStateProvider.currentType() ?: return null to ""
        val identifier = container.networkStateProvider.currentIdentifier(type)
        return type to identifier
    }

    /** Reads the current identifier for a specific network type (SSID or SUB_<id>). */
    fun identifierForNetwork(type: NetworkType): String =
        container.networkStateProvider.currentIdentifier(type)

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PackagesViewModel::class.java)) {
                return PackagesViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
