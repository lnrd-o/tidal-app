package io.github.lnrdo.mytidal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.FontWeight

/** The theme that is active, for the parts of the interface that depend on whether it is dark. */
val LocalAppTheme = staticCompositionLocalOf { DarkTheme }

/**
 * Applies the theme of the app: light or [dark], and its [design]. The colours are plain in every design, black and white; only the players of the round
 * designs take their colours from the cover.
 */
@Composable
fun OpenTuneTheme(dark: Boolean = true, design: AppDesign = AppDesign.Square, effect: io.github.lnrdo.mytidal.core.effects.EffectOptions = io.github.lnrdo.mytidal.core.effects.EffectOptions(), content: @Composable () -> Unit) {
    val theme = if (dark) DarkTheme else LightTheme
    CompositionLocalProvider(LocalAppTheme provides theme, LocalThemeFonts provides theme.fonts, LocalDesign provides design, LocalStill provides rememberStill(), LocalImageEffect provides effect) {
        MaterialTheme(colorScheme = theme.scheme, typography = remember(theme) { themeTypography(theme.fonts) }, shapes = if (design.round) RoundShapes else SquareShapes) {
            // The whole app is drawn through the image effect, when one is chosen.
            Box(Modifier.fillMaxSize().appEffect().background(theme.scheme.background)) { content() }
        }
    }
}

/** Material's type scale in the typefaces of a theme. Headlines use the display face and everything else uses the body face. */
fun themeTypography(fonts: ThemeFonts): Typography {
    val base = Typography()
    val display = fonts.display
    val weight = fonts.displayWeight
    val tracking = fonts.displayTracking
    val body = fonts.body
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        displayMedium = base.displayMedium.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        displaySmall = base.displaySmall.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        headlineLarge = base.headlineLarge.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        headlineMedium = base.headlineMedium.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        headlineSmall = base.headlineSmall.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        titleLarge = base.titleLarge.copy(fontFamily = display, fontWeight = weight, letterSpacing = tracking),
        titleMedium = base.titleMedium.copy(fontFamily = body, fontWeight = FontWeight.Medium), titleSmall = base.titleSmall.copy(fontFamily = body, fontWeight = FontWeight.Medium),
        bodyLarge = base.bodyLarge.copy(fontFamily = body), bodyMedium = base.bodyMedium.copy(fontFamily = body),
        bodySmall = base.bodySmall.copy(fontFamily = body), labelLarge = base.labelLarge.copy(fontFamily = body),
        labelMedium = base.labelMedium.copy(fontFamily = body), labelSmall = base.labelSmall.copy(fontFamily = body),
    )
}
