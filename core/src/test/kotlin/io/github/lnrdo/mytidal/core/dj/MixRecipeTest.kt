package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class MixRecipeTest {
    private val rate = 48_000
    private val beat = 24_000.0 // 120 beats per minute
    private fun grid(confidence: Float = .9f, bpm: Double = 120.0) = BeatAnalysis(bpm, rate * 60 / bpm, 0.0, 0, confidence)
    private fun song(genre: MusicGenre? = MusicGenre.HOUSE, energy: Double = 7.0, cues: List<CueMark> = emptyList(), key: String = "8A", bpm: Double = 120.0) = TrackSummary(grid(bpm = bpm), key, energy, 0.0, cues, genre = genre)
    private fun context(a: TrackSummary, b: TrackSummary, voicesOut: VocalMap? = null, voicesIn: VocalMap? = null, stemsOut: Boolean = false, stemsIn: Boolean = false, enterAt: Double? = null, exitAt: Double? = null,
        recipes: Boolean = true, last: Recipe? = null, sinceSpin: Int = 100, seed: Int = 1, end: Double = 300.0) =
        MixContext(0, 1, MixPlanner.decide(a, b, rate, rate), a, b, rate, rate, rate, 100.0 * rate, end * rate, 0.0, voicesOut?.let { DeckVoices(it, 0.0, rate) }, voicesIn?.let { DeckVoices(it, 0.0, rate) }, stemsOut, stemsIn, enterAt, exitAt, recipes, last, sinceSpin, seed)

    /** All the plans that come out of many pairs of songs. */
    private fun many(): List<MixPlan> = buildList {
        for (seed in 0..40) for (drop in listOf(null, 8, 24, 64)) for (key in listOf("8A", "3B")) for (stems in listOf(false, true)) for (energy in listOf(3.0, 7.0))
            RecipePlanner.plan(context(song(), song(cues = listOfNotNull(drop?.let { CueMark(CueKind.DROP, it * beat) }), key = key, energy = energy), stemsOut = stems, stemsIn = stems, seed = seed))?.let(::add)
    }

    @Test fun everyRecipeStartsAndEndsOnABar() {
        val plans = many()
        assertEquals(setOf(Recipe.BASS_SWAP, Recipe.FILTER_OUT, Recipe.LOWPASS_IN, Recipe.LOOP_INTRO, Recipe.TENSION, Recipe.STEMS), plans.map { it.recipe }.toSet())
        for (p in plans) {
            assertEquals("${p.recipe}", 0.0, (p.startOutgoing / beat).mod(4.0), 1e-6)
            assertEquals(0.0, (p.startOutgoing / beat + p.blendBeats).mod(32.0), 1e-6)
            for (s in p.steps) if (s.move == MixMove.HIGHPASS || s.move == MixMove.LOWPASS) { assertEquals(0.0, s.from.mod(4.0), 0.0); assertEquals(0.0, s.to.mod(4.0), 0.0) }
            // The song that comes in is whole at the end: no filter, no loop, no stem held back.
            val script = MixScript(p); val g = DoubleArray(6)
            script.gains(1.0, g)
            assertEquals(1.0, script.lowpassOpen(1.0), 0.0); assertNull(script.loop(true, p.beats.toDouble())); assertNull(script.loop(false, p.beats.toDouble()))
            for (stem in 0..3) assertEquals(1.0, script.stem(true, stem, p.beats.toDouble()), 1e-9)
            for (i in 0..2) { assertEquals(0.0, g[i], 1e-9); assertEquals(1.0, g[i + 3], 1e-9) }
        }
    }

    @Test fun theDropFallsOnTheSwap() {
        for (p in many().filter { it.dropEntry }) {
            val script = MixScript(p)
            val heard = p.startIncoming / beat + script.songBeat(true, p.blendBeats.toDouble())
            assertTrue("${p.recipe} $heard", listOf(8.0, 24.0, 64.0).any { abs(it - heard) < 1e-6 })
        }
    }

    @Test fun withoutRecipesItIsTheMixOfBefore() {
        val a = song(cues = listOf(CueMark(CueKind.OUTRO, 340 * beat))); val b = song(cues = listOf(CueMark(CueKind.DROP, 64 * beat)))
        val c = context(a, b, recipes = false)
        val old = MixScheduler.schedule(0, 1, c.decision, a, b, rate, rate, rate, c.posOutgoing, c.endOutgoing, 0.0)!!
        val now = RecipePlanner.plan(c)!!
        assertEquals(old.startOutgoing, now.startOutgoing, 0.0); assertEquals(old.startIncoming, now.startIncoming, 0.0); assertEquals(old.lengthOut, now.lengthOut)
        // And its script moves the filters as they moved.
        val script = MixScript(old); val g = DoubleArray(6); val h = DoubleArray(6)
        for (i in 0..100) { val u = i / 100.0
            assertEquals(MixCurves.highpassHz(u, old.swap), script.highpassHz(u), .01); assertEquals(MixCurves.lowpassHz(u, old.swap), script.lowpassHz(u), .01)
            script.gains(u, g); MixCurves.gains(u, old.swap, h, .25 / old.beats); assertTrue(g.contentEquals(h)) }
    }

    private fun lines(vararg seconds: Int) = VocalMap.of(seconds.map { LyricLine(it * 1000L, "these are words that are sung") })!!

    @Test fun voicesAreKeptApart() {
        // The song that leaves sings up to 140 s; the other from its 9th second.
        val a = song(MusicGenre.POP); val b = song(MusicGenre.POP)
        val out = lines(*(90..140 step 4).toList().toIntArray()); val inn = lines(*(9..200 step 4).toList().toIntArray())
        for (seed in 0..20) {
            val with = context(a, b, out, inn, seed = seed); val without = context(a, b, seed = seed)
            val better = RecipePlanner.clash(RecipePlanner.plan(with)!!, with); val worse = RecipePlanner.clash(RecipePlanner.plan(without)!!, with)
            assertTrue("$seed: $better $worse", better <= worse && better < 2.0)
        }
    }

    @Test fun stemsTakeTheVoiceAwayWhenBothSing() {
        val all = lines(*(1..290 step 4).toList().toIntArray())
        val a = song(MusicGenre.POP); val b = song(MusicGenre.POP)
        val c = context(a, b, all, all, stemsOut = true, stemsIn = true); val plan = RecipePlanner.plan(c)!!
        assertEquals(Recipe.STEMS, plan.recipe)
        assertTrue(RecipePlanner.clash(plan, c) < RecipePlanner.clash(plan.copy(steps = MixScript.standard(plan.blendBeats, plan.tailBeats)), c))
        // With stems of the next song only, its voice waits for the change.
        val script = MixScript(RecipePlanner.plan(context(a, b, all, all, stemsIn = true))!!)
        assertEquals(0.0, script.stem(true, 0, script.beats * script.swap - 1.5), 0.0)
    }

    @Test fun theCuesOfTheListenerLead() {
        val b = song(cues = listOf(CueMark(CueKind.DROP, 64 * beat)))
        for (seed in 0..20) {
            val p = RecipePlanner.plan(context(song(), b, enterAt = 20 * beat, exitAt = 320 * beat, seed = seed))!!
            assertEquals(20 * beat, p.startIncoming, 0.0)
            assertTrue(p.startOutgoing >= 319 * beat && p.startOutgoing <= 352 * beat)
        }
    }

    @Test fun aSongIsSeldomSpunBack() {
        val a = song(MusicGenre.METAL, 8.0); val b = song(MusicGenre.REGGAETON, 8.0, bpm = 92.0)
        val p = RecipePlanner.plan(context(a, b))!!
        assertEquals(Recipe.BACKSPIN, p.recipe)
        assertEquals(Recipe.ECHO_OUT, RecipePlanner.plan(context(a, b, sinceSpin = 3))!!.recipe)
        assertEquals(Recipe.BLEND, RecipePlanner.plan(context(a, b, recipes = false))!!.recipe)
        val script = MixScript(p)
        assertEquals(1.0, script.rate(1.9), 0.0); assertTrue(script.rate(3.0) < -2)
    }

    @Test fun theEchoTakesTheLastWords() {
        val a = song(MusicGenre.METAL, 4.0); val b = song(MusicGenre.JAZZ, 3.0, bpm = 92.0)
        val voices = lines(284, 288)
        val c = context(a, b, voicesOut = voices)
        val p = RecipePlanner.plan(c)!!
        val echo = p.steps.single { it.move == MixMove.ECHO }
        assertEquals(p.echo!!.sendTo * p.beats, echo.to, 1e-9); assertTrue(echo.from < echo.to)
    }

    private fun ring(seconds: Int, tone: (Double) -> Double) = PcmRing(60 * rate, rate).also { r ->
        val block = FloatArray(rate * 2)
        for (s in 0 until seconds) { for (i in 0 until rate) { val v = tone(s + i / rate.toDouble()).toFloat(); block[2 * i] = v; block[2 * i + 1] = v }; r.write(block, rate) }
    }

    private fun DjMixer.take(seconds: Double): FloatArray { val n = (seconds * rate).toInt(); val out = FloatArray(n * 2); var at = 0; val chunk = FloatArray(960); while (at < n) { val k = minOf(480, n - at); render(chunk, k); chunk.copyInto(out, at * 2, 0, k * 2); at += k }; return out }

    /** The largest step between two samples: a click is a step that the sound itself does not make. */
    private fun step(x: FloatArray) = (1 until x.size / 2).maxOf { abs(x[2 * it] - x[2 * it - 2]) }

    @Test fun theMixerDoesTheStepsWithoutClicks() {
        for (recipe in listOf(Recipe.LOOP_INTRO, Recipe.TENSION, Recipe.BACKSPIN, Recipe.FILTER_OUT)) {
            val b = 16.0; val steps = when (recipe) {
                Recipe.LOOP_INTRO -> MixScript.standard(16, 8) + MixStep(MixMove.LOOP, true, 0.0, b, 8.0)
                Recipe.TENSION -> MixScript.standard(16, 8, false) + listOf(MixStep(MixMove.HIGHPASS, false, 0.0, b), MixStep(MixMove.LOOP, false, 0.0, 8.0, 4.0, 0.0), MixStep(MixMove.LOOP, false, 8.0, 12.0, 2.0, 0.0), MixStep(MixMove.LOOP, false, 12.0, 14.0, 1.0, 0.0), MixStep(MixMove.LOOP, false, 14.0, 16.0, .5, 0.0))
                Recipe.FILTER_OUT -> MixScript.standard(16, 8, false) + MixStep(MixMove.HIGHPASS, false, 0.0, 24.0)
                else -> listOf(MixStep(MixMove.SPIN, false, 14.0, b), MixStep(MixMove.CUT, true, b, b))
            }
            val mixer = DjMixer(rate)
            val one = ring(40) { t -> .3 * sin(2 * PI * 200 * t) }; val two = ring(40) { t -> .3 * sin(2 * PI * 300 * t) }
            mixer.setSource(0) { one }; mixer.setSource(1) { two }; mixer.setPrimary(0)
            mixer.setPlan(MixPlan(0, 1, 2.0 * rate, 4.0 * rate, 12 * rate, 1.0, if (recipe == Recipe.BACKSPIN) MixKind.SOFT else MixKind.BEAT, 16, 8, 16.0 / 24, recipe = recipe, steps = steps))
            val out = mixer.take(15.0)
            assertEquals(1, mixer.finishedSeq); assertEquals(1, mixer.primary)
            assertTrue("$recipe ${step(out.copyOfRange(rate / 2, out.size))}", step(out.copyOfRange(rate / 2, out.size)) < .12)
            // The song that came in plays on from where its steps leave it, to the frame.
            val played = when (recipe) { Recipe.LOOP_INTRO -> 13.0 - 4.0; Recipe.BACKSPIN -> 13.0 - 8.0; else -> 13.0 }
            assertEquals("$recipe", (4.0 + played) * rate, mixer.position1, 70.0)
        }
    }

    @Test fun aLoopOfTheListenerRunsAndIsLetGoWithoutAGap() {
        // The player runs on while the loop plays, and is sent back to what is heard when it is let go.
        val one = ring(20) { t -> .3 * sin(2 * PI * 200 * t) }
        val mixer = DjMixer(rate); mixer.setSource(0) { one }; mixer.setPrimary(0)
        mixer.take(4.0)
        mixer.setLoop(0, 4.0 * rate, 1.0 * rate)
        val loop = mixer.take(5.5)
        assertTrue(step(loop) < .03); assertTrue(mixer.position0 in 4.0 * rate..5.0 * rate + 2)
        val at = mixer.position0
        mixer.endLoop(0, false); mixer.rejoin(0, one.discontinuity, keepTime = true)
        val before = mixer.take(.2)
        one.markDiscontinuity()
        val waiting = mixer.take(.05)
        // The song from the place that was heard at the moment of the release.
        val block = FloatArray(rate * 2)
        for (s in 0 until 3) { for (i in 0 until rate) { val v = (.3 * sin(2 * PI * 200 * (at / rate + s + i / rate.toDouble()))).toFloat(); block[2 * i] = v; block[2 * i + 1] = v }; one.write(block, rate) }
        val after = mixer.take(2.0)
        val all = before + waiting + after
        assertTrue("${step(all)}", step(all) < .03)
        // No hole: every hundredth of a second has sound.
        for (k in 0 until all.size / 960) assertTrue("hole at $k", (k * 960 until (k + 1) * 960).maxOf { abs(all[it]) } > .2f)
        assertEquals(one.discontinuity + 2.25 * rate, mixer.position0, 100.0)
    }

    @Test fun aLongLoopMovesToFreshAudio() {
        val one = ring(20) { t -> .3 * sin(2 * PI * 200 * t) }
        val mixer = DjMixer(rate); mixer.setSource(0) { one }; mixer.setPrimary(0)
        mixer.take(4.0); mixer.setLoop(0, 4.0 * rate, 1.0 * rate); mixer.take(1.5)
        mixer.rejoin(0, one.discontinuity, keepTime = false, keepLoop = true)
        one.markDiscontinuity(); val d = one.discontinuity.toDouble()
        val block = FloatArray(rate * 2)
        for (s in 0 until 3) { for (i in 0 until rate) { val v = (.3 * sin(2 * PI * 200 * (4.0 + s + i / rate.toDouble()))).toFloat(); block[2 * i] = v; block[2 * i + 1] = v }; one.write(block, rate) }
        val out = mixer.take(6.3)
        assertTrue(step(out) < .03); assertTrue("${mixer.position0 - d}", mixer.position0 in d..d + rate + 2)
    }

    @Test fun aRisingSetMayClimbTwoOrSevenKeys() {
        assertEquals(.5, Camelot.compatibility("8A", "10A"), 0.0); assertTrue(Camelot.compatibility("8A", "10A", rising = true) > .8)
        assertTrue(Camelot.compatibility("8A", "3A", rising = true) > .8); assertEquals(.5, Camelot.compatibility("10A", "8A", rising = true), 0.0)
        assertEquals(1.0, Camelot.compatibility("8A", "8A", rising = true), 0.0)
    }

    @Test fun aDoubtfulGenreCountsLess() {
        val a = TrackSummary(grid(), "8A", 7.0, 0.0, genre = MusicGenre.METAL); fun b(sure: Double) = TrackSummary(grid(), "8A", 7.0, 0.0, genre = MusicGenre.JAZZ, genreSure = sure)
        fun match(sure: Double) = MixPlanner.decide(a, b(sure), rate, rate).match
        assertTrue(match(.3) > match(1.0)); assertEquals(MixPlanner.decide(a, TrackSummary(grid(), "8A", 7.0, 0.0), rate, rate).match, match(0.0), 1e-9)
    }

    @Test fun wordsSayWhereItIsSung() {
        val map = VocalMap.of(listOf(LyricLine(10_000, "hello my friend"), LyricLine(12_000, ""), LyricLine(30_000, "♪"), LyricLine(40_000, "again")))!!
        assertTrue(map.singing(10_500.0)); assertFalse(map.singing(20_000.0)); assertFalse(map.singing(31_000.0)); assertTrue(map.singing(40_100.0))
        assertEquals(10_000L, map.firstMs); assertNull(VocalMap.of(listOf(LyricLine(0, ""))))
    }

    @Test fun hotCuesAreSetOnlyWhereTheListenerHasNone() {
        val cues = listOf(Cue(CueKind.INTRO, 0), Cue(CueKind.DROP, 64_000), Cue(CueKind.OUTRO, 180_000))
        val song = SongMap(cues, 220_000, 120.0, voiceMs = 20_500)
        val all = HotCues.suggest(emptyList(), song)
        assertEquals("ABCH", all.map { it.letter }.joinToString("")); assertEquals(listOf(0L, 32_000L, 20_000L, 180_000L), all.map { it.atMs })
        val own = listOf(HotCue(1, 99_000), HotCue(6, 180_200))
        assertEquals(listOf(0, 2), HotCues.suggest(own, song).map { it.slot })
        assertEquals(180_200L, HotCues.exit(own, 200_000, 120_000)!!.atMs); assertNull(HotCues.exit(own, 200_000, 190_000)); assertNull(HotCues.entry(own, 200_000)); assertNotNull(HotCues.entry(own, 400_000))
        assertEquals(Countdown(CueKind.DROP, 8, 0), HotCues.countdown(cues, 48_000, 120.0)); assertEquals(Countdown(CueKind.DROP, 0, 1), HotCues.countdown(cues, 63_600, 120.0))
    }
}
