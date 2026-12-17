package com.netpilot.app.service.vpn

/**
 * Immutable foreground-tracking state. Pure Kotlin so it can be unit-tested on the JVM.
 */
data class ForegroundTrackState(
    val screenOn: Boolean = true,
    val currentPackage: String? = null,
    val lastLeftPackage: String? = null,
    val lastLeftAtMs: Long = 0L,
)

/**
 * Pure reducer for UsageStats foreground events (docs/05-vpn-engine.md §3):
 * - overlay/system packages are ignored (they do not replace the real foreground app);
 * - when the screen turns off there is no foreground app (background blocking is immediate);
 * - a short grace period applies after an app leaves the foreground.
 */
object ForegroundEventFolder {

    fun initial(screenOn: Boolean): ForegroundTrackState =
        ForegroundTrackState(screenOn = screenOn)

    fun onScreenOn(state: ForegroundTrackState): ForegroundTrackState =
        state.copy(
            screenOn = true,
            currentPackage = null,
            lastLeftPackage = null,
            lastLeftAtMs = 0L,
        )

    fun onScreenOff(state: ForegroundTrackState): ForegroundTrackState =
        state.copy(
            screenOn = false,
            currentPackage = null,
            lastLeftPackage = null,
            lastLeftAtMs = 0L,
        )

    fun onForegroundEvent(
        state: ForegroundTrackState,
        packageName: String,
        eventAtMs: Long,
        ignoredPackages: Set<String>,
    ): ForegroundTrackState {
        if (!state.screenOn) return state
        if (packageName.isBlank() || packageName in ignoredPackages) return state
        if (packageName == state.currentPackage) return state
        val previous = state.currentPackage
        return state.copy(
            currentPackage = packageName,
            lastLeftPackage = previous ?: state.lastLeftPackage,
            lastLeftAtMs = if (previous != null) eventAtMs else state.lastLeftAtMs,
        )
    }

    fun isPackageForeground(
        state: ForegroundTrackState,
        packageName: String,
        nowMs: Long,
        graceMs: Long,
    ): Boolean {
        if (!state.screenOn) return false
        if (state.currentPackage == packageName) return true
        if (state.lastLeftPackage == packageName) {
            val elapsed = nowMs - state.lastLeftAtMs
            if (elapsed in 0..graceMs) return true
        }
        return false
    }

    /**
     * Secondary users/profiles (work profile, cloned apps) get UIDs of
     * `userId * 100_000 + appId`, while `UsageStatsManager.queryEvents()` only reports the
     * calling user's events. Their foreground state is therefore unobservable here.
     */
    fun isUnobservableProfileUid(uid: Int): Boolean = uid >= PER_USER_UID_RANGE

    private const val PER_USER_UID_RANGE = 100_000
}
