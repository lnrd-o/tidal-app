package io.github.lnrdo.mytidal

import android.graphics.Bitmap
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lnrdo.mytidal.core.RewindSource
import io.github.lnrdo.mytidal.ui.MainViewModel
import io.github.lnrdo.mytidal.ui.RewindRenderer
import io.github.lnrdo.mytidal.ui.RewindSlide
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Opt-in: builds the year in review from the real account (TIDAL's listening history and what the app recorded) and draws every page of it to the files folder of the
 * app (rewind-live), with a summary of what was read.
 *
 *     adb shell am instrument -w -e class io.github.lnrdo.mytidal.RewindLiveTest -e liveAccount true io.github.lnrdo.mytidal.test/androidx.test.runner.AndroidJUnitRunner
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class RewindLiveTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule(order = 0) val account = LiveAccount.rule()
    private lateinit var model: MainViewModel

    @Test fun drawsTheYearInReviewOfTheRealAccount() = runBlocking {
        val folder = File(context.filesDir, "rewind-live").apply { deleteRecursively(); mkdirs() }
        // The model is made on the main thread, as the app makes it, without the screen.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            model = ViewModelProvider(androidx.lifecycle.ViewModelStore(), ViewModelProvider.AndroidViewModelFactory(context.applicationContext as OpenTuneApp))[MainViewModel::class.java]
            model.settings { it.copy(offline = false) }
        }
        val summary = StringBuilder()
        for (source in RewindSource.entries) {
            val review = model.rewind(source, 2026)
            assertNotNull("The $source view could not be built", review)
            review!!
            summary.appendLine("$source: plays=${review.plays} minutes=${review.minutes} days=${review.days} months=${review.months.map { it.month }}")
            summary.appendLine("  artists: " + review.artists.take(5).joinToString { "${it.name} (${it.plays}, ${"%.0f".format(it.score)})" })
            summary.appendLine("  songs: " + review.songs.take(5).joinToString { it.track.artist + " - " + it.track.title })
            summary.appendLine("  quality: max=${review.max} hifi=${review.hifi} lossy=${review.lossy} other=${review.other}")
            val covers = RewindRenderer.pictures(context, review)
            for (slide in RewindSlide.of(review)) FileOutputStream(File(folder, "${source.name.lowercase()}-${slide.name.lowercase()}.png")).use {
                RewindRenderer.slide(context, review, slide, covers).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        File(folder, "summary.txt").writeText(summary.toString())
        assertTrue(folder.listFiles()!!.size > 8)
    }
}
