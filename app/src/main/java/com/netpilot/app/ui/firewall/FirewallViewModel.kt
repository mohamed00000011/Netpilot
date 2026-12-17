package com.netpilot.app.ui.firewall

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.ByteTotals
import com.netpilot.app.domain.engine.FirewallBulkAction
import com.netpilot.app.domain.engine.FirewallBulkPolicy
import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.service.vpn.VpnStopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class FirewallFilter {
    ALL,
    BLOCKED,
    ALLOWED,
    SYSTEM,
}

data class FirewallAppRowUi(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val uid: Int,
    val allowWifi: Boolean,
    val allowMobile: Boolean,
    val blockBackground: Boolean,
    val icon: ImageBitmap?,
)

data class FirewallUiState(
    val isLoading: Boolean = true,
    val loadError: Boolean = false,
    val vpnRunning: Boolean = false,
    val stopReason: VpnStopReason = VpnStopReason.NONE,
    val hasUsageAccess: Boolean = true,
    val usagePromptVisible: Boolean = false,
    val hasBackgroundBlocking: Boolean = false,
    val query: String = "",
    val filter: FirewallFilter = FirewallFilter.ALL,
    val rows: List<FirewallAppRowUi> = emptyList(),
)

class FirewallViewModel(private val container: AppContainer) : ViewModel() {

    private val context = container.appContext
    private val _uiState = MutableStateFlow(
        FirewallUiState(hasUsageAccess = PermissionHelper.hasUsageAccess(context)),
    )
    val uiState: StateFlow<FirewallUiState> = _uiState.asStateFlow()

    private var entries: List<FirewallAppEntry> = emptyList()
    private val pendingEdits = ConcurrentHashMap<String, FirewallRule>()
    private val writeMutex = Mutex()
    private val iconCache = HashMap<String, ImageBitmap?>()
    private val iconLoading = HashSet<String>()
    private var usageByPackage: Map<String, Long> = emptyMap()
    private var usageByUid: Map<Int, Long> = emptyMap()
    private var usageRefreshJob: Job? = null
    private var rebuildGeneration = 0L
    private var observeJob: Job? = null
    private var rebuildJob: Job? = null

    init {
        startObservingRules()
        refreshUsageRanking()
        viewModelScope.launch {
            container.vpnController.state.collect { vpn ->
                _uiState.update { state ->
                    state.copy(
                        vpnRunning = vpn.running,
                        stopReason = vpn.stopReason,
                        hasUsageAccess = PermissionHelper.hasUsageAccess(context),
                    )
                }
            }
        }
    }

