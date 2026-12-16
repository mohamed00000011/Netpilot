package com.netpilot.app.domain.engine

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Pure-JVM SHA-256 helper used to verify downloaded update APKs. */
object Sha256 {

    private val HEX_DIGITS = "0123456789abcdef".toCharArray()
    const val DEFAULT_BUFFER_SIZE = 8 * 1024

    fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /** Streams the file through SHA-256 without loading the whole APK into memory. */
    fun sha256Hex(file: File, bufferSize: Int = DEFAULT_BUFFER_SIZE): String {
        require(bufferSize > 0) { "bufferSize must be positive" }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(bufferSize)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    private fun toHex(digest: ByteArray): String {
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val value = digest[i].toInt() and 0xFF
            out[i * 2] = HEX_DIGITS[value ushr 4]
            out[i * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return String(out)
    }
}
