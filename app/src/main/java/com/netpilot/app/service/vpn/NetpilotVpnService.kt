package com.netpilot.app.service.vpn

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import com.netpilot.app.AppContainer
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.data.system.AppCatalogProvider
import com.netpilot.app.data.system.PermissionHelper
import com.netpilot.app.domain.engine.ByteFormatters
import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.engine.FirewallUidPolicy
import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.data.system.TrafficStatsSampler
import com.netpilot.app.service.notification.NotificationHelper
import com.netpilot.app.service.tile.NetpilotTileService
import com.netpilot.app.service.widget.NetpilotWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Unified local VPN engine (docs/05-vpn-engine.md).
 * Runs in Firewall-Only mode when speed shaping is off, and Shaper + Firewall mode
 * with independent download/upload Token Buckets when speed limiting is enabled.
 */
class NetpilotVpnService : VpnService() {

    private val container: AppContainer
        get() = (application as NetpilotApp).container

    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val snapshot = AtomicReference(FirewallSnapshot())
    private val configMutex = Mutex()
    private val lifecycleLock = Any()

    private val packagesForUidCache = ConcurrentHashMap<Int, List<String>>()

    private var tracker: ForegroundAppTracker? = null
    private var uidResolver: ConnectionUidResolver? = null
    private var evaluator: FirewallEvaluator? = null
    @Volatile
    private var engine: TunForwarder? = null
    @Volatile
    private var tunPfd: ParcelFileDescriptor? = null
    private var trafficShaper: TokenBucketTrafficShaper? = null

    private var startJob: Job? = null
    private var initialized = false
    @Volatile
    private var shuttingDown = false
    @Volatile
    private var lastStartId: Int = 0
    private var networkCallbackRegistered = false

    private var currentMode: FirewallMode = FirewallMode.BLACKLIST
    private var currentSpeedLimit = false
    private var currentRules: List<FirewallRule> = emptyList()
    private var currentNetworkType: NetworkType = NetworkType.WIFI
    private var currentDisallowed: Set<String> = emptySet()
    private var currentTemporaryAllowed: Set<String> = emptySet()
    @Volatile
    private var speedShapingBypassActive: Boolean = false
    private var currentDnsServers: List<InetAddress> = emptyList()
    private var currentIpv6Supported: Boolean = false
    @Volatile
    private var blockedAttemptAlertsEnabled: Boolean = true

    private val protector = object : SocketProtector {
        override fun protect(socket: Socket): Boolean =
            this@NetpilotVpnService.protect(socket)

        override fun protect(datagramSocket: DatagramSocket): Boolean =
            this@NetpilotVpnService.protect(datagramSocket)
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            requestConfigRefresh()
            serviceScope.launch(Dispatchers.IO) {
                container.networkSpeedCoordinator.onNetworkChanged()
            }
        }

        override fun onLost(network: Network) {
            requestConfigRefresh()
            serviceScope.launch(Dispatchers.IO) {
                container.networkSpeedCoordinator.onNetworkChanged()
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            requestConfigRefresh()
            serviceScope.launch(Dispatchers.IO) {
                container.networkSpeedCoordinator.onNetworkChanged()
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            requestConfigRefresh()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(VpnStopReason.USER_STOPPED, startId)
                START_NOT_STICKY
            }
            else -> {
                lastStartId = startId
                startVpn()
                START_STICKY
            }
        }
    }

    override fun onRevoke() {
        stopVpn(VpnStopReason.REVOKED_BY_OTHER_VPN)
        super.onRevoke()
    }

    override fun onDestroy() {
        // Destroyed by the system, not an explicit ACTION_STOP: keep the
        // user's "VPN was active" flag so BootReceiver can restore it.
        performShutdown(VpnStopReason.NONE)
        super.onDestroy()
    }

