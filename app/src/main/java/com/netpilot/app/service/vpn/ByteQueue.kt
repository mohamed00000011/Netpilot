package com.netpilot.app.service.vpn

/**
 * Lightweight circular byte FIFO used by the userspace TCP forwarder.
 */
internal class ByteQueue(private val initialCapacity: Int = 1024) {

    private val minCapacity = maxOf(initialCapacity, 16)
    private var data = ByteArray(minCapacity)
    private var head = 0
    private var count = 0

    val size: Int get() = count
    val isEmpty: Boolean get() = count == 0

    fun append(src: ByteArray, offset: Int = 0, length: Int = src.size - offset) {
        if (length <= 0) return
        require(offset >= 0 && offset + length <= src.size) { "Invalid source range" }
        ensureCapacity(count + length)
        val tail = (head + count) % data.size
        val firstPart = minOf(length, data.size - tail)
        System.arraycopy(src, offset, data, tail, firstPart)
        val remaining = length - firstPart
        if (remaining > 0) {
            System.arraycopy(src, offset + firstPart, data, 0, remaining)
        }
        count += length
    }

    /** Copies up to [max] bytes from the front without removing them. */
    fun peek(max: Int): ByteArray {
        val n = minOf(max, count)
        if (n <= 0) return ByteArray(0)
        val out = ByteArray(n)
        val firstPart = minOf(n, data.size - head)
        System.arraycopy(data, head, out, 0, firstPart)
        val remaining = n - firstPart
        if (remaining > 0) {
            System.arraycopy(data, 0, out, firstPart, remaining)
        }
        return out
    }

    fun discard(n: Int) {
        if (n <= 0) return
        val amount = minOf(n, count)
        head = (head + amount) % data.size
        count -= amount
        if (count == 0) {
            head = 0
            if (data.size > SHRINK_THRESHOLD) {
                data = ByteArray(minCapacity)
            }
        }
    }

    fun clear() {
        head = 0
        count = 0
        if (data.size > SHRINK_THRESHOLD) {
            data = ByteArray(minCapacity)
        }
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= data.size) return
        var newCapacity = data.size * 2
        while (newCapacity < needed) newCapacity *= 2
        val replacement = ByteArray(newCapacity)
        val firstPart = minOf(count, data.size - head)
        System.arraycopy(data, head, replacement, 0, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(data, 0, replacement, firstPart, remaining)
        }
        data = replacement
        head = 0
    }

    private companion object {
        const val SHRINK_THRESHOLD = 64 * 1024
    }
}
