package com.netpilot.app.ui.speed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.domain.engine.NetworkSpeedPolicy
import com.netpilot.app.domain.model.NetworkSpeedRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.model.SpeedPreset
import com.netpilot.app.service.vpn.VpnStopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class SpeedUiState(
    val speedLimitEnabled: Boolean = false,
    val downloadLimitKbps: Int = 0,
    val uploadLimitKbps: Int = 0,
    val slidersLinked: Boolean = true,
    val presets: List<SpeedPreset> = emptyList(),
    val isLoading: Boolean = true,
    val loadError: Boolean = false,
    val vpnRunning: Boolean = false,
    val vpnStopReason: VpnStopReason = VpnStopReason.NONE,
    val liveRxBytesPerSec: Long = 0L,
    val liveTxBytesPerSec: Long = 0L,
    val currentNetworkKey: String? = null,
    val currentNetworkType: NetworkType? = null,
    val currentNetworkName: String = "",
    val networkRules: List<NetworkSpeedRule> = emptyList(),
)

class SpeedViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(SpeedUiState())
    val uiState: StateFlow<SpeedUiState> = _uiState.asStateFlow()

    private var speedJob: Job? = null
    private var presetsJob: Job? = null

    init {
        viewModelScope.launch {
            container.settingsRepository.speedLimitEnabled.collect { enabled ->
                _uiState.update { it.copy(speedLimitEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            container.settingsRepository.downloadLimitKbps.collect { kbps ->
                _uiState.update { it.copy(downloadLimitKbps = kbps) }
            }
        }
        viewModelScope.launch {
            container.settingsRepository.uploadLimitKbps.collect { kbps ->
                _uiState.update { it.copy(uploadLimitKbps = kbps) }
            }
        }
        viewModelScope.launch {
            container.settingsRepository.speedSlidersLinked.collect { linked ->
                _uiState.update { it.copy(slidersLinked = linked) }
            }
        }
        startObservingPresets()
        viewModelScope.launch {
            container.vpnController.state.collect { vpn ->
                _uiState.update {
                    it.copy(vpnRunning = vpn.running, vpnStopReason = vpn.stopReason)
                }
            }
        }
        viewModelScope.launch {
            container.networkSpeedRuleRepository.observeRules().collect { rules ->
                _uiState.update { it.copy(networkRules = rules) }
            }
        }
        viewModelScope.launch {
            container.networkStateProvider.observeNetworkChanges().collect {
                refreshCurrentNetwork()
            }
        }
        refreshCurrentNetwork()
    }

    fun refreshCurrentNetwork() {
        val type = container.networkStateProvider.currentType()
        val rawId = type?.let { container.networkStateProvider.currentIdentifier(it) }.orEmpty()
        val key = NetworkSpeedPolicy.buildNetworkKey(type, rawId)
        val displayName = when (type) {
            NetworkType.WIFI -> rawId.trim()
            NetworkType.MOBILE -> container.networkStateProvider.mobileCarrierName()
                ?.takeIf { it.isNotBlank() }
                ?: container.networkStateProvider.readableIdentifier(NetworkType.MOBILE, rawId)
            null -> ""
        }
        _uiState.update {
            it.copy(
                currentNetworkKey = key,
                currentNetworkType = type,
                currentNetworkName = displayName,
            )
        }
    }

    private fun startObservingPresets() {
        presetsJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = false) }
        presetsJob = viewModelScope.launch {
            try {
                container.speedRepository.observePresets().collect { presets ->
                    _uiState.update { it.copy(presets = presets, isLoading = false, loadError = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, loadError = true) }
            }
        }
    }

    fun retryLoad() {
        startObservingPresets()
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
            while (isActive) {
                val sample = container.trafficStatsSampler.sample()
                _uiState.update {
                    it.copy(
                        liveRxBytesPerSec = sample.rxBytesPerSec,
                        liveTxBytesPerSec = sample.txBytesPerSec,
                    )
                }
                delay(1000L)
            }
        }
    }

    fun setSpeedLimitEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.networkSpeedCoordinator.clearGuardIfActive()
            container.settingsRepository.setSpeedLimitEnabled(enabled)
        }
    }

    /** Enables shaping (using defaults if both limits are unlimited) and starts the VPN. */
    fun enableSpeedLimitAndStart() {
        viewModelScope.launch {
            container.networkSpeedCoordinator.clearGuardIfActive()
            val settings = container.settingsRepository
            val download = settings.downloadLimitKbps.first()
            val upload = settings.uploadLimitKbps.first()
            if (download <= 0 && upload <= 0) {
                settings.setDownloadLimitKbps(DEFAULT_KBPS)
                settings.setUploadLimitKbps(DEFAULT_KBPS)
            }
            settings.setSpeedLimitEnabled(true)
            container.vpnController.start()
        }
    }

    fun applyPreset(preset: SpeedPreset, startVpn: Boolean) {
        viewModelScope.launch {
            container.networkSpeedCoordinator.clearGuardIfActive()
            val settings = container.settingsRepository
            if (preset.downloadKbps <= 0 && preset.uploadKbps <= 0) {
                settings.setDownloadLimitKbps(0)
                settings.setUploadLimitKbps(0)
                settings.setSpeedLimitEnabled(false)
                return@launch
            }
            settings.setDownloadLimitKbps(preset.downloadKbps.coerceIn(MIN_KBPS, MAX_KBPS))
            settings.setUploadLimitKbps(preset.uploadKbps.coerceIn(MIN_KBPS, MAX_KBPS))
            settings.setSpeedLimitEnabled(true)
            if (startVpn) {
                container.vpnController.start()
            }
        }
    }

    fun setLimits(downloadKbps: Int, uploadKbps: Int) {
        viewModelScope.launch {
            container.networkSpeedCoordinator.clearGuardIfActive()
            val settings = container.settingsRepository
            val safeDownload = sanitize(downloadKbps)
            val safeUpload = sanitize(uploadKbps)
            settings.setDownloadLimitKbps(safeDownload)
            settings.setUploadLimitKbps(safeUpload)
            if (safeDownload <= 0 && safeUpload <= 0) {
                // Both directions unlimited: same behaviour as the "بدون حدود" preset.
                settings.setSpeedLimitEnabled(false)
            } else if (!settings.speedLimitEnabled.first()) {
                settings.setSpeedLimitEnabled(true)
            }
        }
    }

    fun setSlidersLinked(linked: Boolean) {
        viewModelScope.launch {
            val settings = container.settingsRepository
            settings.setSpeedSlidersLinked(linked)
            if (linked) {
                val download = settings.downloadLimitKbps.first()
                val upload = settings.uploadLimitKbps.first()
                val target = when {
                    download > 0 -> download
                    upload > 0 -> upload
                    else -> 0
                }
                if (target > 0) {
                    settings.setDownloadLimitKbps(target)
                    settings.setUploadLimitKbps(target)
                }
            }
        }
    }

    fun saveCurrentSpeedForNetwork() {
        val state = _uiState.value
        val key = state.currentNetworkKey ?: return
        val type = state.currentNetworkType ?: return
        val name = state.currentNetworkName.ifBlank {
            when (type) {
                NetworkType.WIFI -> "واي فاي"
                NetworkType.MOBILE -> "بيانات الهاتف"
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            container.networkSpeedRuleRepository.upsertRule(
                NetworkSpeedRule(
                    networkKey = key,
                    displayName = name,
                    networkType = type,
                    speedLimitEnabled = state.speedLimitEnabled,
                    downloadLimitKbps = state.downloadLimitKbps,
                    uploadLimitKbps = state.uploadLimitKbps,
                    configuredByUser = true,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun applyNetworkRule(rule: NetworkSpeedRule, startVpnIfLimited: Boolean = false) {
        viewModelScope.launch {
            container.networkSpeedCoordinator.clearGuardIfActive()
            val settings = container.settingsRepository
            settings.setDownloadLimitKbps(rule.downloadLimitKbps)
            settings.setUploadLimitKbps(rule.uploadLimitKbps)
            settings.setSpeedLimitEnabled(rule.speedLimitEnabled)
            if (startVpnIfLimited && rule.speedLimitEnabled) {
                container.vpnController.start()
            }
        }
    }

    fun deleteNetworkRule(networkKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            container.networkSpeedRuleRepository.deleteRule(networkKey)
        }
    }

    private fun sanitize(kbps: Int): Int =
        if (kbps <= 0) 0 else kbps.coerceIn(MIN_KBPS, MAX_KBPS)

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SpeedViewModel::class.java)) {
                return SpeedViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }

    private companion object {
        const val MIN_KBPS = 64
        const val MAX_KBPS = 20_000
        const val DEFAULT_KBPS = 1_000
    }
}
