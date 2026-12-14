package com.block.behaviortlock.ui.theme

import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Color.kt — "Kinetic Prism on Porcelain" brand design system tokens for
// TapMotion Lock.
// ---------------------------------------------------------------------------

object TapMotionColors {
    // Primary Brand & Signature Prism Gradient (#2563EB -> #7C3AED -> #06B6D4)
    val VerityCobalt = Color(0xFF2563EB)
    val KineticViolet = Color(0xFF7C3AED)
    val PulseCyan = Color(0xFF06B6D4)
    val CyberElectricPurple = Color(0xFF5227FF)

    val VerityPrismColors: List<Color> = listOf(
        VerityCobalt,
        KineticViolet,
        PulseCyan
    )

    // Canvas, Cards, Pills & Hairlines
    val PorcelainWhite = Color(0xFFFFFFFF)
    val SoftPorcelain = Color(0xFFF8FAFC)
    val DeepObsidian = Color(0xFF06080F)
    val FrostMist = Color(0xFFF4F7FB)
    val FrostElevated = Color(0xFFE8EFF7)
    val HairlineBorder = Color(0xFFE2E8F0)
    val PorcelainSkyWash = Color(0xFFDBEAFE)
    val CobaltDeepText = Color(0xFF1E3A8A)

    // Typography
    val ObsidianSlate = Color(0xFF0F172A)
    val GraphiteMute = Color(0xFF475569)
    val NeutralTrack = Color(0xFFDADCE0)
    val MutedIndicator = Color(0xFF94A3B8)

    // Biometric Semantic Tokens
    val BiometricEmerald = Color(0xFF10B981)
    val EmeraldTint = Color(0xFFECFDF5)
    val EmeraldDeepText = Color(0xFF065F46)

    val KineticAmber = Color(0xFFF59E0B)
    val AmberTint = Color(0xFFFFFBEB)
    val AmberDeepText = Color(0xFF92400E)

    val AlertCrimson = Color(0xFFEF4444)
    val CrimsonTint = Color(0xFFFEF2F2)
    val CrimsonDeepText = Color(0xFF991B1B)

    // Calm Pastel Aurora Cloud Tokens (14,000ms–16,000ms cycle over #FFFFFF)
    val AuroraBlue = Color(0xFF60A5FA)
    val AuroraViolet = Color(0xFFA78BFA)
    val AuroraRose = Color(0xFFF472B6)
    val AuroraMint = Color(0xFF34D399)

    // Dark theme fallbacks
    val DarkCanvas = Color(0xFF0B1120)
    val DarkSurface = Color(0xFF111827)
    val DarkSurfaceVariant = Color(0xFF1E293B)
    val DarkOnSurface = Color(0xFFF1F5F9)
    val DarkOnSurfaceVariant = Color(0xFFCBD5E1)
}
