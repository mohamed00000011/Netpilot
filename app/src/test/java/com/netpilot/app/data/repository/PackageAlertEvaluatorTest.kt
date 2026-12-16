package com.netpilot.app.data.repository

import com.netpilot.app.data.local.db.dao.PackageAlertLogDao
import com.netpilot.app.data.local.db.entities.PackageAlertLogEntity
import com.netpilot.app.domain.model.DataPackage
import com.netpilot.app.domain.model.NetworkType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageAlertEvaluatorTest {

    private val mb = 1024L * 1024L
    private val nowMs = 1_773_576_000_000L // 2026-03-15T12:00:00Z

    private class FakeAlertLogDao : PackageAlertLogDao {
        val logs = mutableListOf<PackageAlertLogEntity>()

        override suspend fun insert(log: PackageAlertLogEntity): Long {
            val duplicate = logs.any {
                it.packageId == log.packageId &&
                    it.cycleKey == log.cycleKey &&
                    it.thresholdPercent == log.thresholdPercent
            }
            if (duplicate) return -1L
            val stored = log.copy(id = logs.size + 1L)
            logs += stored
            return stored.id
        }

        override suspend fun getAlertedThresholds(packageId: Long, cycleKey: String): List<Int> =
            logs.filter { it.packageId == packageId && it.cycleKey == cycleKey }
                .map { it.thresholdPercent }

        override suspend fun deleteOlderThan(cutoffMs: Long) {
            logs.removeAll { it.triggeredAt < cutoffMs }
        }

        override suspend fun deleteAll() {
            logs.clear()
        }
    }

    private fun pkg(
        id: Long = 1L,
        limitBytes: Long = 100 * mb,
        trackedDeltaBytes: Long = 0L,
        thresholds: List<Int> = listOf(80),
        cycleResetAt: Long? = null,
        isActive: Boolean = true,
    ) = DataPackage(
        id = id,
        name = "باقة الاختبار",
        networkType = NetworkType.MOBILE,
        limitBytes = limitBytes,
        trackedDeltaBytes = trackedDeltaBytes,
        cycleStartDay = 1,
        alertThresholds = thresholds,
        cycleResetAt = cycleResetAt,
        isActive = isActive,
        createdAt = 0L,
    )

    @Test
    fun disabledAlertsDoNothingAndDoNotLog() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val triggers = evaluator.evaluate(
            pkg = pkg(trackedDeltaBytes = 90 * mb),
            alertsEnabled = false,
            nowMs = nowMs,
        )
        assertTrue(triggers.isEmpty())
        assertTrue(dao.logs.isEmpty())
    }

    @Test
    fun belowThresholdTriggersNothing() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val triggers = evaluator.evaluate(
            pkg = pkg(trackedDeltaBytes = 79 * mb),
            alertsEnabled = true,
            nowMs = nowMs,
        )
        assertTrue(triggers.isEmpty())
        assertTrue(dao.logs.isEmpty())
    }

    @Test
    fun thresholdTriggersOncePerCycleAndNotAgain() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val packageAt85 = pkg(trackedDeltaBytes = 85 * mb)

        val first = evaluator.evaluate(packageAt85, alertsEnabled = true, nowMs = nowMs)
        assertEquals(listOf(80), first.map { it.thresholdPercent })
        assertEquals(1, dao.logs.size)

        val second = evaluator.evaluate(packageAt85, alertsEnabled = true, nowMs = nowMs + 60_000L)
        assertTrue(second.isEmpty())
        assertEquals(1, dao.logs.size)
    }

    @Test
    fun reachingFullTriggersOneHundredAutomatically() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val fullPackage = pkg(trackedDeltaBytes = 105 * mb, thresholds = listOf(90))

        val first = evaluator.evaluate(fullPackage, alertsEnabled = true, nowMs = nowMs)
        assertEquals(listOf(90, 100), first.map { it.thresholdPercent })
        assertEquals(2, dao.logs.size)

        val second = evaluator.evaluate(fullPackage, alertsEnabled = true, nowMs = nowMs)
        assertTrue(second.isEmpty())
        assertEquals(2, dao.logs.size)
    }

    @Test
    fun resetCycleAllowsTheSameThresholdToAlertAgain() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val at85 = pkg(trackedDeltaBytes = 85 * mb)
        assertEquals(1, evaluator.evaluate(at85, alertsEnabled = true, nowMs = nowMs).size)

        val reset = at85.copy(cycleResetAt = 1_000L)
        val triggers = evaluator.evaluate(reset, alertsEnabled = true, nowMs = nowMs)
        assertEquals(listOf(80), triggers.map { it.thresholdPercent })
        assertEquals(2, dao.logs.size)
    }

    @Test
    fun inactivePackageDoesNotAlert() = runTest {
        val dao = FakeAlertLogDao()
        val evaluator = PackageAlertEvaluator(dao, nowProvider = { nowMs })
        val triggers = evaluator.evaluate(
            pkg(trackedDeltaBytes = 100 * mb, isActive = false),
            alertsEnabled = true,
            nowMs = nowMs,
        )
        assertTrue(triggers.isEmpty())
        assertTrue(dao.logs.isEmpty())
    }
}
