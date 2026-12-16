package com.netpilot.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionPolicyTest {

    @Test
    fun versionCodeFormulaMatchesDocumentedScheme() {
        assertEquals(10000, AppVersionPolicy.versionCodeFor("1.0.0"))
        assertEquals(10001, AppVersionPolicy.versionCodeFor("1.0.1"))
        assertEquals(10099, AppVersionPolicy.versionCodeFor("1.0.99"))
        assertEquals(10100, AppVersionPolicy.versionCodeFor("1.1.0"))
        assertEquals(10199, AppVersionPolicy.versionCodeFor("1.1.99"))
        assertEquals(10200, AppVersionPolicy.versionCodeFor("1.2.0"))
    }

    @Test
    fun versionCodeRejectsInvalidVersionNames() {
        assertNull(AppVersionPolicy.versionCodeFor("1.0.100"))
        assertNull(AppVersionPolicy.versionCodeFor("1.100.0"))
        assertNull(AppVersionPolicy.versionCodeFor("0.0.0"))
        assertNull(AppVersionPolicy.versionCodeFor("1.0"))
        assertNull(AppVersionPolicy.versionCodeFor("1.0.0.1"))
        assertNull(AppVersionPolicy.versionCodeFor("v1.0.0"))
        assertNull(AppVersionPolicy.versionCodeFor("1.0.-1"))
        assertNull(AppVersionPolicy.versionCodeFor(""))
        assertNull(AppVersionPolicy.versionCodeFor("1.01.0"))
        // 64-bit signed Long overflow and > Int.MAX_VALUE guards
        assertNull(AppVersionPolicy.versionCodeFor("1844674407370956.0.0"))
        assertNull(AppVersionPolicy.versionCodeFor("214749.0.0"))
        assertEquals(2_147_483_647, AppVersionPolicy.versionCodeFor("214748.36.47"))
    }

    @Test
    fun versionOrderIsStrictlyIncreasingAcrossMinorBoundary() {
        val codes = listOf("1.0.0", "1.0.99", "1.1.0", "1.1.99", "1.2.0")
            .map { AppVersionPolicy.versionCodeFor(it)!! }
        for (i in 0 until codes.lastIndex) {
            assertTrue(codes[i] < codes[i + 1])
        }
    }

    @Test
    fun trustedReleaseUrlsAreAccepted() {
        assertTrue(AppVersionPolicy.isTrustedApkUrl("https://github.com/owner/repo/releases/download/v1.0.1/netpilot.apk"))
        assertTrue(AppVersionPolicy.isTrustedApkUrl("https://objects.githubusercontent.com/github-production-release-asset/123/apk"))
        assertTrue(AppVersionPolicy.isTrustedApkUrl("https://release-assets.githubusercontent.com/some/asset.apk"))
        assertTrue(AppVersionPolicy.isTrustedReleaseUrl("https://github.com/owner/repo/releases/latest/download/version.json"))
    }

    @Test
    fun untrustedUrlsAreRejected() {
        assertFalse(AppVersionPolicy.isTrustedApkUrl("http://github.com/owner/repo/releases/download/v1.0.1/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://evil.com/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://github.com.evil.com/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://evil-github.com/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://github.com@evil.com/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://github.com:8443/owner/repo/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://github.com/"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("https://github.com /netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl(" https://github.com/owner/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl("file:///tmp/netpilot.apk"))
        assertFalse(AppVersionPolicy.isTrustedApkUrl(""))
    }

    @Test
    fun updateAvailableOnlyWhenNewerConsistentAndTrusted() {
        val valid = update("1.0.1", 10001)
        assertTrue(AppVersionPolicy.isUpdateAvailable(10000, valid))
        assertFalse(AppVersionPolicy.isUpdateAvailable(10001, valid))
        assertFalse(AppVersionPolicy.isUpdateAvailable(10002, valid))

        // versionCode does not match versionName formula
        assertFalse(AppVersionPolicy.isUpdateAvailable(10000, update("1.0.2", 10001)))
        // invalid versionName
        assertFalse(AppVersionPolicy.isUpdateAvailable(10000, update("1.0.100", 10100)))
        // untrusted apkUrl
        assertFalse(AppVersionPolicy.isUpdateAvailable(10000, valid.copy(apkUrl = "http://github.com/a/b.apk")))
        assertFalse(AppVersionPolicy.isUpdateAvailable(10000, valid.copy(apkUrl = "https://evil.com/a.apk")))
    }

    private fun update(versionName: String, versionCode: Int) = com.netpilot.app.domain.model.UpdateInfo(
        versionCode = versionCode,
        versionName = versionName,
        apkUrl = "https://github.com/owner/repo/releases/download/v$versionName/netpilot.apk",
        releaseNotes = "notes",
        sha256 = null,
    )
}
