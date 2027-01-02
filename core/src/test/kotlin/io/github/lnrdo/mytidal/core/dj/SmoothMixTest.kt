package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A mix comes in softly, at one level, with the one on the one, the kick on the kick and one voice at a time. */
class SmoothMixTest {
    private val rate = 44_100

    @Test fun theMiddleAndTheTopKeepTheirLevelAndNothingJumps() {
        for ((blend, tail) in listOf(32 to 16, 32 to 32, 16 to 16, 64 to 16)) {
            val script = MixScript((blend + tail).toDouble(), blend.toDouble() / (blend + tail), MixScript.standard(blend, tail)); val g = DoubleArray(6); val before = DoubleArray(6)
            val steps = (blend + tail) * 16
            for (i in 0..steps) {
                val u = i.toDouble() / steps; script.gains(u, g)
                assertEquals("$blend/$tail middle at $u", 1.0, g[1] * g[1] + g[4] * g[4], 1e-9); assertEquals(1.0, g[2] * g[2] + g[5] * g[5], 1e-9)
                val bass = 10 * log10(g[0] * g[0] + g[3] * g[3]); assertTrue("the bass dips $bass dB", bass > -1.7)
                // In a sixteenth of a beat, about 30 ms, no band of the middle and the top moves by more than a hair.
                if (i > 0) for (k in intArrayOf(1, 2, 4, 5)) assertTrue("$blend/$tail band $k at $u", abs(g[k] - before[k]) < .02)
                g.copyInto(before)
            }
            script.gains((blend * .25) / (blend + tail), g); assertTrue("after a quarter of the blend the next song is still far away: ${g[4]}", g[4] < .16)
            // On the one of the change the bass is the new song's alone.
            script.gains(blend.toDouble() / (blend + tail), g); assertEquals(0.0, g[0], 1e-9); assertEquals(1.0, g[3], 1e-9)
            script.gains((blend - 4.0) / (blend + tail), g); assertEquals(1.0, g[0], 1e-9)
        }
    }

    @Test fun aLouderSongComesInAtTheLevelOfTheOther() {
        assertEquals(1.0, Loudness.trim(null, -10.0), 0.0)
        val trim = Loudness.trim(-16.0, -12.0); assertEquals(-3.0, 20 * log10(trim), 1e-6)
        assertEquals("never up so far that it clips", 1.5, 20 * log10(Loudness.trim(-8.0, -20.0)), 1e-6)
        val script = MixScript(48.0, 2 / 3.0, MixScript.standard(32, 16), trim); val g = DoubleArray(6)
        script.gains(2 / 3.0, g); assertEquals(trim, g[3], 1e-9)
        var last = g[3]; for (i in 1..160) { script.gains(2 / 3.0 + i / 480.0, g); assertTrue(g[3] >= last - 1e-12 && g[3] - last < .01); last = g[3] }
        assertEquals("the song ends the mix at its own level", 1.0, last, 1e-9)
    }

    private fun grid(bpm: Double, anchor: Double = 0.0) = BeatAnalysis(bpm, rate * 60 / bpm, anchor, 0, .9f, 4, true)
    private fun song(grid: BeatAnalysis, origin: Double, cues: List<CueMark> = emptyList()) = TrackSummary(grid, "8A", 7.0, origin, cues, genre = MusicGenre.HOUSE)
    private fun context(a: TrackSummary, b: TrackSummary, seed: Int, entry: MixSpot? = null, enterAt: Double? = null, out: VocalMap? = null, inn: VocalMap? = null) =
        MixContext(0, 1, MixPlanner.decide(a, b, rate, rate), a, b, rate, rate, rate, 100.0 * rate, 300.0 * rate, 0.0, seed = seed, entry = entry, enterAt = enterAt, keyLock = true,
            voicesOut = out?.let { DeckVoices(it, 0.0, rate) }, voicesIn = inn?.let { DeckVoices(it, 0.0, rate) })

