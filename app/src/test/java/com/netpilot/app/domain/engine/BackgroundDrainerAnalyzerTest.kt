package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundDrainerAnalyzerTest {

    private val mb = 1024L * 1024L

    @Test
    fun filtersNoiseBelowThresholdAndUidAll() {
        val inputs = listOf(
            BackgroundDrainerInput(
                packageName = "uid:-1",
                uid = -1,
                label = "Total",
                isSystemApp = true,
                isDeleted = false,
                rxBytes = 50L * mb,
                txBytes = 0L,
                foregroundBytes = 0L,
                backgroundBytes = 50L * mb,
            ),
            BackgroundDrainerInput(
                packageName = "com.small.app",
                uid = 10100,
                label = "Small App",
                isSystemApp = false,
                isDeleted = false,
                rxBytes = 500L * 1024L,
                txBytes = 0L,
                foregroundBytes = 0L,
                backgroundBytes = 500L * 1024L,
            ),
            BackgroundDrainerInput(
                packageName = "com.drainer.one",
                uid = 10101,
                label = "Drainer One",
                isSystemApp = false,
                isDeleted = false,
                rxBytes = 4L * mb,
                txBytes = 0L,
                foregroundBytes = 1L * mb,
                backgroundBytes = 3L * mb,
            ),
        )

        val result = BackgroundDrainerAnalyzer.analyze(inputs)

        assertEquals(1, result.size)
        assertEquals("com.drainer.one", result.first().packageName)
        assertEquals(75.0, result.first().backgroundPercent, 0.01)
        assertTrue(result.first().blockableInFirewall)
    }

    @Test
    fun sortsDescendingByBackgroundBytesAndMarksExemptSystemApps() {
        val inputs = listOf(
            BackgroundDrainerInput(
                packageName = "com.google.android.gms",
                uid = 10050,
                label = "Google Play Services",
                isSystemApp = true,
                isDeleted = false,
                rxBytes = 10L * mb,
                txBytes = 0L,
                foregroundBytes = 2L * mb,
                backgroundBytes = 8L * mb,
            ),
            BackgroundDrainerInput(
                packageName = "com.video.app",
                uid = 10200,
                label = "Video App",
                isSystemApp = false,
                isDeleted = false,
                rxBytes = 100L * mb,
                txBytes = 0L,
                foregroundBytes = 95L * mb,
                backgroundBytes = 5L * mb,
            ),
            BackgroundDrainerInput(
                packageName = "com.social.app",
                uid = 10201,
                label = "Social App",
                isSystemApp = false,
                isDeleted = false,
                rxBytes = 20L * mb,
                txBytes = 0L,
                foregroundBytes = 5L * mb,
                backgroundBytes = 15L * mb,
            ),
            BackgroundDrainerInput(
                packageName = "uid:1000",
                uid = 1000,
                label = "System Services",
                isSystemApp = true,
                isDeleted = false,
                rxBytes = 12L * mb,
                txBytes = 0L,
                foregroundBytes = 0L,
                backgroundBytes = 12L * mb,
            ),
        )

        val result = BackgroundDrainerAnalyzer.analyze(inputs)

        assertEquals(
            listOf("com.social.app", "uid:1000", "com.google.android.gms", "com.video.app"),
            result.map { it.packageName },
        )
        assertTrue(result[0].blockableInFirewall)
        assertFalse(result[1].blockableInFirewall) // uid:1000 exempt
        assertFalse(result[2].blockableInFirewall) // gms exempt
        assertTrue(result[3].blockableInFirewall)
    }

    @Test
    fun inputTotalBytesSaturatesInsteadOfOverflowing() {
        val input = BackgroundDrainerInput(
            packageName = "com.huge.app",
            uid = 10999,
            label = "Huge",
            isSystemApp = false,
            isDeleted = false,
            rxBytes = Long.MAX_VALUE,
            txBytes = Long.MAX_VALUE,
            foregroundBytes = 0L,
            backgroundBytes = 0L,
        )
        assertEquals(Long.MAX_VALUE, input.totalBytes)
    }

    @Test
    fun selfPackageAndDeletedAppsAreNotBlockableAndNegativeMinIsClamped() {
        val inputs = listOf(
            BackgroundDrainerInput(
                packageName = FirewallPolicy.SELF_PACKAGE_NAME,
                uid = 10999,
                label = "Netpilot",
                isSystemApp = false,
                isDeleted = false,
                rxBytes = 5L * mb,
                txBytes = 0L,
                foregroundBytes = 0L,
                backgroundBytes = 5L * mb,
            ),
            BackgroundDrainerInput(
                packageName = "com.deleted.app",
                uid = -4,
                label = "محذوف",
                isSystemApp = false,
                isDeleted = true,
                rxBytes = 2L * mb,
                txBytes = 0L,
                foregroundBytes = 0L,
                backgroundBytes = 2L * mb,
            ),
        )
        val result = BackgroundDrainerAnalyzer.analyze(inputs, minBackgroundBytes = -100L)
        assertEquals(2, result.size)
        assertFalse(result.first { it.packageName == FirewallPolicy.SELF_PACKAGE_NAME }.blockableInFirewall)
        assertFalse(result.first { it.packageName == "com.deleted.app" }.blockableInFirewall)
    }
}
