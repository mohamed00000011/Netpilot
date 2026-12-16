package com.netpilot.app.domain.model

/**
 * Smart app categories derived from Android's ApplicationInfo.category (API 26+).
 * (docs/02-requirements.md MON-13, FW-05).
 */
enum class AppCategory {
    SOCIAL,
    MEDIA,
    GAMES,
    MAPS_PRODUCTIVITY,
    OTHER,
}
