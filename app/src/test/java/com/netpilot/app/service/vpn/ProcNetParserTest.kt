package com.netpilot.app.service.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProcNetParserTest {

    @Test
    fun parsesIpv4HexLittleEndian() {
        assertArrayEquals(byteArrayOf(127, 0, 0, 1), ProcNetParser.parseAddressHex("0100007F", ipv6 = false))
        assertArrayEquals(
            byteArrayOf(10, 111, 222.toByte(), 1),
            ProcNetParser.parseAddressHex("01DE6F0A", ipv6 = false),
        )
        assertNull(ProcNetParser.parseAddressHex("0100007G", ipv6 = false))
        assertNull(ProcNetParser.parseAddressHex("0100", ipv6 = false))
    }

    @Test
    fun parsesIpv6HexAndNormalizesIpv4Mapped() {
        val address = ProcNetParser.parseAddressHex(
            "0000000000000000FFFF00000201A8C0",
            ipv6 = true,
        )
        assertNotNull(address)
        address!!
        assertEquals(16, address.size)
        val normalized = ProcNetParser.normalizeIp(address)
        assertArrayEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 2), normalized)
    }

    @Test
    fun parsesTableLineAndFindsUid() {
        val table = """
            sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
             0: 0100007F:1F90 08080808:0035 01 00000000:00000000 00:00000000 00000000  10123        0 12345 1 0000000000000000 100 0 0 10 0
             1: 0100007F:9999 08080808:01BB 01 00000000:00000000 00:00000000 00000000  10456        0 12346 1 0000000000000000 100 0 0 10 0
        """.trimIndent()
        val entries = ProcNetParser.parseTable(table, ipv6 = false)
        assertEquals(2, entries.size)
        val uid = ProcNetParser.findUid(
            entries,
            byteArrayOf(127, 0, 0, 1),
            8080,
            byteArrayOf(8, 8, 8, 8),
            53,
        )
        assertEquals(10123, uid)
    }

    @Test
    fun fallbackMatchesPortsWhenLocalAddressChanged() {
        val entries = listOf(
            ProcNetEntry(
                localAddress = byteArrayOf(192.toByte(), 168.toByte(), 1, 5),
                localPort = 5000,
                remoteAddress = byteArrayOf(8, 8, 8, 8),
                remotePort = 443,
                uid = 10_777,
            ),
        )
        val uid = ProcNetParser.findUid(
            entries,
            srcIp = byteArrayOf(10, 111, 222.toByte(), 1),
            srcPort = 5000,
            dstIp = byteArrayOf(8, 8, 8, 8),
            dstPort = 443,
        )
        assertEquals(10_777, uid)
        assertEquals(
            -1,
            ProcNetParser.findUid(
                entries,
                byteArrayOf(10, 111, 222.toByte(), 1),
                5001,
                byteArrayOf(8, 8, 8, 8),
                443,
            ),
        )
    }

    @Test
    fun matchesUnconnectedUdpSockets() {
        val entries = listOf(
            ProcNetEntry(
                localAddress = byteArrayOf(10, 111, 222.toByte(), 1),
                localPort = 4000,
                remoteAddress = byteArrayOf(0, 0, 0, 0),
                remotePort = 0,
                uid = 10_500,
            ),
        )
        assertEquals(
            10_500,
            ProcNetParser.findUid(
                entries,
                byteArrayOf(10, 111, 222.toByte(), 1),
                4000,
                byteArrayOf(1, 1, 1, 1),
                53,
            ),
        )
    }
}
