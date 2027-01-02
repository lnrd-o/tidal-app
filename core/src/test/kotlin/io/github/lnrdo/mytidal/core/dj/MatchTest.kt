package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The match that the listener sees is the one of the mix that is planned, and gold is only for a mix that deserves it. */
class MatchTest {
    private val rate = 48_000
    private fun grid(bpm: Double, sure: Float = .9f, known: Boolean = true) = BeatAnalysis(bpm, rate * 60 / bpm, 0.0, 0, sure, 4, known)
    private fun song(bpm: Double = 120.0, key: String? = "8A", energy: Double? = 7.0, sure: Float = .9f, genre: MusicGenre? = MusicGenre.HOUSE, cues: List<CueMark> = emptyList(), known: Boolean = true) =
        TrackSummary(grid(bpm, sure, known), key, energy, 0.0, cues, genre = genre)
    private fun lines(from: Int, to: Int) = VocalMap.of((from..to step 4).map { LyricLine(it * 1000L, "these are words that are sung") })!!

    private fun context(a: TrackSummary, b: TrackSummary, out: VocalMap? = null, inn: VocalMap? = null, end: Double = 300.0, lock: Boolean = true, seed: Int = 1) =
        MixContext(0, 1, MixPlanner.decide(a, b, rate, rate, false, if (lock) MixPlanner.MAX_TEMPO_LOCKED else MixPlanner.MAX_TEMPO_CHANGE), a, b, rate, rate, rate, 100.0 * rate, end * rate, 0.0,
            out?.let { DeckVoices(it, 0.0, rate) }, inn?.let { DeckVoices(it, 0.0, rate) }, seed = seed, keyLock = lock)
    private fun judge(c: MixContext) = RecipePlanner.plan(c)?.let { MixJudge.of(it, c) }

    @Test fun aGoodPairIsGolden() {
        for (b in listOf(song(), song(bpm = 123.6), song(bpm = 116.6, key = "9A", energy = 6.0), song(bpm = 122.0, key = "8B"))) for (seed in 1..8) {
            val q = judge(context(song(), b, seed = seed))!!
            assertTrue("${b.beat?.bpm} ${b.camelot}: ${q.match} ${q.lack}", q.gold && q.match >= MixPlanner.PERFECT_MATCH && q.lack == null)
        }
    }

    @Test fun aBadPairIsNeverGolden() {
        val bad = mapOf(
            "a tempo that cannot be met" to song(bpm = 138.0), "keys that clash" to song(key = "2B", energy = 5.0), "a song that is far quieter" to song(energy = 2.0), "a bar that is not sure" to song(sure = .5f),
            "a bar that is not known" to song(known = false), "nothing known but the tempo" to song(key = null, energy = null, genre = null), "everything a little off" to song(bpm = 128.5, key = "10A", energy = 4.5))
        for ((why, b) in bad) for (seed in 1..8) for (lock in listOf(true, false)) judge(context(song(), b, lock = lock, seed = seed))?.let { assertFalse("$why: ${it.match}", it.gold); assertTrue(why, it.lack != null) }
    }

    @Test fun voicesOnTopOfEachOtherAreNotGolden() {
        // Both sing without a pause, so no place is free of it.
        val q = judge(context(song(genre = null), song(genre = null), lines(90, 300), lines(0, 200)))!!
        assertTrue("${q.voices}", q.voices > 1); assertFalse(q.gold); assertEquals(Lack.VOICES, q.lack)
    }

    @Test fun whatIsNotKnownIsLeftOutAndNotGuessed() {
        val whole = MixPlanner.decide(song(), song(), rate, rate); val part = MixPlanner.decide(song(), song(key = null), rate, rate)
        assertEquals(1.0, whole.known, 1e-9); assertEquals(.7, part.known, 1e-9); assertEquals(whole.match, part.match, 1e-9)
        // A song that is known to go well comes before one that is only not known to go badly.
        val out = song(); val candidates = listOf(Candidate(1, song(key = null, energy = null), rate), Candidate(2, song(), rate))
        assertEquals(1, MixPlanner.choose(out, rate, candidates, 1, minMatch = .7)!!.index)
        assertEquals(2, MixPlanner.choose(out, rate, candidates, 1, minMatch = .95)!!.index)
    }

