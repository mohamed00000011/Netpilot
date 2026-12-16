package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Sha256Test {

    @Test
    fun matchesKnownSha256Vectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.sha256Hex("abc"),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun outputIsAlwaysLowercaseHexOf64Chars() {
        val hash = Sha256.sha256Hex("Netpilot update APK verification")
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun streamsFileWithSmallBuffer() {
        val file = File.createTempFile("netpilot-sha256", ".bin")
        try {
            file.writeBytes("abc".toByteArray(Charsets.UTF_8))
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                Sha256.sha256Hex(file, bufferSize = 8 * 1024),
            )
        } finally {
            file.delete()
        }
    }
}
