package com.netpilot.app.ui.packages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.domain.engine.PackageCalculator
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.PackageForecast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class PackageCardUi(
    val pkg: DataPackage,
    val forecast: PackageForecast,
    val today: LocalDate,
)

data class PackagesUiState(
    val isLoading: Boolean = true,
    val packages: List<PackageCardUi> = emptyList(),
)

class PackagesViewModel(private val container: AppContainer) : ViewModel() {

    private val timeTick = MutableStateFlow(System.currentTimeMillis())

    private val _uiState = MutableStateFlow(PackagesUiState())
    val uiState: StateFlow<PackagesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                container.packageRepository.observePackages(),
                timeTick,
            ) { packages, now ->
                val zone = ZoneId.systemDefault()
                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                packages.map { pkg ->
                    PackageCardUi(
                        pkg = pkg,
                        forecast = PackageCalculator.calculate(pkg, now, zone),
                        today = today,
                    )
                }
            }.collect { rows ->
                _uiState.update { it.copy(isLoading = false, packages = rows) }
            }
        }
    }

    fun onScreenResumed() {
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
        cycleStartDay: Int,
        alertPercent: Int,
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val identifier = networkIdentifier.trim().ifEmpty { null }
            val thresholds = listOf(alertPercent.coerceIn(1, 100))
            val pkg = if (existing != null) {
                existing.copy(
                    name = name.trim(),
                    networkType = networkType,
                    networkIdentifier = identifier,
                    limitBytes = limitBytes,
                    cycleStartDay = cycleStartDay,
                    alertThresholds = thresholds,
                )
            } else {
                DataPackage(
                    name = name.trim(),
                    networkType = networkType,
                    networkIdentifier = identifier,
                    limitBytes = limitBytes,
                    cycleStartDay = cycleStartDay,
                    alertThresholds = thresholds,
                    isActive = true,
                    createdAt = now,
                )
            }
            container.packageRepository.upsertPackage(pkg)
        }
    }

    fun resetCycle(pkg: DataPackage) {
        viewModelScope.launch {
            container.packageRepository.upsertPackage(
                pkg.copy(
                    cycleResetAt = System.currentTimeMillis(),
                    trackedDeltaBytes = 0L,
                    trackedCycleKey = "",
                ),
            )
        }
    }

    fun deletePackage(id: Long) {
        viewModelScope.launch {
            container.packageRepository.deletePackage(id)
        }
    }

    fun suggestCurrentNetwork(): Pair<NetworkType?, String> {
        val type = container.networkStateProvider.currentType() ?: return null to ""
        val identifier = container.networkStateProvider.currentIdentifier(type)
        return type to identifier
    }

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
