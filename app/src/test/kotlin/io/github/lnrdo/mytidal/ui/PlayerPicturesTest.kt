package io.github.lnrdo.mytidal.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.asImage
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.core.Lyrics
import io.github.lnrdo.mytidal.core.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/** Draws the players on the computer. It checks that each design has all its parts on the screen, and with -Ppictures=<folder> keeps the pictures. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
class PlayerPicturesTest(private val shot: Shot) {
    @get:Rule(order = 0) val screen = object : org.junit.rules.ExternalResource() { override fun before() = RuntimeEnvironment.setQualifiers(shot.screen) }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()
    private val folder = System.getProperty("pictures")?.let { File(it).apply { mkdirs() } }
    private val app get() = ApplicationProvider.getApplicationContext<OpenTuneApp>()

    private fun cover(name: String, top: Int, foot: Int, spot: Int): String {
        val bitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap); val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 200f, 640f, top, foot, Shader.TileMode.CLAMP); canvas.drawRect(0f, 0f, 640f, 640f, paint)
        paint.shader = RadialGradient(420f, 230f, 210f, spot, foot and 0xFFFFFF, Shader.TileMode.CLAMP); canvas.drawCircle(420f, 230f, 210f, paint)
        paint.shader = null; paint.color = 0xE6101014.toInt(); canvas.drawRect(70f, 400f, 250f, 640f, paint); canvas.drawRect(300f, 340f, 380f, 640f, paint)
        paint.color = 0xFFF4EFE6.toInt(); paint.textSize = 74f; paint.isFakeBoldText = true; canvas.drawText("HARBOUR", 50f, 120f, paint)
        // The picture is handed over as it is: no file and no network.
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(app).components {
            add(coil3.fetch.Fetcher.Factory<coil3.Uri> { uri, _, _ -> if (uri.toString().startsWith("cover:")) coil3.fetch.Fetcher { coil3.fetch.ImageFetchResult(bitmap.asImage(), false, coil3.decode.DataSource.MEMORY) } else null })
        }.build())
        return "cover:$name"
    }

    private fun state(art: String, settings: io.github.lnrdo.mytidal.data.Settings): AppState {
        val queue = listOf("Night Walk Along the Harbour" to "Harbour Lights, Maren Vale", "Glass Rooms" to "Harbour Lights", "Slow Tide" to "Maren Vale", "Salt and Glass" to "Maren Vale", "Long Way Home" to "The Quiet Hours")
            .mapIndexed { i, (title, artist) -> Track("$i", title, artist, "Salt and Glass", albumId = "9", artistId = "8", artwork = art, durationMs = 214_000, explicit = i == 0) }
        val words = listOf("Streetlights are burning low tonight", "And I can hear the water call your name", "", "We were never made for standing still", "Carry me over, carry me home", "Every window holds a different sky", "Oh, oh", "Slow down, the morning isn't ours")
        val lyrics = Lyrics(words.mapIndexed { i, text -> LyricLine(60_000L + i * 5_000L, text) }, words.joinToString("\n"), "Musixmatch")
        return AppState(settings = settings, favorites = queue.take(1), lyrics = lyrics, lyricsStatus = LyricsStatus.Ready, lyricsTrackId = "0",
            playback = PlaybackState(queue, 0, playing = true, duration = 214_000, quality = "FLAC · 24-bit · 96 kHz · 2304 kbps", nextIndex = 1))
    }

    @Test fun hasAllItsPartsOnTheScreen() {
        val s = shot
        val art = if (s.art == 0) cover("dusk", 0xFF1B2A4A.toInt(), 0xFFB4532A.toInt(), 0xFFFFC46B.toInt()) else cover("day", 0xFFF3EBDD.toInt(), 0xFFBFD9DF.toInt(), 0xFFFFFFFF.toInt())
        // There is no audio service here: the player that the app asks for never comes.
        org.robolectric.Shadows.shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, io.github.lnrdo.mytidal.playback.PlaybackService::class.java))
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val vm = MainViewModel(app)
        kotlinx.coroutines.runBlocking { app.library.saveCues("0", listOf("INTRO" to 0L, "VERSE" to 22_000L, "CHORUS" to 58_000L, "VERSE" to 92_000L, "BUILD" to 118_000L, "DROP" to 134_000L, "OUTRO" to 190_000L)) }
        // 120 to the minute, and sure of its bars.
        kotlinx.coroutines.runBlocking { app.beats.record("0", io.github.lnrdo.mytidal.core.dj.SongBeats.of(DoubleArray(420) { it * 500.0 }, IntArray(420) { it % 4 }, DoubleArray(420) { .9 }, 4, 0), app.beats.begin()) }
        val state = state(art, io.github.lnrdo.mytidal.data.Settings(design = s.design.id, coverEdge = s.edge, lyricStyle = s.style, djai = true, adaptColor = s.adapt))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OpenTuneTheme(s.dark, s.design) {
                CompositionLocalProvider(LocalPlaybackPosition provides MutableStateFlow(76_900L), LocalBufferedPosition provides MutableStateFlow(130_000L)) {
                    NowPlayingScreen(state, vm, {}, {}, {}, {}, {}, {}, s.lyrics)
                }
            }
        }
        repeat(14) { compose.mainClock.advanceTimeBy(120); Thread.sleep(30); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        if (folder != null) {
            // The player is a dialog: its own window is copied.
            val window = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!
            val picture = Bitmap.createBitmap(window.decorView.width, window.decorView.height, Bitmap.Config.ARGB_8888)
            var copied = -1
            android.view.PixelCopy.request(window, picture, { copied = it }, android.os.Handler(android.os.Looper.getMainLooper()))
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            check(copied == android.view.PixelCopy.SUCCESS) { "The picture was not taken: $copied" }
            File(folder, "$s.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // Chorus from 58 s, the verse at 92 s: 30 beats after 76.9 s, the eighth bar of them begun.
        val says = app.getString(R.string.part_says, app.getString(R.string.phase_chorus), app.resources.getQuantityString(R.plurals.part_bars, 8, app.getString(R.string.phase_verse), 8))
        compose.onNode(hasContentDescription(says)).assertExists()
        if (!s.lyrics && s.screen != LAND) for (name in listOf(R.string.player_previous, R.string.player_next, R.string.player_shuffle)) compose.onNode(hasContentDescription(app.getString(name))).assertIsDisplayed()
    }

    class Shot(private val name: String, val design: AppDesign, val dark: Boolean = true, val art: Int = 0, val lyrics: Boolean = false, val edge: Boolean = true, val screen: String = PHONE, val style: String = "classic", val adapt: Boolean = true) {
        override fun toString() = name
    }

    companion object {
        const val PHONE = "w411dp-h891dp-port-xhdpi"; const val LAND = "w891dp-h411dp-land-xhdpi"; const val SMALL = "w360dp-h640dp-port-xhdpi"

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}") fun shots(): List<Shot> = buildList {
            for (d in AppDesign.entries) {
                add(Shot("${d.id}-dark", d)); add(Shot("${d.id}-light", d, dark = false, art = 1)); add(Shot("${d.id}-lyrics", d, lyrics = true))
                add(Shot("${d.id}-strip", d, edge = false)); add(Shot("${d.id}-land", d, screen = LAND)); add(Shot("${d.id}-small", d, screen = SMALL))
            }
        }.filter { System.getProperty("only") == null || Regex(System.getProperty("only")!!).containsMatchIn(it.toString()) }
    }
}
