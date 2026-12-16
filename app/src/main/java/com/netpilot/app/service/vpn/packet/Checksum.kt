package com.netpilot.app.service.vpn.packet

/**
 * RFC 1071 one's-complement checksum helpers (IPv4 header, TCP/UDP/ICMP pseudo headers).
 */
object Checksum {

    /** Sums [length] bytes starting at [offset] as big-endian 16-bit words. */
    fun sumWords(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Long {
        require(offset >= 0 && length >= 0 && offset + length <= data.size) { "Invalid range" }
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            sum += word.toLong()
            i += 2
        }
        if (i < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8).toLong()
        }
        return sum
    }

    /** Pseudo-header sum for TCP/UDP/ICMPv6 (src + dst + upper-layer length + protocol). */
    fun pseudoHeaderSum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        protocol: Int,
        upperLayerLength: Int,
    ): Long {
        require(srcIp.size == dstIp.size && (srcIp.size == 4 || srcIp.size == 16)) {
            "IP addresses must both be IPv4 or IPv6"
        }
        var sum = sumWords(srcIp)
        sum += sumWords(dstIp)
        if (srcIp.size == 16) {
            sum += ((upperLayerLength ushr 16) and 0xFFFF).toLong()
            sum += (upperLayerLength and 0xFFFF).toLong()
        } else {
            sum += (upperLayerLength and 0xFFFF).toLong()
        }
        sum += (protocol and 0xFF).toLong()
        return sum
    }

    fun fold(sum: Long): Int {
        var value = sum
        while ((value ushr 16) != 0L) {
            value = (value and 0xFFFF) + (value ushr 16)
        }
        return (value and 0xFFFF).toInt()
    }

    /** Returns the checksum field value for a raw sum (already includes all 16-bit words). */
    fun finish(sum: Long): Int = fold(sum).inv() and 0xFFFF

    /** True when summing the covered bytes (with checksum field included) yields 0xFFFF. */
    fun isValid(rawSum: Long): Boolean = fold(rawSum) == 0xFFFF

    fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    fun writeU16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 1] = (value and 0xFF).toByte()
    }
}
