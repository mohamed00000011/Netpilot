package com.netpilot.app.domain.model

/**
 * Published app update metadata parsed from the GitHub Releases `version.json`
 * manifest (docs/08-roadmap-testing.md — M6).
 */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val sha256: String?,
)
