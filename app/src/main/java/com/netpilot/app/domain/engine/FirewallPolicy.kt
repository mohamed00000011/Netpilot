package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.FirewallMode
import com.netpilot.app.domain.model.FirewallRule
import com.netpilot.app.domain.model.NetworkType

/**
 * Pure firewall decision table (docs/02-requirements.md FW-01..FW-03,
 * docs/05-vpn-engine.md §1).
 *
 * - BLACKLIST: an app is allowed unless a rule blocks it.
 * - WHITELIST: an app is blocked unless a rule explicitly allows it
 *   (whitelistAllowed = true) and the current network is allowed.
 * - System exceptions are always allowed.
 * - blockBackground blocks an app when it is not in the foreground.
 */
object FirewallPolicy {

    const val SELF_PACKAGE_NAME = "com.netpilot.app"

    val DEFAULT_EXEMPT_PACKAGES = setOf(
        "com.android.systemui",
        "com.google.android.gms",
        "com.android.vending",
        "com.android.providers.downloads",
    )

    val DEFAULT_EXEMPT_UIDS = setOf(0, 1000, 1051)

    /**
     * Known Android & OEM package installer and security-scanner companion packages that
     * perform online APK verification ("Scanning...") before/during installation. These
     * are NOT permanently exempted (except core [DEFAULT_EXEMPT_PACKAGES]); instead, only
     * those installed on the device are temporarily allowed in memory while installing an
     * app update and automatically restored afterward.
     */
    val KNOWN_INSTALLER_SCANNER_PACKAGES = setOf(
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.vending",
        "com.google.android.gms",
        "com.android.providers.downloads",
        // Xiaomi / Redmi / POCO (MIUI / HyperOS)
        "com.miui.packageinstaller",
        "com.miui.guardprovider",
        "com.miui.securitycenter",
        "com.miui.securitycore",
        "com.miui.securityscan",
        "com.xiaomi.market",
        // Samsung (One UI)
        "com.samsung.android.packageinstaller",
        "com.samsung.android.lool",
        "com.samsung.android.sm.devicesecurity",
        "com.samsung.android.sm.devicesecurity.tcm",
        // Oppo / Realme / OnePlus (ColorOS / Realme UI / OxygenOS)
        "com.oplus.appdetail",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.oplus.securitypermission",
        "com.coloros.securitypermission",
        "com.heytap.market",
        // Vivo / iQOO
        "com.iqoo.secure",
        "com.vivo.appstore",
        // Huawei / Honor
        "com.huawei.appmarket",
        "com.huawei.systemmanager",
        "com.hihonor.appmarket",
        "com.hihonor.systemmanager",
    )

    /**
     * [allowForegroundOverride] is the optional "allow a blocked app while it is open"
     * setting: while the app is really in the foreground any firewall block (a rule or the
     * whitelist default deny) is lifted, and it is re-applied as soon as the app leaves
     * the foreground or the screen turns off.
     */
    fun isAllowed(
        mode: FirewallMode,
        networkType: NetworkType,
        rule: FirewallRule?,
        isForeground: Boolean,
        isSystemException: Boolean = false,
        temporaryAllowedPackages: Set<String> = emptySet(),
        allowForegroundOverride: Boolean = false,
    ): Boolean {
        if (isSystemException) return true
        if (rule != null && (
                rule.packageName == SELF_PACKAGE_NAME ||
                    rule.packageName in DEFAULT_EXEMPT_PACKAGES ||
                    rule.packageName in temporaryAllowedPackages
                )
        ) {
            return true
        }

        val networkAllowed = when (mode) {
            FirewallMode.BLACKLIST -> {
                if (rule == null) true else allowOnNetwork(rule, networkType)
            }
            FirewallMode.WHITELIST -> {
                if (rule == null || !rule.whitelistAllowed) false else allowOnNetwork(rule, networkType)
            }
        }
        if (!networkAllowed) {
            // Optional "allow while open": the user is actively using this app right now,
            // so let it work and re-block it once it leaves the foreground.
            if (!(allowForegroundOverride && isForeground)) return false
        }
        if (rule != null && rule.blockBackground && !isForeground) return false
        return true
    }

    private fun allowOnNetwork(rule: FirewallRule, networkType: NetworkType): Boolean =
        when (networkType) {
            NetworkType.WIFI -> rule.allowWifi
            NetworkType.MOBILE -> rule.allowMobile
        }

    /**
     * True when a saved rule can block traffic on any network: a non-exempt app is
     * denied Wi-Fi, denied mobile data, or blocked in the background. The current
     * network is deliberately ignored so a rule saved for the other network is never
     * forgotten. Shared by the VPN service (may the VPN stop?) and BootReceiver
     * (restore protection after boot?) so both always agree.
     */
    fun hasActiveBlocking(rules: List<FirewallRule>): Boolean = rules.any { rule ->
        if (rule.packageName in DEFAULT_EXEMPT_PACKAGES || rule.uid in DEFAULT_EXEMPT_UIDS) {
            false
        } else {
            !rule.allowWifi || !rule.allowMobile || rule.blockBackground
        }
    }
}
