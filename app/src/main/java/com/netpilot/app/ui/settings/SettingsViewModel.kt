package com.netpilot.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.BuildConfig
import com.netpilot.app.R
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.data.update.InstallOutcome
import com.netpilot.app.data.update.TemporaryInstallerBypass
import com.netpilot.app.data.update.UpdateCheckFailure
import com.netpilot.app.data.update.UpdateCheckResult
import com.netpilot.app.data.update.UpdateDownloadFailure
import com.netpilot.app.data.update.UpdateDownloadResult
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.UpdateInfo
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val progress: Float) : UpdateUiState
    data class PermissionRequired(val info: UpdateInfo) : UpdateUiState
    data class Error(val messageRes: Int, val retryInfo: UpdateInfo? = null) : UpdateUiState
}

data class SettingsUiState(
    val autoStartOnBoot: Boolean = true,
    val packageAlertsEnabled: Boolean = true,
    val anomalyAlertsEnabled: Boolean = true,
    val foregroundOverrideEnabled: Boolean = false,
    val hasUsageAccess: Boolean = true,
    val wifiDropGuardEnabled: Boolean = true,
    val displayUnit: DisplayUnit = DisplayUnit.AUTO,
    val showSpeedInNotification: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isDeletingLogs: Boolean = false,
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val updateState: UpdateUiState = UpdateUiState.Idle,
    val messageRes: Int? = null,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            hasNotificationPermission = PermissionHelper.hasNotificationPermission(context),
            hasUsageAccess = PermissionHelper.hasUsageAccess(context),
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private var installLaunchInProgress = false

    init {
        val settings = container.settingsRepository
        viewModelScope.launch {
            settings.autoStartOnBoot.collect { enabled ->
                _uiState.update { it.copy(autoStartOnBoot = enabled) }
            }
        }
        viewModelScope.launch {
            settings.packageAlertsEnabled.collect { enabled ->
                _uiState.update { it.copy(packageAlertsEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settings.anomalyAlertsEnabled.collect { enabled ->
                _uiState.update { it.copy(anomalyAlertsEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settings.foregroundOverrideEnabled.collect { enabled ->
                _uiState.update { it.copy(foregroundOverrideEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settings.wifiDropGuardEnabled.collect { enabled ->
                _uiState.update { it.copy(wifiDropGuardEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settings.displayUnit.collect { unit ->
                _uiState.update { it.copy(displayUnit = unit) }
            }
        }
        viewModelScope.launch {
            settings.showSpeedInNotification.collect { enabled ->
                _uiState.update { it.copy(showSpeedInNotification = enabled) }
            }
        }
    }

    fun onScreenResumed() {
        val ignoring = PermissionHelper.isIgnoringBatteryOptimizations(context)
        val notificationsGranted = PermissionHelper.hasNotificationPermission(context)
        _uiState.update {
            it.copy(
                ignoringBatteryOptimizations = ignoring,
                hasNotificationPermission = notificationsGranted,
                hasUsageAccess = PermissionHelper.hasUsageAccess(context),
            )
        }
        val updateState = _uiState.value.updateState
        val pending = (updateState as? UpdateUiState.PermissionRequired)?.info
            ?: container.updateStateHolder.pendingInstallUpdate.value
        if (pending != null &&
            container.appUpdateManager.hasDownloadedUpdate() &&
            container.appUpdateManager.canRequestPackageInstalls()
        ) {
            launchInstall(pending)
        }
    }

    fun checkForUpdates() {
        val current = _uiState.value.updateState
        if (current is UpdateUiState.Checking || current is UpdateUiState.Downloading) return
        viewModelScope.launch {
            _uiState.update { it.copy(updateState = UpdateUiState.Checking) }
            val result = try {
                container.appUpdateManager.checkForUpdate(BuildConfig.VERSION_CODE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK)
            }
            container.updateStateHolder.syncFromManualCheck(result)
            _uiState.update { state ->
                state.copy(
                    updateState = when (result) {
                        UpdateCheckResult.UpToDate -> UpdateUiState.UpToDate
                        is UpdateCheckResult.Available -> UpdateUiState.Available(result.info)
                        is UpdateCheckResult.Failed -> UpdateUiState.Error(
                            if (result.reason == UpdateCheckFailure.NETWORK) {
                                R.string.settings_update_error_network
                            } else {
                                R.string.settings_update_error_invalid
                            },
                        )
                    },
                )
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = (_uiState.value.updateState as? UpdateUiState.Available)?.info ?: return
        container.updateStateHolder.setPendingInstallUpdate(info)
        viewModelScope.launch {
            _uiState.update { it.copy(updateState = UpdateUiState.Downloading(0f)) }
            val result = try {
                container.appUpdateManager.downloadUpdate(info) { progress ->
                    _uiState.update { state ->
                        if (state.updateState is UpdateUiState.Downloading) {
                            state.copy(updateState = UpdateUiState.Downloading(progress))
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
                    _uiState.update { state ->
                        state.copy(
                            updateState = UpdateUiState.Error(
                                messageRes = when (result.reason) {
                                    UpdateDownloadFailure.NETWORK -> R.string.settings_update_error_network
                                    UpdateDownloadFailure.CHECKSUM_MISMATCH,
                                    UpdateDownloadFailure.MISSING_CHECKSUM,
                                    -> R.string.settings_update_error_checksum
                                    UpdateDownloadFailure.INVALID_URL,
                                    UpdateDownloadFailure.IO,
                                    -> R.string.settings_update_error_download
                                },
                                retryInfo = info,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun retryDownloadUpdate() {
        val retryInfo = (_uiState.value.updateState as? UpdateUiState.Error)?.retryInfo
        if (retryInfo != null) {
            _uiState.update { it.copy(updateState = UpdateUiState.Available(retryInfo)) }
            downloadAndInstallUpdate()
        } else {
            checkForUpdates()
        }
    }

    fun openInstallPermissionSettings() {
        if (!container.appUpdateManager.openInstallPermissionSettings()) {
            _uiState.update {
                it.copy(updateState = UpdateUiState.Error(R.string.settings_update_error_install))
            }
        }
    }

    /**
     * Serializes installer launches. A screen resume can race the download coroutine
     * that just completed, and two concurrent installs would activate the temporary
     * installer bypass twice.
     */
    private fun launchInstall(info: UpdateInfo) {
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

    private suspend fun finishInstall(info: UpdateInfo) {
        val outcome = withContext(Dispatchers.IO) {
            val packages = TemporaryInstallerBypass.discoverInstalledPackages(context)
            if (packages.isNotEmpty()) {
                val generation = container.temporaryInstallerBypass.activateAndAwaitApplied(packages)
                container.temporaryInstallerBypass.markInstallerLaunched(generation)
            }
            container.appUpdateManager.installDownloadedUpdate(info.sha256)
        }
        when (outcome) {
            InstallOutcome.INSTALLER_OPENED -> {
                container.updateStateHolder.setPendingInstallUpdate(null)
                _uiState.update {
                    it.copy(
                        updateState = UpdateUiState.Idle,
                        messageRes = R.string.settings_update_install_opened,
                    )
                }
            }
            InstallOutcome.PERMISSION_SETTINGS_OPENED -> {
                container.updateStateHolder.setPendingInstallUpdate(info)
                _uiState.update {
                    it.copy(updateState = UpdateUiState.PermissionRequired(info))
                }
            }
            InstallOutcome.FAILED -> {
                container.updateStateHolder.setPendingInstallUpdate(null)
                _uiState.update {
                    it.copy(updateState = UpdateUiState.Error(R.string.settings_update_error_install))
                }
            }
        }
    }

    /** Runs a persistence write and surfaces one Arabic error instead of crashing. */
    private fun persist(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(messageRes = R.string.settings_save_failed) }
            }
        }
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        persist { container.settingsRepository.setAutoStartOnBoot(enabled) }
    }

    fun setPackageAlertsEnabled(enabled: Boolean) {
        persist { container.settingsRepository.setPackageAlertsEnabled(enabled) }
    }

    fun setAnomalyAlertsEnabled(enabled: Boolean) {
        persist { container.settingsRepository.setAnomalyAlertsEnabled(enabled) }
    }

    fun setForegroundOverrideEnabled(enabled: Boolean) {
        persist { container.settingsRepository.setForegroundOverrideEnabled(enabled) }
    }

    fun setWifiDropGuardEnabled(enabled: Boolean) {
        persist {
            container.settingsRepository.setWifiDropGuardEnabled(enabled)
            if (!enabled) {
                // Restore the speed saved before the guard instead of leaving the
                // temporary 64 Kbps throttle applied with no way back.
                container.networkSpeedCoordinator.restoreGuardIfActive()
            }
        }
    }

    fun setDisplayUnit(unit: DisplayUnit) {
        persist {
            container.settingsRepository.setDisplayUnit(unit)
            // The widget formats its numbers with the same setting.
            NetpilotWidgetProvider.requestUpdate(context)
        }
    }

    fun setShowSpeedInNotification(enabled: Boolean) {
        persist { container.settingsRepository.setShowSpeedInNotification(enabled) }
    }

    /**
     * Deletes all usage logs under the sync mutex, then verifies the logs are
     * actually empty while firewall rules and packages remain untouched.
     */
    fun deleteAllUsageLogs() {
        if (_uiState.value.isDeletingLogs) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeletingLogs = true, messageRes = null) }
            val verified = try {
                val packagesBefore = container.packageRepository.getPackages().size
                val rulesBefore = container.firewallRepository.getRules().size
                val cleared = container.trafficSyncManager.deleteAllUsageLogs()
                val packagesAfter = container.packageRepository.getPackages().size
                val rulesAfter = container.firewallRepository.getRules().size
                cleared && packagesAfter == packagesBefore && rulesAfter == rulesBefore
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            _uiState.update {
                it.copy(
                    isDeletingLogs = false,
                    messageRes = if (verified) R.string.settings_delete_done else R.string.settings_delete_failed,
                )
            }
        }
    }

    fun consumeMessage(expectedRes: Int? = null) {
        _uiState.update { state ->
            if (expectedRes == null || state.messageRes == expectedRes) {
                state.copy(messageRes = null)
            } else {
                state
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
