package io.github.lnrdo.mytidal.core.dj.eval

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The meter itself must be right before it judges anything. */
class MeterTest {
    private val songs = SynthSongs.all()

    private fun perfect(song: SynthSong, shift: Int = 0) = song.truth.let { t ->
        BeatCount(t.beats, IntArray(t.beats.size) { Math.floorMod(t.inBar[it] - shift, t.perBar) }, t.perBar, DoubleArray(t.beats.size) { 1.0 }, t.phrases.first())
    }

    @Test fun everySongIsMadeTheSameEachTime() {
        assertEquals(songs.size, songs.map { it.id }.toSet().size)
        val song = songs.first()
        assertArrayEquals(song.audio(), SynthSongs.all().first().audio(), 0f)
        for (s in songs) assertTrue(s.id, s.truth.beats.last() > 50)
    }

    @Test fun aPerfectCountScoresFullMarks() {
        for (song in songs.filter { it.truth.steady }) {
            val s = Metrics.score(song, perfect(song))
            for (v in listOf(s.beatF1, s.beatF1Strict, s.downbeatF1, s.cmlt, s.amlt)) assertEquals(song.id, 1.0, v, .03)
            assertEquals(song.id, 0, s.offset); assertEquals(0, s.jumps); assertEquals(0, s.windowFlips); assertEquals(0.0, s.phraseError[8]!!, .01)
            assertEquals(0.0, Metrics.ece(s.bars), 1e-9)
        }
    }

    @Test fun theSecondBeatCountedAsTheFirstIsAFlipOfOne() {
        val song = songs.first { it.bucket == "kick_1_3" }
        for (shift in 1..3) {
            val s = Metrics.score(song, perfect(song, shift))
            assertEquals(shift, s.offset); assertEquals(shift, s.exitOffset); assertTrue(s.flipped)
            assertEquals("the beats are still right", 1.0, s.beatF1, .001); assertEquals("and the bar is not", 0.0, s.downbeatF1, .001); assertEquals(0.0, s.cmlt, .001)
            assertEquals("half a bar has a column of its own", if (shift == 2) 1.0 else 0.0, s.halfBar, .05)
            assertEquals("and is not forgiven as another level", 0.0, s.amlt, .05)
        }
    }

    @Test fun aCountThatJumpsIsSeen() {
        val song = songs.first { it.bucket == "kick_1_3" }; val t = song.truth
        val jumpy = BeatCount(t.beats, IntArray(t.beats.size) { Math.floorMod(t.inBar[it] - if (it > 80) 1 else 0, 4) }, 4, DoubleArray(t.beats.size) { .5 }, reasons = mapOf(81 to "test"))
        val s = Metrics.score(song, jumpy)
        assertEquals(1, s.jumps); assertEquals(listOf("test"), s.jumpReasons)
        assertEquals(0, s.entryOffset); assertEquals(1, s.exitOffset)
        assertEquals(t.beats[81], s.firstErrorAt!!, .01)
    }

    @Test fun aBarCountedTwiceAsFastKeepsItsAnyLevelScore() {
        val song = songs.first { it.bucket == "kick_1_3" }; val t = song.truth
        val twice = DoubleArray(t.beats.size * 2 - 1) { if (it % 2 == 0) t.beats[it / 2] else (t.beats[it / 2] + t.beats[it / 2 + 1]) / 2 }
        val s = Metrics.score(song, BeatCount(twice, IntArray(twice.size) { it % 4 }, 4, DoubleArray(twice.size) { 1.0 }))
        assertEquals(0.0, s.cmlt, .05); assertEquals(1.0, s.amlt, .05)
    }

    @Test fun confidenceIsComparedWithWhatHappened() {
        assertEquals(.4, Metrics.ece(List(10) { .9 to (it < 5) }), 1e-9)
        assertEquals(0.0, Metrics.ece(List(10) { .5 to (it < 5) }), 1e-9)
        assertEquals(.25, Metrics.brier(List(10) { .5 to (it < 5) }), 1e-9)
    }

    /** Writes the first report. The numbers of 1.6.0 are pinned loosely, so that a change of the meter shows. */
    @Test fun theBaselineIsMeasured() {
        val scores = songs.parallelStream().map { Metrics.score(it, BaselineCache.count(it)) }.toList()
        val baseline = MeterResult("baseline_1_6_0", scores)
        println(MeterReport.write(File("../bench-results/djai"), "baseline", "D'JAI meter: 1.6.0", listOf(baseline), listOf("Synthetic songs only. Accuracy with real songs: unverified.")))
        assertNotEquals("the synthetic songs must be hard for the old count", 0.0, baseline.summary()["song_flip_rate"]!!, 0.0)
    }
}
