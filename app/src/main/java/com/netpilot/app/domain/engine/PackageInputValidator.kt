package com.netpilot.app.domain.engine

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Pure validation for the package editor (docs/06-ui-screens.md).
 * Rejects NaN/Infinity because Kotlin's comparisons treat NaN as neither <= 0 nor >= 0
 * and Infinity would overflow the byte conversion.
 */
object PackageInputValidator {

    fun isValidPositiveSize(value: Double?): Boolean =
        value != null && value.isFinite() && value > 0.0

    fun isValidInitialUsed(value: Double?): Boolean =
        value == null || (value.isFinite() && value >= 0.0)

    fun clampInitialUsed(initialUsedBytes: Long, limitBytes: Long): Long =
        initialUsedBytes.coerceIn(0L, limitBytes.coerceAtLeast(0L))

    /**
     * Re-expresses a decimal size text after the user switches the display unit
     * (for example `500` MB -> `0.488281` GB) so the number is never silently
     * reinterpreted as 1024x larger/smaller. Returns null when the text is not a
     * finite non-negative number or the factors are invalid, in which case the
     * caller keeps the original text.
     */
    fun convertSizeText(text: String, fromFactor: Double, toFactor: Double): String? {
        if (!fromFactor.isFinite() || !toFactor.isFinite() || fromFactor <= 0.0 || toFactor <= 0.0) {
            return null
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val value = trimmed.replace(',', '.').toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < 0.0) return null
        val converted = value * fromFactor / toFactor
        if (!converted.isFinite()) return null
        if (converted == 0.0) return "0"
        return BigDecimal(converted)
            .round(MathContext(6, RoundingMode.HALF_UP))
            .stripTrailingZeros()
            .toPlainString()
    }
}
