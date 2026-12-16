package com.netpilot.app.service.vpn

import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.netpilot.app.AppContainer
import com.netpilot.app.NetpilotApp
import com.netpilot.app.R
import com.netpilot.app.domain.engine.FirewallPolicy
import com.netpilot.app.domain.model.FirewallAppInfo
import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType
import com.netpilot.app.service.notification.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val snapshot = AtomicReference(FirewallSnapshot())
    private val configMutex = Mutex()

    private val packagesForUidCache = ConcurrentHashMap<Int, List<String>>()

    private var tracker: ForegroundAppTracker? = null
    private var uidResolver: ConnectionUidResolver? = null
    private var evaluator: FirewallEvaluator? = null
    private var engine: TunForwarder? = null
    private var tunPfd: ParcelFileDescriptor? = null
    private var trafficShaper: TokenBucketTrafficShaper? = null

    private var startJob: Job? = null
    private var initialized = false
    private var shuttingDown = false
    private var networkCallbackRegistered = false

    private var currentMode: FirewallMode = FirewallMode.BLACKLIST
    private var currentSpeedLimit = false
    private var currentRules: List<FirewallRule> = emptyList()
    private var currentNetworkType: NetworkType = NetworkType.WIFI
    private var currentDisallowed: Set<String> = emptySet()

    private val protector = object : SocketProtector {
        override fun protect(socket: Socket): Boolean =
            this@NetpilotVpnService.protect(socket)

        override fun protect(datagramSocket: DatagramSocket): Boolean =
            this@NetpilotVpnService.protect(datagramSocket)
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            requestConfigRefresh()
        }

        override fun onLost(network: Network) {
            requestConfigRefresh()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            requestConfigRefresh()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_STOP -> {
                stopVpn(VpnStopReason.USER_STOPPED)
                START_NOT_STICKY
            }
            else -> {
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
        if (!shuttingDown) {
            performShutdown(VpnStopReason.USER_STOPPED)
        }
        super.onDestroy()
    }

    private fun startVpn() {
        if (initialized || engine != null || startJob?.isActive == true) return
        shuttingDown = false
        val starting = container.notificationHelper.buildVpnStatusNotification(
            getString(R.string.notification_vpn_starting),
        )
        startForegroundCompat(starting)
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
            val initialRules = container.firewallRepository.getRules()

            currentMode = initialMode
            currentSpeedLimit = initialSpeed
            currentRules = initialRules

            val netInfo = withContext(Dispatchers.Default) { detectNetworkInfo() }
            currentNetworkType = netInfo.networkType
            snapshot.set(
                FirewallSnapshot(
                    mode = initialMode,
                    networkType = netInfo.networkType,
                    rulesByPackage = initialRules.associateBy { it.packageName },
                    speedLimitEnabled = initialSpeed,
                ),
            )

            val fore = ForegroundAppTracker(applicationContext)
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

            val disallowed = computeDisallowed(
                rules = initialRules,
                mode = initialMode,
                networkType = netInfo.networkType,
                speedLimitEnabled = initialSpeed,
            )
            val pfd = establishTunnel(disallowed, netInfo)
            if (pfd == null) {
                stopVpn(VpnStopReason.PERMISSION_DENIED)
                return
            }
            currentDisallowed = disallowed
            tunPfd = pfd
            val forwarder = createForwarder(pfd, resolver, eval, fore)
            engine = forwarder
            forwarder.start()
            initialized = true

            VpnStateHolder.setRunning()
            val activeNotification = container.notificationHelper.buildVpnStatusNotification(
                getString(R.string.notification_vpn_active),
            )
            startForegroundCompat(activeNotification)

            registerNetworkCallback()
            launchConfigCollectors()

            container.applicationScope.launch(Dispatchers.IO) {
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
    )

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
            container.firewallRepository.observeRules().collect { rules ->
                packagesForUidCache.clear()
                applyConfiguration(rules = rules)
            }
        }
        serviceScope.launch {
            combine(
                container.settingsRepository.downloadLimitKbps,
                container.settingsRepository.uploadLimitKbps,
            ) { download, upload -> download to upload }
                .collect { (download, upload) ->
                    trafficShaper?.updateRates(download, upload)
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

            val netInfo = withContext(Dispatchers.Default) { detectNetworkInfo() }
            currentNetworkType = netInfo.networkType

            // Instant in-memory policy map update (no TUN rebuild needed for background blocking).
            snapshot.set(
                FirewallSnapshot(
                    mode = newMode,
                    networkType = netInfo.networkType,
                    rulesByPackage = newRules.associateBy { it.packageName },
                    speedLimitEnabled = newSpeed,
                ),
            )

            val desiredDisallowed = computeDisallowed(
                rules = newRules,
                mode = newMode,
                networkType = netInfo.networkType,
                speedLimitEnabled = newSpeed,
            )
            if (desiredDisallowed != currentDisallowed) {
                rebuildTunnel(desiredDisallowed, netInfo)
            }

            // When shaping is turned off and the firewall has nothing to block in
            // Blacklist mode, stop the VPN entirely to preserve battery and speed.
            speedLimitEnabled != null &&
                previousSpeed &&
                !newSpeed &&
                !hasActiveFirewallBlocking(newMode, newRules, netInfo.networkType)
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
        )
    }

    private suspend fun rebuildTunnel(disallowed: Set<String>, netInfo: NetworkInfo) {
        val newPfd = establishTunnel(disallowed, netInfo)
        if (newPfd == null) {
            stopVpn(VpnStopReason.PERMISSION_DENIED)
            return
        }
        val oldEngine = engine
        engine = null
        oldEngine?.stop()
        val oldPfd = tunPfd
        tunPfd = null
        try {
            oldPfd?.close()
        } catch (_: RuntimeException) {
            // Ignore close failures.
        }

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
        tunPfd = newPfd
        val newEngine = createForwarder(newPfd, resolver, eval, fore)
        engine = newEngine
        newEngine.start()
        currentDisallowed = disallowed
        currentNetworkType = netInfo.networkType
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
            }
            for (pkg in disallowed) {
                if (pkg == packageName) continue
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
                    it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                } == true
                if (!activeUsable) {
                    @Suppress("DEPRECATION")
                    val allNetworks = cm.allNetworks
                    for (candidate in allNetworks) {
                        val candidateCaps = cm.getNetworkCapabilities(candidate) ?: continue
                        val usable = candidateCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            (candidateCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                                candidateCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                        if (usable) {
                            network = candidate
                            capabilities = candidateCaps
                            break
                        }
                    }
                }
            } catch (_: RuntimeException) {
                // Fall through with defaults.
            }
        }

        val networkType = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> NetworkType.WIFI
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> NetworkType.MOBILE
            else -> NetworkType.WIFI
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
            ?: listOf(FALLBACK_DNS)

        val ipv6Supported = linkProperties?.let { lp ->
            lp.linkAddresses.any { it.address is Inet6Address } ||
                lp.routes.any { it.destination.address is Inet6Address }
        } ?: false

        return NetworkInfo(
            networkType = networkType,
            dnsServers = dnsServers,
            ipv6Supported = ipv6Supported,
        )
    }

    private fun resolvePackagesForUid(uid: Int): List<String> {
        packagesForUidCache[uid]?.let { return it }
        val packages = try {
            packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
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

    private fun stopVpn(reason: VpnStopReason) {
        if (shuttingDown) return
        performShutdown(reason)
        stopSelf()
    }

    private fun performShutdown(reason: VpnStopReason) {
        shuttingDown = true
        initialized = false

        unregisterNetworkCallback()
        val oldEngine = engine
        engine = null
        oldEngine?.stop()
        val oldPfd = tunPfd
        tunPfd = null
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

        serviceScope.cancel()

        VpnStateHolder.setStopped(reason)
        if (reason == VpnStopReason.REVOKED_BY_OTHER_VPN) {
            container.notificationHelper.notifyVpnStoppedRevoked()
        }
        container.notificationHelper.cancelVpnStatusNotification()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: RuntimeException) {
            // Ignore.
        }

        container.applicationScope.launch(Dispatchers.IO) {
            try {
                container.settingsRepository.setVpnWasActive(false)
                container.settingsRepository.setVpnEnabledDesired(false)
            } catch (_: RuntimeException) {
                // Ignore persistence errors during shutdown.
            }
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
