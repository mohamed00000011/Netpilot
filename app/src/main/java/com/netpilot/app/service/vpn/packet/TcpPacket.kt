package com.netpilot.app.service.vpn.packet

object TcpFlags {
    const val FIN = 0x01
    const val SYN = 0x02
    const val RST = 0x04
    const val PSH = 0x08
    const val ACK = 0x10
    const val URG = 0x20
}

data class TcpSegment(
    val srcPort: Int,
    val dstPort: Int,
    val seq: Long,
    val ack: Long,
    val flags: Int,
    val window: Int,
    val checksum: Int,
    val urgentPointer: Int,
    val options: ByteArray,
    val payload: ByteArray,
) {
    val hasSyn: Boolean get() = (flags and TcpFlags.SYN) != 0
    val hasAck: Boolean get() = (flags and TcpFlags.ACK) != 0
    val hasFin: Boolean get() = (flags and TcpFlags.FIN) != 0
    val hasRst: Boolean get() = (flags and TcpFlags.RST) != 0

    /** Parsed MSS option (kind=2, length=4), if present. */
    val mssOption: Int?
        get() = parseMssOption(options)

    /** Parsed Window Scale shift count (kind=3, length=3), if present. */
    val windowScaleOption: Int?
        get() = parseWindowScaleOption(options)
}

private fun parseMssOption(options: ByteArray): Int? {
    var i = 0
    while (i < options.size) {
        val kind = options[i].toInt() and 0xFF
        if (kind == 0) break
        if (kind == 1) {
            i++
            continue
        }
        if (i + 1 >= options.size) break
        val len = options[i + 1].toInt() and 0xFF
        if (len < 2 || i + len > options.size) break
        if (kind == 2 && len == 4) {
            return ((options[i + 2].toInt() and 0xFF) shl 8) or (options[i + 3].toInt() and 0xFF)
        }
        i += len
    }
    return null
}

private fun parseWindowScaleOption(options: ByteArray): Int? {
    var i = 0
    while (i < options.size) {
        val kind = options[i].toInt() and 0xFF
        if (kind == 0) break
        if (kind == 1) {
            i++
            continue
        }
        if (i + 1 >= options.size) break
        val len = options[i + 1].toInt() and 0xFF
        if (len < 2 || i + len > options.size) break
        if (kind == 3 && len == 3) {
            return (options[i + 2].toInt() and 0xFF).coerceAtMost(14)
        }
        i += len
    }
    return null
}

object Tcp {

    const val MIN_HEADER_LENGTH = 20
    private const val SEQ_MASK = 0xFFFFFFFFL

    fun parse(ip: IpPacket): TcpSegment? {
        if (ip.payloadLength < MIN_HEADER_LENGTH) return null
        val base = ip.payloadOffset
        val raw = ip.raw
        val dataOffset = ((raw[base + 12].toInt() and 0xFF) ushr 4) * 4
        if (dataOffset < MIN_HEADER_LENGTH || dataOffset > ip.payloadLength) return null

        val srcPort = Checksum.readU16(raw, base)
        val dstPort = Checksum.readU16(raw, base + 2)
        val seq = readU32(raw, base + 4)
        val ack = readU32(raw, base + 8)
        val flags = raw[base + 13].toInt() and 0x3F
        val window = Checksum.readU16(raw, base + 14)
        val checksum = Checksum.readU16(raw, base + 16)
        val urgent = Checksum.readU16(raw, base + 18)
        val options = if (dataOffset > MIN_HEADER_LENGTH) {
            raw.copyOfRange(base + MIN_HEADER_LENGTH, base + dataOffset)
        } else {
            ByteArray(0)
        }
        val payload = if (ip.payloadLength > dataOffset) {
            raw.copyOfRange(base + dataOffset, base + ip.payloadLength)
        } else {
            ByteArray(0)
        }
        return TcpSegment(
            srcPort = srcPort,
            dstPort = dstPort,
            seq = seq,
            ack = ack,
            flags = flags,
            window = window,
            checksum = checksum,
            urgentPointer = urgent,
            options = options,
            payload = payload,
        )
    }

