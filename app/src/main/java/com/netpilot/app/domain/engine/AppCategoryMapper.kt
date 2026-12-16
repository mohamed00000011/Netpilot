package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppCategory

/**
 * Pure Kotlin mapper from Android ApplicationInfo.category constants to [AppCategory].
 * Avoids android.* imports so it runs directly on the JVM.
 */
object AppCategoryMapper {
    // Matches android.content.pm.ApplicationInfo.CATEGORY_* constants (API 26+).
    const val ANDROID_CATEGORY_UNDEFINED = -1
    const val ANDROID_CATEGORY_GAME = 0
    const val ANDROID_CATEGORY_AUDIO = 1
    const val ANDROID_CATEGORY_VIDEO = 2
    const val ANDROID_CATEGORY_IMAGE = 3
    const val ANDROID_CATEGORY_SOCIAL = 4
    const val ANDROID_CATEGORY_NEWS = 5
    const val ANDROID_CATEGORY_MAPS = 6
    const val ANDROID_CATEGORY_PRODUCTIVITY = 7

    fun fromAndroidCategory(
        androidCategory: Int,
        isGameFlag: Boolean = false,
    ): AppCategory = when (androidCategory) {
        ANDROID_CATEGORY_SOCIAL -> AppCategory.SOCIAL
        ANDROID_CATEGORY_AUDIO,
        ANDROID_CATEGORY_VIDEO,
        -> AppCategory.MEDIA
        ANDROID_CATEGORY_GAME -> AppCategory.GAMES
        ANDROID_CATEGORY_MAPS,
        ANDROID_CATEGORY_PRODUCTIVITY,
        -> AppCategory.MAPS_PRODUCTIVITY
        else -> if (isGameFlag && androidCategory == ANDROID_CATEGORY_UNDEFINED) {
            AppCategory.GAMES
        } else {
            AppCategory.OTHER
        }
    }
}
