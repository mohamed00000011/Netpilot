package com.netpilot.app.service.vpn

/**
 * Pure parser/matcher for /proc/net/{tcp,tcp6,udp,udp6} (API 26-28 UID fallback,
 * docs/05-vpn-engine.md §1).
 */
data class ProcNetEntry(
    val localAddress: ByteArray,
    val localPort: Int,
    val remoteAddress: ByteArray,
    val remotePort: Int,
    val uid: Int,
)

object ProcNetParser {

    private val WHITESPACE_REGEX = Regex("\\s+")

    fun parseTable(text: String, ipv6: Boolean): List<ProcNetEntry> {
        val result = ArrayList<ProcNetEntry>()
        for (line in text.lineSequence()) {
            val entry = parseLine(line, ipv6)
            if (entry != null) result.add(entry)
        }
        return result
    }

    fun parseLine(line: String, ipv6: Boolean): ProcNetEntry? {
        val parts = line.trim().split(WHITESPACE_REGEX)
        if (parts.size < 8) return null
        if (parts[0] == "sl") return null
        val local = parseEndpoint(parts[1], ipv6) ?: return null
        val remote = parseEndpoint(parts[2], ipv6) ?: return null
        val uid = parts[7].toIntOrNull() ?: return null
        return ProcNetEntry(
            localAddress = normalizeIp(local.first),
            localPort = local.second,
            remoteAddress = normalizeIp(remote.first),
            remotePort = remote.second,
            uid = uid,
        )
    }

    fun parseEndpoint(raw: String, ipv6: Boolean): Pair<ByteArray, Int>? {
        val idx = raw.lastIndexOf(':')
        if (idx <= 0 || idx >= raw.length - 1) return null
        val addressHex = raw.substring(0, idx)
        val port = raw.substring(idx + 1).toIntOrNull(16) ?: return null
        val address = parseAddressHex(addressHex, ipv6) ?: return null
        return address to (port and 0xFFFF)
    }

    fun parseAddressHex(hex: String, ipv6: Boolean): ByteArray? {
        if (ipv6) {
            if (hex.length != 32) return null
            val out = ByteArray(16)
            for (group in 0 until 4) {
                val groupStart = group * 8
                for (byteIndex in 0 until 4) {
                    // Each 32-bit word is printed in host (little-endian) order.
                    val pairStart = groupStart + (3 - byteIndex) * 2
                    val value = hex.substring(pairStart, pairStart + 2).toIntOrNull(16) ?: return null
                    out[group * 4 + byteIndex] = value.toByte()
                }
            }
            return out
        }
        if (hex.length != 8) return null
        val out = ByteArray(4)
        for (byteIndex in 0 until 4) {
            // IPv4 is printed as reversed bytes on little-endian (e.g. 0100007F = 127.0.0.1).
            val pairStart = (3 - byteIndex) * 2
            val value = hex.substring(pairStart, pairStart + 2).toIntOrNull(16) ?: return null
            out[byteIndex] = value.toByte()
        }
        return out
    }

    /** Converts IPv4-mapped IPv6 (::ffff:a.b.c.d) to 4 bytes so both tables match. */
    fun normalizeIp(address: ByteArray): ByteArray {
        if (address.size != 16) return address
        var mapped = true
        for (i in 0 until 10) {
            if (address[i].toInt() != 0) {
                mapped = false
                break
            }
        }
        if (!mapped) return address
        val b10 = address[10].toInt() and 0xFF
        val b11 = address[11].toInt() and 0xFF
        if (b10 != 0xFF || b11 != 0xFF) return address
        return address.copyOfRange(12, 16)
    }

    fun findUid(
        entries: List<ProcNetEntry>,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
    ): Int {
        val src = normalizeIp(srcIp)
        val dst = normalizeIp(dstIp)
        // Exact 4-tuple match.
        for (entry in entries) {
            if (entry.localPort == srcPort &&
                entry.remotePort == dstPort &&
                entry.localAddress.contentEquals(src) &&
                entry.remoteAddress.contentEquals(dst)
            ) {
                return entry.uid
            }
        }
        // Fallback: ignore local address (interface may have changed); match ports + remote.
        for (entry in entries) {
            if (entry.localPort == srcPort &&
                entry.remotePort == dstPort &&
                entry.remoteAddress.contentEquals(dst)
            ) {
                return entry.uid
            }
        }
        // Unconnected UDP sockets: remote entry is 0.0.0.0:0.
        if (entries.any { it.remotePort == 0 && it.remoteAddress.all { b -> b.toInt() == 0 } }) {
            for (entry in entries) {
                if (entry.localPort == srcPort &&
                    entry.remotePort == 0 &&
                    entry.remoteAddress.all { b -> b.toInt() == 0 } &&
                    (entry.localAddress.contentEquals(src) || entry.localAddress.all { b -> b.toInt() == 0 })
                ) {
                    return entry.uid
                }
            }
        }
        return -1
    }
}