    /** Builds a full IP packet containing a TCP segment and valid checksum. */
    fun buildPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
        window: Int,
        payload: ByteArray = ByteArray(0),
        mss: Int? = null,
        windowScale: Int? = null,
        ttl: Int = 64,
    ): ByteArray {
        val options = buildOptions(mss, windowScale)
        val headerLength = MIN_HEADER_LENGTH + options.size
        val segment = ByteArray(headerLength + payload.size)

        Checksum.writeU16(segment, 0, srcPort)
        Checksum.writeU16(segment, 2, dstPort)
        writeU32(segment, 4, seq)
        writeU32(segment, 8, ack)
        segment[12] = (((headerLength / 4) and 0x0F) shl 4).toByte()
        segment[13] = (flags and 0x3F).toByte()
        Checksum.writeU16(segment, 14, window)
        Checksum.writeU16(segment, 16, 0)
        Checksum.writeU16(segment, 18, 0)
        if (options.isNotEmpty()) System.arraycopy(options, 0, segment, MIN_HEADER_LENGTH, options.size)
        if (payload.isNotEmpty()) System.arraycopy(payload, 0, segment, headerLength, payload.size)

        val sum = Checksum.pseudoHeaderSum(srcIp, dstIp, IpProtocol.TCP, segment.size) +
            Checksum.sumWords(segment)
        Checksum.writeU16(segment, 16, Checksum.finish(sum))

        return wrapIp(srcIp, dstIp, IpProtocol.TCP, segment, ttl)
    }

    /**
     * Builds an instant reject RST for a blocked TCP packet.
     * Returns null when the incoming segment is already a RST (never answer RST with RST).
     */
    fun buildRstFor(ip: IpPacket, incoming: TcpSegment): ByteArray? {
        if (incoming.hasRst) return null
        val seq: Long
        val ack: Long
        val flags: Int
        if (incoming.hasSyn) {
            seq = 0L
            ack = seqAdd(incoming.seq, 1L)
            flags = TcpFlags.RST or TcpFlags.ACK
        } else if (incoming.hasAck) {
            seq = incoming.ack
            ack = 0L
            flags = TcpFlags.RST
        } else {
            seq = 0L
            ack = seqAdd(incoming.seq, incoming.payload.size.toLong())
            flags = TcpFlags.RST or TcpFlags.ACK
        }
        return buildPacket(
            srcIp = ip.dstIp,
            dstIp = ip.srcIp,
            srcPort = incoming.dstPort,
            dstPort = incoming.srcPort,
            seq = seq,
            ack = ack,
            flags = flags,
            window = 0,
        )
    }

    /** Builds RST+ACK for an existing local session that must be killed. */
    fun buildSessionRst(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
    ): ByteArray = buildPacket(
        srcIp = srcIp,
        dstIp = dstIp,
        srcPort = srcPort,
        dstPort = dstPort,
        seq = seq,
        ack = ack,
        flags = TcpFlags.RST or TcpFlags.ACK,
        window = 0,
    )

    fun seqAdd(seq: Long, bytes: Long): Long = (seq + bytes) and SEQ_MASK

    fun seqDiff(a: Long, b: Long): Long {
        // Signed distance a - b in 32-bit wrap space.
        return ((a - b + 0x80000000L) and SEQ_MASK) - 0x80000000L
    }

    private fun buildOptions(mss: Int?, windowScale: Int?): ByteArray {
        if (mss == null && windowScale == null) return ByteArray(0)
        val out = ArrayList<Byte>(8)
        if (mss != null) {
            out.add(2)
            out.add(4)
            out.add(((mss ushr 8) and 0xFF).toByte())
            out.add((mss and 0xFF).toByte())
        }
        if (windowScale != null) {
            if (windowScale == 0) {
                // Still advertise negotiated scale 0 explicitly.
                out.add(1)
                out.add(3)
                out.add(3)
                out.add(0)
            } else {
                out.add(1)
                out.add(3)
                out.add(3)
                out.add((windowScale and 0xFF).toByte())
            }
        }
        while (out.size % 4 != 0) out.add(1) // NOP padding
        return out.toByteArray()
    }

    private fun wrapIp(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        segment: ByteArray,
        ttl: Int,
    ): ByteArray = when (srcIp.size) {
        4 -> Ipv4.build(protocol, srcIp, dstIp, segment, ttl = ttl)
        16 -> Ipv6.build(protocol, srcIp, dstIp, segment, hopLimit = ttl)
        else -> error("Unsupported IP address length ${srcIp.size}")
    }

    private fun readU32(data: ByteArray, offset: Int): Long {
        return ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)
    }

    private fun writeU32(data: ByteArray, offset: Int, value: Long) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }
}
