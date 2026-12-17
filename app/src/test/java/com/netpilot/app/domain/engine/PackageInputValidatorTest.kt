package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageInputValidatorTest {

    @Test
    fun positiveFiniteSizesAreAccepted() {
        assertTrue(PackageInputValidator.isValidPositiveSize(1.0))
        assertTrue(PackageInputValidator.isValidPositiveSize(0.001))
        assertTrue(PackageInputValidator.isValidPositiveSize(Double.MAX_VALUE))
    }

    @Test
    fun zeroNegativeNonFiniteAndNullSizesAreRejected() {
        assertFalse(PackageInputValidator.isValidPositiveSize(null))
        assertFalse(PackageInputValidator.isValidPositiveSize(0.0))
        assertFalse(PackageInputValidator.isValidPositiveSize(-1.0))
        assertFalse(PackageInputValidator.isValidPositiveSize(Double.NaN))
        assertFalse(PackageInputValidator.isValidPositiveSize(Double.POSITIVE_INFINITY))
        assertFalse(PackageInputValidator.isValidPositiveSize(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun initialUsedAcceptsNullZeroAndPositiveFiniteValues() {
        assertTrue(PackageInputValidator.isValidInitialUsed(null))
        assertTrue(PackageInputValidator.isValidInitialUsed(0.0))
        assertTrue(PackageInputValidator.isValidInitialUsed(12.5))
    }

    @Test
    fun initialUsedRejectsNegativeAndNonFiniteValues() {
        assertFalse(PackageInputValidator.isValidInitialUsed(-0.1))
        assertFalse(PackageInputValidator.isValidInitialUsed(Double.NaN))
        assertFalse(PackageInputValidator.isValidInitialUsed(Double.POSITIVE_INFINITY))
        assertFalse(PackageInputValidator.isValidInitialUsed(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun clampInitialUsedCapsToLimitAndAvoidsNegativeValues() {
        assertEquals(500L, PackageInputValidator.clampInitialUsed(800L, 500L))
        assertEquals(300L, PackageInputValidator.clampInitialUsed(300L, 500L))
        assertEquals(0L, PackageInputValidator.clampInitialUsed(-10L, 500L))
        assertEquals(0L, PackageInputValidator.clampInitialUsed(10L, 0L))
        assertEquals(0L, PackageInputValidator.clampInitialUsed(10L, -5L))
    }

    private val mb = 1024.0 * 1024.0
    private val gb = 1024.0 * 1024.0 * 1024.0

    @Test
    fun convertSizeTextMovesTheValueToTheNewUnit() {
        assertEquals("1024", PackageInputValidator.convertSizeText("1", gb, mb))
        assertEquals("1", PackageInputValidator.convertSizeText("1024", mb, gb))
        assertEquals("0", PackageInputValidator.convertSizeText("0", mb, gb))
        assertEquals("1536", PackageInputValidator.convertSizeText("1.5", gb, mb))
        // Comma decimals are accepted like the editor does.
        assertEquals("512", PackageInputValidator.convertSizeText("0,5", gb, mb))
    }

    @Test
    fun convertSizeTextRoundTripsWithinSixSignificantDigits() {
        for (rawMb in listOf("0.1", "0.5", "1", "100", "476.84", "500", "999.99", "1024", "5120")) {
            val inGb = PackageInputValidator.convertSizeText(rawMb, mb, gb)!!
            val backMb = PackageInputValidator.convertSizeText(inGb, gb, mb)!!
            val expected = rawMb.toDouble()
            val actual = backMb.toDouble()
            assertEquals(
                "round trip of $rawMb MB through $inGb GB",
                expected,
                actual,
                expected * 1e-5,
            )
        }
    }

    @Test
    fun convertSizeTextRejectsInvalidInputs() {
        assertEquals(null, PackageInputValidator.convertSizeText("", mb, gb))
        assertEquals(null, PackageInputValidator.convertSizeText("abc", mb, gb))
        assertEquals(null, PackageInputValidator.convertSizeText("-5", mb, gb))
        assertEquals(null, PackageInputValidator.convertSizeText("NaN", mb, gb))
        assertEquals(null, PackageInputValidator.convertSizeText("5", 0.0, gb))
        assertEquals(null, PackageInputValidator.convertSizeText("5", mb, -1.0))
    }
}