    private fun startVpn() {
        if (initialized || engine != null || startJob?.isActive == true) {
            // Every startForegroundService() call must be followed by startForeground()
            // within 5 s, even when the service is already running, or Android stops the
            // service with a foreground-service timeout error.
            val active = initialized && engine != null
            val text = getString(
                if (active) R.string.notification_vpn_active else R.string.notification_vpn_starting,
            )
            try {
                startForegroundCompat(container.notificationHelper.buildVpnStatusNotification(text))
            } catch (_: RuntimeException) {
                // Ignore: the service keeps running with its current notification.
            }
            return
        }
        // performShutdown() cancels serviceScope; recreating it here lets a quick stop/start
        // (or a new start intent before onDestroy) actually start the engine again. The
        // recreation happens under lifecycleLock so a concurrent shutdown cannot cancel the
        // fresh scope after it was checked.
        synchronized(lifecycleLock) {
            if (!serviceScope.isActive) {
                serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            }
            shuttingDown = false
        }
        val starting = container.notificationHelper.buildVpnStatusNotification(
            getString(R.string.notification_vpn_starting),
        )
        try {
            startForegroundCompat(starting)
        } catch (_: RuntimeException) {
            container.notificationHelper.notifyVpnRestoreNeeded()
            VpnStateHolder.setStopped(VpnStopReason.ERROR)
            NetpilotWidgetProvider.requestUpdate(this)
            NetpilotTileService.requestUpdate(this)
            stopSelf()
            return
        }
        startJob = serviceScope.launch {
            startInternal()
        }
    }

