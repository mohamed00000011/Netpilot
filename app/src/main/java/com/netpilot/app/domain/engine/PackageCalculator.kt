package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.PackageForecast
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.ceil

/**
 * Pure package and cycle calculations (docs/02-requirements.md PKG-01..PKG-07).
 *
 * Cycle rules:
 * - cycleEndDate is exclusive: [cycleStartDate, cycleEndDate).
 * - The daily average uses only trackedDeltaBytes, never initialUsedBytes.
 * - Multiple active packages are supported.
 */
object PackageCalculator {

    private const val MILLIS_PER_DAY = 86_400_000.0

    fun resolveCycleDay(yearMonth: YearMonth, renewalDay: Int): LocalDate =
        yearMonth.atDay(renewalDay.coerceIn(1, yearMonth.lengthOfMonth()))

    /** Returns [start, end) as dates for the cycle that contains [today]. */
    fun currentCycle(today: LocalDate, renewalDay: Int): Pair<LocalDate, LocalDate> {
        val currentMonth = YearMonth.from(today)
        val thisMonthCycleDay = resolveCycleDay(currentMonth, renewalDay)
        val start = if (today.dayOfMonth >= thisMonthCycleDay.dayOfMonth) {
            thisMonthCycleDay
        } else {
            resolveCycleDay(currentMonth.minusMonths(1), renewalDay)
        }
        val end = resolveCycleDay(YearMonth.from(start).plusMonths(1), renewalDay)
        return start to end
    }

    fun cycleKey(cycleStartDate: LocalDate, cycleResetAt: Long?): String =
        "${cycleStartDate}_${cycleResetAt ?: 0L}"

    fun calculate(
        pkg: DataPackage,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): PackageForecast {
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val (cycleStartDate, cycleEndDate) = currentCycle(today, pkg.cycleStartDay)
        val cycleStartMs = cycleStartDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val effectiveStartMs = PackageAttribution.effectiveStartMs(
            cycleStartMs = cycleStartMs,
            cycleResetAt = pkg.cycleResetAt,
            createdAt = pkg.createdAt,
        )

        val isFirstCycleWithInitial =
            pkg.initialUsedBytes > 0L && pkg.createdAt >= cycleStartMs && pkg.cycleResetAt == null
        val countedInitial = if (isFirstCycleWithInitial) pkg.initialUsedBytes.coerceAtLeast(0L) else 0L

        val currentCycleKey = cycleKey(cycleStartDate, pkg.cycleResetAt)
        // A stored delta belongs to the cycle it was measured in. After a renewal the sync
        // has not run yet, so the old delta must not be shown as usage of the new cycle.
        val trackedDeltaBytes = if (pkg.trackedCycleKey.isNotEmpty() && pkg.trackedCycleKey != currentCycleKey) {
            0L
        } else {
            pkg.trackedDeltaBytes.coerceAtLeast(0L)
        }

        val usedBytes = if (trackedDeltaBytes > Long.MAX_VALUE - countedInitial) {
            Long.MAX_VALUE
        } else {
            trackedDeltaBytes + countedInitial
        }
        val remainingBytes = maxOf(0L, pkg.limitBytes - usedBytes)
        val usedPercent = if (pkg.limitBytes > 0L) {
            usedBytes.toDouble() / pkg.limitBytes.toDouble() * 100.0
        } else {
            0.0
        }

        val elapsedDays = maxOf(1.0, (nowMs - effectiveStartMs).toDouble() / MILLIS_PER_DAY)
        val dailyAvgBytesPerDay = trackedDeltaBytes.toDouble() / elapsedDays

        val estimatedDaysLeft: Int? = when {
            remainingBytes == 0L -> 0
            dailyAvgBytesPerDay <= 0.0 -> null
            else -> {
                val raw = ceil(remainingBytes.toDouble() / dailyAvgBytesPerDay)
                if (raw > Int.MAX_VALUE) Int.MAX_VALUE else raw.toInt()
            }
        }

        val willLastUntilRenewal = when {
            remainingBytes == 0L -> false
            estimatedDaysLeft == null -> true
            else -> !today.plusDays(estimatedDaysLeft.toLong()).isBefore(cycleEndDate)
        }

        return PackageForecast(
            packageId = pkg.id,
            usedBytes = usedBytes,
            remainingBytes = remainingBytes,
            usedPercent = usedPercent,
            dailyAvgBytesPerDay = dailyAvgBytesPerDay,
            estimatedDaysLeft = estimatedDaysLeft,
            willLastUntilRenewal = willLastUntilRenewal,
            cycleStartDate = cycleStartDate,
            cycleEndDate = cycleEndDate,
            cycleKey = currentCycleKey,
        )
    }

    /** Supports multiple active packages at the same time. */
    fun calculateActive(
        packages: List<DataPackage>,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<PackageForecast> =
        packages.filter { it.isActive }.map { calculate(it, nowMs, zoneId) }
}
