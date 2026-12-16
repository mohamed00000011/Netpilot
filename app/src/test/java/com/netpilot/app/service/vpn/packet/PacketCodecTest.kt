package com.netpilot.app.service.vpn.packet

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketCodecTest {

    private val clientIp = byteArrayOf(10, 111, 222.toByte(), 1)
    private val serverIp4 = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
    private val clientIp6 = ByteArray(16).apply { this[15] = 1; this[0] = 0xFD.toByte() }
    private val serverIp6 = ByteArray(16).apply { this[0] = 0x26; this[1] = 0x06 }

    @Test
    fun ipv4BuildParseRoundTripAndHeaderChecksum() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val packet = Ipv4.build(IpProtocol.UDP, clientIp, serverIp4, payload, ttl = 55)
        val parsed = IpParser.parse(packet)
        assertTrue(parsed is Ipv4Packet)
        parsed as Ipv4Packet
        assertEquals(4, parsed.version)
        assertEquals(IpProtocol.UDP, parsed.protocol)
        assertEquals(55, parsed.ttl)
        assertEquals(20, parsed.headerLength)
        assertEquals(25, parsed.totalLength)
        assertEquals(5, parsed.payloadLength)
        assertArrayEquals(clientIp, parsed.srcIp)
        assertArrayEquals(serverIp4, parsed.dstIp)
        assertArrayEquals(payload, packet.copyOfRange(20, 25))
        assertTrue(Checksum.isValid(Checksum.sumWords(packet, 0, 20)))
        assertFalse(parsed.isFragmented)
    }

    @Test
    fun ipv4RejectsInvalidPackets() {
        assertNull(IpParser.parse(byteArrayOf(0x45, 0, 0, 10)))
        val valid = Ipv4.build(IpProtocol.UDP, clientIp, serverIp4, ByteArray(0))
        val corrupt = valid.copyOf().also { it[0] = 0x55 }
        assertNull(IpParser.parse(corrupt))
        val truncated = valid.copyOf(valid.size - 1)
        assertNull(IpParser.parse(truncated))
    }

    @Test
    fun tcpBuildParseWithOptionsAndChecksum() {
        val payload = "hello".toByteArray()
        val packet = Tcp.buildPacket(
            srcIp = clientIp,
            dstIp = serverIp4,
            srcPort = 40_000,
            dstPort = 443,
            seq = 0x12345678L,
            ack = 0x9ABCDEF0L,
            flags = TcpFlags.SYN or TcpFlags.ACK,
            window = 64240,
            payload = payload,
            mss = 1460,
            windowScale = 7,
        )
        val ip = IpParser.parse(packet)
        assertNotNull(ip)
        ip!!
        assertEquals(IpProtocol.TCP, ip.protocol)
        val tcp = Tcp.parse(ip)
        assertNotNull(tcp)
        tcp!!
        assertEquals(40_000, tcp.srcPort)
        assertEquals(443, tcp.dstPort)
        assertEquals(0x12345678L, tcp.seq)
        assertEquals(0x9ABCDEF0L, tcp.ack)
        assertEquals(TcpFlags.SYN or TcpFlags.ACK, tcp.flags)
        assertEquals(64240, tcp.window)
        assertEquals(1460, tcp.mssOption)
        assertEquals(7, tcp.windowScaleOption)
        assertArrayEquals(payload, tcp.payload)
        val sum = Checksum.pseudoHeaderSum(clientIp, serverIp4, IpProtocol.TCP, ip.payloadLength) +
            Checksum.sumWords(ip.raw, ip.payloadOffset, ip.payloadLength)
        assertTrue(Checksum.isValid(sum))
    }

    @Test
    fun tcpRstForSynSwapsEndpointsAndAcksSyn() {
        val synPacket = Tcp.buildPacket(
            srcIp = clientIp,
            dstIp = serverIp4,
            srcPort = 51_234,
            dstPort = 80,
            seq = 1000L,
            ack = 0L,
            flags = TcpFlags.SYN,
            window = 65535,
            mss = 1460,
        )
        val ip = IpParser.parse(synPacket)!!
        val syn = Tcp.parse(ip)!!
        val rstPacket = Tcp.buildRstFor(ip, syn)
        assertNotNull(rstPacket)
        rstPacket!!
        val rstIp = IpParser.parse(rstPacket)!!
        val rst = Tcp.parse(rstIp)!!
        assertTrue(rst.hasRst)
        assertTrue(rst.hasAck)
        assertArrayEquals(serverIp4, rstIp.srcIp)
        assertArrayEquals(clientIp, rstIp.dstIp)
        assertEquals(80, rst.srcPort)
        assertEquals(51_234, rst.dstPort)
        assertEquals(0L, rst.seq)
        assertEquals(1001L, rst.ack)
        val sum = Checksum.pseudoHeaderSum(rstIp.srcIp, rstIp.dstIp, IpProtocol.TCP, rstIp.payloadLength) +
            Checksum.sumWords(rstIp.raw, rstIp.payloadOffset, rstIp.payloadLength)
        assertTrue(Checksum.isValid(sum))
        // Never answer an existing RST with another RST.
        assertNull(Tcp.buildRstFor(rstIp, rst))
    }

    @Test
    fun tcpSequenceMathWrap() {
        assertEquals(0L, Tcp.seqAdd(0xFFFFFFFFL, 1L))
        assertEquals(1L, Tcp.seqDiff(0L, 0xFFFFFFFFL))
        assertEquals(-1L, Tcp.seqDiff(0xFFFFFFFFL, 0L))
    }

    @Test
    fun udpBuildParseAndChecksum() {
        val payload = "dns-query".toByteArray()
        val packet = Udp.buildPacket(
            srcIp = clientIp,
            dstIp = serverIp4,
            srcPort = 53_000,
            dstPort = 53,
            payload = payload,
        )
        val ip = IpParser.parse(packet)!!
        assertEquals(IpProtocol.UDP, ip.protocol)
        val udp = Udp.parse(ip)!!
        assertEquals(53_000, udp.srcPort)
        assertEquals(53, udp.dstPort)
        assertEquals(8 + payload.size, udp.length)
        assertArrayEquals(payload, udp.payload)
        val sum = Checksum.pseudoHeaderSum(ip.srcIp, ip.dstIp, IpProtocol.UDP, udp.length) +
            Checksum.sumWords(ip.raw, ip.payloadOffset, udp.length)
        assertTrue(Checksum.isValid(sum))
    }

    @Test
    fun malformedIpv6AndUdpPacketsAreRejected() {
        val validIpv6 = Udp.buildPacket(clientIp6, serverIp6, 1234, 53, byteArrayOf(1, 2))
        // Truncated packet.
        assertNull(IpParser.parse(validIpv6.copyOf(validIpv6.size - 1)))
        // Payload length larger than the available bytes.
        val lyingLength = validIpv6.copyOf().also {
            it[4] = 0xFF.toByte()
            it[5] = 0xFF.toByte()
        }
        assertNull(IpParser.parse(lyingLength))

        // UDP length smaller than its own header.
        val shortUdp = ByteArray(8).apply {
            this[0] = 0x12; this[1] = 0x34
            this[2] = 0x00; this[3] = 0x35
            this[4] = 0x00; this[5] = 0x04
        }
        val shortIp = Ipv4.build(IpProtocol.UDP, clientIp, serverIp4, shortUdp)
        assertNull(Udp.parse(IpParser.parse(shortIp)!!))

        // UDP length larger than the IP payload.
        val oversizedUdp = shortUdp.copyOf().also {
            it[4] = 0x01; it[5] = 0x00
        }
        val oversizedIp = Ipv4.build(IpProtocol.UDP, clientIp, serverIp4, oversizedUdp)
        assertNull(Udp.parse(IpParser.parse(oversizedIp)!!))
    }

    @Test
    fun fragmentedIpv4IsFlaggedAndSkipped() {
        val packet = Ipv4.build(IpProtocol.UDP, clientIp, serverIp4, ByteArray(8))
        // More-fragments flag in flagsAndFragmentOffset (bytes 6..7).
        packet[6] = 0x20
        packet[7] = 0x00
        // Recompute the IPv4 header checksum after editing the flags.
        packet[10] = 0
        packet[11] = 0
        val checksum = Checksum.finish(Checksum.sumWords(packet, 0, 20))
        Checksum.writeU16(packet, 10, checksum)
        val parsed = IpParser.parse(packet)
        assertNotNull(parsed)
        assertTrue(parsed!!.isFragmented)
    }

    @Test
    fun icmpv4UnreachableEmbedsOriginalHeaderAndData() {
        val originalPacket = Udp.buildPacket(
            srcIp = clientIp,
            dstIp = serverIp4,
            srcPort = 44_444,
            dstPort = 443,
            payload = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1),
        )
        val original = IpParser.parse(originalPacket)!!
        val unreachablePacket = Icmp.buildUnreachable(original)
        assertNotNull(unreachablePacket)
        val unreachableIp = IpParser.parse(unreachablePacket!!)!!
        assertEquals(4, unreachableIp.version)
        assertEquals(IpProtocol.ICMP, unreachableIp.protocol)
        assertArrayEquals(serverIp4, unreachableIp.srcIp)
        assertArrayEquals(clientIp, unreachableIp.dstIp)
        assertTrue(Checksum.isValid(Checksum.sumWords(unreachableIp.raw, 0, 20)))
        val message = unreachableIp.raw.copyOfRange(unreachableIp.payloadOffset, unreachableIp.totalLength)
        assertEquals(Icmp.TYPE_DEST_UNREACHABLE, message[0].toInt() and 0xFF)
        assertEquals(Icmp.CODE_COMM_ADMIN_PROHIBITED, message[1].toInt() and 0xFF)
        assertTrue(Checksum.isValid(Checksum.sumWords(message)))
        val embedded = message.copyOfRange(8, message.size)
        assertArrayEquals(original.raw.copyOfRange(0, original.headerLength + 8), embedded)
    }

    @Test
    fun ipv6UdpAndIcmpv6Unreachable() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val packet = Udp.buildPacket(clientIp6, serverIp6, 1234, 53, payload)
        val ip = IpParser.parse(packet)
        assertTrue(ip is Ipv6Packet)
        ip!!
        assertEquals(6, ip.version)
        assertEquals(40, ip.headerLength)
        val udp = Udp.parse(ip)!!
        assertArrayEquals(payload, udp.payload)
        val udpSum = Checksum.pseudoHeaderSum(ip.srcIp, ip.dstIp, IpProtocol.UDP, udp.length) +
            Checksum.sumWords(ip.raw, ip.payloadOffset, udp.length)
        assertTrue(Checksum.isValid(udpSum))

        val unreachable = Icmp.buildUnreachable(ip)!!
        val unreachableIp = IpParser.parse(unreachable)!!
        assertEquals(6, unreachableIp.version)
        assertEquals(IpProtocol.ICMPV6, unreachableIp.protocol)
        assertArrayEquals(serverIp6, unreachableIp.srcIp)
        assertArrayEquals(clientIp6, unreachableIp.dstIp)
        val message = unreachableIp.raw.copyOfRange(unreachableIp.payloadOffset, unreachableIp.totalLength)
        assertEquals(Icmp.TYPEV6_DEST_UNREACHABLE, message[0].toInt() and 0xFF)
        assertEquals(Icmp.CODEV6_ADMIN_PROHIBITED, message[1].toInt() and 0xFF)
        val icmpSum = Checksum.pseudoHeaderSum(
            unreachableIp.srcIp,
            unreachableIp.dstIp,
            IpProtocol.ICMPV6,
            message.size,
        ) + Checksum.sumWords(message)
        assertTrue(Checksum.isValid(icmpSum))
    }
}
