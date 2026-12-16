package com.netpilot.app.data.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.netpilot.app.domain.model.NetworkType

/**
 * Reads the real current network type and a stable network identifier.
 * Wi-Fi identifier = SSID without quotes, or "" when location permission is missing.
 * Mobile identifier = "SUB_<subId>", or "" when READ_PHONE_STATE is not granted.
 */
class NetworkStateProvider(private val context: Context) {

    fun currentType(): NetworkType? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val network = cm.activeNetwork ?: return null
        val capabilities = cm.getNetworkCapabilities(network) ?: return null
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.MOBILE
            else -> null
        }
    }

    fun currentIdentifier(type: NetworkType): String = when (type) {
        NetworkType.WIFI -> wifiSsid()
        NetworkType.MOBILE -> mobileSubscriptionIdentifier()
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

    /** Optional SIM label for UI; falls back to a generic label. */
    fun mobileCarrierName(): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val tm = context.getSystemService(TelephonyManager::class.java)
            tm?.networkOperatorName?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        }
    }
}
