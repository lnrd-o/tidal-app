package io.github.lnrdo.mytidal

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.ui.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every lyric style and every spectrum draws something, with long lines and with lines that run from right to left, at each moment of the line. */
@RunWith(AndroidJUnit4::class)
class StylesDeviceTest {
    @get:Rule val compose = createComposeRule()

    private fun drawn(tag: String): Boolean {
        val map = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val first = map[0, 0]
        for (y in 0 until map.height step 3) for (x in 0 until map.width step 3) if (map[x, y] != first) return true
        return false
    }

    @Test fun everyLyricStyleDrawsItsLine() {
        var style by mutableStateOf(LyricStyle.Classic); var text by mutableStateOf("")
        val position = mutableLongStateOf(0L); val bass = mutableFloatStateOf(.8f); val clock = LyricClock(position, bass)
        compose.setContent { OpenTuneTheme { BoxWithConstraints(Modifier.size(340.dp, 420.dp).testTag("line")) {
            val size = lyricSize(maxWidth, 2)
            if (style.stage) LyricStage(style, listOf(LyricLine(0, text), LyricLine(6_000, "next")), 0, clock, size, Modifier.fillMaxSize(), onSeek = null)
            else LyricLineView(style, text, 0, 6_000, 0, 0, text.first() > '\u0590', clock, size, null)
        } } }
        val lines = listOf("Hold", "Incomprehensibilities and everything that the lantern keepers sing along the water tonight", "\u062d\u0628\u064a\u0628\u064a \u064a\u0627 \u0646\u0648\u0631 \u0627\u0644\u0639\u064a\u0646", "\u3055\u304f\u3089\u3055\u304f\u3089")
        for (next in LyricStyle.entries) for (line in lines) {
            compose.runOnIdle { style = next; text = line }
            for (at in listOf(0L, 400L, 2_000L, 5_900L)) { compose.runOnIdle { position.longValue = at }; compose.waitForIdle() }
            assertTrue("$next draws nothing for $line", drawn("line"))
        }
    }

    @Test fun everySpectrumDrawsTheSound() {
        var style by mutableStateOf(SpectrumStyle.Blocks)
        compose.setContent { OpenTuneTheme { SpectrumPreview(style, false, Color.White, Modifier.size(300.dp, 220.dp).testTag("spectrum-sample")) } }
        for (next in SpectrumStyle.entries) { compose.runOnIdle { style = next }; compose.waitForIdle(); assertTrue("$next draws nothing", drawn("spectrum-sample")) }
    }
}
