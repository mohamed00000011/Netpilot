package com.netpilot.app.ui.firewall

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.netpilot.app.AppContainer
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.FirewallCategoryBulkPolicy
import com.netpilot.app.domain.model.AppCategory
import com.netpilot.app.domain.model.FirewallAppEntry
import com.netpilot.app.domain.model.FirewallMode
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
    SYSTEM,
}

data class FirewallAppRowUi(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val allowWifi: Boolean,
    val allowMobile: Boolean,
    val blockBackground: Boolean,
    val icon: ImageBitmap?,
)

data class FirewallUiState(
    val isLoading: Boolean = true,
    val loadError: Boolean = false,
    val mode: FirewallMode = FirewallMode.BLACKLIST,
    val vpnRunning: Boolean = false,
    val stopReason: VpnStopReason = VpnStopReason.NONE,
    val hasUsageAccess: Boolean = true,
    val usagePromptVisible: Boolean = false,
    val hasBackgroundBlocking: Boolean = false,
    val query: String = "",
    val filter: FirewallFilter = FirewallFilter.ALL,
    val selectedCategory: AppCategory? = null,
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
    private var observeJob: Job? = null
    private var rebuildJob: Job? = null

    init {
        startObservingRules()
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
                container.firewallRepository.observeView().collect { view ->
                    entries = if (pendingEdits.isEmpty()) {
                        view.entries
                    } else {
                        view.entries.map { entry ->
                            val pending = pendingEdits[entry.packageName]
                            if (pending != null) {
                                entry.copy(rule = pending, hasExplicitRule = true)
                            } else {
                                entry
                            }
                        }
                    }
                    _uiState.update { state ->
                        state.copy(mode = view.mode, isLoading = false, loadError = false)
                    }
                    rebuildAsync()
                    loadMissingIcons(view.entries)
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

    fun setCategory(category: AppCategory?) {
        if (_uiState.value.selectedCategory == category) return
        _uiState.update { it.copy(selectedCategory = category) }
        rebuild()
    }

    fun setCategoryMobileAllowed(allowMobile: Boolean) {
        val category = _uiState.value.selectedCategory ?: return
        val mode = _uiState.value.mode
        val now = System.currentTimeMillis()
        val updatedRules = FirewallCategoryBulkPolicy.buildBulkMobileRules(
            entries = entries,
            category = category,
            allowMobile = allowMobile,
            mode = mode,
            nowMs = now,
        )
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
            writeMutex.withLock {
                try {
                    container.firewallRepository.upsertRules(updatedRules)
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

    fun setMode(mode: FirewallMode) {
        if (_uiState.value.mode == mode) return
        _uiState.update { it.copy(mode = mode) }
        rebuild()
        viewModelScope.launch {
            container.settingsRepository.setFirewallMode(mode)
        }
    }

    fun startVpn() {
        _uiState.update { it.copy(stopReason = VpnStopReason.NONE) }
        container.vpnController.start()
    }

    fun stopVpn() {
        container.vpnController.stop()
    }

    fun toggleWifi(packageName: String) {
        toggleNetwork(packageName, wifi = true)
    }

    fun toggleMobile(packageName: String) {
        toggleNetwork(packageName, wifi = false)
    }

    fun toggleBlockBackground(packageName: String) {
        updateEntryRule(packageName) { entry ->
            val nextBlock = !entry.rule.blockBackground
            if (nextBlock && !_uiState.value.hasUsageAccess) {
                _uiState.update { it.copy(usagePromptVisible = true) }
            }
            entry.rule.copy(
                packageName = entry.packageName,
                uid = entry.uid,
                isSystemApp = entry.isSystemApp,
                blockBackground = nextBlock,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    private fun toggleNetwork(packageName: String, wifi: Boolean) {
        val mode = _uiState.value.mode
        updateEntryRule(packageName) { entry ->
            val rule = entry.rule
            val updated = if (mode == FirewallMode.WHITELIST) {
                val effective = rule.whitelistAllowed &&
                    (if (wifi) rule.allowWifi else rule.allowMobile)
                val newAllow = !effective
                val working = if (!rule.whitelistAllowed) {
                    rule.copy(allowWifi = false, allowMobile = false)
                } else {
                    rule
                }
                val newWifi = if (wifi) newAllow else working.allowWifi
                val newMobile = if (wifi) working.allowMobile else newAllow
                working.copy(
                    allowWifi = newWifi,
                    allowMobile = newMobile,
                    whitelistAllowed = newWifi || newMobile,
                )
            } else {
                if (wifi) rule.copy(allowWifi = !rule.allowWifi) else rule.copy(allowMobile = !rule.allowMobile)
            }
            updated.copy(
                packageName = entry.packageName,
                uid = entry.uid,
                isSystemApp = entry.isSystemApp,
                updatedAt = System.currentTimeMillis(),
            )
        }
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
        val state = _uiState.value
        val snapshotEntries = entries
        val snapshotIcons = HashMap(iconCache)
        val computed = withContext(Dispatchers.Default) {
            val mode = state.mode
            val query = state.query.trim().lowercase()
            val byCategory = FirewallCategoryBulkPolicy.filterByCategory(snapshotEntries, state.selectedCategory)
            val filtered = byCategory.filter { entry ->
                val passesFilter = when (state.filter) {
                    FirewallFilter.ALL -> true
                    FirewallFilter.SYSTEM -> entry.isSystemApp
                    FirewallFilter.BLOCKED -> isBlockedOnAnyNetwork(entry.rule, mode)
                }
                if (!passesFilter) return@filter false
                if (query.isEmpty()) return@filter true
                entry.label.lowercase().contains(query)
            }.sortedWith(
                compareBy<FirewallAppEntry> { it.isSystemApp }
                    .thenBy { it.label.lowercase() }
                    .thenBy { it.packageName },
            )

            val rows = filtered.map { entry ->
                val rule = entry.rule
                val allowWifi = if (mode == FirewallMode.WHITELIST) {
                    rule.whitelistAllowed && rule.allowWifi
                } else {
                    rule.allowWifi
                }
                val allowMobile = if (mode == FirewallMode.WHITELIST) {
                    rule.whitelistAllowed && rule.allowMobile
                } else {
                    rule.allowMobile
                }
                FirewallAppRowUi(
                    packageName = entry.packageName,
                    label = entry.label,
                    isSystemApp = entry.isSystemApp,
                    allowWifi = allowWifi,
                    allowMobile = allowMobile,
                    blockBackground = rule.blockBackground,
                    icon = snapshotIcons[entry.packageName],
                )
            }
            val hasBg = snapshotEntries.any { entry -> entry.rule.blockBackground }
            rows to hasBg
        }

        _uiState.update {
            it.copy(
                rows = computed.first,
                hasBackgroundBlocking = computed.second,
            )
        }
    }

    private fun isBlockedOnAnyNetwork(rule: FirewallRule, mode: FirewallMode): Boolean = when (mode) {
        FirewallMode.WHITELIST -> !rule.whitelistAllowed || !rule.allowWifi || !rule.allowMobile
        FirewallMode.BLACKLIST -> !rule.allowWifi || !rule.allowMobile
    }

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
