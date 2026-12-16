package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestParserTest {

    private val validSha = "A".repeat(64)

    @Test
    fun parsesValidManifestWithAllFields() {
        val json = """
            {
              "versionCode": 10001,
              "versionName": "1.0.1",
              "apkUrl": "https://github.com/owner/repo/releases/download/v1.0.1/netpilot.apk",
              "releaseNotes": "إصلاحات وتحسينات\nسطر ثانٍ",
              "sha256": "$validSha"
            }
        """.trimIndent()
        val info = UpdateManifestParser.parse(json).getOrThrow()
        assertEquals(10001, info.versionCode)
        assertEquals("1.0.1", info.versionName)
        assertEquals("https://github.com/owner/repo/releases/download/v1.0.1/netpilot.apk", info.apkUrl)
        assertEquals("إصلاحات وتحسينات\nسطر ثانٍ", info.releaseNotes)
        assertEquals(validSha.lowercase(), info.sha256)
    }

    @Test
    fun releaseNotesMayBeMissingOrNullButSha256IsMandatory() {
        val minimal = """
            {
              "versionCode": 10100,
              "versionName": "1.1.0",
              "apkUrl": "https://release-assets.githubusercontent.com/asset.apk",
              "sha256": "$validSha"
            }
        """.trimIndent()
        val info = UpdateManifestParser.parse(minimal).getOrThrow()
        assertEquals("", info.releaseNotes)
        assertEquals(validSha.lowercase(), info.sha256)

        val withNullNotes = """
            {
              "versionCode": 10100,
              "versionName": "1.1.0",
              "apkUrl": "https://objects.githubusercontent.com/asset.apk",
              "releaseNotes": null,
              "sha256": "$validSha"
            }
        """.trimIndent()
        val info2 = UpdateManifestParser.parse(withNullNotes).getOrThrow()
        assertEquals("", info2.releaseNotes)
        assertEquals(validSha.lowercase(), info2.sha256)

        val missingSha = """
            {
              "versionCode": 10100,
              "versionName": "1.1.0",
              "apkUrl": "https://objects.githubusercontent.com/asset.apk"
            }
        """.trimIndent()
        assertTrue(UpdateManifestParser.parse(missingSha).isFailure)

        val nullSha = """
            {
              "versionCode": 10100,
              "versionName": "1.1.0",
              "apkUrl": "https://objects.githubusercontent.com/asset.apk",
              "sha256": null
            }
        """.trimIndent()
        assertTrue(UpdateManifestParser.parse(nullSha).isFailure)
    }

    @Test
    fun parsesEscapedStrings() {
        val json = """{"versionCode":10000,"versionName":"1.0.0","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","releaseNotes":"a\"b\\c\/d\u0627","sha256":"$validSha"}"""
        val info = UpdateManifestParser.parse(json).getOrThrow()
        assertEquals("a\"b\\c/dا", info.releaseNotes)
    }

    @Test
    fun rejectsMalformedJson() {
        assertTrue(UpdateManifestParser.parse("").isFailure)
        assertTrue(UpdateManifestParser.parse("{").isFailure)
        assertTrue(UpdateManifestParser.parse("[]").isFailure)
        assertTrue(UpdateManifestParser.parse("not json").isFailure)
        assertTrue(UpdateManifestParser.parse("""{"versionCode":10000,"versionName":"1.0.0","apkUrl":"https://github.com/a/b"} trailing""").isFailure)
    }

    @Test
    fun rejectsMissingOrInvalidFields() {
        val base = mapOf(
            "versionCode" to "10000",
            "versionName" to "\"1.0.0\"",
            "apkUrl" to "\"https://github.com/o/r/releases/download/v1/a.apk\"",
            "sha256" to "\"$validSha\"",
        )
        // missing each required field
        for (key in listOf("versionCode", "versionName", "apkUrl", "sha256")) {
            val fields = base.filterKeys { it != key }
            assertTrue("missing $key", UpdateManifestParser.parse(fields.toJson()).isFailure)
        }
        // wrong types
        assertTrue(UpdateManifestParser.parse((base + ("versionCode" to "\"10000\"")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("versionCode" to "10000.5")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("versionName" to "10000")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("apkUrl" to "true")).toJson()).isFailure)
        // blank strings
        assertTrue(UpdateManifestParser.parse((base + ("versionName" to "\" \"")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("releaseNotes" to "123")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("sha256" to "123")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("sha256" to "\"abc\"")).toJson()).isFailure)
        assertTrue(UpdateManifestParser.parse((base + ("sha256" to "\"${"z".repeat(64)}\"")).toJson()).isFailure)
    }

    @Test
    fun rejectsVersionCodeMismatchAndBadVersionName() {
        val mismatch = """{"versionCode":10002,"versionName":"1.0.1","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(mismatch).isFailure)

        val badName = """{"versionCode":10100,"versionName":"1.0.100","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(badName).isFailure)

        val outOfRange = """{"versionCode":0,"versionName":"0.0.0","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(outOfRange).isFailure)
    }

    @Test
    fun rejectsUntrustedApkUrl() {
        val http = """{"versionCode":10001,"versionName":"1.0.1","apkUrl":"http://github.com/o/r/releases/download/v1/a.apk","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(http).isFailure)

        val evil = """{"versionCode":10001,"versionName":"1.0.1","apkUrl":"https://evil.example/a.apk","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(evil).isFailure)
    }

    @Test
    fun rejectsSignedUnicodeEscapesAndInfiniteFloats() {
        val signedHex = """{"versionCode":10001,"versionName":"1.0.1","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","releaseNotes":"\u+041","sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(signedHex).isFailure)

        val infFloat = """{"versionCode":10001,"versionName":"1.0.1","apkUrl":"https://github.com/o/r/releases/download/v1/a.apk","extra":1e500,"sha256":"$validSha"}"""
        assertTrue(UpdateManifestParser.parse(infFloat).isFailure)
    }

    private fun Map<String, String>.toJson(): String =
        entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) -> "\"$k\":$v" }
}
