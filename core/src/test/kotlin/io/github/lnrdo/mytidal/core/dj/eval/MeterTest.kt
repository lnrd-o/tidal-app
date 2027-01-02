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

/** The count of 1.7.0 against the one of 1.6.0, on the same songs. */
class CandidateTest {
    @Test fun theNewCountIsBetterAndLosesNowhere() {
        val songs = SynthSongs.all()
        fun run(name: String, c: (SynthSong) -> BeatCount?) = MeterResult(name, songs.parallelStream().map { Metrics.score(it, c(it)) }.toList())
        val old = run("baseline_1_6_0") { BaselineCache.count(it) }
        val new = run("candidate_1_7_0") { CandidateCounter.count(it) }
        val curves = run("candidate_noisy_curves") { CurveCounter.count(it) }
        println(MeterReport.write(File("../bench-results/djai"), "candidate-1.7.0", "D'JAI meter: 1.7.0 against 1.6.0", listOf(old, new, curves),
            listOf("Synthetic songs only. Accuracy with real songs: unverified.")))

        // The gate of 1.7.0.
        val o = old.summary(); val n = new.summary()
        assertTrue("the first beats must not get worse", n["downbeat_f1"]!! >= o["downbeat_f1"]!!)
        for (bucket in listOf("pickup", "break")) {
            fun f(r: MeterResult) = r.songs.filter { it.bucket == bucket }.map { it.downbeatF1 }.average()
            assertTrue("$bucket must get better", f(new) > f(old))
        }
        assertTrue("continuity", n["cmlt"]!! >= minOf(.95, o["cmlt"]!! + .10))
        assertEquals("no mix may begin or end on the wrong beat", 0, new.judged.sumOf { it.windowFlips })
        assertEquals("the count never jumps where the song does not", 0, new.judged.filter { it.steady }.sumOf { it.jumps })
        assertTrue("and says why where it does", new.judged.flatMap { it.jumpReasons }.none { it == "unexplained" })
        for (s in new.songs.filter { it.ambiguous }) assertTrue("${s.id} cannot be known, and the count must say so: ${s.confidence}", s.confidence < .45)
        for ((bucket, songs) in new.judged.groupBy { it.bucket }) {
            val before = old.judged.filter { it.bucket == bucket }
            assertTrue("$bucket got worse", songs.map { it.downbeatF1 }.average() >= before.map { it.downbeatF1 }.average() - .02)
        }
        assertEquals("a weak network must not turn a bar either", 0, curves.judged.count { it.flipped })
        assertTrue("the phrases", n["phrase_mae_8"]!! <= o["phrase_mae_8"]!!)
    }

    /** The button "this is the one" is obeyed in every song, and by every later analysis. */
    @Test fun theListenerIsAlwaysRight() {
        for (song in SynthSongs.all()) {
            val answer = NetworkAnswers.of(song)!!; val t = song.truth
            val found = io.github.lnrdo.mytidal.core.dj.BarTracker.track(answer.beat, answer.down)!!.beats
            val bars = t.beats.indices.filter { t.inBar[it] == 0 }
            val marks = listOf(bars[2], bars[bars.size / 2 - 3], bars[bars.size - 3]).map { io.github.lnrdo.mytidal.core.dj.BeatMark((t.beats[it] * 1000).toLong(), 1) }
            val fixed = found.withMarks(marks)
            for (m in marks) assertEquals(song.id, 0, fixed.inBar(fixed.nearest(m.atMs.toDouble())))
        }
    }
}
