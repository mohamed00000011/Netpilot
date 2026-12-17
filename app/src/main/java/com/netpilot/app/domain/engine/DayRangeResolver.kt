package com.netpilot.app.domain.engine

import java.time.Instant
import java.time.ZoneId

/**
 * Single source of truth for the "today" window shared by the Dashboard and the
 * Monitor DAY filter: the local calendar day starting at midnight
 * (docs/02-requirements.md MON-01).
 */
object DayRangeResolver {

    fun startOfDayMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(nowMs)
            .atZone(zoneId)
            .toLocalDate()
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
}
