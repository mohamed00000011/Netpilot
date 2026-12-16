package com.netpilot.app.domain.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Natural Arabic relative time for "last connected" labels (docs/06-ui-screens.md).
 */
object RelativeTimeAr {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateFormatter = DateTimeFormatter.ofPattern("d/M/yyyy")

    fun format(
        timestampMs: Long?,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String? {
        if (timestampMs == null || timestampMs <= 0L) return null
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        if (diffMs < 60_000L) return "الآن"
        val minutes = diffMs / 60_000L
        if (minutes < 60L) return "منذ $minutes دقيقة"

        val then = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val thenDate = then.toLocalDate()
        return when {
            thenDate == today -> "اليوم ${then.format(timeFormatter)}"
            thenDate == today.minusDays(1) -> "أمس ${then.format(timeFormatter)}"
            else -> {
                val days = ChronoUnit.DAYS.between(thenDate, today).coerceAtLeast(2L)
                if (days < 30L) "منذ $days يوم" else then.format(dateFormatter)
            }
        }
    }
}
