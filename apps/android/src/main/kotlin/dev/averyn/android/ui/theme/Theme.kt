package dev.averyn.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** The tokens of docs/design/tokens.md, which is the source: change them together (ThemeTest checks the contrast). */
internal data class Tokens(
    val ground: Color,
    val surface: Color,
    val ink: Color,
    val secondary: Color,
    val accent: Color,
    val onAccent: Color,
    val heart: Color,
    val series: Color,
    val selected: Color,
    val rule: Color,
)

internal val LightTokens =
    Tokens(
        ground = Color(0xFFF5F3EE),
        surface = Color(0xFFFFFFFF),
        ink = Color(0xFF14181C),
        secondary = Color(0xFF4A5560),
        accent = Color(0xFF0B6B58),
        onAccent = Color(0xFFFFFFFF),
        heart = Color(0xFFB42318),
        series = Color(0xFF77908B),
        selected = Color(0xFFD3E5DF),
        rule = Color(0xFFD9D4C8),
    )

internal val DarkTokens =
    Tokens(
        ground = Color(0xFF0E1113),
        surface = Color(0xFF1A1F22),
        ink = Color(0xFFF2F0EA),
        secondary = Color(0xFFA9B4BE),
        accent = Color(0xFF4FC3A8),
        onAccent = Color(0xFF0E1113),
        heart = Color(0xFFFF8A7A),
        series = Color(0xFF6B8580),
        selected = Color(0xFF20443C),
        rule = Color(0xFF333B40),
    )

/** Every role the screens reach, so that none falls back to the default palette. */
private fun ColorScheme.with(t: Tokens): ColorScheme =
    copy(
        primary = t.accent,
        onPrimary = t.onAccent,
        primaryContainer = t.selected,
        onPrimaryContainer = t.ink,
        secondary = t.secondary,
        onSecondary = t.ground,
        secondaryContainer = t.selected,
        onSecondaryContainer = t.ink,
        tertiary = t.series,
        background = t.ground,
        onBackground = t.ink,
        surface = t.ground,
        onSurface = t.ink,
        surfaceVariant = t.surface,
        onSurfaceVariant = t.secondary,
        surfaceTint = t.accent,
        surfaceContainerLowest = t.surface,
        surfaceContainerLow = t.surface,
        surfaceContainer = t.surface,
        surfaceContainerHigh = t.surface,
        surfaceContainerHighest = t.surface,
        error = t.heart,
        onError = t.onAccent,
        outline = t.series,
        outlineVariant = t.rule,
    )

/** Digits of one width: a number that changes every second does not move what is next to it. */
private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

private val AverynTypography =
    Typography().run {
        copy(
            displayLarge = displayLarge.tabular(),
            displayMedium = displayMedium.tabular(),
            displaySmall = displaySmall.tabular(),
            headlineLarge = headlineLarge.tabular(),
            headlineMedium = headlineMedium.tabular(),
            bodyLarge = bodyLarge.tabular(),
        )
    }

/** The look of the app (TDD-0015): it follows the dark setting of the phone, and gives the background with it. */
@Composable
internal fun AverynTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme().with(DarkTokens) else lightColorScheme().with(LightTokens)
    MaterialTheme(colorScheme = colors, typography = AverynTypography) { Surface(content = content) }
}
