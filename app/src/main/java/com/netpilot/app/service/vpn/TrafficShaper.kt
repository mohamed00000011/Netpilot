package com.netpilot.app.service.vpn

/**
 * Hook for the M4 TokenBucket integration (docs/05-vpn-engine.md §2).
 * Methods return true when the bytes may pass immediately; false means backpressure
 * (WAIT and retry later) without dropping packets.
 */
interface TrafficShaper {
    val enabled: Boolean

    /** Called before writing app upload bytes to the protected remote socket. */
    fun consumeUpload(flowKey: String, bytes: Int): Boolean

    /** Called before sending download bytes from the remote socket to the TUN. */
    fun consumeDownload(flowKey: String, bytes: Int): Boolean

    /** Returns upload tokens reserved for bytes the destination socket did not accept. */
    fun refundUpload(bytes: Int) {}

    /** Returns download tokens reserved for bytes that were not written to the TUN. */
    fun refundDownload(bytes: Int) {}

    /** Milliseconds until the next throttled direction may allow bytes (0 = no pending wake). */
    fun nextWakeupDelayMs(): Long = 0L

    /** True while upload bytes are waiting for token refill (avoid busy-looping OP_WRITE). */
    fun isUploadThrottled(): Boolean = false

    /** True while download bytes are waiting for token refill (avoid busy-looping OP_READ). */
    fun isDownloadThrottled(): Boolean = false

    /** Maximum bytes that can be consumed in one call (<= bucket capacity). */
    fun maxTransferChunkBytes(defaultBytes: Int): Int = defaultBytes

    /** Maximum buffered upload bytes per TCP session before applying backpressure. */
    fun maxUploadQueueBytes(defaultBytes: Int): Int = defaultBytes

    /** Maximum buffered download bytes per TCP session before pausing remote reads. */
    fun downloadBufferBytes(defaultBytes: Int): Int = defaultBytes

    /** Advertised TCP receive window towards the app (controls app upload rate). */
    fun advertisedReceiveWindowBytes(defaultBytes: Int): Int = defaultBytes

    /**
     * SO_RCVBUF to request on outbound sockets so the kernel cannot read far ahead of the
     * shaper, or 0 to keep the platform default (docs/05-vpn-engine.md §2).
     */
    fun remoteReceiveBufferBytes(): Int = 0
}

object NoOpTrafficShaper : TrafficShaper {
    override val enabled: Boolean = false
    override fun consumeUpload(flowKey: String, bytes: Int): Boolean = true
    override fun consumeDownload(flowKey: String, bytes: Int): Boolean = true
}
