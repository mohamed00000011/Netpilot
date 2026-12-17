package com.netpilot.app.data.repository

import com.netpilot.app.data.system.NetworkStateProvider
import com.netpilot.app.domain.engine.NetworkSpeedDecision
import com.netpilot.app.domain.engine.NetworkSpeedPolicy
import com.netpilot.app.domain.engine.WifiDropGuardDecision
import com.netpilot.app.domain.engine.WifiDropGuardPolicy
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.domain.repository.NetworkSpeedRuleRepository
import com.netpilot.app.domain.repository.SettingsRepository
import com.netpilot.app.domain.repository.WifiDropGuardState
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.service.vpn.VpnStateHolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates per-network speed rule application, new-network notifications,
 * and Wi-Fi Drop -> Mobile Guard throttling
 * (docs/02-requirements.md SPD-07..09; docs/05-vpn-engine.md §6.9, §6.10).
 */
class NetworkSpeedCoordinator(
    private val networkStateProvider: NetworkStateProvider,
    private val ruleRepository: NetworkSpeedRuleRepository,
    private val settingsRepository: SettingsRepository,
    private val notificationHelper: NotificationHelper,
) {
    private val mutex = Mutex()

    /**
     * Serializes every write to the speed settings (enabled / download / upload) between
     * the user actions and the Wi-Fi Drop Guard, so two multi-key updates can never
     * interleave into a mixed pair.
     */
    private val speedWriteMutex = Mutex()
    private val alertedKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var lastEvaluatedKey: String? = null
    @Volatile
    private var lastConnectedType: NetworkType? = null

    suspend fun onNetworkChanged(forceReevaluate: Boolean = false) {
        mutex.withLock {
            val type = networkStateProvider.currentType()
            if (type == null) {
                // Airplane mode / full disconnect ends any active Wi-Fi session so turning
                // Mobile data on later does not falsely trigger Wi-Fi Drop Guard.
                lastConnectedType = null
                speedWriteMutex.withLock { lastEvaluatedKey = null }
                return
            }

            val previousType = lastConnectedType
            lastConnectedType = type

            if (type == NetworkType.WIFI) {
                notificationHelper.cancelWifiDropGuardNotification()
            }

            val guardEnabled = settingsRepository.wifiDropGuardEnabled.first()
            val vpnActive = VpnStateHolder.state.value.running
            val guardDecision = WifiDropGuardPolicy.evaluate(
                previousType = previousType,
                currentType = type,
                guardEnabled = guardEnabled,
                vpnActive = vpnActive,
            )

            val rawId = networkStateProvider.currentIdentifier(type)
            val key = NetworkSpeedPolicy.buildNetworkKey(type, rawId)

            // The guard's state machine and the user's speed edits share this lock, so
            // every multi-key write happens as one serialized unit.
            speedWriteMutex.withLock {
                var guardState = settingsRepository.wifiDropGuardState.first()
                if (guardState.active && !guardEnabled) {
                    restorePreGuardSpeed(guardState)
                    guardState = WifiDropGuardState()
                }
                if (guardDecision is WifiDropGuardDecision.ActivateGuard) {
                    if (!guardState.active) {
                        settingsRepository.setWifiDropGuardState(
                            WifiDropGuardState(
                                active = true,
                                prevEnabled = settingsRepository.speedLimitEnabled.first(),
                                prevDownloadKbps = settingsRepository.downloadLimitKbps.first(),
                                prevUploadKbps = settingsRepository.uploadLimitKbps.first(),
                            ),
                        )
                    }
                    settingsRepository.setDownloadLimitKbps(guardDecision.limitKbps)
                    settingsRepository.setUploadLimitKbps(guardDecision.limitKbps)
                    settingsRepository.setSpeedLimitEnabled(true)
                    lastEvaluatedKey = key
                    notificationHelper.notifyWifiDropGuard()
                    return
                }

                if (key == null) {
                    if (guardState.active && type == NetworkType.WIFI) {
                        restorePreGuardSpeed(guardState)
                    }
                    lastEvaluatedKey = null
                    return
                }
                if (!forceReevaluate && key == lastEvaluatedKey) return
                lastEvaluatedKey = key

                val existing = ruleRepository.getRule(key)
                when (val decision = NetworkSpeedPolicy.evaluateNetworkChange(key, existing, alertedKeys)) {
                    is NetworkSpeedDecision.ApplyRule -> {
                        // Do not let a delayed mobile capability/subId resolution overwrite an
                        // active Wi-Fi Drop Guard while still on mobile data.
                        if (guardState.active && type == NetworkType.MOBILE) return
                        if (guardState.active) {
                            settingsRepository.clearWifiDropGuardState()
                        }
                        val rule = decision.rule
                        settingsRepository.setDownloadLimitKbps(rule.downloadLimitKbps)
                        settingsRepository.setUploadLimitKbps(rule.uploadLimitKbps)
                        settingsRepository.setSpeedLimitEnabled(rule.speedLimitEnabled)
                    }
                    is NetworkSpeedDecision.NotifyNewNetwork -> {
                        if (guardState.active) {
                            // Still on mobile: keep the active guard and do not send new-network alerts.
                            if (type == NetworkType.MOBILE) return
                            restorePreGuardSpeed(guardState)
                            guardState = WifiDropGuardState()
                        }
                        if (!vpnActive) return
                        val displayName = when (type) {
                            NetworkType.WIFI -> rawId.trim()
                            NetworkType.MOBILE -> networkStateProvider.mobileCarrierName()
                                ?.takeIf { it.isNotBlank() }
                                ?: rawId.trim()
                        }
                        val posted = notificationHelper.notifyNewNetworkSpeed(
                            networkKey = decision.networkKey,
                            displayName = displayName,
                            networkType = type,
                        )
                        if (posted) {
                            alertedKeys.add(decision.networkKey)
                        }
                    }
                    NetworkSpeedDecision.Ignore,
                    NetworkSpeedDecision.NoAction,
                    -> {
                        if (guardState.active && type == NetworkType.WIFI) {
                            restorePreGuardSpeed(guardState)
                        }
                    }
                }
            }
        }
    }

    /**
     * Serialized speed-settings write for user actions. Clears the Wi-Fi Drop Guard first
     * (the user explicitly chose new values) and updates only the provided keys, so two
     * actions can never interleave into a mixed download/upload pair.
     */
    suspend fun writeSpeed(
        enabled: Boolean? = null,
        downloadKbps: Int? = null,
        uploadKbps: Int? = null,
    ) {
        speedWriteMutex.withLock {
            clearGuardLocked()
            if (downloadKbps != null) settingsRepository.setDownloadLimitKbps(downloadKbps)
            if (uploadKbps != null) settingsRepository.setUploadLimitKbps(uploadKbps)
            if (enabled != null) settingsRepository.setSpeedLimitEnabled(enabled)
        }
    }

    /**
     * Restores the speed saved before the Wi-Fi Drop Guard and clears it. Used when the
     * user turns the guard feature off, so the temporary 64 Kbps throttle does not stay
     * applied with no way to know the previous values.
     */
    suspend fun restoreGuardIfActive() {
        speedWriteMutex.withLock {
            val guardState = settingsRepository.wifiDropGuardState.first()
            if (guardState.active) {
                restorePreGuardSpeed(guardState)
                notificationHelper.cancelWifiDropGuardNotification()
            }
        }
    }

    private suspend fun clearGuardLocked() {
        if (settingsRepository.wifiDropGuardState.first().active) {
            settingsRepository.clearWifiDropGuardState()
            notificationHelper.cancelWifiDropGuardNotification()
        }
    }

    suspend fun disableGuardLimit() {
        speedWriteMutex.withLock {
            settingsRepository.clearWifiDropGuardState()
            settingsRepository.setSpeedLimitEnabled(false)
            settingsRepository.setDownloadLimitKbps(0)
            settingsRepository.setUploadLimitKbps(0)
        }
    }

    suspend fun switchToNormalMobileMode() {
        speedWriteMutex.withLock {
            settingsRepository.clearWifiDropGuardState()
            val type = networkStateProvider.currentType()
            if (type == NetworkType.MOBILE) {
                val rawId = networkStateProvider.currentIdentifier(type)
                val key = NetworkSpeedPolicy.buildNetworkKey(type, rawId)
                val existing = key?.let { ruleRepository.getRule(it) }
                if (existing != null && existing.configuredByUser) {
                    settingsRepository.setDownloadLimitKbps(existing.downloadLimitKbps)
                    settingsRepository.setUploadLimitKbps(existing.uploadLimitKbps)
                    settingsRepository.setSpeedLimitEnabled(existing.speedLimitEnabled)
                    lastEvaluatedKey = key
                    return
                }
            }
            settingsRepository.setSpeedLimitEnabled(false)
            settingsRepository.setDownloadLimitKbps(0)
            settingsRepository.setUploadLimitKbps(0)
        }
    }

    /** Caller holds [speedWriteMutex]. Restores the pre-guard speed and clears the state. */
    private suspend fun restorePreGuardSpeed(guardState: WifiDropGuardState) {
        settingsRepository.clearWifiDropGuardState()
        settingsRepository.setDownloadLimitKbps(guardState.prevDownloadKbps)
        settingsRepository.setUploadLimitKbps(guardState.prevUploadKbps)
        settingsRepository.setSpeedLimitEnabled(guardState.prevEnabled)
    }
}
