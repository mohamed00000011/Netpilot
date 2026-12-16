package com.netpilot.app.ui.navigation

/**
 * The 5 main destinations of the bottom NavigationBar (docs/06-ui-screens.md).
 */
object Routes {
    const val DASHBOARD = "dashboard"
    const val MONITOR = "monitor"
    const val SPEED = "speed"
    const val FIREWALL = "firewall"
    const val PACKAGES = "packages"

    /** Full-screen settings destination opened from the Dashboard top bar (not a bottom tab). */
    const val SETTINGS = "settings"

    val ALL: List<String> = listOf(DASHBOARD, MONITOR, SPEED, FIREWALL, PACKAGES)
}
