package com.netpilot.app.domain.model

data class SpeedPreset(
    val id: Long = 0L,
    val label: String,
    val downloadKbps: Int,
    val uploadKbps: Int,
    val isDefault: Boolean = true,
)
