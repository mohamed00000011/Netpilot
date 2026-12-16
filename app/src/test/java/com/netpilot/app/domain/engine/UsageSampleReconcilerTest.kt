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
}
