package org.der.android.design

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * Operator-selectable theme mode. [SYSTEM] follows the OS; the
 * Settings screen also offers explicit [LIGHT] / [DARK] overrides.
 */
enum class DerThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Semantic and chrome tokens beyond Material 3's standard ColorScheme.
 * Always read via [DerTheme.colors] so every status pill, banner, and
 * hairline automatically adapts between light and dark themes.
 */
@Immutable
data class DerExtendedColors(
    val success: Color,
    val successSoft: Color,
    val successInk: Color,
    val warning: Color,
    val warningSoft: Color,
    val warningInk: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerInk: Color,
    val info: Color,
    val infoSoft: Color,
    val infoInk: Color,
    val neutral: Color,
    val neutralSoft: Color,
    val neutralInk: Color,
    val chromeBg: Color,
    val chromeAlt: Color,
    val chromeFg: Color,
    val chromeMuted: Color,
    val surfaceRaised: Color,
    val hairline: Color,
    val isDark: Boolean,
)

private val LightExtendedColors = DerExtendedColors(
    success = DerColors.Success,
    successSoft = DerColors.SuccessSoft,
    successInk = DerColors.SuccessInk,
    warning = DerColors.Warning,
    warningSoft = DerColors.WarningSoft,
    warningInk = DerColors.WarningInk,
    danger = DerColors.Danger,
    dangerSoft = DerColors.DangerSoft,
    dangerInk = DerColors.DangerInk,
    info = DerColors.Info,
    infoSoft = DerColors.InfoSoft,
    infoInk = DerColors.InfoInk,
    neutral = DerColors.Neutral,
    neutralSoft = DerColors.NeutralSoft,
    neutralInk = DerColors.NeutralInk,
    chromeBg = DerColors.ChromeBg,
    chromeAlt = DerColors.ChromeAlt,
    chromeFg = DerColors.ChromeFg,
    chromeMuted = DerColors.ChromeMuted,
    surfaceRaised = DerColors.SurfaceRaised,
    hairline = DerColors.BorderHairline,
    isDark = false,
)

private val DarkExtendedColors = DerExtendedColors(
    success = DerDarkColors.Success,
    successSoft = DerDarkColors.SuccessSoft,
    successInk = DerDarkColors.SuccessInk,
    warning = DerDarkColors.Warning,
    warningSoft = DerDarkColors.WarningSoft,
    warningInk = DerDarkColors.WarningInk,
    danger = DerDarkColors.Danger,
    dangerSoft = DerDarkColors.DangerSoft,
    dangerInk = DerDarkColors.DangerInk,
    info = DerDarkColors.Info,
    infoSoft = DerDarkColors.InfoSoft,
    infoInk = DerDarkColors.InfoInk,
    neutral = DerDarkColors.Neutral,
    neutralSoft = DerDarkColors.NeutralSoft,
    neutralInk = DerDarkColors.NeutralInk,
    chromeBg = DerDarkColors.ChromeBg,
    chromeAlt = DerDarkColors.ChromeAlt,
    chromeFg = DerDarkColors.ChromeFg,
    chromeMuted = DerDarkColors.ChromeMuted,
    surfaceRaised = DerDarkColors.SurfaceRaised,
    hairline = DerDarkColors.BorderHairline,
    isDark = true,
)

val LocalDerColors = staticCompositionLocalOf { LightExtendedColors }

object DerTheme {
    val colors: DerExtendedColors
        @Composable get() = LocalDerColors.current
}

private val DerShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val DerLightColors = lightColorScheme(
    primary = DerColors.Primary500,
    onPrimary = DerColors.Surface,
    primaryContainer = DerColors.PrimarySoft,
    onPrimaryContainer = DerColors.Primary700,
    secondary = DerColors.Accent500,
    onSecondary = DerColors.Surface,
    secondaryContainer = DerColors.AccentSoft,
    onSecondaryContainer = DerColors.Accent600,
    tertiary = DerColors.Warning,
    onTertiary = DerColors.Surface,
    tertiaryContainer = DerColors.WarningSoft,
    onTertiaryContainer = DerColors.WarningInk,
    error = DerColors.Danger,
    onError = DerColors.Surface,
    errorContainer = DerColors.DangerSoft,
    onErrorContainer = DerColors.DangerInk,
    background = DerColors.Background,
    onBackground = DerColors.Ink900,
    surface = DerColors.Surface,
    onSurface = DerColors.Ink900,
    surfaceVariant = DerColors.SurfaceMuted,
    onSurfaceVariant = DerColors.Ink500,
    surfaceContainerLowest = DerColors.Surface,
    surfaceContainerLow = DerColors.SurfaceRaised,
    surfaceContainer = DerColors.Surface,
    surfaceContainerHigh = DerColors.SurfaceMuted,
    surfaceContainerHighest = DerColors.Ink100,
    outline = DerColors.BorderSubtle,
    outlineVariant = DerColors.BorderHairline,
)

private val DerDarkPalette = darkColorScheme(
    primary = DerDarkColors.Primary,
    onPrimary = DerDarkColors.Background,
    primaryContainer = DerDarkColors.PrimaryContainer,
    onPrimaryContainer = DerDarkColors.PrimaryInk,
    secondary = DerDarkColors.Accent,
    onSecondary = DerDarkColors.Background,
    secondaryContainer = DerDarkColors.AccentContainer,
    onSecondaryContainer = DerDarkColors.AccentInk,
    tertiary = DerDarkColors.Warning,
    onTertiary = DerDarkColors.Background,
    tertiaryContainer = DerDarkColors.WarningSoft,
    onTertiaryContainer = DerDarkColors.WarningInk,
    error = DerDarkColors.Danger,
    onError = DerDarkColors.Background,
    errorContainer = DerDarkColors.DangerSoft,
    onErrorContainer = DerDarkColors.DangerInk,
    background = DerDarkColors.Background,
    onBackground = DerDarkColors.Ink,
    surface = DerDarkColors.Surface,
    onSurface = DerDarkColors.Ink,
    surfaceVariant = DerDarkColors.SurfaceVariant,
    onSurfaceVariant = DerDarkColors.InkMuted,
    surfaceContainerLowest = DerDarkColors.Background,
    surfaceContainerLow = DerDarkColors.Surface,
    surfaceContainer = DerDarkColors.SurfaceRaised,
    surfaceContainerHigh = DerDarkColors.SurfaceVariant,
    surfaceContainerHighest = DerDarkColors.BorderSubtle,
    outline = DerDarkColors.BorderSubtle,
    outlineVariant = DerDarkColors.BorderHairline,
)

@Composable
fun DerTheme(
    mode: DerThemeMode = DerThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        DerThemeMode.SYSTEM -> isSystemInDarkTheme()
        DerThemeMode.LIGHT -> false
        DerThemeMode.DARK -> true
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !dark
            insetsController.isAppearanceLightNavigationBars = !dark
        }
    }

    val extended = if (dark) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalDerColors provides extended) {
        MaterialTheme(
            colorScheme = if (dark) DerDarkPalette else DerLightColors,
            typography = DerTypography,
            shapes = DerShapes,
            content = content,
        )
    }
}
