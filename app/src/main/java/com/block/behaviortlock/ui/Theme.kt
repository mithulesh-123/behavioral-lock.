package com.block.behaviortlock.ui

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.block.behaviortlock.ui.theme.TapMotionColors

// ---------------------------------------------------------------------------
// Theme.kt — "Kinetic Prism on Porcelain" MaterialTheme and design tokens.
// ---------------------------------------------------------------------------

private const val DYNAMIC_COLOR = false

/** Compatibility token facade mapped directly to [TapMotionColors]. */
object GeminiColors {
    val CanvasWhite = TapMotionColors.PorcelainWhite
    val SurfacePill = TapMotionColors.FrostMist
    val SurfaceCard = TapMotionColors.PorcelainWhite
    val SurfaceElevated = TapMotionColors.FrostElevated
    val SurfaceBorder = TapMotionColors.HairlineBorder

    val TextPrimary = TapMotionColors.ObsidianSlate
    val TextSecondary = TapMotionColors.GraphiteMute

    val PrimaryBlue = TapMotionColors.VerityCobalt
    val PrimaryBlueDeep = TapMotionColors.KineticViolet
    val PrimaryTint = TapMotionColors.PorcelainSkyWash
    val PrimaryTintText = TapMotionColors.CobaltDeepText

    val SkyBlue = TapMotionColors.AuroraBlue
    val Periwinkle = TapMotionColors.AuroraViolet
    val IceBlue = TapMotionColors.PorcelainSkyWash
    val IndigoDrift = TapMotionColors.AuroraViolet

    val Success = TapMotionColors.BiometricEmerald
    val MintEmerald = TapMotionColors.AuroraMint
    val MintMid = TapMotionColors.EmeraldTint
    val AquaWash = TapMotionColors.EmeraldTint

    val Warning = TapMotionColors.AmberDeepText
    val GoldenAmber = TapMotionColors.KineticAmber
    val WarmAmber = TapMotionColors.AmberTint
    val CoralPeach = TapMotionColors.CrimsonTint
    val ErrorRed = TapMotionColors.AlertCrimson
    val ErrorText = TapMotionColors.CrimsonDeepText
}

private val LightColors = lightColorScheme(
    primary = TapMotionColors.VerityCobalt,
    onPrimary = TapMotionColors.PorcelainWhite,
    primaryContainer = TapMotionColors.PorcelainSkyWash,
    onPrimaryContainer = TapMotionColors.CobaltDeepText,
    secondary = TapMotionColors.KineticViolet,
    onSecondary = TapMotionColors.PorcelainWhite,
    secondaryContainer = TapMotionColors.FrostMist,
    onSecondaryContainer = TapMotionColors.ObsidianSlate,
    tertiary = TapMotionColors.PulseCyan,
    onTertiary = TapMotionColors.PorcelainWhite,
    tertiaryContainer = TapMotionColors.EmeraldTint,
    onTertiaryContainer = TapMotionColors.EmeraldDeepText,
    background = TapMotionColors.PorcelainWhite,
    onBackground = TapMotionColors.ObsidianSlate,
    surface = TapMotionColors.PorcelainWhite,
    onSurface = TapMotionColors.ObsidianSlate,
    surfaceVariant = TapMotionColors.FrostMist,
    onSurfaceVariant = TapMotionColors.GraphiteMute,
    surfaceContainerLow = TapMotionColors.FrostMist,
    surfaceContainer = TapMotionColors.FrostMist,
    surfaceContainerHigh = TapMotionColors.FrostElevated,
    outline = TapMotionColors.GraphiteMute,
    outlineVariant = TapMotionColors.HairlineBorder,
    error = TapMotionColors.AlertCrimson,
    onError = TapMotionColors.PorcelainWhite,
    errorContainer = TapMotionColors.CrimsonTint,
    onErrorContainer = TapMotionColors.CrimsonDeepText
)

private val DarkColors = darkColorScheme(
    primary = TapMotionColors.AuroraBlue,
    onPrimary = TapMotionColors.CobaltDeepText,
    primaryContainer = TapMotionColors.VerityCobalt,
    onPrimaryContainer = TapMotionColors.PorcelainSkyWash,
    secondary = TapMotionColors.AuroraViolet,
    tertiary = TapMotionColors.AuroraMint,
    background = TapMotionColors.DarkCanvas,
    onBackground = TapMotionColors.DarkOnSurface,
    surface = TapMotionColors.DarkSurface,
    onSurface = TapMotionColors.DarkOnSurface,
    surfaceVariant = TapMotionColors.DarkSurfaceVariant,
    onSurfaceVariant = TapMotionColors.DarkOnSurfaceVariant
)

// Every style pins the sans-serif family so OEM skins never substitute a serif face.
private val AppTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 32.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.5).sp,
        fontFamily = FontFamily.SansSerif
    ),
    headlineMedium = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
        fontFamily = FontFamily.SansSerif
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.SansSerif
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.SansSerif
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontFamily = FontFamily.SansSerif
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontFamily = FontFamily.SansSerif
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.SansSerif
    )
)

@Composable
fun BlockTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colors = when {
        DYNAMIC_COLOR && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, content = content)
}

/** Shared animation durations so motion feels consistent across the app. */
object Motion {
    const val FAST = 180
    const val NORMAL = 260
    const val SLOW = 400
}
