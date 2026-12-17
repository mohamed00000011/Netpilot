package com.netpilot.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.netpilot.app.domain.engine.NetworkSpeedPolicy
import com.netpilot.app.domain.model.DisplayUnit
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.WifiDropGuardState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.netpilotDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "netpilot_prefs",
    // A corrupted prefs file must never crash the app: fall back to defaults instead.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Pure decoding of persisted preference values. Unknown enum names (downgrade or
 * corruption) fall back to the documented defaults, and speed limits are clamped
 * to the supported range so no consumer ever sees a negative or oversized rate.
 */
internal object SettingsPrefsCodec {

    fun displayUnit(raw: String?): DisplayUnit =
        runCatching { DisplayUnit.valueOf(raw ?: DisplayUnit.AUTO.name) }
            .getOrDefault(DisplayUnit.AUTO)

    /** `0` stays unlimited; positive rates are clamped to the supported range. */
    fun limitKbps(raw: Int?): Int = NetworkSpeedPolicy.sanitizeLimitKbps(raw ?: 0)
}

/**
 * Preferences DataStore implementation of [SettingsRepository].
 * Keys match docs/07-database-privacy.md §2.
 */
class SettingsDataStore(context: Context) : SettingsRepository {

    private val dataStore = context.applicationContext.netpilotDataStore

    // IO errors on a damaged file surface as empty preferences instead of crashing
    // every collector (the corruption handler above covers malformed content).
    private val safeData: Flow<Preferences> = dataStore.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    override val speedLimitEnabled: Flow<Boolean> =
        safeData.map { it[KEY_SPEED_LIMIT_ENABLED] ?: false }

    override val downloadLimitKbps: Flow<Int> =
        safeData.map { SettingsPrefsCodec.limitKbps(it[KEY_DOWNLOAD_LIMIT_KBPS]) }

    override val uploadLimitKbps: Flow<Int> =
        safeData.map { SettingsPrefsCodec.limitKbps(it[KEY_UPLOAD_LIMIT_KBPS]) }

    override val vpnEnabledDesired: Flow<Boolean> =
        safeData.map { it[KEY_VPN_ENABLED_DESIRED] ?: false }

    override val vpnWasActive: Flow<Boolean> =
        safeData.map { it[KEY_VPN_WAS_ACTIVE] ?: false }

    override val autoStartOnBoot: Flow<Boolean> =
        safeData.map { it[KEY_AUTO_START_ON_BOOT] ?: true }

    override val anomalyAlertsEnabled: Flow<Boolean> =
        safeData.map { it[KEY_ANOMALY_ALERTS_ENABLED] ?: true }

    override val packageAlertsEnabled: Flow<Boolean> =
        safeData.map { it[KEY_PACKAGE_ALERTS_ENABLED] ?: true }

    override val foregroundOverrideEnabled: Flow<Boolean> =
        safeData.map { it[KEY_FOREGROUND_OVERRIDE_ENABLED] ?: false }

    override val wifiDropGuardEnabled: Flow<Boolean> =
        safeData.map { it[KEY_WIFI_DROP_GUARD_ENABLED] ?: true }

    override val wifiDropGuardState: Flow<WifiDropGuardState> =
        safeData.map { prefs ->
            WifiDropGuardState(
                active = prefs[KEY_WIFI_DROP_GUARD_ACTIVE] ?: false,
                prevEnabled = prefs[KEY_WIFI_DROP_GUARD_PREV_ENABLED] ?: false,
                prevDownloadKbps = prefs[KEY_WIFI_DROP_GUARD_PREV_DOWN_KBPS] ?: 0,
                prevUploadKbps = prefs[KEY_WIFI_DROP_GUARD_PREV_UP_KBPS] ?: 0,
            )
        }

    override val showSpeedInNotification: Flow<Boolean> =
        safeData.map { it[KEY_SHOW_SPEED_IN_NOTIFICATION] ?: false }

    override val speedSlidersLinked: Flow<Boolean> =
        safeData.map { it[KEY_SPEED_SLIDERS_LINKED] ?: true }

    override val displayUnit: Flow<DisplayUnit> = safeData.map { prefs ->
        SettingsPrefsCodec.displayUnit(prefs[KEY_DISPLAY_UNIT])
    }

    override val logsClearedAtMs: Flow<Long> =
        safeData.map { it[KEY_LOGS_CLEARED_AT_MS] ?: 0L }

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

    override suspend fun setForegroundOverrideEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_FOREGROUND_OVERRIDE_ENABLED] = enabled }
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
        val KEY_SPEED_LIMIT_ENABLED = booleanPreferencesKey("speed_limit_enabled")
        val KEY_DOWNLOAD_LIMIT_KBPS = intPreferencesKey("download_limit_kbps")
        val KEY_UPLOAD_LIMIT_KBPS = intPreferencesKey("upload_limit_kbps")
        val KEY_VPN_ENABLED_DESIRED = booleanPreferencesKey("vpn_enabled_desired")
        val KEY_VPN_WAS_ACTIVE = booleanPreferencesKey("vpn_was_active")
        val KEY_AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val KEY_ANOMALY_ALERTS_ENABLED = booleanPreferencesKey("anomaly_alerts_enabled")
        val KEY_PACKAGE_ALERTS_ENABLED = booleanPreferencesKey("package_alerts_enabled")
        val KEY_FOREGROUND_OVERRIDE_ENABLED = booleanPreferencesKey("foreground_override_enabled")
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
