package io.github.lnrdo.mytidal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lnrdo.mytidal.core.Rewind
import io.github.lnrdo.mytidal.core.RewindArtist
import io.github.lnrdo.mytidal.core.RewindBuilder
import io.github.lnrdo.mytidal.core.RewindPersona
import io.github.lnrdo.mytidal.core.RewindSong
import io.github.lnrdo.mytidal.core.RewindSource
import io.github.lnrdo.mytidal.core.Track
import io.github.lnrdo.mytidal.ui.RewindPictures
import io.github.lnrdo.mytidal.ui.RewindRenderer
import io.github.lnrdo.mytidal.ui.RewindSlide
import io.github.lnrdo.mytidal.ui.StoryDetails
import io.github.lnrdo.mytidal.ui.StoryLayout
import io.github.lnrdo.mytidal.ui.TidalStoryRenderer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Draws every story layout and every page of the year in review with made-up songs and a made-up cover, and writes them as pictures to the files folder of the app
 * (story-preview), so that they can be looked at after a change to the drawing. It needs no account and no network.
 */
@RunWith(AndroidJUnit4::class)
class StoryPreviewTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun cover(from: Int, to: Int): Bitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
        Canvas(bitmap).drawRect(0f, 0f, 640f, 640f, Paint().apply { shader = LinearGradient(0f, 0f, 640f, 640f, from, to, Shader.TileMode.CLAMP) })
        Canvas(bitmap).drawCircle(320f, 320f, 150f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF })
    }

    private fun save(folder: File, name: String, bitmap: Bitmap) { FileOutputStream(File(folder, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    @Test fun drawsEveryLayoutAndEveryPage() = runBlocking {
        val folder = File(context.filesDir, "story-preview").apply { deleteRecursively(); mkdirs() }
        val art = File(folder, "cover.png").also { FileOutputStream(it).use { out -> cover(0xFFB5179E.toInt(), 0xFF3A0CA3.toInt()).compress(Bitmap.CompressFormat.PNG, 100, out) } }
        val track = Track(id = "55172078", title = "In the Air Tonight (2015 Remaster)", artist = "Phil Collins", album = "Face Value (Remastered)", artwork = art.toURI().toString(),
            durationMs = 336_000, bpm = 93.0, key = "8A", tags = listOf("LOSSLESS", "HIRES_LOSSLESS", "DOLBY_ATMOS"))
        val details = StoryDetails("1981-02-13", emptyList())
        for (layout in StoryLayout.entries) save(folder, "story-${layout.name.lowercase()}", TidalStoryRenderer.generateStoryCard(context, track, "AAC 320", layout, details))
        // The same song heard in AAC still tells its best: Max, in gold.
        save(folder, "story-hifi", TidalStoryRenderer.generateStoryCard(context, track.copy(tags = listOf("LOSSLESS")), "AAC 96", StoryLayout.SPEC, details))

        val artists = listOf("Phil Collins", "Mina", "Zed", "Old Friends", "The Kids").mapIndexed { i, name -> RewindArtist(name, "a$i", art.toURI().toString(), 120 - i * 17, 600L - i * 80) }
        val songs = (1..5).map { RewindSong(track.copy(id = "s$it", title = "Song number $it with a long title", artist = artists[it - 1].name), 40 - it * 5, 90L - it * 8) }
        val hours = IntArray(24) { if (it in 21..23) 30 + it else if (it in 7..9) 12 else 3 }
        val months = IntArray(12) { 10 + it * 3 }
        val review = Rewind(2026, RewindSource.MYTIDAL, 842, 3_611, 217, 19, artists, songs, hours, intArrayOf(10, 12, 9, 14, 40, 31, 17), months, 410, 330, 80, 22, RewindPersona.NIGHT_OWL)
        val covers = RewindPictures(artists.map { cover(0xFFF72585.toInt(), 0xFF4361EE.toInt()) }, songs.map { cover(0xFFFFB703.toInt(), 0xFF023047.toInt()) })
        for (slide in RewindSlide.of(review)) save(folder, "rewind-app-${slide.name.lowercase()}", RewindRenderer.slide(context, review, slide, covers))
        val tidal = Rewind(2026, RewindSource.TIDAL, 311, 1_210, 96, 6, artists, songs, IntArray(24), intArrayOf(30, 20, 18, 22, 60, 80, 81), months, 150, 120, 30, 11, RewindPersona.NONE)
        for (slide in RewindSlide.of(tidal)) save(folder, "rewind-saved-${slide.name.lowercase()}", RewindRenderer.slide(context, tidal, slide, covers))
        // TIDAL's own listening history: a month by month of the year, 11 months so far.
        val history = RewindBuilder.fromHistory(2026, (1..11).associateWith { m -> (1..5).map { track.copy(id = "m$m-$it", title = "Month $m song $it", artist = artists[it - 1].name, tags = listOf("LOSSLESS")) } }, null)
        val historyCovers = RewindPictures(covers.artists, covers.songs, history.months.map { cover(0xFF2EC4B6.toInt() + it.month * 40, 0xFF011627.toInt()) })
        for (slide in RewindSlide.of(history)) save(folder, "rewind-history-${slide.name.lowercase()}", RewindRenderer.slide(context, history, slide, historyCovers))
        assertTrue(RewindBuilder.longestStreak(emptyList()) == 0)
        assertTrue((folder.listFiles()?.size ?: 0) >= StoryLayout.entries.size + 24)
    }
}
