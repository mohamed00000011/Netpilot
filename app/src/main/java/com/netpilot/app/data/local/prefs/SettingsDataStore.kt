package com.netpilot.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.WifiDropGuardState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.netpilotDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "netpilot_prefs",
)

/**
 * Preferences DataStore implementation of [SettingsRepository].
 * Keys match docs/07-database-privacy.md §2.
 */
class SettingsDataStore(context: Context) : SettingsRepository {

    private val dataStore = context.applicationContext.netpilotDataStore

    override val firewallMode: Flow<FirewallMode> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_FIREWALL_MODE] ?: FirewallMode.BLACKLIST.name
        runCatching { FirewallMode.valueOf(raw) }.getOrDefault(FirewallMode.BLACKLIST)
    }

    override val speedLimitEnabled: Flow<Boolean> =
        dataStore.data.map { it[KEY_SPEED_LIMIT_ENABLED] ?: false }

    override val downloadLimitKbps: Flow<Int> =
        dataStore.data.map { it[KEY_DOWNLOAD_LIMIT_KBPS] ?: 0 }

    override val uploadLimitKbps: Flow<Int> =
        dataStore.data.map { it[KEY_UPLOAD_LIMIT_KBPS] ?: 0 }

    override val vpnEnabledDesired: Flow<Boolean> =
        dataStore.data.map { it[KEY_VPN_ENABLED_DESIRED] ?: false }

    override val vpnWasActive: Flow<Boolean> =
        dataStore.data.map { it[KEY_VPN_WAS_ACTIVE] ?: false }

    override val autoStartOnBoot: Flow<Boolean> =
        dataStore.data.map { it[KEY_AUTO_START_ON_BOOT] ?: true }

    override val anomalyAlertsEnabled: Flow<Boolean> =
        dataStore.data.map { it[KEY_ANOMALY_ALERTS_ENABLED] ?: true }

    override val packageAlertsEnabled: Flow<Boolean> =
        dataStore.data.map { it[KEY_PACKAGE_ALERTS_ENABLED] ?: true }

    override val blockedAttemptAlertsEnabled: Flow<Boolean> =
        dataStore.data.map { it[KEY_BLOCKED_ATTEMPT_ALERTS_ENABLED] ?: true }

    override val wifiDropGuardEnabled: Flow<Boolean> =
        dataStore.data.map { it[KEY_WIFI_DROP_GUARD_ENABLED] ?: true }

    override val wifiDropGuardState: Flow<WifiDropGuardState> =
        dataStore.data.map { prefs ->
            WifiDropGuardState(
                active = prefs[KEY_WIFI_DROP_GUARD_ACTIVE] ?: false,
                prevEnabled = prefs[KEY_WIFI_DROP_GUARD_PREV_ENABLED] ?: false,
                prevDownloadKbps = prefs[KEY_WIFI_DROP_GUARD_PREV_DOWN_KBPS] ?: 0,
                prevUploadKbps = prefs[KEY_WIFI_DROP_GUARD_PREV_UP_KBPS] ?: 0,
            )
        }

    override val showSpeedInNotification: Flow<Boolean> =
        dataStore.data.map { it[KEY_SHOW_SPEED_IN_NOTIFICATION] ?: false }

    override val speedSlidersLinked: Flow<Boolean> =
        dataStore.data.map { it[KEY_SPEED_SLIDERS_LINKED] ?: true }

    override val displayUnit: Flow<DisplayUnit> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_DISPLAY_UNIT] ?: DisplayUnit.AUTO.name
        runCatching { DisplayUnit.valueOf(raw) }.getOrDefault(DisplayUnit.AUTO)
    }

    override val logsClearedAtMs: Flow<Long> =
        dataStore.data.map { it[KEY_LOGS_CLEARED_AT_MS] ?: 0L }

    override suspend fun setFirewallMode(mode: FirewallMode) {
        dataStore.edit { it[KEY_FIREWALL_MODE] = mode.name }
    }

    override suspend fun setSpeedLimitEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SPEED_LIMIT_ENABLED] = enabled }
    }

    override suspend fun setDownloadLimitKbps(kbps: Int) {
        dataStore.edit { it[KEY_DOWNLOAD_LIMIT_KBPS] = kbps }
    }

    override suspend fun setUploadLimitKbps(kbps: Int) {
        dataStore.edit { it[KEY_UPLOAD_LIMIT_KBPS] = kbps }
    }

    override suspend fun setVpnEnabledDesired(enabled: Boolean) {
        dataStore.edit { it[KEY_VPN_ENABLED_DESIRED] = enabled }
    }

    override suspend fun setVpnWasActive(active: Boolean) {
        dataStore.edit { it[KEY_VPN_WAS_ACTIVE] = active }
    }

    override suspend fun setAutoStartOnBoot(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_START_ON_BOOT] = enabled }
    }

    override suspend fun setAnomalyAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ANOMALY_ALERTS_ENABLED] = enabled }
    }

    override suspend fun setPackageAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_PACKAGE_ALERTS_ENABLED] = enabled }
    }

    override suspend fun setBlockedAttemptAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_BLOCKED_ATTEMPT_ALERTS_ENABLED] = enabled }
    }

    override suspend fun setWifiDropGuardEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WIFI_DROP_GUARD_ENABLED] = enabled }
    }

    override suspend fun setWifiDropGuardState(state: WifiDropGuardState) {
        dataStore.edit {
            it[KEY_WIFI_DROP_GUARD_ACTIVE] = state.active
            it[KEY_WIFI_DROP_GUARD_PREV_ENABLED] = state.prevEnabled
            it[KEY_WIFI_DROP_GUARD_PREV_DOWN_KBPS] = state.prevDownloadKbps
            it[KEY_WIFI_DROP_GUARD_PREV_UP_KBPS] = state.prevUploadKbps
        }
    }

    override suspend fun clearWifiDropGuardState() {
        dataStore.edit {
            it[KEY_WIFI_DROP_GUARD_ACTIVE] = false
            it[KEY_WIFI_DROP_GUARD_PREV_ENABLED] = false
            it[KEY_WIFI_DROP_GUARD_PREV_DOWN_KBPS] = 0
            it[KEY_WIFI_DROP_GUARD_PREV_UP_KBPS] = 0
        }
    }

    override suspend fun setShowSpeedInNotification(enabled: Boolean) {
        dataStore.edit { it[KEY_SHOW_SPEED_IN_NOTIFICATION] = enabled }
    }

    override suspend fun setSpeedSlidersLinked(linked: Boolean) {
        dataStore.edit { it[KEY_SPEED_SLIDERS_LINKED] = linked }
    }

    override suspend fun setDisplayUnit(unit: DisplayUnit) {
        dataStore.edit { it[KEY_DISPLAY_UNIT] = unit.name }
    }

    override suspend fun setLogsClearedAtMs(timestampMs: Long) {
        dataStore.edit { it[KEY_LOGS_CLEARED_AT_MS] = timestampMs }
    }

    private companion object {
        val KEY_FIREWALL_MODE = stringPreferencesKey("firewall_mode")
        val KEY_SPEED_LIMIT_ENABLED = booleanPreferencesKey("speed_limit_enabled")
        val KEY_DOWNLOAD_LIMIT_KBPS = intPreferencesKey("download_limit_kbps")
        val KEY_UPLOAD_LIMIT_KBPS = intPreferencesKey("upload_limit_kbps")
        val KEY_VPN_ENABLED_DESIRED = booleanPreferencesKey("vpn_enabled_desired")
        val KEY_VPN_WAS_ACTIVE = booleanPreferencesKey("vpn_was_active")
        val KEY_AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val KEY_ANOMALY_ALERTS_ENABLED = booleanPreferencesKey("anomaly_alerts_enabled")
        val KEY_PACKAGE_ALERTS_ENABLED = booleanPreferencesKey("package_alerts_enabled")
        val KEY_BLOCKED_ATTEMPT_ALERTS_ENABLED = booleanPreferencesKey("blocked_attempt_alerts_enabled")
        val KEY_WIFI_DROP_GUARD_ENABLED = booleanPreferencesKey("wifi_drop_guard_enabled")
        val KEY_WIFI_DROP_GUARD_ACTIVE = booleanPreferencesKey("wifi_drop_guard_active")
        val KEY_WIFI_DROP_GUARD_PREV_ENABLED = booleanPreferencesKey("wifi_drop_guard_prev_enabled")
        val KEY_WIFI_DROP_GUARD_PREV_DOWN_KBPS = intPreferencesKey("wifi_drop_guard_prev_down_kbps")
        val KEY_WIFI_DROP_GUARD_PREV_UP_KBPS = intPreferencesKey("wifi_drop_guard_prev_up_kbps")
        val KEY_SHOW_SPEED_IN_NOTIFICATION = booleanPreferencesKey("show_speed_in_notification")
        val KEY_SPEED_SLIDERS_LINKED = booleanPreferencesKey("speed_sliders_linked")
        val KEY_DISPLAY_UNIT = stringPreferencesKey("display_unit")
        val KEY_LOGS_CLEARED_AT_MS = longPreferencesKey("logs_cleared_at_ms")
    }
}
