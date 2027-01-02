package io.github.lnrdo.mytidal.core.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The next song at the tempo of this one: on the beat, at its own pitch, and back to its own tempo without a step. */
class SyncTest {
    private val rate = 48_000

    private fun ring(seconds: Double, at: Int = rate, f: (Double) -> Double): PcmRing {
        val n = (seconds * at).toInt(); val ring = PcmRing(n + 2 * PcmRing.MARGIN, at)
        ring.write(FloatArray(n * 2) { f((it / 2).toDouble() / at).toFloat() }, n)
        return ring
    }

    private fun tone(hz: Double) = { t: Double -> .4 * sin(2 * PI * hz * t) }
    /** A kick at each beat of 120 to the minute. */
    private fun kicks(t: Double): Double { val x = t % .5; return if (x < .1) .8 * sin(2 * PI * (50 * x + 30 * (1 - Math.exp(-x * 40)) / 8)) * Math.exp(-x * 30) + .3 * sin(2 * PI * 2_000 * x) * Math.exp(-x * 900) else 0.0 }

    private fun silence(seconds: Double = 60.0) = ring(seconds) { 0.0 }

    private class Run(val sound: FloatArray, val mixer: DjMixer)

    /** Mixes silence into [b] at [speed], and plays on for [after] seconds. */
    private fun mix(b: PcmRing, speed: Double, lock: Boolean = true, beats: Int = 24, after: Double = 14.0, at: ((DjMixer, Int) -> Unit)? = null): Run {
        val mixer = DjMixer(rate)
        mixer.filters = false
        val a = silence()
        mixer.setSource(0, { a }); mixer.setSource(1, { b }); mixer.setPrimary(0)
        // Cut at once: the song is heard from its first frame, with nothing over it.
        val length = (beats * .5 * rate).toInt()
        mixer.setPlan(MixPlan(0, 1, 4_800.0, 4_800.0, length, speed, MixKind.BEAT, beats * 2 / 3, beats / 3, 2 / 3.0, steps = listOf(MixStep(MixMove.CUT, true, 0.0, 0.0)), keyLock = lock))
        val frames = 4_800 + length + (after * rate).toInt()
        val out = FloatArray(frames * 2); val block = FloatArray(960)
        var done = 0
        while (done + 480 <= frames) { at?.invoke(mixer, done); mixer.render(block, 480); System.arraycopy(block, 0, out, done * 2, 960); done += 480 }
        return Run(out, mixer)
    }

    /** The pitch of a tone from its phase against [hz], over [from] to [to] seconds: the turns gained or lost in each window, without the joins. */
    private fun pitch(x: FloatArray, hz: Double, from: Double, to: Double): Double {
        val cross = ArrayList<Double>()
        for (i in (from * rate).toInt() until (to * rate).toInt()) if (x[i * 2] <= 0 && x[i * 2 + 2] > 0) cross.add(i + x[i * 2].toDouble() / (x[i * 2] - x[i * 2 + 2]))
        val gaps = cross.zipWithNext { p, q -> q - p }.sorted()
        return rate / gaps.subList(gaps.size / 4, gaps.size - gaps.size / 4).average()
    }

    private fun cents(a: Double, b: Double) = 1200 * ln(a / b) / ln(2.0)

    @Test fun aSongKeepsItsPitchAtAnotherTempo() {
        for (speed in listOf(.92, .97, 1.03, 1.08)) for (hz in listOf(55.0, 110.0, 440.0, 1_000.0)) {
            val x = mix(ring(50.0, f = tone(hz)), speed).sound
            assertEquals("$hz Hz at $speed", 0.0, cents(pitch(x, hz, 1.0, 11.0), hz), 5.0)
        }
    }

    @Test fun withoutTheLockItSoundsLikeARecord() {
        val x = mix(ring(50.0, f = tone(440.0)), 1.05, lock = false).sound
        assertEquals(cents(1.05, 1.0), cents(pitch(x, 440.0, 1.0, 11.0), 440.0), 2.0)
    }

    @Test fun aToneHasNoClickAndNoHole() {
        for (speed in listOf(.92, 1.03, 1.08)) for (hz in listOf(110.0, 440.0, 1_000.0)) {
            val x = mix(ring(50.0, f = tone(hz)), speed).sound
            val step = .4 * 2 * PI * hz / rate
            for (i in rate until x.size / 2 - 1) assertTrue("a click at $i, $hz Hz, $speed", abs(x[i * 2 + 2] - x[i * 2]) < step * 1.35 + .002)
            val span = (rate / hz * 4).toInt().coerceAtLeast(rate / 50)
            for (w in rate / span until x.size / 2 / span) {
                var e = 0.0; for (i in w * span until (w + 1) * span) e += x[i * 2] * x[i * 2]
                assertTrue("the level at ${w * span}, $hz Hz, $speed: ${sqrt(e / span)}", sqrt(e / span) in .22.. .34)
            }
        }
    }

    /** Where the kicks are heard, in frames: the moment in which the sound comes up after a silence. */
    private fun onsets(x: FloatArray): List<Int> {
        val out = ArrayList<Int>(); var quiet = rate
        for (i in 0 until x.size / 2) { if (abs(x[i * 2]) > .08) { if (quiet > rate / 20) out.add(i); quiet = 0 } else quiet++ }
        return out
    }

    @Test fun theKicksStayWithinTenMillisecondsOfTheOtherSong() {
        for (speed in listOf(.92, .96, 1.04, 1.08)) {
            val heard = onsets(mix(ring(50.0, f = ::kicks), speed, after = 0.0).sound)
            // The song begins at 0.1 s of itself as the mix does; the kick at 0.5 s is the first whole one.
            val off = heard.take(20).mapIndexed { i, at -> abs(at - 4_800 - (.5 * (i + 1) - .1) / speed * rate) / rate * 1000 }
            assertTrue("$speed: ${off.map { "%.1f".format(it) }}", off.size >= 18 && off.all { it < 11.0 } && off.sorted()[off.size / 2] < 8.0)
        }
    }

