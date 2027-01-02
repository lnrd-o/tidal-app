package io.github.lnrdo.mytidal

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import io.github.lnrdo.mytidal.core.dj.BeatMark
import io.github.lnrdo.mytidal.core.dj.HotCue
import io.github.lnrdo.mytidal.core.dj.SongBeats
import io.github.lnrdo.mytidal.data.LibraryStore
import io.github.lnrdo.mytidal.playback.Decoders
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.FastAnalysisSink
import io.github.lnrdo.mytidal.playback.dj.KeptReadings
import io.github.lnrdo.mytidal.playback.dj.TapWriter
import io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A decoder that gives noise in place of floating point samples, and what the app does about it. */
@RunWith(RobolectricTestRunner::class)
class ReadingsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun theDecoderOfTheMakerGoesLast() {
        fun order(vararg names: String) = Decoders.trusted(names.toList()) { it }
        assertEquals(listOf("c2.android.flac.decoder", "c2.android.inproc.flac.decoder", "c2.sec.flac.decoder"), order("c2.sec.flac.decoder", "c2.android.flac.decoder", "c2.android.inproc.flac.decoder"))
        assertEquals("the only one there is stays", listOf("c2.sec.ape.decoder"), order("c2.sec.ape.decoder"))
        assertEquals("other phones change nothing", listOf("c2.qti.a", "c2.android.a"), order("c2.qti.a", "c2.android.a"))
    }

    @Test fun anAnalysisNeverAsksForFloatingPoint() {
        val sink = FastAnalysisSink(DjMix.SCOUT_SLOT)
        fun support(encoding: Int) = sink.getFormatSupport(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(encoding).setChannelCount(2).setSampleRate(44_100).build())
        assertEquals(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, support(C.ENCODING_PCM_16BIT))
        assertEquals("the player asks the decoder for it only when it is taken directly", AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING, support(C.ENCODING_PCM_FLOAT))
    }

    @Test fun samplesThatAreNoSoundAreSilence() {
        val writer = TapWriter(DjMix.SCOUT_SLOT); DjMix.streams[DjMix.SCOUT_SLOT].clear()
        assertTrue(writer.configure(C.ENCODING_PCM_FLOAT, 2, 44_100))
        val samples = floatArrayOf(.5f, Float.NaN, Float.POSITIVE_INFINITY, -.25f, 1e30f, -1f)
        val bytes = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN); samples.forEach(bytes::putFloat); bytes.flip()
        assertEquals(3, writer.write(bytes))
        val ring = DjMix.streams[DjMix.SCOUT_SLOT].ring!!
        assertEquals(listOf(.5f, 0f, 0f, -.25f, 0f, -1f), (0L..2L).flatMap { listOf(ring.left(it), ring.right(it)) })
        DjMix.streams[DjMix.SCOUT_SLOT].clear()
    }

    @Test fun wrongReadingsGoOnceAndWhatTheListenerSaidStays() {
        val beats = SongBeats.of(DoubleArray(40) { 300 + it * 500.0 }, IntArray(40) { it % 4 }, DoubleArray(40) { .6 }, 4, 0)
        val rhythm = File(context.filesDir, "djai_rhythm_songs.tsv").also { it.writeText("7\t69.0\t-\t4\t10\tCPU\t-\t-\t-\t-\t-\n8\t69.0\t-\t4\t10\tCPU\t-\t-\t-\t-\t128.0") }
        val profiles = File(context.filesDir, "profiles.tsv").also { it.writeText("v2") }
        val labels = File(context.filesDir, "djai_genre_labels.tsv").also { it.writeText("7\tHOUSE\t1") }; val heard = File(context.filesDir, "djai_genre_songs.bin").also { it.writeText("x") }
        LibraryStore(context, "readings.db").use { store ->
            fun fill() { store.saveBeats("7", beats, 1); store.saveCues("7", listOf("DROP" to 30_000L)) }
            fill(); store.setMarks("7", listOf(BeatMark(20_300, 5))); store.saveHotCue("7", HotCue(1, 42_000, "drop"))
            assertTrue(KeptReadings.refresh(context, store, profiles) { true })
            assertNull(store.beats("7")); assertTrue(store.cues("7").isEmpty()); assertFalse(profiles.exists()); assertFalse(heard.exists())
            assertEquals(listOf(BeatMark(20_300, 5)), store.marks("7")); assertEquals(1, store.hotCues("7").size); assertTrue(labels.exists())
            assertNull(RhythmStore.bpmFor("7")); assertEquals(128.0, RhythmStore.bpmFor("8")!!, 1e-9); assertEquals(1, rhythm.readLines().size)
            fill(); assertFalse("only once", KeptReadings.refresh(context, store, profiles) { true }); assertEquals(40, store.beats("7")!!.size)
        }
    }
}