    @Test fun theTempoCountsInFullUpToThreePercent() {
        for (x in listOf(1.0, 1.02, .97, 1.03)) assertEquals(1.0, MixJudge.tempo(x, .08), 1e-9)
        assertEquals(.5, MixJudge.tempo(1.08, .08), 1e-9); assertTrue(MixJudge.tempo(1.05, .08) in .6.. .9); assertTrue(MixJudge.tempo(1.05, .08) > MixJudge.tempo(1.05, .06))
    }

    @Test fun aSongThatIsPlayedFasterWithoutItsPitchIsInAnotherKey() {
        val semitone = Math.pow(2.0, 1 / 12.0)
        // A semitone up from 1A is 8A.
        assertEquals("8A", Camelot.transpose("1A", 1)); assertEquals("1A", Camelot.transpose("8A", -1)); assertEquals("12B", Camelot.transpose("12B", 12))
        assertTrue(MixJudge.key("8A", "1A", false, semitone, false) > .95); assertTrue(MixJudge.key("8A", "8A", false, semitone, false) < .2)
        assertEquals(1.0, MixJudge.key("8A", "8A", false, semitone, true), 0.0)
        assertTrue("between two keys it is out of tune", MixJudge.key("8A", "8A", false, 1.03, false) < .5)
    }

    @Test fun aSongThatIsTooShortRepeatsItsLastBars() {
        var held = 0
        // The outro begins at 128 s, and the song ends before a mix from there would.
        for (end in 138..152) for (seed in 1..6) {
            val a = song(cues = listOf(CueMark(CueKind.OUTRO, 128.0 * rate))); val c = context(a, song(), lines(20, 120), end = end.toDouble(), seed = seed)
            val p = RecipePlanner.plan(c) ?: continue
            if (p.recipe != Recipe.LOOP_OUTRO) continue
            held++
            val loop = p.steps.single { it.move == MixMove.LOOP }; val beat = rate / 2.0
            val from = p.startOutgoing + loop.from * beat; val to = from + loop.loopBeats * beat
            assertTrue("it is needed", p.startOutgoing + p.lengthOut > (end - 1.5) * rate); assertTrue("what repeats is there", to <= end * rate)
            assertEquals("on the one", 0.0, (from / beat).mod(4.0), 1e-6); assertEquals("until the song is gone", p.beats.toDouble(), loop.to, 0.0)
            assertTrue("at most four turns", (loop.to - loop.from) / loop.loopBeats <= 4.0)
            assertFalse("no words in it", (0..40).any { c.voicesOut!!.at(from + (to - from) * it / 40) })
        }
        assertTrue("$held", held > 5)
    }

    @Test fun aLoopNeverCutsWords() {
        // The next song sings from its first second up to its drop: its intro cannot be looped.
        for (seed in 1..30) {
            val b = song(cues = listOf(CueMark(CueKind.DROP, 8.0 * rate)))
            val p = RecipePlanner.plan(context(song(), b, inn = lines(1, 60), seed = seed))!!
            assertTrue("${p.recipe}", p.steps.none { it.move == MixMove.LOOP && it.incoming })
        }
    }

    @Test fun aDeadEndIsLeftForLater() {
        val out = song(bpm = 120.0)
        // Both go equally well with this song; the first is alone at its tempo, and the second leads on.
        val end = song(bpm = 116.5, key = "9A", energy = 7.0); val on = song(bpm = 123.5, key = "7A", energy = 7.0)
        val after = listOf(song(bpm = 127.0, key = "7A"), song(bpm = 128.0, key = "6A"))
        val list = listOf(Candidate(1, song(key = "2B", energy = 1.0), rate), Candidate(2, end, rate), Candidate(3, on, rate)) + after.mapIndexed { i, s -> Candidate(4 + i, s, rate) }
        assertEquals(3, MixPlanner.choose(out, rate, list, 1, onward = true)!!.index)
    }
}
