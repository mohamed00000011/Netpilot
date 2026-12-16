package com.netpilot.app.domain.repository

import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.FirewallMode
import kotlinx.coroutines.flow.Flow

data class WifiDropGuardState(
    val active: Boolean = false,
    val prevEnabled: Boolean = false,
    val prevDownloadKbps: Int = 0,
    val prevUploadKbps: Int = 0,
)

interface SettingsRepository {
    val firewallMode: Flow<FirewallMode>
    val speedLimitEnabled: Flow<Boolean>
    val downloadLimitKbps: Flow<Int>
    val uploadLimitKbps: Flow<Int>
    val vpnEnabledDesired: Flow<Boolean>
    val vpnWasActive: Flow<Boolean>
    val autoStartOnBoot: Flow<Boolean>
    val anomalyAlertsEnabled: Flow<Boolean>
    val packageAlertsEnabled: Flow<Boolean>
    val blockedAttemptAlertsEnabled: Flow<Boolean>
    val wifiDropGuardEnabled: Flow<Boolean>
    val wifiDropGuardState: Flow<WifiDropGuardState>
    val showSpeedInNotification: Flow<Boolean>
    val speedSlidersLinked: Flow<Boolean>
    val displayUnit: Flow<DisplayUnit>
    val logsClearedAtMs: Flow<Long>

    suspend fun setFirewallMode(mode: FirewallMode)
    suspend fun setSpeedLimitEnabled(enabled: Boolean)
    suspend fun setDownloadLimitKbps(kbps: Int)
    suspend fun setUploadLimitKbps(kbps: Int)
    suspend fun setVpnEnabledDesired(enabled: Boolean)
    suspend fun setVpnWasActive(active: Boolean)
    suspend fun setAutoStartOnBoot(enabled: Boolean)
    suspend fun setAnomalyAlertsEnabled(enabled: Boolean)
    suspend fun setPackageAlertsEnabled(enabled: Boolean)
    suspend fun setBlockedAttemptAlertsEnabled(enabled: Boolean)
    suspend fun setWifiDropGuardEnabled(enabled: Boolean)
    suspend fun setWifiDropGuardState(state: WifiDropGuardState)
    suspend fun clearWifiDropGuardState()
    suspend fun setShowSpeedInNotification(enabled: Boolean)
    suspend fun setSpeedSlidersLinked(linked: Boolean)
    suspend fun setDisplayUnit(unit: DisplayUnit)
    suspend fun setLogsClearedAtMs(timestampMs: Long)
}
