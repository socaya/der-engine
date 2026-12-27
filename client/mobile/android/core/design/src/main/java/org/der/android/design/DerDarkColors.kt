package org.der.android.design

import androidx.compose.ui.graphics.Color

/**
 * DER dark palette anchored on the Nordic Slate-Navy scale.
 * Semantic ink tones retain their hue while soft fills deepen to
 * tinted dark bases so badges, warnings, and errors remain crisp
 * without glare in low-light clinical settings.
 */
object DerDarkColors {
    // Primary (interactive emphasis)
    val Primary = Color(0xFF6FA6DE)
    val PrimaryContainer = Color(0xFF123862)
    val PrimaryInk = Color(0xFFD6E8FA)

    // Accent (sync pills, clinical teal)
    val Accent = Color(0xFF4EC5D4)
    val AccentContainer = Color(0xFF134852)
    val AccentInk = Color(0xFFD7F3F6)

    // Chrome
    val ChromeBg = Color(0xFF0A192C)
    val ChromeAlt = Color(0xFF071221)
    val ChromeFg = Color(0xFFF0F4F9)
    val ChromeMuted = Color(0xFF9EB2CB)

    // Ink (text hierarchy)
    val Ink = Color(0xFFE8EEF5)
    val InkMuted = Color(0xFF9CB0C9)

    // Semantics — bright legible foreground on deep tinted fills
    val Success = Color(0xFF4CC789)
    val SuccessSoft = Color(0xFF113525)
    val SuccessInk = Color(0xFFC5F2D8)

    val Warning = Color(0xFFE5AB47)
    val WarningSoft = Color(0xFF3A290D)
    val WarningInk = Color(0xFFFADDA6)

    val Danger = Color(0xFFEC7168)
    val DangerSoft = Color(0xFF3E1918)
    val DangerInk = Color(0xFFF9C9C5)

    val Info = Color(0xFF73A1F5)
    val InfoSoft = Color(0xFF15294C)
    val InfoInk = Color(0xFFD8E4FC)

    val Neutral = Color(0xFF9CB0C9)
    val NeutralSoft = Color(0xFF1F3047)
    val NeutralInk = Color(0xFFD2DCE9)

    // Surfaces
    val Surface = Color(0xFF152236)
    val SurfaceRaised = Color(0xFF1B2B44)
    val SurfaceVariant = Color(0xFF213450)
    val Background = Color(0xFF0D1726)
    val BorderSubtle = Color(0xFF2C4160)
    val BorderHairline = Color(0xFF22334D)
}