    @Test fun theOneFallsOnTheOneHoweverTheCueIsSet() {
        val a = grid(124.0, 777.0); val b = grid(126.0, 4_321.0)
        fun place(g: BeatAnalysis, frame: Double) = ((frame - g.anchorSample) / g.periodSamples).let { abs(it - Math.round(it / 4) * 4) * g.periodSamples * 1000 / rate }
        // The cue of the drop is a few milliseconds beside the beat, as a cue that is kept in whole milliseconds is, or half a beat, as one of the listener.
        for (seed in 0..30) for (off in listOf(0.0, 13.0, -17.0, 210.0)) {
            val drop = b.anchorSample + 64 * b.periodSamples + off * rate / 1000
            for (c in listOf(context(song(a, a.anchorSample + 9), song(b, b.anchorSample + 300, listOf(CueMark(CueKind.DROP, drop))), seed, MixSpot(Spot.DROP, drop)), context(song(a, a.anchorSample), song(b, b.anchorSample), seed, enterAt = drop))) {
                val p = RecipePlanner.plan(c)!!
                assertEquals("the song that leaves, ${p.recipe}", 0.0, place(a, p.startOutgoing), .01); assertEquals("the next song, ${p.recipe} $off", 0.0, place(b, p.startIncoming), .01)
            }
        }
    }

    @Test fun oneVoiceLeavesBeforeTheOtherComes() {
        fun lines(seconds: IntProgression) = VocalMap.of(seconds.map { LyricLine(it * 1000L, "these are words that are sung") })!!
        val a = song(grid(120.0), 0.0); val b = song(grid(120.0), 0.0)
        for (seed in 0..20) {
            // The one sings until 180 s, and the other from its 24th second: there is room for a mix without words on each other.
            val c = context(a, b, seed, out = lines(90..176 step 4), inn = lines(24..200 step 4)); val p = RecipePlanner.plan(c)!!
            assertEquals("$seed ${p.recipe}", 0.0, RecipePlanner.clash(p, c), 1e-9); assertTrue("$seed ${p.recipe} ${RecipePlanner.stray(p, c)}", RecipePlanner.stray(p, c) <= 2.0)
            // Both sing all the time: the middle of the one waits for the change, so that it is not both at once.
            val all = context(a, b, seed, out = lines(1..290 step 4), inn = lines(1..290 step 4)); val q = RecipePlanner.plan(all)!!
            assertTrue("$seed ${q.recipe} ${RecipePlanner.clash(q, all)}", RecipePlanner.clash(q, all) < 2.5)
        }
    }

    private fun ring(bpm: Double, late: Double, bass: (Double, Double) -> Double = { _, _ -> 0.0 }): PcmRing = PcmRing(40 * rate, rate).also { r ->
        val beat = 60 / bpm; val x = FloatArray(30 * rate * 2)
        for (i in 0 until 30 * rate) {
            val t = i.toDouble() / rate; val k = (t - late).mod(beat)
            val v = .7 * exp(-k * 25) * sin(2 * PI * (48 * k + 2.5 * (1 - exp(-k * 50)))) + bass(t, t.mod(beat))
            x[2 * i] = v.toFloat(); x[2 * i + 1] = v.toFloat()
        }
        r.write(x, 30 * rate)
    }

    @Test fun theKickIsFoundAlsoWithABassBesideIt() {
        val period = rate * 60 / 124.0
        fun offset(r: PcmRing) = KickAligner.offsetSeconds(r, 0.0, period, 5.0 * rate, 16)
        val clean = offset(ring(124.0, .012))!!
        assertEquals("the same kick 20 ms later", .020, offset(ring(124.0, .032))!! - clean, .0015)
        // A bass that is held, and one that plays between the beats and sounds on into the next kick, as in most house music.
        val held = offset(ring(124.0, .012) { t, _ -> .25 * sin(2 * PI * 55 * t) }); assertNotNull(held); assertEquals(clean, held!!, .006)
        val between = offset(ring(124.0, .012) { t, b -> if (b > .242) .35 * sin(2 * PI * 61 * t) else .35 * exp(-b * 30) * sin(2 * PI * 61 * t) }); assertTrue("$between", between == null || abs(between - clean) < .008)
        // Without a kick there is nothing to lock on, and no answer is better than a wrong one.
        assertNull(offset(PcmRing(40 * rate, rate).also { r -> r.write(FloatArray(30 * rate * 2) { i -> (.3 * sin(2 * PI * 50 * (i / 2) / rate)).toFloat() }, 30 * rate) }))
    }
}
