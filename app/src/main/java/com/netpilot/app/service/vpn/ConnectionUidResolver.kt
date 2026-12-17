package com.netpilot.app.service.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves which app UID owns a forwarded connection.
 * - API 29+: ConnectivityManager.getConnectionOwnerUid()
 * - API 26-28: /proc/net/{tcp,tcp6,udp,udp6} fallback with a short-lived cache.
 */
class ConnectionUidResolver(context: Context) {

    private val connectivityManager = context.applicationContext
        .getSystemService(ConnectivityManager::class.java)

    private val flowCache = ConcurrentHashMap<String, CachedUid>()

    private data class TableSnapshot(val loadedAtMs: Long, val entries: List<ProcNetEntry>)

    private val tableLock = Any()
    private val tableCache = HashMap<Int, TableSnapshot>()

    @Volatile
    private var lastTableCleanupMs: Long = 0L

    fun resolve(
        protocol: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
    ): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return resolveViaConnectivityManager(protocol, srcIp, srcPort, dstIp, dstPort)
        }
        return resolveViaProcNet(protocol, srcIp, srcPort, dstIp, dstPort)
    }

    private fun resolveViaConnectivityManager(
        protocol: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
    ): Int {
        val cm = connectivityManager ?: return -1
        return try {
            val local = InetSocketAddress(InetAddress.getByAddress(srcIp), srcPort)
            val remote = InetSocketAddress(InetAddress.getByAddress(dstIp), dstPort)
            val uid = cm.getConnectionOwnerUid(protocol, local, remote)
            if (uid >= 0) uid else -1
        } catch (_: SecurityException) {
            -1
        } catch (_: RuntimeException) {
            -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun resolveViaProcNet(
        protocol: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
    ): Int {
        // Monotonic clock: cache TTLs must not be affected by wall-clock changes.
        val now = SystemClock.elapsedRealtime()
        val cacheKey = buildCacheKey(protocol, srcIp, srcPort, dstIp, dstPort)
        flowCache[cacheKey]?.let { cached ->
            if (now - cached.atMs <= FLOW_CACHE_TTL_MS) return cached.uid
        }

        val entries = snapshotTable(protocol, now)
        val uid = ProcNetParser.findUid(entries, srcIp, srcPort, dstIp, dstPort)
        if (uid >= 0) {
            // Never cache a miss: the socket may simply not be in the snapshot yet, and a
            // cached -1 would misclassify the flow for a whole second.
            flowCache[cacheKey] = CachedUid(uid, now)
            cleanupCacheIfNeeded(now)
        }
        return uid
    }

    private fun snapshotTable(protocol: Int, nowMs: Long): List<ProcNetEntry> {
        synchronized(tableLock) {
            // One cached snapshot per protocol so alternating TCP/UDP traffic does not
            // re-read /proc/net on every packet.
            val cached = tableCache[protocol]
            if (cached != null && nowMs - cached.loadedAtMs <= TABLE_CACHE_TTL_MS) {
                return cached.entries
            }
            val files = if (protocol == 6) {
                listOf("/proc/net/tcp" to false, "/proc/net/tcp6" to true)
            } else {
                listOf("/proc/net/udp" to false, "/proc/net/udp6" to true)
            }
            val entries = ArrayList<ProcNetEntry>()
            for ((path, ipv6) in files) {
                val text = try {
                    File(path).readText()
                } catch (_: SecurityException) {
                    null
                } catch (_: java.io.IOException) {
                    null
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                entries.addAll(ProcNetParser.parseTable(text, ipv6))
            }
            tableCache[protocol] = TableSnapshot(nowMs, entries)
            return entries
        }
    }

    private fun cleanupCacheIfNeeded(nowMs: Long) {
        if (nowMs - lastTableCleanupMs < CACHE_CLEANUP_INTERVAL_MS) return
        lastTableCleanupMs = nowMs
        if (flowCache.size > MAX_FLOW_CACHE_ENTRIES) {
            val cutoff = nowMs - FLOW_CACHE_TTL_MS
            flowCache.entries.removeIf { it.value.atMs < cutoff }
            if (flowCache.size > MAX_FLOW_CACHE_ENTRIES) flowCache.clear()
        }
    }

    private fun buildCacheKey(
        protocol: Int,
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
    ): String {
        val src = ProcNetParser.normalizeIp(srcIp).toHexString()
        val dst = ProcNetParser.normalizeIp(dstIp).toHexString()
        return "$protocol:$src:$srcPort:$dst:$dstPort"
    }

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        val digits = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }

    private data class CachedUid(val uid: Int, val atMs: Long)

    private companion object {
        const val FLOW_CACHE_TTL_MS = 1_000L
        const val TABLE_CACHE_TTL_MS = 250L
        const val CACHE_CLEANUP_INTERVAL_MS = 5_000L
        const val MAX_FLOW_CACHE_ENTRIES = 1_024
    }
}
