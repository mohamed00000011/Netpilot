package com.netpilot.app.service.vpn.packet

/**
 * Immediate unreachable rejections for blocked UDP traffic
 * (docs/05-vpn-engine.md §5: ICMPv4 Type 3 Code 13 / ICMPv6 Type 1 Code 1).
 */
object Icmp {

    const val TYPE_DEST_UNREACHABLE = 3
    const val CODE_COMM_ADMIN_PROHIBITED = 13
    const val TYPEV6_DEST_UNREACHABLE = 1
    const val CODEV6_ADMIN_PROHIBITED = 1
    private const val HEADER_LENGTH = 8
    private const val IPV6_MIN_MTU = 1280

    /**
     * Builds an ICMP Unreachable packet answering [original] (the blocked packet).
     * Returns null for unsupported packet versions.
     */
    fun buildUnreachable(original: IpPacket): ByteArray? = when (original.version) {
        4 -> buildIpv4Unreachable(original)
        6 -> buildIpv6Unreachable(original)
        else -> null
    }

    private fun buildIpv4Unreachable(original: IpPacket): ByteArray {
        val embedLength = minOf(original.raw.size, original.headerLength + 8)
        val message = ByteArray(HEADER_LENGTH + embedLength)
        message[0] = TYPE_DEST_UNREACHABLE.toByte()
        message[1] = CODE_COMM_ADMIN_PROHIBITED.toByte()
        System.arraycopy(original.raw, 0, message, HEADER_LENGTH, embedLength)
        val checksum = Checksum.finish(Checksum.sumWords(message))
        Checksum.writeU16(message, 2, checksum)
        return Ipv4.build(
            protocol = IpProtocol.ICMP,
            srcIp = original.dstIp,
            dstIp = original.srcIp,
            payload = message,
        )
    }

    private fun buildIpv6Unreachable(original: IpPacket): ByteArray {
        val maxEmbed = IPV6_MIN_MTU - Ipv6.HEADER_LENGTH - HEADER_LENGTH
        val embedLength = minOf(original.raw.size, maxEmbed)
        val message = ByteArray(HEADER_LENGTH + embedLength)
        message[0] = TYPEV6_DEST_UNREACHABLE.toByte()
        message[1] = CODEV6_ADMIN_PROHIBITED.toByte()
        System.arraycopy(original.raw, 0, message, HEADER_LENGTH, embedLength)
        val sum = Checksum.pseudoHeaderSum(
            srcIp = original.dstIp,
            dstIp = original.srcIp,
            protocol = IpProtocol.ICMPV6,
            upperLayerLength = message.size,
        ) + Checksum.sumWords(message)
        Checksum.writeU16(message, 2, Checksum.finish(sum))
        return Ipv6.build(
            nextHeader = IpProtocol.ICMPV6,
            srcIp = original.dstIp,
            dstIp = original.srcIp,
            payload = message,
        )
    }
}
