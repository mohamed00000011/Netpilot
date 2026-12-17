package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageSampleReconcilerTest {

    private fun usage(uid: Int, rx: Long, tx: Long = 0L) =
        UsageSampleReconciler.SummaryUsage(uid = uid, rxBytes = rx, txBytes = tx)

    @Test
    fun tetheringUidMissingFromDetailsIsAdded() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = setOf(10_123, 10_456),
            summary = listOf(usage(10_123, 500L), usage(10_456, 700L), usage(-5, 9_000L, 1_000L)),
        )

        assertEquals(1, missing.size)
        assertEquals(-5, missing.single().uid)
        assertEquals(9_000L, missing.single().rxBytes)
        assertEquals(1_000L, missing.single().txBytes)
    }

    @Test
    fun uidPresentInDetailsIsNeverAddedTwice() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = setOf(-5),
            summary = listOf(usage(-5, 9_000L)),
        )

        assertTrue(missing.isEmpty())
    }

    @Test
    fun aggregateRowIsAlwaysIgnored() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = emptySet(),
            summary = listOf(usage(UsageSampleReconciler.UID_ALL, 1_000_000L), usage(42, 10L)),
        )

        assertEquals(listOf(42), missing.map { it.uid })
    }

    @Test
    fun emptyAndNegativeByteBucketsAreIgnored() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = emptySet(),
            summary = listOf(usage(7, 0L, 0L), usage(8, -5L, 0L), usage(9, 3L, -2L)),
        )

        assertEquals(listOf(9), missing.map { it.uid })
        assertEquals(3L, missing.single().rxBytes)
        assertEquals(0L, missing.single().txBytes)
    }

    @Test
    fun repeatedBucketsOfTheSameUidAreSummed() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = emptySet(),
            summary = listOf(usage(-5, 100L, 10L), usage(-5, 250L, 20L), usage(-4, 1L)),
        )

        val tethering = missing.first { it.uid == -5 }
        assertEquals(350L, tethering.rxBytes)
        assertEquals(30L, tethering.txBytes)
        assertEquals(2, missing.size)
    }

    @Test
    fun emptySummaryProducesNothing() {
        assertTrue(UsageSampleReconciler.missingUids(setOf(1, 2), emptyList()).isEmpty())
        assertTrue(UsageSampleReconciler.aggregateByUid(emptyList()).isEmpty())
    }

    @Test
    fun emptyDetailsKeepEveryRealUid() {
        val missing = UsageSampleReconciler.missingUids(
            detailsUids = emptySet(),
            summary = listOf(usage(1, 5L), usage(-5, 6L), usage(1000, 7L)),
        )

        assertEquals(setOf(1, -5, 1000), missing.map { it.uid }.toSet())
    }

    @Test
    fun reconcileDeficitAddsMissingHotspotDeltaWithoutDoubleCounting() {
        val details = mapOf(
            -5 to usage(-5, 100_000_000L, 20_000_000L),
            10_123 to usage(10_123, 50_000L, 10_000L),
        )
        val summary = listOf(
            usage(-5, 280_000_000L, 33_000_000L),
            usage(10_123, 50_000L, 10_000L),
        )

        val deficits = UsageSampleReconciler.reconcileDeficit(details, summary)

        assertEquals(1, deficits.size)
        assertEquals(-5, deficits.single().uid)
        assertEquals(180_000_000L, deficits.single().rxBytes)
        assertEquals(13_000_000L, deficits.single().txBytes)
    }

    @Test
    fun aggregateByUidSaturatesInsteadOfOverflowing() {
        val summary = listOf(
            usage(-5, Long.MAX_VALUE, 10L),
            usage(-5, 50L, 20L),
        )
        val total = UsageSampleReconciler.aggregateByUid(summary).single()
        assertEquals(Long.MAX_VALUE, total.rxBytes)
        assertEquals(30L, total.txBytes)
    }

    @Test
    fun deficitBudgetCapsSliceSumAtOverallDeficit() {
        val overall = listOf(usage(-5, 20L, 5L))
        val slices = listOf(
            UsageSampleReconciler.SliceDeficit(1000L, usage(-5, 30L, 5L)),
            UsageSampleReconciler.SliceDeficit(2000L, usage(-5, 10L, 5L)),
        )

        val capped = UsageSampleReconciler.applyDeficitBudget(overall, slices)

        assertEquals(1, capped.size)
        assertEquals(1000L, capped.single().bucketStartMs)
        assertEquals(20L, capped.single().usage.rxBytes)
        assertEquals(5L, capped.single().usage.txBytes)
    }

    @Test
    fun deficitBudgetSpreadsAcrossSlicesAndSkipsUnknownOrEmptyUids() {
        val overall = listOf(usage(-5, 30L), usage(42, 10L))
        val slices = listOf(
            UsageSampleReconciler.SliceDeficit(1000L, usage(-5, 12L)),
            UsageSampleReconciler.SliceDeficit(2000L, usage(99, 50L)),
            UsageSampleReconciler.SliceDeficit(3000L, usage(42, 4L)),
            UsageSampleReconciler.SliceDeficit(4000L, usage(-5, 100L)),
            UsageSampleReconciler.SliceDeficit(5000L, usage(42, 0L)),
        )

        val capped = UsageSampleReconciler.applyDeficitBudget(overall, slices)

        assertEquals(listOf(1000L, 3000L, 4000L), capped.map { it.bucketStartMs })
        assertEquals(listOf(12L, 4L, 18L), capped.map { it.usage.rxBytes })
        assertEquals(0L, capped.last().usage.txBytes)
    }

    @Test
    fun deficitBudgetIsEmptyWhenThereIsNoOverallDeficit() {
        val capped = UsageSampleReconciler.applyDeficitBudget(
            overallDeficits = emptyList(),
            sliceDeficits = listOf(UsageSampleReconciler.SliceDeficit(1000L, usage(-5, 10L))),
        )
        assertTrue(capped.isEmpty())
    }

    @Test
    fun reconcileDeficitIgnoresUidWhenDetailsMatchOrExceedSummary() {
        val details = mapOf(
            -5 to usage(-5, 9_000L, 1_000L),
        )
        val summary = listOf(
            usage(-5, 8_000L, 1_000L),
        )

        val deficits = UsageSampleReconciler.reconcileDeficit(details, summary)
        assertTrue(deficits.isEmpty())
    }
}
