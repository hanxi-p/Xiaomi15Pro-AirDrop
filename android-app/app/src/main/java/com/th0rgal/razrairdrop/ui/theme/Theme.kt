package com.th0rgal.razrairdrop.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class OrbPalette(
    val bg: Color,
    val surface: Color,
    val surfaceHover: Color,
    val border: Color,
    val fgStrong: Color,
    val fgMuted: Color,
    val fgSubtle: Color,
    val green: Color,
    val blue: Color,
    val amber: Color,
    val red: Color,
    val isDark: Boolean,
)

// Apple iOS 18 Dark System Colors
val DarkOrbPalette = OrbPalette(
    bg = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    surfaceHover = Color(0xFF2C2C2E),
    border = Color(0xFF38383A),
    fgStrong = Color(0xFFFFFFFF),
    fgMuted = Color(0xFF8E8E93),
    fgSubtle = Color(0xFF636366),
    green = Color(0xFF30D158),
    blue = Color(0xFF0A84FF),
    amber = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    isDark = true,
)

// Apple iOS 18 Light System Colors (systemGroupedBackground)
val LightOrbPalette = OrbPalette(
    bg = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceHover = Color(0xFFE5E5EA),
    border = Color(0xFFC6C6C8),
    fgStrong = Color(0xFF000000),
    fgMuted = Color(0xFF8E8E93),
    fgSubtle = Color(0xFFAEAEB2),
    green = Color(0xFF34C759),
    blue = Color(0xFF007AFF),
    amber = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    isDark = false,
)

val LocalOrbPalette = staticCompositionLocalOf { LightOrbPalette }

private val DarkColorScheme = darkColorScheme(
    primary = DarkOrbPalette.blue,
    onPrimary = Color.White,
    secondary = DarkOrbPalette.green,
    onSecondary = Color.White,
    background = DarkOrbPalette.bg,
    onBackground = DarkOrbPalette.fgStrong,
    surface = DarkOrbPalette.surface,
    onSurface = DarkOrbPalette.fgStrong,
    surfaceVariant = DarkOrbPalette.surfaceHover,
    onSurfaceVariant = DarkOrbPalette.fgMuted,
    outline = DarkOrbPalette.border,
    error = DarkOrbPalette.red,
    onError = Color.White,
)

private val LightColorScheme = lightColorScheme(
    primary = LightOrbPalette.blue,
    onPrimary = Color.White,
    secondary = LightOrbPalette.green,
    onSecondary = Color.White,
    background = LightOrbPalette.bg,
    onBackground = LightOrbPalette.fgStrong,
    surface = LightOrbPalette.surface,
    onSurface = LightOrbPalette.fgStrong,
    surfaceVariant = LightOrbPalette.surfaceHover,
    onSurfaceVariant = LightOrbPalette.fgMuted,
    outline = LightOrbPalette.border,
    error = LightOrbPalette.red,
    onError = Color.White,
)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.6).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.2).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp,
    ),
)

@Composable
fun RazrAirDropTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkOrbPalette else LightOrbPalette
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    CompositionLocalProvider(LocalOrbPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            content = content,
        )
    }
}
