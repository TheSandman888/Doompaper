package com.vagosolutions.doomwallpaper.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.vagosolutions.doomwallpaper.R

val SpaceGroteskFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

val HellfireCrimson = Color(0xFFFF453A)
val EmberAmber = Color(0xFFFFB300)
val PhosphorGreen = Color(0xFF39FF6E)
val ObsidianVoid = Color(0xFF0A0707)
val CharcoalSurface = Color(0xFF151010)
val CharcoalElevated = Color(0xFF211818)
val AshBorder = Color(0xFF3B2A2A)
val BoneWhite = Color(0xFFF5EFEF)
val MutedAsh = Color(0xFFA69696)

private val DoomDarkColorScheme = darkColorScheme(
    primary = HellfireCrimson,
    onPrimary = Color(0xFF1A0505),
    primaryContainer = Color(0xFF4A1212),
    onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = EmberAmber,
    onSecondary = Color(0xFF1F1600),
    secondaryContainer = Color(0xFF3A2B05),
    onSecondaryContainer = Color(0xFFFFE082),
    tertiary = PhosphorGreen,
    onTertiary = Color(0xFF04210C),
    background = ObsidianVoid,
    onBackground = BoneWhite,
    surface = CharcoalSurface,
    onSurface = BoneWhite,
    surfaceVariant = CharcoalElevated,
    onSurfaceVariant = MutedAsh,
    outline = AshBorder
)

val DoomTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp
    )
)

@Composable
fun DoomWallpaperTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DoomDarkColorScheme,
        typography = DoomTypography,
        content = content
    )
}
