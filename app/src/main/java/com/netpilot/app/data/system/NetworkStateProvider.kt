package com.netpilot.app.data.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Reads the real current network type and a stable network identifier.
 * Wi-Fi identifier = SSID without quotes, or "" when location permission is missing.
 * Mobile identifier = "SUB_<subId>", or "" when READ_PHONE_STATE is not granted.
 */
class NetworkStateProvider(private val context: Context) {

    @Suppress("DEPRECATION")
    fun currentType(): NetworkType? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val active = cm.activeNetwork
        val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps != null && !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            when {
                activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> return NetworkType.WIFI
                activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> return NetworkType.MOBILE
            }
        }
        var unvalidatedWifi = false
        var validatedMobile = false
        var unvalidatedMobile = false
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                if (validated) return NetworkType.WIFI
                unvalidatedWifi = true
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                if (validated) validatedMobile = true else unvalidatedMobile = true
            }
        }
        return when {
            validatedMobile -> NetworkType.MOBILE
            unvalidatedWifi -> NetworkType.WIFI
            unvalidatedMobile -> NetworkType.MOBILE
            else -> null
        }
    }

    fun currentIdentifier(type: NetworkType): String = when (type) {
        NetworkType.WIFI -> wifiSsid()
        NetworkType.MOBILE -> mobileSubscriptionIdentifier()
    }

    /**
     * Emits whenever the active network type or identifier (SSID / active SIM) changes.
     * Used by Dashboard/Monitor ViewModels to refresh immediately on network switches
     * without polling (docs/03-android-feasibility.md §4).
     */
    fun observeNetworkChanges(): Flow<Unit> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            trySend(Unit)
            awaitClose { }
            return@callbackFlow
        }
        val lock = Any()
        var lastKey: String? = null
        fun emitIfChanged() {
            val type = currentType()
            val key = "$type:${type?.let { currentIdentifier(it) }.orEmpty()}"
            val changed = synchronized(lock) {
                if (key == lastKey) {
                    false
                } else {
                    lastKey = key
                    true
                }
            }
            if (changed) trySend(Unit)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                emitIfChanged()
            }

            override fun onLost(network: Network) {
                emitIfChanged()
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                emitIfChanged()
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            // Caller still gets one initial emission below if registration is unsupported.
        }
        emitIfChanged()
        awaitClose {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: RuntimeException) {
                // Ignore unregister failures.
            }
        }
    }

    @Suppress("DEPRECATION")
    fun wifiSsid(): String {
        return try {
            val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
                ?: return ""
            val raw = wifiManager.connectionInfo?.ssid ?: return ""
            val cleaned = raw.removeSurrounding("\"").trim()
            if (cleaned.isEmpty() || cleaned == "<unknown ssid>" || cleaned == "0x") "" else cleaned
        } catch (_: SecurityException) {
            ""
        } catch (_: RuntimeException) {
            ""
        }
    }

    @Suppress("DEPRECATION")
    fun mobileSubscriptionIdentifier(): String {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return ""
        }
        return try {
            val subId = SubscriptionManager.getDefaultDataSubscriptionId()
            if (SubscriptionManager.isValidSubscriptionId(subId)) "SUB_$subId" else ""
        } catch (_: SecurityException) {
            ""
        } catch (_: RuntimeException) {
            ""
        }
    }

    /** Optional SIM label for UI; uses the active data subscription on Dual-SIM devices. */
    fun mobileCarrierName(): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val tm = context.getSystemService(TelephonyManager::class.java) ?: return null
            val subId = SubscriptionManager.getDefaultDataSubscriptionId()
            val subTm = if (SubscriptionManager.isValidSubscriptionId(subId)) {
                tm.createForSubscriptionId(subId)
            } else {
                tm
            }
            subTm.networkOperatorName?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Formats a raw network identifier into a user-friendly label (never exposing raw SUB_<id>). */
    fun readableIdentifier(type: NetworkType, identifier: String): String {
        val trimmed = identifier.trim()
        if (trimmed.isEmpty()) return ""
        if (type == NetworkType.WIFI) return trimmed
        if (!trimmed.startsWith("SUB_")) return trimmed
        val subId = trimmed.removePrefix("SUB_").toIntOrNull() ?: return "بيانات الهاتف"
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                val tm = context.getSystemService(TelephonyManager::class.java)
                val operator = tm?.createForSubscriptionId(subId)?.networkOperatorName?.takeIf { it.isNotBlank() }
                if (operator != null) return operator
            } catch (_: SecurityException) {
                // Fall back to readable SIM number below.
            } catch (_: RuntimeException) {
                // Fall back to readable SIM number below.
            }
        }
        return "شريحة $subId"
    }
}
