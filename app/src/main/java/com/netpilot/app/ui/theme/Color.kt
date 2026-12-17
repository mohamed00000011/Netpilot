package com.netpilot.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Brand palette derived from the launcher icon (deep navy + turquoise/blue).
val NavyDeepest = Color(0xFF06111F)
val NavyDeep = Color(0xFF0A1B33)
val NavyCard = Color(0xFF0D2238)
val NavySurfaceVariant = Color(0xFF16314C)
val NavyOutline = Color(0xFF2F5578)

val BrandBlue = Color(0xFF0B6E99)
val BrandBlueBright = Color(0xFF22B8E6)
val BrandBlueSoft = Color(0xFF2563EB)
val BrandTeal = Color(0xFF2DD4BF)
val BrandTurquoise = Color(0xFF4DD8F0)
val BrandMint = Color(0xFF5FE3C8)

// Clear, comfortable contrast between the screen background and raised cards.
val LightBackground = Color(0xFFE8F0F8)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFDCE8F4)
val LightOnSurfaceVariant = Color(0xFF44586A)
val LightOutline = Color(0xFF6F8AA3)
val LightOutlineVariant = Color(0xFFB9CEE2)

val DarkOnSurfaceVariant = Color(0xFFB9CBDE)
val DarkBackground = NavyDeepest
val DarkSurface = NavyCard
val DarkSurfaceVariant = NavySurfaceVariant

// Hero card gradient (deep navy to blue, matching the app icon background).
val HeroGradientStart = Color(0xFF0A1B33)
val HeroGradientCenter = Color(0xFF0F3358)
val HeroGradientEnd = Color(0xFF0B6E99)
val HeroBorder = Color(0xFF2DD4BF)

// Text/icons placed on the always-dark hero card, readable in both themes (>= 4.5:1 over HeroGradientEnd).
val HeroSuccessText = Color(0xFFA8FFDA)
val HeroWarningText = Color(0xFFFFE9C7)
val HeroStopContainer = Color(0xFFFFE1E1)
val HeroStopContent = Color(0xFF8B1A1A)

data class StatusColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
)

val LightStatusColors = StatusColors(
    success = Color(0xFF0A7C53),
    successContainer = Color(0xFFD7F5E8),
    onSuccessContainer = Color(0xFF053A27),
    warning = Color(0xFF965A00),
    warningContainer = Color(0xFFFFEFD2),
    onWarningContainer = Color(0xFF452800),
    danger = Color(0xFFC62828),
    dangerContainer = Color(0xFFFFE2E2),
    onDangerContainer = Color(0xFF5C0A0A),
)

val DarkStatusColors = StatusColors(
    success = Color(0xFF62E2AC),
    successContainer = Color(0xFF0C3A2A),
    onSuccessContainer = Color(0xFFD2FCE9),
    warning = Color(0xFFFFC46B),
    warningContainer = Color(0xFF473007),
    onWarningContainer = Color(0xFFFFE7C2),
    danger = Color(0xFFFF9E9E),
    dangerContainer = Color(0xFF4A1313),
    onDangerContainer = Color(0xFFFFDAD6),
)

val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }

val statusColors: StatusColors
    @Composable get() = LocalStatusColors.current
