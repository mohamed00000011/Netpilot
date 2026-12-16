package com.netpilot.app.service.vpn

import java.util.concurrent.atomic.AtomicLong

/**
 * Engine-level byte counters for the live speed shown while speed shaping is active
 * (docs/03-android-feasibility.md §هـ).
 *
 * They count only bytes delivered between the app and the tunnel by [TunForwarder]
 * (download = bytes sent to the app, upload = bytes accepted from the app), so `tun0`
 * traffic is never counted twice together with the physical interface.
 */
object EngineTrafficCounters {

    private val downloadBytes = AtomicLong(0L)
    private val uploadBytes = AtomicLong(0L)

    /** True while speed shaping is enabled and every app packet passes the tunnel. */
    @Volatile
    var counting: Boolean = false

    fun reset() {
        downloadBytes.set(0L)
        uploadBytes.set(0L)
    }

    fun addDownload(bytes: Int) {
        if (bytes > 0) downloadBytes.addAndGet(bytes.toLong())
    }

    fun addUpload(bytes: Int) {
        if (bytes > 0) uploadBytes.addAndGet(bytes.toLong())
    }

    /** Returns (rx, tx) in the same order as TrafficStats: rx = download, tx = upload. */
    fun snapshot(): Pair<Long, Long> = downloadBytes.get() to uploadBytes.get()
}
