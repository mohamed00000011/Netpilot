package com.netpilot.app.service.vpn.packet

data class UdpDatagram(
    val srcPort: Int,
    val dstPort: Int,
    val length: Int,
    val checksum: Int,
    val payload: ByteArray,
)

object Udp {

    const val HEADER_LENGTH = 8

    fun parse(ip: IpPacket): UdpDatagram? {
        if (ip.payloadLength < HEADER_LENGTH) return null
        val base = ip.payloadOffset
        val raw = ip.raw
        val srcPort = Checksum.readU16(raw, base)
        val dstPort = Checksum.readU16(raw, base + 2)
        val length = Checksum.readU16(raw, base + 4)
        if (length < HEADER_LENGTH || length > ip.payloadLength) return null
        val checksum = Checksum.readU16(raw, base + 6)
        val payload = if (length > HEADER_LENGTH) {
            raw.copyOfRange(base + HEADER_LENGTH, base + length)
        } else {
            ByteArray(0)
        }
        return UdpDatagram(srcPort, dstPort, length, checksum, payload)
    }

    /** Builds a full IP packet containing a UDP datagram and valid checksum. */
    fun buildPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray,
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        ttl: Int = 64,
    ): ByteArray {
        require(srcIp.size == dstIp.size && (srcIp.size == 4 || srcIp.size == 16)) {
            "Invalid IP address family"
        }
        require(payloadOffset >= 0 && payloadLength >= 0 && payloadOffset + payloadLength <= payload.size) {
            "Invalid payload range"
        }
        val totalUdp = HEADER_LENGTH + payloadLength
        require(totalUdp <= 0xFFFF) { "UDP datagram too large" }
        val datagram = ByteArray(totalUdp)
        Checksum.writeU16(datagram, 0, srcPort)
        Checksum.writeU16(datagram, 2, dstPort)
        Checksum.writeU16(datagram, 4, totalUdp)
        Checksum.writeU16(datagram, 6, 0)
        if (payloadLength > 0) {
            System.arraycopy(payload, payloadOffset, datagram, HEADER_LENGTH, payloadLength)
        }
        val sum = Checksum.pseudoHeaderSum(srcIp, dstIp, IpProtocol.UDP, totalUdp) +
            Checksum.sumWords(datagram)
        val checksum = Checksum.finish(sum).let { if (it == 0) 0xFFFF else it }
        Checksum.writeU16(datagram, 6, checksum)

        return when (srcIp.size) {
            4 -> Ipv4.build(IpProtocol.UDP, srcIp, dstIp, datagram, ttl = ttl)
            16 -> Ipv6.build(IpProtocol.UDP, srcIp, dstIp, datagram, hopLimit = ttl)
            else -> error("Unsupported IP address length")
        }
    }
}
