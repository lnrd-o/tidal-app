package io.github.lnrdo.mytidal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.lnrdo.mytidal.ui.AppDesign
import io.github.lnrdo.mytidal.ui.DarkTheme
import io.github.lnrdo.mytidal.ui.LightTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemesTest {
    /** The contrast ratio of two colours as WCAG defines it. Body text needs 4.5 and large text or icons need 3. */
    private fun contrast(a: Color, b: Color): Double {
        val high = maxOf(a.luminance(), b.luminance()).toDouble(); val low = minOf(a.luminance(), b.luminance()).toDouble()
        return (high + .05) / (low + .05)
    }

    @Test fun theThemeHasReadableText() {
        val failures = mutableListOf<String>()
        for (theme in listOf(DarkTheme, LightTheme)) {
            val scheme = theme.scheme
            fun check(name: String, foreground: Color, background: Color, minimum: Double) {
                val ratio = contrast(foreground, background)
                if (ratio < minimum) failures += "${if (theme.dark) "dark" else "light"}: $name is %.2f, below %.1f".format(ratio, minimum)
            }
            check("text on the background", scheme.onBackground, scheme.background, 7.0)
            check("secondary text on the background", scheme.onSurfaceVariant, scheme.background, 4.5)
            check("secondary text on a raised surface", scheme.onSurfaceVariant, scheme.surfaceContainerHigh, 4.5)
            check("text on a raised surface", scheme.onSurface, scheme.surfaceContainerHighest, 7.0)
            check("accent on the background", scheme.primary, scheme.background, 4.5)
            check("text on a button", scheme.onPrimary, scheme.primary, 4.5)
            check("borders on the background", scheme.outline, scheme.background, 3.0)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun theDarkThemeIsDarkAndTheLightOneIsLight() {
        assertTrue(DarkTheme.dark && DarkTheme.scheme.background.luminance() < .1f)
        assertTrue(!LightTheme.dark && LightTheme.scheme.background.luminance() > .8f)
    }

    @Test fun theDesignOfOlderSettingsIsKept() {
        assertEquals("square", AppDesign.kept(null, rounded = false))
        assertEquals("rounded", AppDesign.kept(null, rounded = true))
        // A design that was chosen stands, and one that is not known falls back to what the old switch said.
        assertEquals("square", AppDesign.kept("square", rounded = true))
        assertEquals("rounded", AppDesign.kept("missing", rounded = true))
        for (design in AppDesign.entries) assertEquals(design, AppDesign.of(AppDesign.kept(design.id, rounded = false)))
    }
}
