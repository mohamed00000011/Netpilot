package com.netpilot.app.service.vpn.packet

object IpProtocol {
    const val ICMP = 1
    const val TCP = 6
    const val UDP = 17
    const val ICMPV6 = 58
}

/**
 * Parsed IPv4/IPv6 packet. Pure Kotlin, no Android dependencies.
 */
sealed interface IpPacket {
    val version: Int
    val protocol: Int
    val srcIp: ByteArray
    val dstIp: ByteArray
    val ttl: Int
    val headerLength: Int
    val totalLength: Int
    val payloadOffset: Int
    val payloadLength: Int
    val raw: ByteArray
    val isFragmented: Boolean
}

data class Ipv4Packet(
    override val protocol: Int,
    override val srcIp: ByteArray,
    override val dstIp: ByteArray,
    override val ttl: Int,
    override val headerLength: Int,
    override val totalLength: Int,
    override val payloadOffset: Int,
    override val payloadLength: Int,
    override val raw: ByteArray,
    override val isFragmented: Boolean,
    val identification: Int,
    val flagsAndFragmentOffset: Int,
    val checksum: Int,
) : IpPacket {
    override val version: Int = 4
}

data class Ipv6Packet(
    override val protocol: Int,
    override val srcIp: ByteArray,
    override val dstIp: ByteArray,
    override val ttl: Int,
    override val headerLength: Int,
    override val totalLength: Int,
    override val payloadOffset: Int,
    override val payloadLength: Int,
    override val raw: ByteArray,
    override val isFragmented: Boolean = false,
) : IpPacket {
    override val version: Int = 6
}

object Ipv4 {

    const val HEADER_LENGTH = 20
    private const val MIN_TOTAL_LENGTH_OFFSET = 2
    private const val PROTOCOL_OFFSET = 9
    private const val CHECKSUM_OFFSET = 10
    private const val TTL_OFFSET = 8
    private const val SRC_OFFSET = 12
    private const val DST_OFFSET = 16

    fun parse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Ipv4Packet? {
        if (length < HEADER_LENGTH || offset < 0 || offset + length > data.size) return null
        val b0 = data[offset].toInt() and 0xFF
        if ((b0 ushr 4) != 4) return null
        val ihlBytes = (b0 and 0x0F) * 4
        if (ihlBytes < HEADER_LENGTH || ihlBytes > length) return null

        val totalLength = Checksum.readU16(data, offset + MIN_TOTAL_LENGTH_OFFSET)
        if (totalLength < ihlBytes || totalLength > length) return null

        val identification = Checksum.readU16(data, offset + 4)
        val flagsAndFragment = Checksum.readU16(data, offset + 6)
        val fragmentOffset = flagsAndFragment and 0x1FFF
        val moreFragments = (flagsAndFragment and 0x2000) != 0
        val srcIp = data.copyOfRange(offset + SRC_OFFSET, offset + SRC_OFFSET + 4)
        val dstIp = data.copyOfRange(offset + DST_OFFSET, offset + DST_OFFSET + 4)
        val raw = if (offset == 0 && length == totalLength) data else data.copyOfRange(offset, offset + totalLength)

        return Ipv4Packet(
            protocol = data[offset + PROTOCOL_OFFSET].toInt() and 0xFF,
            srcIp = srcIp,
            dstIp = dstIp,
            ttl = data[offset + TTL_OFFSET].toInt() and 0xFF,
            headerLength = ihlBytes,
            totalLength = totalLength,
            payloadOffset = ihlBytes,
            payloadLength = totalLength - ihlBytes,
            raw = raw,
            isFragmented = fragmentOffset != 0 || moreFragments,
            identification = identification,
            flagsAndFragmentOffset = flagsAndFragment,
            checksum = Checksum.readU16(data, offset + CHECKSUM_OFFSET),
        )
    }

    fun build(
        protocol: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        payload: ByteArray,
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        ttl: Int = 64,
        identification: Int = 0,
        flagsAndFragmentOffset: Int = 0,
    ): ByteArray {
        require(srcIp.size == 4 && dstIp.size == 4) { "IPv4 addresses must be 4 bytes" }
        require(payloadOffset >= 0 && payloadLength >= 0 && payloadOffset + payloadLength <= payload.size) {
            "Invalid payload range"
        }
        val totalLength = HEADER_LENGTH + payloadLength
        require(totalLength <= 0xFFFF) { "IPv4 packet too large" }
        val out = ByteArray(totalLength)
        out[0] = 0x45 // version 4, IHL 5 words
        out[1] = 0
        Checksum.writeU16(out, 2, totalLength)
        Checksum.writeU16(out, 4, identification and 0xFFFF)
        Checksum.writeU16(out, 6, flagsAndFragmentOffset and 0xFFFF)
        out[TTL_OFFSET] = (ttl and 0xFF).toByte()
        out[PROTOCOL_OFFSET] = (protocol and 0xFF).toByte()
        Checksum.writeU16(out, CHECKSUM_OFFSET, 0)
        System.arraycopy(srcIp, 0, out, SRC_OFFSET, 4)
        System.arraycopy(dstIp, 0, out, DST_OFFSET, 4)
        val headerChecksum = Checksum.finish(Checksum.sumWords(out, 0, HEADER_LENGTH))
        Checksum.writeU16(out, CHECKSUM_OFFSET, headerChecksum)
        if (payloadLength > 0) {
            System.arraycopy(payload, payloadOffset, out, HEADER_LENGTH, payloadLength)
        }
        return out
    }
}

