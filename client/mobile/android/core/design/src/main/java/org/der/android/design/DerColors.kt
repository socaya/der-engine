package org.der.android.design

import androidx.compose.ui.graphics.Color

/**
 * Canonical DER color tokens mirrored from `client/sdk/src/tokens.css`.
 * Keep in lockstep with the CSS token file so the Android Compose client
 * shares the exact visual vocabulary of the web client and admin-UI.
 */
object DerColors {
    // Primary (Calm DHIS2-aligned Cobalt)
    val Primary50 = Color(0xFFEAF2FB)
    val Primary100 = Color(0xFFCFE2F6)
    val Primary200 = Color(0xFFA3C7EC)
    val Primary300 = Color(0xFF6FA6DE)
    val Primary400 = Color(0xFF3D84CC)
    val Primary500 = Color(0xFF145EA8)
    val Primary600 = Color(0xFF0F4D8C)
    val Primary700 = Color(0xFF0B3D70)
    val Primary800 = Color(0xFF082E54)
    val Primary900 = Color(0xFF051E38)
    val PrimarySoft = Color(0xFFF8FAFC)

    // Accent (Calm Clinical Seafoam-Teal)
    val Accent400 = Color(0xFF4EC5D4)
    val Accent500 = Color(0xFF1F8A98)
    val Accent600 = Color(0xFF166D78)
    val AccentSoft = Color(0xFFF8FAFC)

    // Chrome (Calm Nordic Slate-Navy frame)
    val ChromeBg = Color(0xFF102A4C)
    val ChromeAlt = Color(0xFF0A1E38)
    val ChromeFg = Color(0xFFF0F4F9)
    val ChromeMuted = Color(0xFFB2C0D4)

    // Ink (WCAG AA Slate hierarchy)
    val Ink900 = Color(0xFF111D2E)
    val Ink800 = Color(0xFF1F2F46)
    val Ink700 = Color(0xFF334561)
    val Ink600 = Color(0xFF42536E)
    val Ink500 = Color(0xFF52627A)
    val Ink400 = Color(0xFF5F6F87)
    val Ink300 = Color(0xFF8B9AB0)
    val Ink200 = Color(0xFFC6D0DE)
    val Ink100 = Color(0xFFE6EBF2)

    // Semantics (Neutral Surfaces + Restrained Semantic Ink)
    val Success = Color(0xFF1A8C57)
    val SuccessSoft = Color(0xFFF8FAFC)
    val SuccessInk = Color(0xFF126B42)

    val Warning = Color(0xFFC87F16)
    val WarningSoft = Color(0xFFF8FAFC)
    val WarningInk = Color(0xFF8F5708)

    val Danger = Color(0xFFC03B33)
    val DangerSoft = Color(0xFFF8FAFC)
    val DangerInk = Color(0xFF8E2420)

    val Info = Color(0xFF1D5BB8)
    val InfoSoft = Color(0xFFF8FAFC)
    val InfoInk = Color(0xFF13448F)

    val Neutral = Color(0xFF52627A)
    val NeutralSoft = Color(0xFFF8FAFC)
    val NeutralInk = Color(0xFF334561)

    // Surfaces (Soft Alabaster Slate)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceRaised = Color(0xFFF8FAFC)
    val SurfaceMuted = Color(0xFFEDF1F7)
    val Background = Color(0xFFF4F6F9)
    val BorderSubtle = Color(0xFFD7DFE9)
    val BorderHairline = Color(0xFFEAEFF5)
}
