package com.netpilot.app.data.update

import android.os.SystemClock
import com.netpilot.app.domain.model.UpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Session-scoped holder for the silent update check (AGENTS.md M6 exception,
 * docs/06-ui-screens.md, docs/07-database-privacy.md).
 *
 * - At most one automatic `version.json` request per [CHECK_INTERVAL_MS] (15 minutes),
 *   tracked only in memory with [lastSuccessfulCheckAtMs]. Nothing is written to Room or
 *   DataStore, and the cooldown resets when the process dies.
 * - A failed check (network/parse) does NOT update [lastSuccessfulCheckAtMs], so the next
 *   Dashboard resume retries automatically.
 * - Repeated calls before the cooldown ends never hit the network again (for example when
 *   switching tabs).
 * - Silent on no network or when the app is up to date (state stays null).
 * - Exposes [availableUpdate] only when a newer version is published.
 * - [dismiss] hides the banner for the current session only; nothing is persisted.
 */
class UpdateStateHolder(
    private val checker: suspend (currentVersionCode: Int) -> UpdateCheckResult,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(appUpdateManager: AppUpdateManager) : this(
        checker = appUpdateManager::checkForUpdate,
        clock = SystemClock::elapsedRealtime,
    )

    private val _availableUpdate = MutableStateFlow<UpdateInfo?>(null)
    val availableUpdate: StateFlow<UpdateInfo?> = _availableUpdate.asStateFlow()

    private val _pendingInstallUpdate = MutableStateFlow<UpdateInfo?>(null)
    val pendingInstallUpdate: StateFlow<UpdateInfo?> = _pendingInstallUpdate.asStateFlow()

    private val checkMutex = Mutex()
    private val stateLock = Any()

    /** Time of the last successful automatic check (UpToDate or Available); memory only. */
    private var lastSuccessfulCheckAtMs: Long? = null
    private var dismissedVersionCode: Int? = null

    /**
     * Runs the silent check when it is due. Never throws for network/parse failures: a
     * failure is ignored, does not start the cooldown, and is retried on the next call.
     */
    suspend fun checkSilentlyIfNeeded(currentVersionCode: Int): UpdateInfo? = checkMutex.withLock {
        val shouldRun = synchronized(stateLock) {
            val last = lastSuccessfulCheckAtMs
            val now = clock()
            last == null || now < last || now - last >= CHECK_INTERVAL_MS
        }
        if (!shouldRun) return _availableUpdate.value

        val result = try {
            checker(currentVersionCode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            UpdateCheckResult.Failed(UpdateCheckFailure.NETWORK)
        }
        if (result !is UpdateCheckResult.Failed) {
            val completedAt = clock()
            synchronized(stateLock) {
                lastSuccessfulCheckAtMs = completedAt
            }
        }
        applyResult(result, respectDismissal = true)
        (result as? UpdateCheckResult.Available)?.info
            ?.takeIf { it.versionCode != synchronized(stateLock) { dismissedVersionCode } }
    }

    /**
     * Applies the outcome of an explicit manual check from Settings so the Dashboard
     * banner reflects it immediately (docs/06-ui-screens.md). Shares [checkMutex] with the
     * silent check so a late silent result cannot overwrite a newer manual one.
     */
    suspend fun syncFromManualCheck(result: UpdateCheckResult) {
        checkMutex.withLock {
            applyResult(result, respectDismissal = false)
        }
    }

    fun setPendingInstallUpdate(info: UpdateInfo?) {
        _pendingInstallUpdate.value = info
    }

    /** Hides the update banner for the current app session. */
    fun dismiss() {
        synchronized(stateLock) {
            // Idempotent: a second dismiss must not forget the already dismissed version,
            // otherwise the next silent check would show the same banner again.
            val current = _availableUpdate.value ?: return
            dismissedVersionCode = current.versionCode
            _availableUpdate.value = null
        }
    }

    private fun applyResult(result: UpdateCheckResult, respectDismissal: Boolean) {
        synchronized(stateLock) {
            when (result) {
                is UpdateCheckResult.Available -> {
                    val dismissed = dismissedVersionCode
                    if (respectDismissal && dismissed == result.info.versionCode) {
                        // Keep the banner hidden until the user updates or checks manually.
                    } else {
                        dismissedVersionCode = null
                        _availableUpdate.value = result.info
                    }
                }
                UpdateCheckResult.UpToDate -> {
                    dismissedVersionCode = null
                    _availableUpdate.value = null
                }
                is UpdateCheckResult.Failed -> {
                    // Silent failure: keep the current banner state.
                }
            }
        }
    }

    companion object {
        /** In-memory cooldown between two automatic silent checks (15 minutes). */
        const val CHECK_INTERVAL_MS = 15L * 60L * 1000L
    }
}
