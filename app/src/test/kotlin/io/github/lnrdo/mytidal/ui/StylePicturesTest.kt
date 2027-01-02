package io.github.lnrdo.mytidal.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.CueKind
import io.github.lnrdo.mytidal.core.dj.MixMove
import io.github.lnrdo.mytidal.core.dj.MixScript
import io.github.lnrdo.mytidal.core.dj.MixStep
import io.github.lnrdo.mytidal.core.dj.Recipe
import io.github.lnrdo.mytidal.data.Settings
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.DjPhase
import io.github.lnrdo.mytidal.playback.dj.MixCue
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** Draws the styles of the lyrics and of the spectrum, the page that they are chosen on, and the sheet of D'JAI. With -Ppictures=<folder> it keeps the pictures. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class StylePicturesTest(private val name: String) {
    @get:Rule(order = 0) val screen = object : org.junit.rules.ExternalResource() { override fun before() = RuntimeEnvironment.setQualifiers(if (name.startsWith("look") || name.startsWith("djai") || name.startsWith("credits")) "w411dp-h1700dp-port-hdpi" else "w411dp-h891dp-port-hdpi") }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val folder = System.getProperty("pictures")?.let { File(it).apply { mkdirs() } }

    @Test fun draws() {
        val app = ApplicationProvider.getApplicationContext<OpenTuneApp>()
        org.robolectric.Shadows.shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, io.github.lnrdo.mytidal.playback.PlaybackService::class.java))
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val vm = MainViewModel(app)
        // 124 to the minute from 120 ms on. The bars of the quiet sheet are not sure.
        if (name.startsWith("djai")) kotlinx.coroutines.runBlocking {
            val sure = if (name.startsWith("djai-mix")) .92 else .31
            app.beats.clearMarks("0"); app.beats.record("0", io.github.lnrdo.mytidal.core.dj.SongBeats.of(DoubleArray(430) { 120 + it * 60_000 / 124.0 }, IntArray(430) { it % 4 }, DoubleArray(430) { sure }, 4, 0), app.beats.begin())
        }
        val dark = !name.endsWith("light")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OpenTuneTheme(dark, AppDesign.Rounded) {
                MaterialTheme(coverScheme(Color(0xFFB4532A), dark), MaterialTheme.shapes, MaterialTheme.typography) {
                    CompositionLocalProvider(LocalPlaybackPosition provides MutableStateFlow(76_900L)) { Subject(vm) }
                }
            }
        }
        repeat(14) { compose.mainClock.advanceTimeBy(120); Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        if (name == "djai-mix-light") {
            // The beat at 76.9 s is the third of its bar. One touch makes it the first, and it is kept apart from the beats.
            val count = app.beats.peek("0")!!; val near = count.nearest(76_900.0); org.junit.Assert.assertNotEquals(0, count.inBar(near))
            compose.onNode(androidx.compose.ui.test.hasText(app.getString(io.github.lnrdo.mytidal.R.string.bar_mark))).performScrollTo().performClick()
            repeat(20) { compose.mainClock.advanceTimeBy(60); Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            org.junit.Assert.assertEquals(1, kotlinx.coroutines.runBlocking { app.beats.marks("0") }.size)
            org.junit.Assert.assertEquals(0, app.beats.peek("0")!!.inBar(near))
            compose.onNode(androidx.compose.ui.test.hasText(app.getString(io.github.lnrdo.mytidal.R.string.bar_yours))).assertExists()
        }
        if (folder == null) return
        val window = if (name.startsWith("djai")) org.robolectric.shadows.ShadowDialog.getLatestDialog().window!! else compose.activity.window
        val picture = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
        android.view.PixelCopy.request(window, picture, { }, android.os.Handler(android.os.Looper.getMainLooper()))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable private fun Subject(vm: MainViewModel) = androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            name.startsWith("lyric-") -> Lyric(LyricStyle.of(name.split("-")[1]))
            name.startsWith("visuals-") -> Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val part = name.split("-")[1].toInt()
                for (row in SpectrumStyle.entries.drop(part * 6).take(6).chunked(2)) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (style in row) Column(Modifier.weight(1f)) { Text(style.id, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp); SpectrumPreview(style, false, MaterialTheme.colorScheme.primary, Modifier.fillMaxSize()) }
                }
            }
            name.startsWith("credits") -> LicencesPage {}
            name.startsWith("look") -> LookPage(AppState(settings = Settings(design = "glass")), vm)
            else -> {
                val cues = listOf(Cue(CueKind.INTRO, 0), Cue(CueKind.VERSE, 22_000), Cue(CueKind.CHORUS, 58_000), Cue(CueKind.VERSE, 92_000), Cue(CueKind.BUILD, 118_000), Cue(CueKind.DROP, 134_000), Cue(CueKind.OUTRO, 190_000))
                if (name.startsWith("djai-mix")) DjMix.publish(io.github.lnrdo.mytidal.playback.dj.DjUi(running = true, phase = DjPhase.PLANNED, nextTitle = "Glass Rooms", startsInMs = 21_000, bpmOut = 124.0, bpmIn = 126.0, keyOut = "8A", keyIn = "9A",
                    match = if ("light" in name) .84 else .93, gold = "light" !in name, lack = io.github.lnrdo.mytidal.core.dj.Lack.VOICES.takeIf { "light" in name }, pinned = "light" !in name, recipe = Recipe.TENSION, beats = 48, swap = 32 / 48.0, steps = (MixScript.standard(32, 16) + listOf(MixStep(MixMove.LOOP, false, 16.0, 24.0, 4.0), MixStep(MixMove.LOOP, false, 24.0, 28.0, 2.0), MixStep(MixMove.LOOP, false, 28.0, 32.0, 1.0))).sortedBy { it.from },
                    idOut = "0", exit = io.github.lnrdo.mytidal.core.dj.Spot.OUTRO, entry = io.github.lnrdo.mytidal.core.dj.Spot.DROP, keyScore = .9, tempoScore = .95, energyScore = .8, genreScore = .7, cuesOut = listOf(MixCue(CueKind.OUTRO, 8.0)), cuesIn = listOf(MixCue(CueKind.DROP, 32.0))))
                else DjMix.publish(io.github.lnrdo.mytidal.playback.dj.DjUi())
                androidx.compose.runtime.remember { DjMix.songGrid.tryEmit(io.github.lnrdo.mytidal.playback.dj.SongGrid("0", 120.0, 60_000 / 124.0, 4)) }
                DjaiSheet(true, true, "0", cues, 214_000, {}, vm, 24_000) {}
            }
        }
    }

    @Composable private fun Lyric(style: LyricStyle) {
        val lines = listOf("Streetlights are burning low tonight", "And I can hear the water call your name", "We were never made for standing still", "Carry me over, carry me home", "Every window holds a different sky").mapIndexed { i, text -> LyricLine(65_000L + i * 5_000L, text) }
        val clock = androidx.compose.runtime.remember { LyricClock(mutableLongStateOf(76_500L), mutableFloatStateOf(.6f)) }
        val size = lyricSize(380.dp, 0)
        if (style.stage) LyricStage(style, lines, 2, clock, size, Modifier.fillMaxSize().padding(16.dp), onSeek = null)
        else Column(Modifier.fillMaxWidth().padding(16.dp)) { for ((i, line) in lines.withIndex()) LyricLineView(style, line.text, line.timeMs, line.timeMs + 5_000, i, 2, false, clock, size, null) }
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}") fun names() = (LyricStyle.entries.map { "lyric-${it.id}" } + listOf("visuals-0", "visuals-1", "visuals-2", "visuals-0-light", "visuals-1-light", "visuals-2-light", "look-dark", "credits-dark", "look-light", "djai-mix-dark", "djai-idle-dark", "djai-mix-light"))
            .filter { System.getProperty("only") == null || Regex(System.getProperty("only")!!).containsMatchIn(it) }
    }
}