object Ipv6 {

    const val HEADER_LENGTH = 40
    private const val PAYLOAD_LENGTH_OFFSET = 4
    private const val NEXT_HEADER_OFFSET = 6
    private const val HOP_LIMIT_OFFSET = 7
    private const val SRC_OFFSET = 8
    private const val DST_OFFSET = 24

    fun parse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Ipv6Packet? {
        if (length < HEADER_LENGTH || offset < 0 || offset + length > data.size) return null
        val b0 = data[offset].toInt() and 0xFF
        if ((b0 ushr 4) != 6) return null
        val payloadLength = Checksum.readU16(data, offset + PAYLOAD_LENGTH_OFFSET)
        val totalLength = HEADER_LENGTH + payloadLength
        if (totalLength > length) return null
        val srcIp = data.copyOfRange(offset + SRC_OFFSET, offset + SRC_OFFSET + 16)
        val dstIp = data.copyOfRange(offset + DST_OFFSET, offset + DST_OFFSET + 16)
        val raw = if (offset == 0 && length == totalLength) data else data.copyOfRange(offset, offset + totalLength)

        var nextHeader = data[offset + NEXT_HEADER_OFFSET].toInt() and 0xFF
        var cursor = HEADER_LENGTH
        var fragmented = false
        var extCount = 0
        while (extCount < MAX_EXTENSION_HEADERS) {
            when (nextHeader) {
                EXT_HOP_BY_HOP, EXT_ROUTING, EXT_DESTINATION, EXT_MOBILITY, EXT_HIP, EXT_SHIM6 -> {
                    if (cursor + 2 > totalLength) return null
                    val extNext = data[offset + cursor].toInt() and 0xFF
                    val extLen = ((data[offset + cursor + 1].toInt() and 0xFF) + 1) * 8
                    if (cursor + extLen > totalLength) return null
                    nextHeader = extNext
                    cursor += extLen
                }
                EXT_FRAGMENT -> {
                    if (cursor + 8 > totalLength) return null
                    fragmented = true
                    nextHeader = data[offset + cursor].toInt() and 0xFF
                    cursor += 8
                }
                EXT_AH -> {
                    if (cursor + 2 > totalLength) return null
                    val extNext = data[offset + cursor].toInt() and 0xFF
                    val extLen = ((data[offset + cursor + 1].toInt() and 0xFF) + 2) * 4
                    if (cursor + extLen > totalLength) return null
                    nextHeader = extNext
                    cursor += extLen
                }
                else -> break
            }
            extCount++
        }

        return Ipv6Packet(
            protocol = nextHeader,
            srcIp = srcIp,
            dstIp = dstIp,
            ttl = data[offset + HOP_LIMIT_OFFSET].toInt() and 0xFF,
            headerLength = cursor,
            totalLength = totalLength,
            payloadOffset = cursor,
            payloadLength = totalLength - cursor,
            raw = raw,
            isFragmented = fragmented,
        )
    }

    private const val MAX_EXTENSION_HEADERS = 8
    private const val EXT_HOP_BY_HOP = 0
    private const val EXT_ROUTING = 43
    private const val EXT_FRAGMENT = 44
    private const val EXT_AH = 51
    private const val EXT_DESTINATION = 60
    private const val EXT_MOBILITY = 135
    private const val EXT_HIP = 139
    private const val EXT_SHIM6 = 140

    fun build(
        nextHeader: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
        payload: ByteArray,
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size - payloadOffset,
        hopLimit: Int = 64,
    ): ByteArray {
        require(srcIp.size == 16 && dstIp.size == 16) { "IPv6 addresses must be 16 bytes" }
        require(payloadLength <= 0xFFFF) { "IPv6 payload too large" }
        require(payloadOffset >= 0 && payloadLength >= 0 && payloadOffset + payloadLength <= payload.size) {
            "Invalid payload range"
        }
        val out = ByteArray(HEADER_LENGTH + payloadLength)
        out[0] = 0x60
        Checksum.writeU16(out, PAYLOAD_LENGTH_OFFSET, payloadLength)
        out[NEXT_HEADER_OFFSET] = (nextHeader and 0xFF).toByte()
        out[HOP_LIMIT_OFFSET] = (hopLimit and 0xFF).toByte()
        System.arraycopy(srcIp, 0, out, SRC_OFFSET, 16)
        System.arraycopy(dstIp, 0, out, DST_OFFSET, 16)
        if (payloadLength > 0) {
            System.arraycopy(payload, payloadOffset, out, HEADER_LENGTH, payloadLength)
        }
        return out
    }
}

object IpParser {
    fun parse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): IpPacket? {
        if (length < 1 || offset < 0 || offset + length > data.size) return null
        return when ((data[offset].toInt() and 0xFF) ushr 4) {
            4 -> Ipv4.parse(data, offset, length)
            6 -> Ipv6.parse(data, offset, length)
            else -> null
        }
    }
}
