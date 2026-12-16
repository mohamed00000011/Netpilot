package com.netpilot.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD4F1FF),
    onPrimaryContainer = Color(0xFF062D40),
    secondary = Color(0xFF0E8F86),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3F4EF),
    onSecondaryContainer = Color(0xFF043B38),
    tertiary = BrandBlueSoft,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = Color(0xFF102131),
    surface = LightSurface,
    onSurface = Color(0xFF102131),
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceContainerLow = Color(0xFFEDF4FB),
    surfaceContainer = Color(0xFFE3EDF7),
    surfaceContainerHigh = Color(0xFFDAE7F3),
    surfaceContainerHighest = Color(0xFFD0E0EE),
)

private val DarkColors = darkColorScheme(
    primary = BrandTurquoise,
    onPrimary = Color(0xFF003544),
    primaryContainer = Color(0xFF0E3A56),
    onPrimaryContainer = Color(0xFFC9F2FF),
    secondary = BrandMint,
    onSecondary = Color(0xFF003730),
    secondaryContainer = Color(0xFF0B3B37),
    onSecondaryContainer = Color(0xFFC8F8EF),
    tertiary = Color(0xFF8FB8FF),
    onTertiary = Color(0xFF062A5C),
    background = DarkBackground,
    onBackground = Color(0xFFE3F0FB),
    surface = DarkSurface,
    onSurface = Color(0xFFE3F0FB),
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = Color(0xFF6C879F),
    outlineVariant = NavyOutline,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF4C1414),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLow = Color(0xFF0B1F36),
    surfaceContainer = Color(0xFF102942),
    surfaceContainerHigh = Color(0xFF153350),
    surfaceContainerHighest = Color(0xFF1A3D5C),
)

private val NetpilotShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun NetpilotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors
    CompositionLocalProvider(LocalStatusColors provides statusColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = NetpilotTypography,
            shapes = NetpilotShapes,
            content = content,
        )
    }
}
