package com.netpilot.app.service.vpn.packet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpPacketTest {

    @Test
    fun ipv6ParseWalksExtensionHeadersAndDetectsFragmentation() {
        // IPv6 (40B) -> Hop-by-Hop (0, 8B) -> Fragment (44, 8B) -> UDP (17, 8B)
        val totalPayload = 8 + 8 + 8
        val packet = ByteArray(Ipv6.HEADER_LENGTH + totalPayload)
        packet[0] = 0x60
        Checksum.writeU16(packet, 4, totalPayload)
        packet[6] = 0 // Next Header: Hop-by-Hop
        packet[7] = 64

        // Hop-by-Hop header at offset 40: next=44 (Fragment), hdrExtLen=0 -> (0+1)*8 = 8 bytes
        packet[40] = 44
        packet[41] = 0

        // Fragment header at offset 48: next=17 (UDP), 8 bytes
        packet[48] = IpProtocol.UDP.toByte()

        val parsed = Ipv6.parse(packet)
        assertNotNull(parsed)
        assertEquals(IpProtocol.UDP, parsed!!.protocol)
        assertTrue(parsed.isFragmented)
        assertEquals(56, parsed.headerLength)
        assertEquals(56, parsed.payloadOffset)
        assertEquals(8, parsed.payloadLength)
    }

    @Test
    fun ipv6ParsePlainUdpIsNotFragmented() {
        val packet = Ipv6.build(
            nextHeader = IpProtocol.UDP,
            srcIp = ByteArray(16),
            dstIp = ByteArray(16),
            payload = ByteArray(8),
        )
        val parsed = Ipv6.parse(packet)
        assertNotNull(parsed)
        assertEquals(IpProtocol.UDP, parsed!!.protocol)
        assertFalse(parsed.isFragmented)
        assertEquals(40, parsed.headerLength)
    }
}
