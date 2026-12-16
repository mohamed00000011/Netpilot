package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.DisplayUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteFormattersTest {

    private val kb = 1024L
    private val mb = 1024L * kb
    private val gb = 1024L * mb

    @Test
    fun formatsBytesWithAutomaticUnits() {
        assertEquals("0 B", ByteFormatters.formatBytes(0))
        assertEquals("512 B", ByteFormatters.formatBytes(512))
        assertEquals("1 KB", ByteFormatters.formatBytes(kb))
        assertEquals("1.5 KB", ByteFormatters.formatBytes(kb + kb / 2))
        assertEquals("2 MB", ByteFormatters.formatBytes(2 * mb))
        assertEquals("2.5 GB", ByteFormatters.formatBytes(2 * gb + gb / 2))
    }

    @Test
    fun formatsBytesWithFixedUnits() {
        assertEquals("1024 KB", ByteFormatters.formatBytes(mb, DisplayUnit.KB))
        assertEquals("0.5 MB", ByteFormatters.formatBytes(kb * 512, DisplayUnit.MB))
        assertEquals("1 GB", ByteFormatters.formatBytes(gb, DisplayUnit.GB))
    }

    @Test
    fun formatsSpeeds() {
        assertEquals("0 KB/s", ByteFormatters.formatSpeed(0))
        assertEquals("1 KB/s", ByteFormatters.formatSpeed(kb))
        assertEquals("512 KB/s", ByteFormatters.formatSpeed(512 * kb))
        assertEquals("1.5 MB/s", ByteFormatters.formatSpeed(mb + mb / 2))
        // 64 Kbps = 8000 B/s, shown with the same 1024-based unit as the live speed.
        assertEquals("7.8 KB/s", ByteFormatters.formatSpeed(8000))
        assertEquals("8 KB/s", ByteFormatters.formatSpeed(8192))
    }

    @Test
    fun formatsSpeedLimitsInKbpsAndMbps() {
        assertEquals("بدون حدود", ByteFormatters.formatKbps(0))
        assertEquals("64 Kbps", ByteFormatters.formatKbps(64))
        assertEquals("256 Kbps", ByteFormatters.formatKbps(256))
        assertEquals("1 Mbps", ByteFormatters.formatKbps(1000))
        assertEquals("5 Mbps", ByteFormatters.formatKbps(5000))
        assertEquals("20 Mbps", ByteFormatters.formatKbps(20_000))
        assertEquals("1.5 Mbps", ByteFormatters.formatKbps(1500))
        assertEquals("بدون حدود", ByteFormatters.formatKbps(-5))
    }

    @Test
    fun handlesNegativeAndExtremeValuesWithoutMinusZeroOrOverflow() {
        assertEquals("0 GB", ByteFormatters.formatBytes(-1L, DisplayUnit.GB))
        assertEquals("0 KB/s", ByteFormatters.formatSpeed(-1L))
        assertTrue(ByteFormatters.formatBytes(Long.MIN_VALUE).endsWith("GB"))
        assertTrue(ByteFormatters.formatSpeed(Long.MIN_VALUE).endsWith("MB/s"))
    }
}