    private suspend fun startInternal() {
        try {
            val settings = container.settingsRepository
            val initialMode = settings.firewallMode.first()
            val initialSpeed = settings.speedLimitEnabled.first()
            val initialDownload = settings.downloadLimitKbps.first()
            val initialUpload = settings.uploadLimitKbps.first()
            val initialBlockedAttemptAlerts = settings.blockedAttemptAlertsEnabled.first()
            val initialRules = container.firewallRepository.getRules()

            currentMode = initialMode
            currentSpeedLimit = initialSpeed
            currentRules = initialRules
            blockedAttemptAlertsEnabled = initialBlockedAttemptAlerts

            val netInfo = withContext(Dispatchers.Default) { detectNetworkInfo() }
            currentNetworkType = netInfo.networkType
            currentDnsServers = netInfo.dnsServers
            currentIpv6Supported = netInfo.ipv6Supported
            snapshot.set(
                FirewallSnapshot(
                    mode = initialMode,
                    networkType = netInfo.networkType,
                    rulesByPackage = initialRules.associateBy { it.packageName },
                    speedLimitEnabled = initialSpeed,
                    temporaryAllowedPackages = currentTemporaryAllowed,
                ),
            )

            val fore = ForegroundAppTracker(
                context = applicationContext,
                catalogProvider = container.appCatalogProvider,
            )
            fore.start()
            tracker = fore
            val resolver = ConnectionUidResolver(applicationContext)
            uidResolver = resolver
            val eval = FirewallEvaluator(
                snapshotProvider = { snapshot.get() },
                packagesForUid = { uid -> resolvePackagesForUid(uid) },
                isForeground = { uid, now -> fore.isUidForeground(uid, now) },
            )
            evaluator = eval

            trafficShaper = TokenBucketTrafficShaper(
                downloadKbps = initialDownload,
                uploadKbps = initialUpload,
                enabled = initialSpeed,
            )
            // Fresh session: clear the live-speed counters and enable them only when shaping
            // is on (when off, tun0 carries only blocked packets, so TrafficStats is used).
            EngineTrafficCounters.reset()
            EngineTrafficCounters.counting = initialSpeed

            val disallowed = computeDisallowed(
                rules = initialRules,
                mode = initialMode,
                networkType = netInfo.networkType,
                speedLimitEnabled = initialSpeed,
                temporaryAllowedPackages = currentTemporaryAllowed,
            )
            val pfd = establishTunnel(disallowed, netInfo)
            if (pfd == null) {
                val reason = if (VpnService.prepare(this) != null) {
                    VpnStopReason.PERMISSION_DENIED
                } else {
                    VpnStopReason.ERROR
                }
                stopVpn(reason)
                return
            }
            currentDisallowed = disallowed
            tunPfd = pfd
            val forwarder = createForwarder(pfd, resolver, eval, fore)
            engine = forwarder
            forwarder.start()
            initialized = true

            VpnStateHolder.setRunning()
            NetpilotWidgetProvider.requestUpdate(this)
            NetpilotTileService.requestUpdate(this)
            val activeNotification = container.notificationHelper.buildVpnStatusNotification(
                getString(R.string.notification_vpn_active),
            )
            startForegroundCompat(activeNotification)

            registerNetworkCallback()
            launchConfigCollectors()
            launchInstallerBypassCollector()

            // Ordered single-thread dispatcher: a stop issued right after start must never
            // have its (false, false) write overtaken by the earlier (true, true) write.
            container.applicationScope.launch(container.persistenceDispatcher) {
                try {
                    settings.setVpnWasActive(true)
                    settings.setVpnEnabledDesired(true)
                } catch (_: RuntimeException) {
                    // Persistence failure must not stop the engine.
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            stopVpn(VpnStopReason.ERROR)
        }
    }

    private fun createForwarder(
        pfd: ParcelFileDescriptor,
        resolver: ConnectionUidResolver,
        eval: FirewallEvaluator,
        fore: ForegroundAppTracker,
    ): TunForwarder = TunForwarder(
        tunInput = FileInputStream(pfd.fileDescriptor),
        tunOutput = FileOutputStream(pfd.fileDescriptor),
        protector = protector,
        uidResolver = resolver,
        evaluator = eval,
        tracker = fore,
                    trafficShaper = trafficShaper ?: NoOpTrafficShaper,
            onBlockedAttempt = ::handleBlockedAttempt,
            isSpeedShapingExempt = { uid -> uid == FirewallUidPolicy.UID_SYSTEM && speedShapingBypassActive },
        )

    private fun handleBlockedAttempt(uid: Int, packageName: String, networkType: NetworkType) {
        if (!blockedAttemptAlertsEnabled || shuttingDown || packageName.isBlank()) return
        if (!PermissionHelper.hasNotificationPermission(this)) return
        val gate = container.blockedAttemptAlertGate
        if (!gate.tryNotify(packageName, networkType, System.currentTimeMillis())) return
        container.applicationScope.launch(Dispatchers.IO) {
            try {
                container.notificationHelper.notifyBlockedAppAttempt(uid, packageName, networkType)
            } catch (_: RuntimeException) {
                // Notification failures must never affect the running VPN.
            }
        }
    }

    private fun launchInstallerBypassCollector() {
        serviceScope.launch {
            container.temporaryInstallerBypass.state.collect { state ->
                currentTemporaryAllowed = state.packages
                speedShapingBypassActive = state.packages.isNotEmpty()
                if (initialized && !shuttingDown) {
                    applyConfiguration()
                }
                container.temporaryInstallerBypass.markApplied(state.generation)
            }
        }
    }

    private fun launchConfigCollectors() {
        serviceScope.launch {
            container.settingsRepository.firewallMode.collect { mode ->
                applyConfiguration(mode = mode)
            }
        }
        serviceScope.launch {
            container.settingsRepository.speedLimitEnabled.collect { enabled ->
                applyConfiguration(speedLimitEnabled = enabled)
            }
        }
        serviceScope.launch {
            container.appCatalogProvider.catalogVersion.drop(1).collect {
                packagesForUidCache.clear()
                tracker?.invalidatePackageCache()
                requestConfigRefresh()
            }
        }
        serviceScope.launch {
            container.firewallRepository.observeRules().collect { rules ->
                applyConfiguration(rules = rules)
            }
        }
        serviceScope.launch {
            container.settingsRepository.blockedAttemptAlertsEnabled.collect { enabled ->
                blockedAttemptAlertsEnabled = enabled
            }
        }
        serviceScope.launch {
            combine(
                container.settingsRepository.downloadLimitKbps,
                container.settingsRepository.uploadLimitKbps,
            ) { download, upload -> download to upload }
                .collect { (download, upload) ->
                    trafficShaper?.updateRates(download, upload)
                    engine?.wakeUp()
                }
        }
        serviceScope.launch(Dispatchers.Default) {
            combine(
                container.settingsRepository.showSpeedInNotification,
                observeScreenInteractive(),
            ) { show, screenOn -> show to screenOn }
                .distinctUntilChanged()
                .collectLatest { (show, screenOn) ->
                    val helper = container.notificationHelper
                    if (!show) {
                        postActiveNotificationIfRunning(helper, getString(R.string.notification_vpn_active))
                        return@collectLatest
                    }
                    if (!screenOn || !initialized || shuttingDown) return@collectLatest
                    val sampler = TrafficStatsSampler()
                    while (isActive && initialized && !shuttingDown) {
                        delay(1_000L)
                        val sample = sampler.sample()
                        postActiveNotificationIfRunning(
                            helper,
                            getString(
                                R.string.notification_vpn_speed,
                                ByteFormatters.formatSpeed(sample.rxBytesPerSec),
                                ByteFormatters.formatSpeed(sample.txBytesPerSec),
                            ),
                        )
                    }
                }
        }
    }

    private fun postActiveNotificationIfRunning(helper: NotificationHelper, text: String) {
        synchronized(lifecycleLock) {
            if (initialized && !shuttingDown) {
                helper.postVpnStatusNotification(text)
            }
        }
    }

    private fun observeScreenInteractive(): Flow<Boolean> = callbackFlow {
        val pm = getSystemService(PowerManager::class.java)
        trySend(pm?.isInteractive ?: true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON -> trySend(true)
                    Intent.ACTION_SCREEN_OFF -> trySend(false)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        var registered = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            registered = true
        } catch (_: RuntimeException) {
            // Keep initial isInteractive value.
        }
        awaitClose {
            if (registered) {
                try {
                    unregisterReceiver(receiver)
                } catch (_: RuntimeException) {
                    // Ignore.
                }
            }
        }
    }

    private fun requestConfigRefresh() {
        if (!initialized || shuttingDown) return
        serviceScope.launch {
            if (initialized && !shuttingDown) {
                applyConfiguration()
            }
        }
    }

    private suspend fun applyConfiguration(
        mode: FirewallMode? = null,
        speedLimitEnabled: Boolean? = null,
        rules: List<FirewallRule>? = null,
    ) {
        val shouldStop = configMutex.withLock {
            if (!initialized || shuttingDown) return@withLock false
            val previousSpeed = currentSpeedLimit
            val newMode = mode ?: currentMode
            val newSpeed = speedLimitEnabled ?: currentSpeedLimit
            val newRules = rules ?: currentRules
            currentMode = newMode
            currentSpeedLimit = newSpeed
            currentRules = newRules
            trafficShaper?.setEnabled(newSpeed)
            if (!newSpeed && previousSpeed) {
                engine?.wakeUp()
            }
            EngineTrafficCounters.counting = newSpeed

            val netInfo = withContext(Dispatchers.Default) { detectNetworkInfo() }
            currentNetworkType = netInfo.networkType

            // Instant in-memory policy map update (no TUN rebuild needed for background blocking).
            snapshot.set(
                FirewallSnapshot(
                    mode = newMode,
                    networkType = netInfo.networkType,
                    rulesByPackage = newRules.associateBy { it.packageName },
                    speedLimitEnabled = newSpeed,
                    temporaryAllowedPackages = currentTemporaryAllowed,
                ),
            )

            val desiredDisallowed = computeDisallowed(
                rules = newRules,
                mode = newMode,
                networkType = netInfo.networkType,
                speedLimitEnabled = newSpeed,
                temporaryAllowedPackages = currentTemporaryAllowed,
            )

            // When shaping is turned off and the firewall has nothing to block in
            // Blacklist mode, stop the VPN entirely to preserve battery and speed.
            // Compute this before rebuilding so we do not rebuild a tunnel we are
            // about to tear down.
            val alwaysOn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isAlwaysOn
            val shouldStop = !alwaysOn &&
                speedLimitEnabled != null &&
                previousSpeed &&
                !newSpeed &&
                !hasActiveFirewallBlocking(newMode, newRules, netInfo.networkType)

            val dnsChanged = netInfo.dnsServers != currentDnsServers
            val ipv6Changed = netInfo.ipv6Supported != currentIpv6Supported
            if (!shouldStop &&
                (desiredDisallowed != currentDisallowed || dnsChanged || ipv6Changed)
            ) {
                rebuildTunnel(desiredDisallowed, netInfo)
            }
            shouldStop
        }
        if (shouldStop) {
            stopVpn(VpnStopReason.USER_STOPPED)
        }
    }

    private fun hasActiveFirewallBlocking(
        mode: FirewallMode,
        rules: List<FirewallRule>,
        networkType: NetworkType,
    ): Boolean {
        if (mode == FirewallMode.WHITELIST) return true
        return rules.any { rule ->
            if (rule.packageName in FirewallPolicy.DEFAULT_EXEMPT_PACKAGES ||
                rule.uid in FirewallPolicy.DEFAULT_EXEMPT_UIDS
            ) {
                return@any false
            }
            val networkBlocked = when (networkType) {
                NetworkType.WIFI -> !rule.allowWifi
                NetworkType.MOBILE -> !rule.allowMobile
            }
            networkBlocked || rule.blockBackground
        }
    }

    private suspend fun computeDisallowed(
        rules: List<FirewallRule>,
        mode: FirewallMode,
        networkType: NetworkType,
        speedLimitEnabled: Boolean,
        temporaryAllowedPackages: Set<String> = emptySet(),
    ): Set<String> = withContext(Dispatchers.Default) {
        val catalog = container.appCatalogProvider
        catalog.ensureLoaded()
        val installed = catalog.installedApps().map { app ->
            FirewallAppInfo(
                packageName = app.packageName,
                uid = app.uid,
                label = app.label,
                isSystemApp = app.isSystemApp,
            )
        }
        val allPackagesByUid = HashMap<Int, List<String>>()
        for (uid in installed.map { it.uid }.distinct()) {
            allPackagesByUid[uid] = resolvePackagesForUid(uid)
        }
        DisallowedPackagesSelector.select(
            installedApps = installed,
            rules = rules,
            mode = mode,
            networkType = networkType,
            speedLimitEnabled = speedLimitEnabled,
            selfPackage = packageName,
            allPackagesByUid = allPackagesByUid,
            temporaryAllowedPackages = temporaryAllowedPackages,
        )
    }

    private suspend fun rebuildTunnel(disallowed: Set<String>, netInfo: NetworkInfo) {
        // Stop/establish block on thread joins and binder calls; never run that on the main
        // thread (the tunnel can take up to ~1s to shut its three threads down).
        withContext(Dispatchers.IO) {
            rebuildTunnelBlocking(disallowed, netInfo)
        }
    }

    private suspend fun rebuildTunnelBlocking(disallowed: Set<String>, netInfo: NetworkInfo) {
        val newPfd = establishTunnel(disallowed, netInfo)
        if (newPfd == null) {
            val reason = if (VpnService.prepare(this) != null) {
                VpnStopReason.PERMISSION_DENIED
            } else {
                VpnStopReason.ERROR
            }
            stopVpn(reason)
            return
        }
        val oldEngine: TunForwarder?
        val oldPfd: ParcelFileDescriptor?
        synchronized(lifecycleLock) {
            if (shuttingDown) {
                try {
                    newPfd.close()
                } catch (_: RuntimeException) {
                    // Ignore.
                }
                return
            }
            oldEngine = engine
            engine = null
            oldPfd = tunPfd
            tunPfd = null
        }
        try {
            oldPfd?.close()
        } catch (_: RuntimeException) {
            // Ignore close failures.
        }
        oldEngine?.stop()

        val resolver = uidResolver
        val eval = evaluator
        val fore = tracker
        if (resolver == null || eval == null || fore == null) {
            try {
                newPfd.close()
            } catch (_: RuntimeException) {
                // Ignore.
            }
            stopVpn(VpnStopReason.ERROR)
            return
        }
        val newEngine = createForwarder(newPfd, resolver, eval, fore)
        synchronized(lifecycleLock) {
            if (shuttingDown) {
                try {
                    newPfd.close()
                } catch (_: RuntimeException) {
                    // Ignore.
                }
                return
            }
            tunPfd = newPfd
            engine = newEngine
            newEngine.start()
        }
        currentDisallowed = disallowed
        currentNetworkType = netInfo.networkType
        currentDnsServers = netInfo.dnsServers
        currentIpv6Supported = netInfo.ipv6Supported
    }

    private fun establishTunnel(
        disallowed: Set<String>,
        netInfo: NetworkInfo,
    ): ParcelFileDescriptor? {
        return try {
            val builder = Builder()
                .setMtu(MTU)
                .addAddress("10.111.222.1", 32)
                .addRoute("0.0.0.0", 0)

            if (netInfo.ipv6Supported) {
                builder.addAddress("fd00:1:fd00:1:fd00:1:fd00:1", 128)
                builder.addRoute("::", 0)
            }

            val dns = netInfo.dnsServers
                .filter { netInfo.ipv6Supported || it !is Inet6Address }
                .ifEmpty { listOf(FALLBACK_DNS) }
            for (server in dns) {
                try {
                    builder.addDnsServer(server)
                } catch (_: RuntimeException) {
                    // Skip unusable DNS server.
                }
            }

            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
                // Should never happen for our own package.
            } catch (_: RuntimeException) {
                // Never fail the whole tunnel because of our own package entry.
            }
            for (pkg in disallowed) {
                if (pkg == packageName || pkg.startsWith(AppCatalogProvider.CLONE_KEY_PREFIX)) continue
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                    // Package was uninstalled concurrently.
                } catch (_: RuntimeException) {
                    // Skip problematic package.
                }
            }
            builder.establish()
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun detectNetworkInfo(): NetworkInfo {
        val cm = getSystemService(ConnectivityManager::class.java)
        var network: Network? = null
        var capabilities: NetworkCapabilities? = null
        if (cm != null) {
            try {
                network = cm.activeNetwork
                capabilities = network?.let { cm.getNetworkCapabilities(it) }
                val activeUsable = capabilities?.let {
                    !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                } == true
                if (!activeUsable) {
                    network = null
                    capabilities = null
                    @Suppress("DEPRECATION")
                    val allNetworks = cm.allNetworks
                    var fallbackNetwork: Network? = null
                    var fallbackCaps: NetworkCapabilities? = null
                    for (candidate in allNetworks) {
                        val candidateCaps = cm.getNetworkCapabilities(candidate) ?: continue
                        if (candidateCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                        val usable = candidateCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            (candidateCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                                candidateCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                        if (!usable) continue
                        if (candidateCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                            network = candidate
                            capabilities = candidateCaps
                            break
                        }
                        if (fallbackNetwork == null) {
                            fallbackNetwork = candidate
                            fallbackCaps = candidateCaps
                        }
                    }
                    if (network == null) {
                        network = fallbackNetwork
                        capabilities = fallbackCaps
                    }
                }
            } catch (_: RuntimeException) {
                // Fall through with defaults.
            }
        }

        val networkType = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> NetworkType.WIFI
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> NetworkType.MOBILE
            // No usable network (switching or lost): keep the last type instead of pretending
            // the connection is Wi-Fi, which would rebuild the tunnel and mislabel mobile data.
            else -> currentNetworkType
        }

        val linkProperties: LinkProperties? = try {
            if (cm != null && network != null) cm.getLinkProperties(network) else null
        } catch (_: RuntimeException) {
            null
        }

        val dnsServers = linkProperties?.dnsServers
            ?.filterNotNull()
            ?.filter { !it.isAnyLocalAddress }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: currentDnsServers.ifEmpty { listOf(FALLBACK_DNS) }

        val ipv6Supported = linkProperties?.let { lp ->
            lp.linkAddresses.any { it.address is Inet6Address } ||
                lp.routes.any { it.destination.address is Inet6Address }
        } ?: currentIpv6Supported

        return NetworkInfo(
            networkType = networkType,
            dnsServers = dnsServers,
            ipv6Supported = ipv6Supported,
        )
    }

    private fun resolvePackagesForUid(uid: Int): List<String> {
        packagesForUidCache[uid]?.let { return it }
        val packages = container.appCatalogProvider.packagesForUid(uid)
        packagesForUidCache[uid] = packages
        return packages
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: RuntimeException) {
            networkCallbackRegistered = false
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        networkCallbackRegistered = false
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        try {
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: RuntimeException) {
            // Ignore.
        }
    }

    private fun stopVpn(reason: VpnStopReason, startId: Int = lastStartId) {
        if (performShutdown(reason)) {
            if (startId > 0) {
                stopSelfResult(startId)
            } else {
                stopSelf()
            }
        }
    }

    /**
     * Idempotent shutdown: the first caller performs cleanup and returns true, any concurrent
     * or later call returns false without touching the new session's state.
     */
    private fun performShutdown(reason: VpnStopReason): Boolean {
        synchronized(lifecycleLock) {
            if (shuttingDown) return false
            shuttingDown = true
            initialized = false
            val oldEngine = engine
            val oldPfd = tunPfd
            engine = null
            tunPfd = null

            unregisterNetworkCallback()
            // Non-blocking: the main thread must not wait for the forwarder's thread joins.
            oldEngine?.stop(awaitThreads = false)
            try {
                oldPfd?.close()
            } catch (_: RuntimeException) {
                // Ignore.
            }

            tracker?.stop()
            tracker = null
            uidResolver = null
            evaluator = null
            trafficShaper = null
            EngineTrafficCounters.counting = false

            serviceScope.cancel()

            container.temporaryInstallerBypass.onVpnStopped()
            VpnStateHolder.setStopped(reason)
            NetpilotWidgetProvider.requestUpdate(this)
            NetpilotTileService.requestUpdate(this)
            if (reason == VpnStopReason.REVOKED_BY_OTHER_VPN) {
                container.notificationHelper.notifyVpnStoppedRevoked()
            }
            container.notificationHelper.cancelVpnStatusNotification()
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: RuntimeException) {
                // Ignore.
            }

            if (reason == VpnStopReason.USER_STOPPED) {
                container.applicationScope.launch(container.persistenceDispatcher) {
                    try {
                        container.settingsRepository.setVpnWasActive(false)
                        container.settingsRepository.setVpnEnabledDesired(false)
                    } catch (_: RuntimeException) {
                        // Ignore persistence errors during shutdown.
                    }
                }
            }
            return true
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NotificationHelper.NOTIFICATION_ID_VPN_STATUS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_ID_VPN_STATUS, notification)
        }
    }

    private data class NetworkInfo(
        val networkType: NetworkType,
        val dnsServers: List<InetAddress>,
        val ipv6Supported: Boolean,
    )

    companion object {
        const val ACTION_START = "com.netpilot.app.action.VPN_START"
        const val ACTION_STOP = "com.netpilot.app.action.VPN_STOP"
        private const val MTU = 1500
        private val FALLBACK_DNS: InetAddress =
            InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    }
}
