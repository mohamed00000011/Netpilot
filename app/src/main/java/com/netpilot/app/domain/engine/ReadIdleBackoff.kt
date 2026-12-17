package com.netpilot.app.domain.engine

/**
 * Exponential backoff for the forwarder reader thread while the TUN queue is empty
 * (docs/05-vpn-engine.md §2).
 *
 * The TUN fd is non-blocking on Android, so a 0-byte read means "nothing to read now".
 * Sleeping a little keeps the thread off the CPU; the sleep doubles while idle and resets
 * to [MIN_SLEEP_MS] on the first packet so latency stays low when traffic resumes.
 */
object ReadIdleBackoff {

    const val MIN_SLEEP_MS = 2L
    const val MAX_SLEEP_MS = 20L

    /** Next sleep after another empty read, capped at [MAX_SLEEP_MS]. */
    fun afterIdle(currentMs: Long): Long =
        (currentMs.coerceAtLeast(MIN_SLEEP_MS) * 2).coerceAtMost(MAX_SLEEP_MS)

    /** Sleep to use right after bytes were read successfully. */
    fun afterData(): Long = MIN_SLEEP_MS
}
