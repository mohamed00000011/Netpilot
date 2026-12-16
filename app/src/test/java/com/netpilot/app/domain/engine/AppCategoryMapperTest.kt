package com.netpilot.app.domain.engine

import com.netpilot.app.domain.model.AppCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class AppCategoryMapperTest {

    @Test
    fun `maps social, media, games, maps and productivity accurately`() {
        assertEquals(
            AppCategory.SOCIAL,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_SOCIAL),
        )
        assertEquals(
            AppCategory.MEDIA,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_AUDIO),
        )
        assertEquals(
            AppCategory.MEDIA,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_VIDEO),
        )
        assertEquals(
            AppCategory.GAMES,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_GAME),
        )
        assertEquals(
            AppCategory.MAPS_PRODUCTIVITY,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_MAPS),
        )
        assertEquals(
            AppCategory.MAPS_PRODUCTIVITY,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_PRODUCTIVITY),
        )
    }

    @Test
    fun `undefined with game flag maps to games while others map to other`() {
        assertEquals(
            AppCategory.GAMES,
            AppCategoryMapper.fromAndroidCategory(
                AppCategoryMapper.ANDROID_CATEGORY_UNDEFINED,
                isGameFlag = true,
            ),
        )
        assertEquals(
            AppCategory.OTHER,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_NEWS),
        )
        assertEquals(
            AppCategory.OTHER,
            AppCategoryMapper.fromAndroidCategory(AppCategoryMapper.ANDROID_CATEGORY_UNDEFINED),
        )
    }
}