    @Test fun theTempoGoesBackSlowlyAndTheClockGoesWithIt() {
        for (lock in listOf(true, false)) {
            val speeds = ArrayList<Double>(); val places = ArrayList<Double>()
            // The sound says which frame of the song it is.
            val b = ring(50.0) { it / 50.0 * .9 }
            val run = mix(b, 1.06, lock, after = 30.0) { m, _ -> speeds.add(m.speed(1)); places.add(m.position(1)) }
            val end = (4_800 + 24 * .5 * rate).toInt() / 480
            assertTrue("held while both are heard", speeds.subList(12, end - 1).all { it == 1.06 })
            assertEquals(1.0, speeds.last(), 0.0); assertEquals(0, run.mixer.settling)
            for (i in end until speeds.size - 1) assertTrue("no step at $i", speeds[i + 1] <= speeds[i] && speeds[i] - speeds[i + 1] < .0002)
            val back = speeds.subList(end, speeds.size).count { it > 1.0 } * .01
            assertTrue("between 16 and 64 beats: $back s", back in 8.0..32.0)
            for (i in end until places.size - 1) {
                // The place that the clock tells is the place that is heard, also as the tempo changes and after it.
                val heard = run.sound[i * 960].toDouble() / .9 * 50.0 * rate
                assertEquals("at block $i", places[i], heard, .012 * rate)
            }
        }
    }

    @Test fun aPhoneThatCannotKeepUpPlaysOnLikeARecordWithoutAClick() {
        for (hz in listOf(110.0, 440.0)) {
            val speeds = ArrayList<Double>(); val places = ArrayList<Double>()
            val x = mix(ring(50.0, f = tone(hz)), 1.05) { m, at -> if (at == 6 * rate) m.keyLock = false; speeds.add(m.speed(1)); places.add(m.position(1)) }.sound
            val step = .4 * 2 * PI * hz * 1.05 / rate
            for (i in rate until x.size / 2 - 1) assertTrue("a click at $i", abs(x[i * 2 + 2] - x[i * 2]) < step * 1.5 + .002)
            val turn = 6 * 100
            assertEquals("the same speed", speeds[turn - 5], speeds[turn + 5], 0.0)
            for (i in turn - 5..turn + 5) assertEquals("the beat does not move", 480 * 1.05, places[i + 1] - places[i], .01)
            assertEquals(cents(1.05, 1.0), cents(pitch(x, hz, 7.0, 11.0), hz), 2.0)
        }
    }

    @Test fun aTempoThatIsMovedFarNeedsThePitchKept() {
        fun plan(speed: Double, lock: Boolean) = MixPlan(0, 1, 0.0, 0.0, rate, speed, MixKind.BEAT, 32, 16, 2 / 3.0, keyLock = lock)
        assertTrue(plan(1.08, true).startsWith(true)); assertFalse("the phone got hot before it began", plan(1.08, true).startsWith(false)); assertFalse(plan(.93, true).startsWith(false))
        assertTrue("within what a record does", plan(1.05, true).startsWith(false)); assertTrue(plan(1.05, false).startsWith(false))
        // And planned again without it, such a pair is blended softly.
        fun song(bpm: Double) = TrackSummary(BeatAnalysis(bpm, rate * 60 / bpm, 0.0, 0, .9f, 4, true), "8A", 7.0, 0.0)
        assertEquals(MixKind.BEAT, MixPlanner.decide(song(120.0), song(129.0), rate, rate, maxTempo = MixPlanner.MAX_TEMPO_LOCKED).kind)
        assertEquals(MixKind.SOFT, MixPlanner.decide(song(120.0), song(129.0), rate, rate).kind)
    }

    @Test fun aMixThatIsStoppedHalfwayAlsoGoesBack() {
        val b = ring(50.0, f = tone(440.0))
        var last = 0.0
        val run = mix(b, 1.06, after = 12.0) { m, at -> if (at == 9 * rate) m.cancel(1); last = m.speed(1) }
        assertEquals(1.0, last, 0.0); assertEquals(1, run.mixer.primary); assertFalse(run.mixer.mixing)
    }

    @Test fun aLoopIsInTimeAndInTuneAtAnotherTempo() {
        // Two beats that repeat for eight, and then the song goes on.
        val mixer = DjMixer(rate); mixer.filters = false
        val a = silence(); val b = ring(50.0, f = ::kicks)
        mixer.setSource(0, { a }); mixer.setSource(1, { b }); mixer.setPrimary(0)
        mixer.setPlan(MixPlan(0, 1, 4_800.0, 24_000.0 - 480, (24 * .5 * rate / 1.05).toInt(), 1.05, MixKind.BEAT, 16, 8, 2 / 3.0,
            steps = listOf(MixStep(MixMove.CUT, true, 0.0, 0.0), MixStep(MixMove.LOOP, true, 0.0, 8.0, 2.0)), keyLock = true))
        val out = FloatArray(12 * rate * 2); val block = FloatArray(960)
        for (k in 0 until 1_200) { mixer.render(block, 480); System.arraycopy(block, 0, out, k * 960, 960) }
        val beats = onsets(out).take(20).zipWithNext { p, q -> (q - p) / rate.toDouble() * 1.05 }
        assertTrue("$beats", beats.size >= 18 && beats.all { abs(it - .5) < .022 })
    }
}
