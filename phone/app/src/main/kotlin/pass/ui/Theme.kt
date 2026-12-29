@file:OptIn(ExperimentalTextApi::class)

package pass.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import pass.R

class Palette(
    val light: Boolean,
    val back: Color, val card: Color, val high: Color, val ink: Color, val dim: Color, val accent: Color, val onAccent: Color,
    val bad: Color, val badBack: Color, val track: Color,
    /** Behind something that just came in. */
    val fresh: Color,
)

private val dark = Palette(
    light = false,
    back = Color(0xFF121312), card = Color(0xFF1E1F1D), high = Color(0xFF2B2C29), ink = Color(0xFFE6E7E2), dim = Color(0xFFACAEA7), accent = Color(0xFFBFD69A), onAccent = Color(0xFF1F2D0C),
    bad = Color(0xFFFFB4A2), badBack = Color(0xFF40251F), track = Color(0xFF45473F), fresh = Color(0xFF34372F),
)

private val light = Palette(
    light = true,
    back = Color(0xFFF3F4F1), card = Color(0xFFFFFFFF), high = Color(0xFFE3E6DD), ink = Color(0xFF1A1C18), dim = Color(0xFF565951), accent = Color(0xFF47632A), onAccent = Color(0xFFFFFFFF),
    bad = Color(0xFFA03A22), badBack = Color(0xFFF8DDD5), track = Color(0xFFD3D6CC), fresh = Color(0xFFE4EDD6),
)

private val palette = staticCompositionLocalOf { dark }

val Colors: Palette @Composable @ReadOnlyComposable get() = palette.current

private fun scheme(of: Palette) = (if (of.light) lightColorScheme() else darkColorScheme()).copy(
    primary = of.accent, onPrimary = of.onAccent, primaryContainer = of.accent, onPrimaryContainer = of.onAccent,
    secondary = of.accent, onSecondary = of.onAccent, background = of.back, onBackground = of.ink,
    surface = of.back, onSurface = of.ink, surfaceVariant = of.high, onSurfaceVariant = of.dim,
    surfaceContainer = of.card, surfaceContainerHigh = of.high, surfaceContainerHighest = of.track,
    error = of.bad, errorContainer = of.badBack, outline = of.track, outlineVariant = of.track,
)
private val schemes = listOf(dark, light).associateWith(::scheme)

private fun flex(weight: Int) = Font(R.font.google_sans_flex, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
private val family = FontFamily(flex(400), flex(500), flex(600))

private fun style(size: Int, line: Int, weight: Int = 400) = TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))

private val typography = Typography(
    headlineLarge = style(30, 38), headlineMedium = style(26, 34), headlineSmall = style(22, 28), titleLarge = style(18, 26), titleMedium = style(16, 23), titleSmall = style(14, 20, 500),
    bodyLarge = style(16, 22), bodyMedium = style(15, 21), bodySmall = style(13, 18), labelLarge = style(15, 20, 500), labelMedium = style(13, 18, 500), labelSmall = style(12, 16, 500),
)

/** Light or dark, whichever the phone is. Something over a camera picture is always dark. */
@Composable fun PassTheme(isLight: Boolean = !isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (isLight) light else dark
    MaterialTheme(schemes.getValue(colors), typography = typography) {
        CompositionLocalProvider(palette provides colors, LocalContentColor provides colors.ink, LocalIndication provides ripple(), content = content)
    }
}
