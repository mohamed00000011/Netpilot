package com.netpilot.app.data.update

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import com.netpilot.app.domain.engine.FirewallPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.LinkedHashSet

/**
 * In-memory-only temporary firewall & VPN bypass used exclusively while launching the
 * Android/OEM system package installer for an in-app update (docs/02-requirements.md FW-02,
 * docs/03-android-feasibility.md §2ح).
 *
 * Saved Room `firewall_rules` are never mutated. The temporary allowance is cleared when:
 * - The update succeeds (process replacement via ACTION_MY_PACKAGE_REPLACED resets memory).
 * - The user closes the installer and returns to Netpilot (`onHostResumed`).
 * - The VPN stops (`onVpnStopped`).
 * - The bounded safety timeout ([timeoutMs]) expires.
 */
class TemporaryInstallerBypass(
    private val scope: CoroutineScope,
    private val isVpnRunning: () -> Boolean,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val applyWaitTimeoutMs: Long = DEFAULT_APPLY_WAIT_TIMEOUT_MS,
) {
    data class BypassState(
        val generation: Long = 0L,
        val packages: Set<String> = emptySet(),
    )

    private val lock = Any()
    private val _state = MutableStateFlow(BypassState())
    val state: StateFlow<BypassState> = _state.asStateFlow()

    private val appliedGeneration = MutableStateFlow(0L)
    private var timeoutJob: Job? = null
    private var pausedSinceLaunch: Boolean = false
    private var launchedAtMs: Long? = null

    /**
     * Activates a temporary bypass for [packages] and suspends until [NetpilotVpnService]
     * has applied it (rebuilding `tun0` if needed) or [applyWaitTimeoutMs] / VPN stop occurs.
     * Returns the assigned generation token, or `0L` if [packages] is empty.
     */
    suspend fun activateAndAwaitApplied(packages: Set<String>): Long {
        if (packages.isEmpty()) return 0L
        val snapshotSet = packages.toSet()
        val gen: Long
        synchronized(lock) {
            gen = _state.value.generation + 1L
            timeoutJob?.cancel()
            pausedSinceLaunch = false
            launchedAtMs = null
            _state.value = BypassState(generation = gen, packages = snapshotSet)
            timeoutJob = scope.launch {
                delay(timeoutMs)
                clearIfGeneration(gen)
            }
        }
        if (!isVpnRunning()) {
            markApplied(gen)
            return gen
        }
        withTimeoutOrNull(applyWaitTimeoutMs) {
            combine(_state, appliedGeneration) { currentState, appliedGen ->
                appliedGen >= gen || currentState.generation != gen || !isVpnRunning()
            }.first { ready -> ready }
        }
        return gen
    }

    /** Records that the system installer Activity was actually launched for [generation]. */
    fun markInstallerLaunched(generation: Long) {
        if (generation <= 0L) return
        synchronized(lock) {
            val current = _state.value
            if (current.generation == generation && current.packages.isNotEmpty()) {
                launchedAtMs = clock()
                pausedSinceLaunch = false
            }
        }
    }

    /** Called by [NetpilotVpnService] after finishing config/TUN application for [generation]. */
    fun markApplied(generation: Long) {
        synchronized(lock) {
            if (generation > appliedGeneration.value) {
                appliedGeneration.value = generation
            }
        }
    }

    fun onHostPaused() {
        synchronized(lock) {
            if (_state.value.packages.isNotEmpty()) {
                pausedSinceLaunch = true
            }
        }
    }

    /**
     * Revokes the temporary bypass when the user returns to Netpilot after pausing for the
     * system installer, provided we are not still waiting on unknown-app-sources permission.
     */
    fun onHostResumed(hasPendingInstall: Boolean) {
        if (hasPendingInstall) return
        val shouldClear = synchronized(lock) {
            val current = _state.value
            if (current.packages.isEmpty() || !pausedSinceLaunch) {
                false
            } else {
                val launchedAt = launchedAtMs
                launchedAt == null || clock() - launchedAt >= 0L
            }
        }
        if (shouldClear) {
            clear()
        }
    }

    fun onVpnStopped() {
        clear()
    }

    fun clearIfGeneration(generation: Long) {
        if (generation <= 0L) return
        synchronized(lock) {
            if (_state.value.generation == generation) {
                clearLocked()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            clearLocked()
        }
    }

    private fun clearLocked() {
        timeoutJob?.cancel()
        timeoutJob = null
        pausedSinceLaunch = false
        launchedAtMs = null
        val current = _state.value
        if (current.packages.isNotEmpty()) {
            val nextGen = current.generation + 1L
            _state.value = BypassState(generation = nextGen, packages = emptySet())
            if (nextGen > appliedGeneration.value) {
                appliedGeneration.value = nextGen
            }
        } else if (current.generation > appliedGeneration.value) {
            appliedGeneration.value = current.generation
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 180_000L
        const val DEFAULT_APPLY_WAIT_TIMEOUT_MS = 2_500L

        fun discoverInstalledPackages(context: Context): Set<String> {
            val pm = context.packageManager
            val result = LinkedHashSet<String>()
            for (pkg in FirewallPolicy.KNOWN_INSTALLER_SCANNER_PACKAGES) {
                try {
                    pm.getPackageInfo(pkg, 0)
                    result.add(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                    // Not installed on this device.
                }
            }
            try {
                val permissions = arrayOf(
                    "android.permission.PACKAGE_VERIFICATION_AGENT",
                    Manifest.permission.INSTALL_PACKAGES,
                )
                val agents = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackagesHoldingPermissions(permissions, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackagesHoldingPermissions(permissions, 0)
                }
                for (info in agents.orEmpty()) {
                    result.add(info.packageName)
                }
            } catch (_: RuntimeException) {
                // Ignore devices without this query support.
            }
            // Also include whichever package actually handles APK installation on this
            // device (OEM installers are not always in the known list).
            try {
                val probe = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(
                        Uri.parse("content://${context.packageName}.fileprovider/updates/netpilot-update.apk"),
                        "application/vnd.android.package-archive",
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val handlers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(probe, 0)
                }
                for (info in handlers.orEmpty()) {
                    info.activityInfo?.packageName?.let { result.add(it) }
                }
            } catch (_: RuntimeException) {
                // Ignore query failures; known packages still work.
            }
            return result
        }
    }
}
