package io.github.lnrdo.mytidal.core.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The beats of a song as the mixer, the cues and the screens read them. */
class SongGridTest {
    private val rate = 48_000
    private fun song(n: Int = 400, pickup: Int = 1, sure: Double = .9, phrase: Int = pickup, time: (Int) -> Double = { 200 + it * 500.0 }) =
        SongBeats.of(DoubleArray(n, time), IntArray(n) { Math.floorMod(it - pickup, 4) }, DoubleArray(n) { sure }, 4, phrase)

    @Test fun theOneIsTheOneInTheRing() {
        val zero = -96_000.0
        val g = song().analysis(50_000.0, zero, rate)!!
        // The first beat is a pickup, so the bars begin at 700 ms and every two seconds after.
        val one = g.nextDownbeat(zero + 60_000.0 * 48)
        assertEquals(60_700.0, (one - zero) / 48, .05); assertTrue(g.barKnown); assertEquals(120.0, g.bpm, .01)
        assertEquals(700.0, (song().phraseFrame(50_000.0, zero, rate)!! - zero) / 48, .05)
    }

    @Test fun aSongThatSpeedsUpIsMetOnItsBeatWhereverItIs() {
        // From 120 to about 126 beats a minute.
        val times = DoubleArray(500).also { t -> for (i in 1 until t.size) t[i] = t[i - 1] + 500.0 - i * .05 }
        val beats = song(500) { times[it] }
        for (i in listOf(40, 200, 460)) {
            val g = beats.analysis(times[i], 0.0, rate)!!
            val off = ((times[i] * 48 - g.anchorSample) / g.periodSamples).let { Math.abs(it - Math.round(it)) * g.periodSamples / 48 }
            assertTrue("$off ms at beat $i", off < 7); assertEquals(60_000 / (500 - i * .05), g.bpm, .3)
        }
    }

    @Test fun aBarThatIsNotSureMakesASoftMixThatIsNeverGolden() {
        fun summary(sure: Double) = TrackSummary(song(sure = sure).analysis(50_000.0, 0.0, rate), "8A", 7.0, 0.0)
        val good = MixPlanner.decide(summary(.9), summary(.9), rate, rate); assertEquals(MixKind.BEAT, good.kind)
        for (d in listOf(MixPlanner.decide(summary(.3), summary(.9), rate, rate), MixPlanner.decide(summary(.9), summary(.3), rate, rate))) { assertEquals(MixKind.SOFT, d.kind); assertTrue(d.match < MixPlanner.PERFECT_MATCH) }
    }

    @Test fun cuesGoToTheOneThatIsThere() {
        val s = song()
        assertEquals(60_700.0, s.oneNear(61_300.0)!!, .1); assertNull(s.oneNear(61_600.0, 100.0))
        assertEquals(60_700.0, s.oneBefore(62_600.0)!!, .1); assertEquals(62_700.0, s.oneBefore(62_690.0)!!, .1); assertNull(s.oneBefore(300.0))
        // The phrase opens at beat 9. A first hit five bars later is nearest to the start of the next four bars.
        assertEquals(s.timeMs(25), song(phrase = 9).phraseNear(s.timeMs(29))!!, .1)
        val map = SongMap(listOf(Cue(CueKind.INTRO, 0L)), 200_000L, 120.0, beats = s)
        assertEquals(60_700L, map.bar(61_000L)); assertEquals(60_700L, map.barOf(62_500L))
    }

    @Test fun theLiveCountDoesNotFlipForOneBar() {
        val keeper = BarKeeper()
        fun grid(anchor: Double, place: Int, known: Boolean = true) = BeatAnalysis(120.0, 24_000.0, anchor, place, .8f, 4, known)
        fun one(g: BeatAnalysis) = Math.floorMod(Math.round(g.nextDownbeat(0.0) / 24_000.0), 4L)
        val first = keeper.keep(grid(0.0, 0)); assertEquals(0L, one(first))
        // A fill makes the finder call another beat the one: the count stays. Its grid is anchored elsewhere, which changes nothing.
        repeat(BarKeeper.PATIENCE - 1) { assertEquals(0L, one(keeper.keep(grid(6 * 24_000.0, 1)))) }
        assertEquals(0L, one(keeper.keep(grid(8 * 24_000.0, 0))))
        // Unsure readings are no evidence, and a count that is found again and again is believed.
        repeat(6) { assertEquals(0L, one(keeper.keep(grid(8 * 24_000.0, 2, known = false)))) }
        val last = (1..BarKeeper.PATIENCE).map { keeper.keep(grid(0.0, 3)) }.last(); assertEquals(1L, one(last)); assertFalse(last === first)
    }

    @Test fun countsTheBarsToTheNextPartOnTheRealBeats() {
        // 120 to the minute for eight bars and then half of that: a count by one tempo would be wrong.
        var t = 0.0; val times = DoubleArray(64) { i -> t.also { t += if (i < 32) 500.0 else 1000.0 } }
        val song = SongBeats.of(times, IntArray(64) { it % 4 }, DoubleArray(64) { .9 }, 4)
        val cues = listOf(Cue(CueKind.CHORUS, times[48].toLong()))
        assertEquals(Countdown(CueKind.CHORUS, 12, 0), HotCues.countdown(cues, 10, song))
        assertEquals(Countdown(CueKind.CHORUS, 12, 0), HotCues.countdown(cues, 1_600, song))
        assertEquals(Countdown(CueKind.CHORUS, 11, 0), HotCues.countdown(cues, 2_010, song))
        assertEquals(Countdown(CueKind.CHORUS, 0, 4), HotCues.countdown(cues, times[44].toLong() + 5, song))
        assertEquals(Countdown(CueKind.CHORUS, 0, 1), HotCues.countdown(cues, times[47].toLong() + 500, song))
        assertEquals(null, HotCues.countdown(cues, times[48].toLong() + 5, song))
    }
}
