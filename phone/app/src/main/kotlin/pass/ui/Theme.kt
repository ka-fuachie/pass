@file:OptIn(ExperimentalTextApi::class)

package pass.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import pass.R

object Colors {
    val back = Color(0xFF121312)
    val card = Color(0xFF1E1F1D)
    val high = Color(0xFF2B2C29)
    val ink = Color(0xFFE6E7E2)
    val dim = Color(0xFFACAEA7)
    val accent = Color(0xFFBFD69A)
    val onAccent = Color(0xFF1F2D0C)
    val bad = Color(0xFFFFB4A2)
    val badBack = Color(0xFF40251F)
    val keys = Color(0xFF1A1B19)
    val track = Color(0xFF45473F)
}

private val scheme = darkColorScheme(
    primary = Colors.accent, onPrimary = Colors.onAccent, primaryContainer = Colors.accent, onPrimaryContainer = Colors.onAccent,
    secondary = Colors.accent, onSecondary = Colors.onAccent, background = Colors.back, onBackground = Colors.ink,
    surface = Colors.back, onSurface = Colors.ink, surfaceVariant = Colors.high, onSurfaceVariant = Colors.dim,
    surfaceContainer = Colors.card, surfaceContainerHigh = Colors.high, surfaceContainerHighest = Colors.track,
    error = Colors.bad, errorContainer = Colors.badBack, outline = Colors.track, outlineVariant = Colors.track,
)

private fun flex(weight: Int) = Font(R.font.google_sans_flex, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
private val family = FontFamily(flex(400), flex(500), flex(600))

private fun style(size: Int, line: Int, weight: Int = 400) = TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))

private val typography = Typography(
    headlineLarge = style(30, 38), headlineMedium = style(26, 34), headlineSmall = style(22, 28), titleLarge = style(18, 26), titleMedium = style(16, 23), titleSmall = style(14, 20, 500),
    bodyLarge = style(16, 22), bodyMedium = style(15, 21), bodySmall = style(13, 18), labelLarge = style(15, 20, 500), labelMedium = style(13, 18, 500), labelSmall = style(12, 16, 500),
)

@Composable fun PassTheme(content: @Composable () -> Unit) = MaterialTheme(scheme, typography = typography) {
    CompositionLocalProvider(LocalContentColor provides Colors.ink, LocalIndication provides ripple(), content = content)
}
