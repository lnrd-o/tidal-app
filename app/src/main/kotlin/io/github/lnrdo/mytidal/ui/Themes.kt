package io.github.lnrdo.mytidal.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import io.github.lnrdo.mytidal.R

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun variable(font: Int, vararg weights: Pair<Int, FontWeight>) = FontFamily(*weights.map { (value, weight) ->
    Font(font, weight, variationSettings = FontVariation.Settings(FontVariation.weight(value)))
}.toTypedArray())

private val DmSans by lazy {
    variable(R.font.dm_sans, 300 to FontWeight.Light, 400 to FontWeight.Normal, 500 to FontWeight.Medium, 600 to FontWeight.SemiBold, 700 to FontWeight.Bold)
}
private val Mono by lazy { variable(R.font.jetbrains_mono, 400 to FontWeight.Normal, 500 to FontWeight.Medium) }

/** The typefaces of the interface. Large titles use [display] at [displayScale] of the size that the screens ask for. */
class ThemeFonts(val body: FontFamily, val display: FontFamily, val mono: FontFamily, val displayWeight: FontWeight, val displayScale: Float, val displayTracking: TextUnit = 0.sp)

/** DM Sans everywhere: a formal, geometric sans-serif. Timecodes and technical readouts use a monospace face. */
val StudioFonts by lazy { ThemeFonts(DmSans, DmSans, Mono, FontWeight.SemiBold, .62f, (-0.4).sp) }

val LocalThemeFonts = staticCompositionLocalOf { StudioFonts }

/** The typefaces of the interface. Use these instead of naming a typeface. */
object AppFonts {
    val body: FontFamily @Composable @ReadOnlyComposable get() = LocalThemeFonts.current.body
    val display: FontFamily @Composable @ReadOnlyComposable get() = LocalThemeFonts.current.display
    val mono: FontFamily @Composable @ReadOnlyComposable get() = LocalThemeFonts.current.mono

    /** The style of a large title. [size] and [line] are design sizes that the theme scales down. */
    @Composable @ReadOnlyComposable
    fun title(size: Int, line: Int): TextStyle = LocalThemeFonts.current.let {
        TextStyle(fontFamily = it.display, fontWeight = it.displayWeight, fontSize = (size * it.displayScale).sp, lineHeight = (line * it.displayScale).sp, letterSpacing = it.displayTracking)
    }
}

/** Whether the app is light or dark, its colours and its typefaces. */
class AppTheme(val dark: Boolean, val scheme: ColorScheme, val fonts: ThemeFonts)

private fun c(hex: Long) = Color(hex or 0xFF000000)

/** The single dark, monochrome palette. Surfaces rise from the background toward the text colour. */
private fun studioScheme(): ColorScheme {
    val bg = c(0x111111); val fg = c(0xF5F5F5); val secondary = c(0xA6A6A6)
    fun tone(amount: Float) = lerp(bg, fg, amount)
    return darkColorScheme(
        primary = Color.White, onPrimary = Color.Black, primaryContainer = tone(.16f), onPrimaryContainer = fg,
        secondary = secondary, onSecondary = bg, secondaryContainer = tone(.12f), onSecondaryContainer = fg,
        tertiary = Color.White, onTertiary = Color.Black, tertiaryContainer = tone(.14f), onTertiaryContainer = fg,
        background = bg, onBackground = fg, surface = bg, onSurface = fg, surfaceVariant = tone(.09f), onSurfaceVariant = secondary,
        surfaceContainerLowest = bg, surfaceContainerLow = tone(.04f), surfaceContainer = tone(.06f),
        surfaceContainerHigh = tone(.1f), surfaceContainerHighest = tone(.14f), surfaceBright = tone(.16f), surfaceDim = bg,
        outline = tone(.42f), outlineVariant = tone(.16f), surfaceTint = Color.Transparent,
        inverseSurface = fg, inverseOnSurface = bg, inversePrimary = Color.Black, scrim = Color.Black,
        error = c(0xFF6B6B), onError = Color.Black, errorContainer = c(0x3A1414), onErrorContainer = c(0xFFB4AB),
    )
}

