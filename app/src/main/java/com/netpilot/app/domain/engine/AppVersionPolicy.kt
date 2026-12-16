package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.UpdateInfo
import java.net.URI

/**
 * Pure-Kotlin versioning and update-url policy (docs/08-roadmap-testing.md — M6).
 *
 * Version scheme: MAJOR.MINOR.PATCH where PATCH is 0..99 and MINOR is 0..99.
 * versionCode = major * 10000 + minor * 100 + patch, e.g. 1.0.99 -> 10099,
 * then 1.1.0 -> 10100.
 */
object AppVersionPolicy {

    private const val MAX_PART = 99
    private const val MAJOR_MULTIPLIER = 10_000L
    private const val MAX_SAFE_MAJOR = Int.MAX_VALUE.toLong() / MAJOR_MULTIPLIER

    private val VERSION_REGEX = Regex("^(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    private val TRUSTED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    /** Returns the canonical versionCode for [versionName], or null when invalid. */
    fun versionCodeFor(versionName: String): Int? {
        val match = VERSION_REGEX.matchEntire(versionName) ?: return null
        val major = match.groupValues[1].toLongOrNull() ?: return null
        val minor = match.groupValues[2].toLongOrNull() ?: return null
        val patch = match.groupValues[3].toLongOrNull() ?: return null
        if (major !in 1L..MAX_SAFE_MAJOR || minor !in 0L..MAX_PART.toLong() || patch !in 0L..MAX_PART.toLong()) {
            return null
        }
        val code = major * MAJOR_MULTIPLIER + minor * 100L + patch
        if (code > Int.MAX_VALUE) return null
        return code.toInt()
    }

    fun isValidVersionName(versionName: String): Boolean = versionCodeFor(versionName) != null

    fun isValidSha256(value: String): Boolean = SHA256_REGEX.matches(value)

    /**
     * An update is accepted only when the manifest version is internally
     * consistent (versionName formula matches versionCode), strictly newer
     * than the installed versionCode, and served from a trusted HTTPS URL.
     */
    fun isUpdateAvailable(currentVersionCode: Int, remote: UpdateInfo): Boolean {
        val expectedCode = versionCodeFor(remote.versionName) ?: return false
        return remote.versionCode == expectedCode &&
            remote.versionCode > currentVersionCode &&
            isTrustedReleaseUrl(remote.apkUrl)
    }

    /** Accepts only HTTPS URLs on trusted GitHub Releases hosts. */
    fun isTrustedApkUrl(url: String): Boolean = isTrustedReleaseUrl(url)

    fun isTrustedReleaseUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed != url) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.isOpaque) return false
        if (uri.userInfo != null) return false
        if (portOf(uri) != -1 && portOf(uri) != 443) return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in TRUSTED_HOSTS) return false
        val path = uri.path ?: return false
        return path.isNotEmpty() && path != "/"
    }

    private fun portOf(uri: URI): Int = try {
        uri.port
    } catch (_: Exception) {
        -1
    }
}
