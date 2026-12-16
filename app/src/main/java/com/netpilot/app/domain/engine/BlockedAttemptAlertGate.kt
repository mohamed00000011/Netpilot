package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.NetworkType

/**
 * In-memory cooldown gate for blocked-app connection attempt notifications
 * (docs/02-requirements.md FW-06, docs/05-vpn-engine.md §6.8).
 *
 * - Each (packageName, networkType) pair alerts at most once per [alertCooldownMs].
 * - Tapping "Reject" mutes the pair for the longer [rejectMuteMs].
 * - Tapping "Allow" clears the mute/cooldown immediately.
 * - Nothing is persisted to Room or DataStore.
 */
class BlockedAttemptAlertGate(
    private val alertCooldownMs: Long = ALERT_COOLDOWN_MS,
    private val rejectMuteMs: Long = REJECT_MUTE_MS,
) {
    init {
        require(alertCooldownMs >= 0L) { "alertCooldownMs must be non-negative" }
        require(rejectMuteMs >= 0L) { "rejectMuteMs must be non-negative" }
    }

    private val mutedUntilMs = HashMap<String, Long>()

    /** Returns true and starts the alert cooldown when this attempt should notify. */
    @Synchronized
    fun tryNotify(packageName: String, networkType: NetworkType, nowMs: Long): Boolean {
        if (packageName.isBlank()) return false
        val key = key(packageName, networkType)
        val mutedUntil = mutedUntilMs[key] ?: return markAlert(key, nowMs)
        if (nowMs < mutedUntil) return false
        mutedUntilMs.remove(key)
        return markAlert(key, nowMs)
    }

    /** Suppresses notifications for the longer mute period after the user taps "Reject". */
    @Synchronized
    fun muteAfterReject(packageName: String, networkType: NetworkType, nowMs: Long) {
        if (packageName.isBlank()) return
        mutedUntilMs[key(packageName, networkType)] = safeAdd(nowMs, rejectMuteMs)
    }

    /** Clears any cooldown/mute after the user taps "Allow". */
    @Synchronized
    fun clear(packageName: String, networkType: NetworkType) {
        if (packageName.isBlank()) return
        mutedUntilMs.remove(key(packageName, networkType))
    }

    @Synchronized
    fun clearAll() {
        mutedUntilMs.clear()
    }

    /** True while notifications for this pair are muted at [nowMs]. */
    @Synchronized
    fun isMuted(packageName: String, networkType: NetworkType, nowMs: Long): Boolean {
        if (packageName.isBlank()) return false
        val mutedUntil = mutedUntilMs[key(packageName, networkType)] ?: return false
        if (nowMs >= mutedUntil) {
            mutedUntilMs.remove(key(packageName, networkType))
            return false
        }
        return true
    }

    private fun markAlert(key: String, nowMs: Long): Boolean {
        mutedUntilMs[key] = safeAdd(nowMs, alertCooldownMs)
        return true
    }

    private fun safeAdd(nowMs: Long, deltaMs: Long): Long =
        if (nowMs > Long.MAX_VALUE - deltaMs) Long.MAX_VALUE else nowMs + deltaMs

    private fun key(packageName: String, networkType: NetworkType): String =
        "$packageName|${networkType.name}"

    companion object {
        const val ALERT_COOLDOWN_MS = 10 * 60_000L
        const val REJECT_MUTE_MS = 30 * 60_000L
    }
}