/** A palette in one hue: the surfaces rise from [bg] toward [fg], and [primary] is the accent of buttons and switches. */
internal fun palette(bg: Color, fg: Color, secondary: Color, primary: Color, onPrimary: Color): ColorScheme {
    fun tone(amount: Float) = lerp(bg, fg, amount)
    return darkColorScheme(
        primary = primary, onPrimary = onPrimary, primaryContainer = tone(.16f), onPrimaryContainer = fg,
        secondary = secondary, onSecondary = bg, secondaryContainer = tone(.12f), onSecondaryContainer = fg,
        tertiary = primary, onTertiary = onPrimary, tertiaryContainer = tone(.14f), onTertiaryContainer = fg,
        background = bg, onBackground = fg, surface = bg, onSurface = fg, surfaceVariant = tone(.09f), onSurfaceVariant = secondary,
        surfaceContainerLowest = bg, surfaceContainerLow = tone(.04f), surfaceContainer = tone(.06f),
        surfaceContainerHigh = tone(.1f), surfaceContainerHighest = tone(.14f), surfaceBright = tone(.16f), surfaceDim = bg,
        outline = tone(.42f), outlineVariant = tone(.16f), surfaceTint = Color.Transparent,
        inverseSurface = fg, inverseOnSurface = bg, inversePrimary = onPrimary, scrim = Color.Black,
        error = c(0xFF6B6B), onError = Color.Black, errorContainer = c(0x3A1414), onErrorContainer = c(0xFFB4AB),
    )
}

/** The dark theme, which is also the stage of the square player, and the light one. */
val DarkTheme by lazy { AppTheme(true, studioScheme(), StudioFonts) }
val LightTheme by lazy { AppTheme(false, studioLightScheme(), StudioFonts) }

/** The light studio palette of the first design: black on a pale grey, square and monochrome. */
fun studioLightScheme(): ColorScheme {
    val bg = c(0xF4F4F4); val fg = c(0x111111)
    return palette(bg, fg, c(0x5E5E5E), c(0x111111), Color.White).copy(surfaceContainerLowest = Color.White, outline = lerp(bg, fg, .55f), error = c(0xC62828), onError = Color.White, errorContainer = c(0xFDE7E7), onErrorContainer = c(0x5C0A0A))
}

/**
 * The colours of the rounded player, taken from its cover. [seed] is the main colour of the cover. Dark: the background is that hue, deep
 * and quiet, the text nearly white, and the accent the hue made light. Light: the background is the hue made pale, the text nearly black with a breath of
 * the hue, and the accent the hue made strong. The panels are glass: a little of the text colour over the backdrop, so that the colours of the cover show
 * through them. A cover without colour gives a neutral grey app.
 */
fun coverScheme(seed: Color, dark: Boolean = true): ColorScheme {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.argb(255, (seed.red * 255).toInt(), (seed.green * 255).toInt(), (seed.blue * 255).toInt()), hsv)
    val hue = hsv[0]
    val sat = hsv[1]
    fun hsv(s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))
    val colourful = sat > .12f
    val tint = if (colourful) 1f else 0f
    val bg = if (dark) hsv((sat * .7f).coerceIn(.25f, .55f) * tint, .11f) else hsv(.10f * tint, .97f)
    val fg = if (dark) hsv(.05f * tint, .97f) else hsv(.35f * tint, .12f)
    val secondary = if (dark) hsv(.16f * tint, .72f) else hsv(.22f * tint, .40f)
    val primary = when {
        !colourful -> if (dark) Color.White else c(0x111111)
        dark -> hsv((sat * .8f).coerceIn(.28f, .55f), .95f)
        else -> hsv((sat * 1.1f).coerceIn(.55f, .85f), .48f)
    }
    val onPrimary = if (dark) bg else Color.White
    // Glass: white over a dark backdrop, white too over a light one, so that the panels read as frosted in both.
    val glass = if (dark) fg else Color.White
    val solid = if (dark) lerp(bg, fg, .1f) else lerp(bg, Color.White, .7f)
    return palette(bg, fg, secondary, primary, onPrimary).copy(
        surfaceVariant = glass.copy(alpha = if (dark) .09f else .5f), surfaceContainerLowest = Color.Transparent,
        surfaceContainerLow = glass.copy(alpha = if (dark) .05f else .45f), surfaceContainer = glass.copy(alpha = if (dark) .08f else .55f),
        surfaceContainerHigh = solid, surfaceContainerHighest = if (dark) lerp(bg, fg, .14f) else Color.White, surfaceBright = glass.copy(alpha = if (dark) .16f else .75f),
        outline = fg.copy(alpha = .4f), outlineVariant = fg.copy(alpha = .14f), secondaryContainer = glass.copy(alpha = if (dark) .12f else .6f),
        primaryContainer = primary.copy(alpha = .18f), onPrimaryContainer = fg,
        error = if (dark) c(0xFF6B6B) else c(0xC62828), onError = if (dark) Color.Black else Color.White,
    )
}