    private fun startObservingRules() {
        observeJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = false) }
        observeJob = viewModelScope.launch {
            try {
                container.firewallRepository.observeView().collect { appEntries ->
                    entries = if (pendingEdits.isEmpty()) {
                        appEntries
                    } else {
                        appEntries.map { entry ->
                            val pending = pendingEdits[entry.packageName]
                            if (pending != null) {
                                entry.copy(rule = pending, hasExplicitRule = true)
                            } else {
                                entry
                            }
                        }
                    }
                    _uiState.update { state ->
                        state.copy(isLoading = false, loadError = false)
                    }
                    rebuildAsync()
                    loadMissingIcons(appEntries)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, loadError = true) }
            }
        }
    }

    fun retryLoad() {
        startObservingRules()
    }

    fun onScreenResumed() {
        val granted = PermissionHelper.hasUsageAccess(context)
        _uiState.update { state ->
            state.copy(
                hasUsageAccess = granted,
                usagePromptVisible = if (granted) false else state.usagePromptVisible,
            )
        }
        refreshUsageRanking()
    }

    /**
     * Loads per-package totals for the last 30 days so the list is ordered by real
     * consumption (most used first). A failed read keeps the previous ranking.
     */
    private fun refreshUsageRanking() {
        usageRefreshJob?.cancel()
        usageRefreshJob = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val summaries = try {
                withContext(Dispatchers.IO) {
                    container.usageRepository.queryUsage(now - USAGE_RANKING_WINDOW_MS, now + 1L, null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            usageByPackage = summaries
                .groupBy { it.packageName }
                .mapValues { (_, rows) ->
                    rows.fold(0L) { acc, row -> ByteTotals.addSaturated(acc, row.totalBytes) }
                }
            // Shared UIDs (system apps, GMS...) are stored under a single uid key, so the
            // per-package map above misses them; keep a uid fallback for the ordering.
            usageByUid = summaries
                .groupBy { it.uid }
                .mapValues { (_, rows) ->
                    rows.fold(0L) { acc, row -> ByteTotals.addSaturated(acc, row.totalBytes) }
                }
            rebuild()
        }
    }

    fun setQuery(query: String) {
        if (_uiState.value.query == query) return
        _uiState.update { it.copy(query = query) }
        rebuild()
    }

    fun setFilter(filter: FirewallFilter) {
        if (_uiState.value.filter == filter) return
        _uiState.update { it.copy(filter = filter) }
        rebuild()
    }

    /** Applies one policy (Wi-Fi / mobile allowed or blocked) to a single app. */
    fun setNetworkPolicy(packageName: String, allowWifi: Boolean, allowMobile: Boolean) {
        updateEntryRule(packageName) { entry ->
            entry.rule.copy(
                allowWifi = allowWifi,
                allowMobile = allowMobile,
                packageName = entry.packageName,
                uid = entry.uid,
                isSystemApp = entry.isSystemApp,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    /** Blocks or allows this app's traffic while it runs in the background. */
    fun setBackgroundBlock(packageName: String, blocked: Boolean) {
        if (blocked && !_uiState.value.hasUsageAccess) {
            _uiState.update { it.copy(usagePromptVisible = true) }
        }
        updateEntryRule(packageName) { entry ->
            entry.rule.copy(
                packageName = entry.packageName,
                uid = entry.uid,
                isSystemApp = entry.isSystemApp,
                blockBackground = blocked,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    /** Allows every app on Wi-Fi and mobile data (background blocking is untouched). */
    fun allowAllApps() {
        applyBulk(FirewallBulkAction.ALLOW_ALL)
    }

    /** Blocks every app on Wi-Fi and mobile data, even while it is open. */
    fun blockAllApps() {
        applyBulk(FirewallBulkAction.BLOCK_ALL)
    }

    /** Blocks every app while it is in the background (independent of network rules). */
    fun blockAllBackground() {
        if (!_uiState.value.hasUsageAccess) {
            _uiState.update { it.copy(usagePromptVisible = true) }
        }
        applyBulk(FirewallBulkAction.BLOCK_BACKGROUND)
    }

    /** Blocks every app, but an app the user opens in front of them may use the network. */
    fun smartControl() {
        // The override needs to know the foreground app, so surface the same
        // usage-access prompt as the background block instead of silently doing nothing.
        if (!_uiState.value.hasUsageAccess) {
            _uiState.update { it.copy(usagePromptVisible = true) }
        }
        applyBulk(FirewallBulkAction.SMART_CONTROL)
    }

    private fun applyBulk(action: FirewallBulkAction) {
        val plan = FirewallBulkPolicy.plan(entries, action, System.currentTimeMillis())
        applyBulkRules(plan.rules, plan.foregroundOverride)
    }

    private fun applyBulkRules(updatedRules: List<FirewallRule>, foregroundOverride: Boolean? = null) {
        if (updatedRules.isEmpty()) return
        val byPackage = updatedRules.associateBy { it.packageName }
        for (rule in updatedRules) {
            pendingEdits[rule.packageName] = rule
        }
        entries = entries.map { entry ->
            val updated = byPackage[entry.packageName]
            if (updated != null) {
                entry.copy(rule = updated, hasExplicitRule = true)
            } else {
                entry
            }
        }
        rebuild()
        viewModelScope.launch {
            // Sequence the override switch before the rules so smart control can never
            // block everything for a moment while the "allow while open" setting is off.
            try {
                if (foregroundOverride != null) {
                    container.settingsRepository.setForegroundOverrideEnabled(foregroundOverride)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The rules still apply; the switch keeps its previous persisted value.
            }
            writeMutex.withLock {
                try {
                    container.firewallRepository.upsertRules(updatedRules)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    recoverAfterFailedWrite(updatedRules)
                } finally {
                    for (rule in updatedRules) {
                        if (pendingEdits[rule.packageName] == rule) {
                            pendingEdits.remove(rule.packageName)
                        }
                    }
                }
            }
        }
    }

    /**
     * A failed write must never crash the app and must not leave the optimistic rows
     * on screen: drop their pending values and re-read the database truth.
     */
    private fun recoverAfterFailedWrite(rules: List<FirewallRule>) {
        for (rule in rules) {
            if (pendingEdits[rule.packageName] == rule) {
                pendingEdits.remove(rule.packageName)
            }
        }
        startObservingRules()
    }

    fun startVpn() {
        _uiState.update { it.copy(stopReason = VpnStopReason.NONE) }
        container.vpnController.start()
    }

    fun stopVpn() {
        container.vpnController.stop()
    }

    private fun updateEntryRule(packageName: String, transform: (FirewallAppEntry) -> FirewallRule) {
        val index = entries.indexOfFirst { it.packageName == packageName }
        if (index < 0) return
        val entry = entries[index]
        val newRule = transform(entry)
        pendingEdits[packageName] = newRule
        val mutable = entries.toMutableList()
        mutable[index] = entry.copy(rule = newRule, hasExplicitRule = true)
        entries = mutable
        rebuild()
        viewModelScope.launch {
            writeMutex.withLock {
                try {
                    container.firewallRepository.upsertRule(newRule)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    recoverAfterFailedWrite(listOf(newRule))
                } finally {
                    if (pendingEdits[packageName] == newRule) {
                        pendingEdits.remove(packageName)
                    }
                }
            }
        }
    }

    private fun rebuild() {
        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            rebuildAsync()
        }
    }

    private suspend fun rebuildAsync() {
        val generation = ++rebuildGeneration
        val state = _uiState.value
        val snapshotEntries = entries
        val snapshotIcons = HashMap(iconCache)
        val snapshotUsage = usageByPackage
        val snapshotUsageByUid = usageByUid
        val computed = withContext(Dispatchers.Default) {
            val query = state.query.trim().lowercase()
            val filtered = snapshotEntries.filter { entry ->
                val passesFilter = when (state.filter) {
                    FirewallFilter.ALL -> true
                    FirewallFilter.SYSTEM -> entry.isSystemApp
                    FirewallFilter.BLOCKED -> isBlockedOnAnyNetwork(entry.rule)
                    FirewallFilter.ALLOWED -> !isBlockedOnAnyNetwork(entry.rule)
                }
                if (!passesFilter) return@filter false
                if (query.isEmpty()) return@filter true
                entry.label.lowercase().contains(query)
            }.sortedWith(
                compareByDescending<FirewallAppEntry> {
                    snapshotUsage[it.packageName] ?: snapshotUsageByUid[it.uid] ?: 0L
                }
                    .thenBy { it.label.lowercase() }
                    .thenBy { it.packageName },
            )

            val rows = filtered.map { entry ->
                val rule = entry.rule
                FirewallAppRowUi(
                    packageName = entry.packageName,
                    label = entry.label,
                    isSystemApp = entry.isSystemApp,
                    uid = entry.uid,
                    allowWifi = rule.allowWifi,
                    allowMobile = rule.allowMobile,
                    blockBackground = rule.blockBackground,
                    icon = snapshotIcons[entry.packageName],
                )
            }
            val hasBg = snapshotEntries.any { entry -> entry.rule.blockBackground }
            rows to hasBg
        }

        if (generation != rebuildGeneration) return
        _uiState.update {
            it.copy(
                rows = computed.first,
                hasBackgroundBlocking = computed.second,
            )
        }
    }

    private fun isBlockedOnAnyNetwork(rule: FirewallRule): Boolean =
        !rule.allowWifi || !rule.allowMobile

    private fun loadMissingIcons(currentEntries: List<FirewallAppEntry>) {
        val missing = currentEntries
            .map { it.packageName }
            .filter { pkg -> !iconCache.containsKey(pkg) && iconLoading.add(pkg) }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            for (batch in missing.chunked(30)) {
                val loaded = withContext(Dispatchers.IO) {
                    batch.map { pkg ->
                        pkg to container.appCatalogProvider.loadIcon(pkg)
                    }
                }
                for ((pkg, icon) in loaded) {
                    iconCache[pkg] = icon
                    iconLoading.remove(pkg)
                }
                rebuildAsync()
            }
        }
    }

    private companion object {
        const val USAGE_RANKING_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(FirewallViewModel::class.java)) {
                return FirewallViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
