package com.netpilot.app.domain.model

/**
 * Speed limit settings. 0 Kbps means no limit (docs/02-requirements.md SPD-05).
 * Range: 64 Kbps .. 20 Mbps.
 */
data class SpeedLimitConfig(
    val enabled: Boolean = false,
    val downloadKbps: Int = 0,
    val uploadKbps: Int = 0,
) {
    val isUnlimited: Boolean
        get() = downloadKbps <= 0 && uploadKbps <= 0
}
