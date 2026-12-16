package com.netpilot.app.service.vpn

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.service.receiver.ScreenStateReceiver
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks the app currently visible on screen using UsageStatsManager.queryEvents()
 * (docs/05-vpn-engine.md §3). Polls only while the screen is on and degrades safely
 * when PACKAGE_USAGE_STATS is missing.
 */
class ForegroundAppTracker(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    private val lookbackMs: Long = DEFAULT_LOOKBACK_MS,
    private val graceMs: Long = DEFAULT_GRACE_MS,
) : AutoCloseable {

    private val appContext = context.applicationContext
    private val usageStatsManager = appContext.getSystemService(UsageStatsManager::class.java)
    private val packageManager = appContext.packageManager
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val lock = Any()

    private val state = AtomicReference(ForegroundEventFolder.initial(isScreenOn()))
    private val lastQueryEndMs = AtomicLong(0L)
    private val running = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val packagesForUidCache = ConcurrentHashMap<Int, List<String>>()

    @Volatile
    private var hasUsageAccess: Boolean = false

    private var scheduler: ScheduledExecutorService? = null

    @Volatile
    private var pollFuture: ScheduledFuture<*>? = null
    private var ignoredPackages: Set<String> = defaultIgnoredPackages()

    private val screenReceiver = ScreenStateReceiver { screenOn ->
        handleScreenState(screenOn)
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        ignoredPackages = defaultIgnoredPackages()
        registerScreenReceiver()
        val screenOn = isScreenOn()
        synchronized(lock) {
            state.set(ForegroundEventFolder.initial(screenOn))
            lastQueryEndMs.set(0L)
        }
        if (screenOn) {
            startTracking(initialLookback = true)
        } else {
            hasUsageAccess = false
        }
    }

    /** Called by ScreenStateReceiver (or tests) when the screen turns on/off. */
    fun handleScreenState(screenOn: Boolean) {
        if (!running.get()) return
        if (screenOn) {
            synchronized(lock) {
                state.set(ForegroundEventFolder.onScreenOn(state.get()))
                lastQueryEndMs.set(0L)
            }
            startTracking(initialLookback = true)
        } else {
            stopPolling()
            synchronized(lock) {
                state.set(ForegroundEventFolder.onScreenOff(state.get()))
            }
        }
    }

    fun isUidForeground(uid: Int, nowMs: Long = clock()): Boolean {
        if (!running.get()) return false
        val current = state.get()
        if (!current.screenOn) return false
        if (current.currentPackage == null && current.lastLeftPackage == null) return false
        val packages = packagesForUid(uid)
        if (packages.isEmpty()) return false
        return packages.any { pkg ->
            ForegroundEventFolder.isPackageForeground(current, pkg, nowMs, graceMs)
        }
    }

    fun snapshotState(): ForegroundTrackState = state.get()

    fun hasUsageAccessPermission(): Boolean = hasUsageAccess

    fun invalidatePackageCache() {
        packagesForUidCache.clear()
    }

    override fun close() {
        stop()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        stopPolling()
        unregisterScreenReceiver()
        scheduler?.shutdownNow()
        scheduler = null
        synchronized(lock) {
            state.set(ForegroundEventFolder.initial(false))
        }
    }

    private fun startTracking(initialLookback: Boolean) {
        val granted = PermissionHelper.hasUsageAccess(appContext)
        hasUsageAccess = granted
        if (!granted) {
            stopPolling()
            return
        }
        val existing = scheduler ?: Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "Netpilot-ForegroundTracker").apply { isDaemon = true }
        }.also { scheduler = it }

        pollFuture?.cancel(false)
        pollFuture = if (initialLookback) {
            // Query immediately once, then continue every second while screen is on.
            existing.scheduleWithFixedDelay(
                { runScan() },
                0L,
                pollIntervalMs,
                TimeUnit.MILLISECONDS,
            )
        } else {
            existing.scheduleWithFixedDelay(
                { runScan() },
                pollIntervalMs,
                pollIntervalMs,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun stopPolling() {
        pollFuture?.cancel(false)
        pollFuture = null
    }

    private fun runScan() {
        if (!running.get()) return
        val currentState = state.get()
        if (!currentState.screenOn) return
        if (!PermissionHelper.hasUsageAccess(appContext)) {
            hasUsageAccess = false
            stopPolling()
            return
        }
        hasUsageAccess = true
        val manager = usageStatsManager ?: return
        val now = clock()
        val previousEnd = lastQueryEndMs.get()
        val from = if (previousEnd <= 0L) (now - lookbackMs).coerceAtLeast(0L) else previousEnd
        if (from > now) {
            lastQueryEndMs.set(now)
            return
        }
        val usageEvents = try {
            manager.queryEvents(from, now + 1L)
        } catch (_: SecurityException) {
            hasUsageAccess = false
            stopPolling()
            return
        } catch (_: RuntimeException) {
            return
        } ?: return

        val resumed = ArrayList<Pair<Long, String>>()
        val event = UsageEvents.Event()
        @Suppress("DEPRECATION")
        while (usageEvents.hasNextEvent()) {
            if (!usageEvents.getNextEvent(event)) break
            val type = event.eventType
            @Suppress("DEPRECATION")
            val isForeground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                type == UsageEvents.Event.ACTIVITY_RESUMED ||
                    type == UsageEvents.Event.MOVE_TO_FOREGROUND
            } else {
                type == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (isForeground) {
                val pkg = event.packageName
                if (!pkg.isNullOrBlank()) {
                    resumed.add(event.timeStamp to pkg)
                }
            }
        }

        synchronized(lock) {
            var updated = state.get()
            resumed.sortBy { it.first }
            for ((timestamp, pkg) in resumed) {
                updated = ForegroundEventFolder.onForegroundEvent(
                    state = updated,
                    packageName = pkg,
                    eventAtMs = timestamp,
                    ignoredPackages = ignoredPackages,
                )
            }
            state.set(updated)
            lastQueryEndMs.set(now)
        }
    }

    private fun packagesForUid(uid: Int): List<String> {
        packagesForUidCache[uid]?.let { return it }
        val packages = try {
            packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
        packagesForUidCache[uid] = packages
        return packages
    }

    private fun defaultIgnoredPackages(): Set<String> {
        val ignored = HashSet<String>()
        ignored.addAll(BASE_IGNORED_PACKAGES)
        try {
            val imm = appContext.getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.forEach { info -> ignored.add(info.packageName) }
        } catch (_: RuntimeException) {
            // Safe fallback; IME overlays may still be filtered by the base list.
        }
        try {
            val defaultIme = Settings.Secure.getString(
                appContext.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD,
            )
            if (!defaultIme.isNullOrBlank()) {
                defaultIme.substringBefore('/').takeIf { it.isNotBlank() }?.let { ignored.add(it) }
            }
        } catch (_: RuntimeException) {
            // Ignore; not required for tracking.
        }
        return ignored
    }

    private fun isScreenOn(): Boolean {
        return try {
            powerManager?.isInteractive ?: true
        } catch (_: RuntimeException) {
            true
        }
    }

    private fun registerScreenReceiver() {
        if (!receiverRegistered.compareAndSet(false, true)) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(screenReceiver, filter)
            }
        } catch (_: RuntimeException) {
            receiverRegistered.set(false)
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered.compareAndSet(true, false)) return
        try {
            appContext.unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        } catch (_: RuntimeException) {
            // Never crash service teardown.
        }
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS = 1_000L
        const val DEFAULT_LOOKBACK_MS = 24L * 60L * 60L * 1_000L
        const val DEFAULT_GRACE_MS = 2_500L
        private val BASE_IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
        )
    }
}
