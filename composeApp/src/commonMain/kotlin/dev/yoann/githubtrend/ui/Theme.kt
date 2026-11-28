package dev.yoann.githubtrend.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * Dark is not the light palette inverted: the layers do the work.
 *
 * The page sits on a near-black blue, cards one step above it, controls one
 * step above that. Borders are deliberately faint, and `surfaceTint` is
 * neutral so elevation never washes a card with the primary blue — which is
 * what made the old dark theme look muddy. Text is bright enough to carry
 * contrast on the darkest layer, and the accent saturated enough to survive it.
 */
private val Dark = darkColorScheme(
    primary = Color(0xFF4C9AFF),
    onPrimary = Color(0xFF07121F),
    primaryContainer = Color(0xFF14324F),
    onPrimaryContainer = Color(0xFFD6E9FF),
    inversePrimary = Color(0xFF0B5FCB),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF04170B),
    secondaryContainer = Color(0xFF152A1C),
    onSecondaryContainer = Color(0xFFB7F5C8),
    tertiary = Color(0xFFC79BFF),
    onTertiary = Color(0xFF1B0B2B),
    background = Color(0xFF0A0E14),
    onBackground = Color(0xFFE9EFF7),
    surface = Color(0xFF11161E),
    onSurface = Color(0xFFE9EFF7),
    surfaceVariant = Color(0xFF1A212B),
    onSurfaceVariant = Color(0xFF9DAAB9),
    surfaceTint = Color(0xFF11161E),
    inverseSurface = Color(0xFFE9EFF7),
    inverseOnSurface = Color(0xFF11161E),
    error = Color(0xFFFF6B62),
    onError = Color(0xFF2B0705),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFD9D6),
    outline = Color(0xFF3A4552),
    outlineVariant = Color(0xFF232C38),
    scrim = Color(0xFF04060A),
    surfaceBright = Color(0xFF2B3542),
    surfaceDim = Color(0xFF0A0E14),
    surfaceContainerLowest = Color(0xFF070A0F),
    surfaceContainerLow = Color(0xFF0E131A),
    surfaceContainer = Color(0xFF131920),
    surfaceContainerHigh = Color(0xFF18202A),
    surfaceContainerHighest = Color(0xFF1E2733),
)

/**
 * True black for OLED panels: the page is `#000000`, so a pixel that is not
 * strictly necessary stays off. Layers climb from there as they do in [Dark].
 */
private val Black = darkColorScheme(
    primary = Color(0xFF4C9AFF),
    onPrimary = Color(0xFF07121F),
    primaryContainer = Color(0xFF102A44),
    onPrimaryContainer = Color(0xFFD6E9FF),
    inversePrimary = Color(0xFF0B5FCB),
    secondary = Color(0xFF4ADE80),
    onSecondary = Color(0xFF04170B),
    secondaryContainer = Color(0xFF102214),
    onSecondaryContainer = Color(0xFFB7F5C8),
    tertiary = Color(0xFFC79BFF),
    onTertiary = Color(0xFF1B0B2B),
    background = Color(0xFF000000),
    onBackground = Color(0xFFEDF1F7),
    surface = Color(0xFF0B0B0D),
    onSurface = Color(0xFFEDF1F7),
    surfaceVariant = Color(0xFF17171A),
    onSurfaceVariant = Color(0xFF9AA1AC),
    surfaceTint = Color(0xFF0B0B0D),
    inverseSurface = Color(0xFFEDF1F7),
    inverseOnSurface = Color(0xFF0B0B0D),
    error = Color(0xFFFF6B62),
    onError = Color(0xFF2B0705),
    errorContainer = Color(0xFF3E110F),
    onErrorContainer = Color(0xFFFFD9D6),
    outline = Color(0xFF3A3A44),
    outlineVariant = Color(0xFF1F1F24),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF26262C),
    surfaceDim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF08080A),
    surfaceContainer = Color(0xFF0E0E11),
    surfaceContainerHigh = Color(0xFF16161A),
    surfaceContainerHighest = Color(0xFF1D1D22),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0969DA),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDF4FF),
    onPrimaryContainer = Color(0xFF0A3069),
    inversePrimary = Color(0xFF79C0FF),
    secondary = Color(0xFF1A7F37),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDF6E1),
    onSecondaryContainer = Color(0xFF0B2E14),
    tertiary = Color(0xFF8250DF),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1F2328),
    surface = Color(0xFFF6F8FA),
    onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFEFF2F5),
    onSurfaceVariant = Color(0xFF59636E),
    surfaceTint = Color(0xFFF6F8FA),
    inverseSurface = Color(0xFF1F2328),
    inverseOnSurface = Color(0xFFF6F8FA),
    error = Color(0xFFCF222E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFEBE9),
    onErrorContainer = Color(0xFF6E0B14),
    outline = Color(0xFFD1D9E0),
    outlineVariant = Color(0xFFE4E8ED),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE6EAEE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FAFB),
    surfaceContainer = Color(0xFFF3F5F7),
    surfaceContainerHigh = Color(0xFFEDF0F3),
    surfaceContainerHighest = Color(0xFFE7EBEF),
)

/**
 * Resolves a stored preference pair into a scheme.
 *
 * [mode] is one of `system`, `light`, `dark`, `black`; [accent] is `#RRGGBB`
 * or `null` to keep the theme's own accent. An accent only rewrites the
 * primary family, so every layer built in the palettes above survives.
 */
fun schemeFor(mode: String, accent: String?, systemDark: Boolean): ColorScheme {
    val base = when (mode) {
        "light" -> Light
        "dark" -> Dark
        "black" -> Black
        else -> if (systemDark) Dark else Light
    }
    val tint = parseHexColor(accent) ?: return base

    // Dark text on a bright accent, white on a deep one: the threshold is the
    // usual 0.45 relative luminance, about where both start to read.
    val onTint = if (tint.luminance() > 0.45f) Color(0xFF0A0F16) else Color(0xFFFFFFFF)
    return base.copy(
        primary = tint,
        onPrimary = onTint,
        primaryContainer = lerp(base.surfaceVariant, tint, 0.28f),
        onPrimaryContainer = base.onSurface,
        inversePrimary = tint,
    )
}

@Composable
fun GithubTrendTheme(
    mode: String = "system",
    accent: String? = null,
    content: @Composable () -> Unit,
) {
    val scheme = schemeFor(mode, accent, isSystemInDarkTheme())
    MaterialTheme(colorScheme = scheme, typography = Typography()) {
        // MaterialTheme leaves LocalContentColor at black, so any Text without
        // an explicit colour disappears on a dark background.
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
