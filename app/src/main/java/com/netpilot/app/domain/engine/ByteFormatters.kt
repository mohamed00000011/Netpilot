package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DisplayUnit
import java.util.Locale
import kotlin.math.abs

/**
 * Size and speed formatting with binary units (1 KB = 1024 B, 1 MB = 1024 KB, 1 GB = 1024 MB).
 */
object ByteFormatters {

    private const val KB = 1024.0
    private const val MB = 1024.0 * 1024.0
    private const val GB = 1024.0 * 1024.0 * 1024.0

    fun formatBytes(bytes: Long, unit: DisplayUnit = DisplayUnit.AUTO): String {
        val value = abs(bytes.toDouble())
        return when (unit) {
            DisplayUnit.AUTO -> when {
                value >= GB -> number(bytes / GB) + " GB"
                value >= MB -> number(bytes / MB) + " MB"
                value >= KB -> number(bytes / KB) + " KB"
                else -> "$bytes B"
            }
            DisplayUnit.KB -> number(bytes / KB) + " KB"
            DisplayUnit.MB -> number(bytes / MB) + " MB"
            DisplayUnit.GB -> number(bytes / GB) + " GB"
        }
    }

    /** Formats a byte-per-second speed as KB/s or MB/s. */
    fun formatSpeed(bytesPerSec: Long): String {
        val value = abs(bytesPerSec.toDouble())
        return when {
            value >= MB -> number(bytesPerSec / MB) + " MB/s"
            else -> number(bytesPerSec / KB) + " KB/s"
        }
    }

    /** Formats a Kbps limit; 0 or less means unlimited. */
    fun formatKbps(kbps: Int, unlimitedText: String = "بدون حدود"): String = when {
        kbps <= 0 -> unlimitedText
        kbps >= 1000 -> {
            val mbps = kbps / 1000.0
            "${number(mbps)} Mbps"
        }
        else -> "$kbps Kbps"
    }

    private fun number(value: Double): String {
        val rounded = String.format(Locale.US, "%.1f", value)
        val trimmed = if (rounded.endsWith(".0")) rounded.dropLast(2) else rounded
        return if (trimmed == "-0") "0" else trimmed
    }
}
