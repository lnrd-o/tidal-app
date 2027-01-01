package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCuesTest {
    // 120 beats per minute: a bar lasts two seconds.
    private fun cues(vararg c: Pair<CueKind, Int>) = c.map { Cue(it.first, it.second * 1000L) }
    private val pop = cues(CueKind.INTRO to 0, CueKind.VERSE to 16, CueKind.CHORUS to 48, CueKind.VERSE to 80, CueKind.CHORUS to 112, CueKind.BRIDGE to 144, CueKind.CHORUS to 160, CueKind.OUTRO to 192)
    private fun song(cues: List<Cue>, seconds: Int = 230, energy: Double = 7.0, voices: VocalMap? = null) = SongMap(cues, seconds * 1000L, 120.0, voices = voices, energy = energy)
    private fun lines(vararg s: Int) = VocalMap.of(s.map { LyricLine(it * 1000L, "these are words that are sung") })!!

    @Test fun aSongGetsTheCuesOfADj() {
        val marks = AutoCues.of(song(pop, voices = lines(17, 21, 25)))
        assertEquals(mapOf(Spot.INTRO to 0L, Spot.VOICE to 16_000L, Spot.CHORUS to 48_000L, Spot.BREAK to 144_000L, Spot.LAST_CHORUS to 160_000L, Spot.OUTRO to 192_000L), marks.associate { it.spot to it.atMs })
        // A verse after the last chorus: the end of the chorus has a cue of its own.
        assertEquals(176_000L, AutoCues.of(song(pop.dropLast(1) + cues(CueKind.BRIDGE to 176, CueKind.OUTRO to 200))).single { it.spot == Spot.MIX_OUT }.atMs)
        for (mark in marks) assertTrue(mark.spot.ordinal < HotCues.SLOTS)
    }

    @Test fun aSongThatIsLoudToItsEndIsLeftInTimeForALongMix() {
        val loud = song(pop.dropLast(1))
        assertEquals(0L, loud.mixOut!! % 2_000); assertTrue(loud.end - loud.mixOut!! in 40_000L..46_000L)
        assertNull(SongMap(emptyList(), 200_000, null).mixOut)
    }

    @Test fun nothingIsLeftEarlyOrBehind() {
        for (now in listOf(0L, 150_000L, 195_000L)) for (x in AutoCues.exits(song(pop), now)) { assertTrue(x.atMs > now); assertTrue(x.atMs >= 230_000L * 3 / 4) }
        assertTrue(AutoCues.exits(song(pop), 195_000L).isEmpty())
    }

    @Test fun theExitAndTheEntryFitEachOther() {
        // A quiet outro goes under an intro.
        for (seed in 0..30) {
            val calm = AutoCues.pair(song(pop), song(pop, energy = 4.0), 150_000, seed = seed)
            assertEquals(Spot.OUTRO, calm.exits.first().first.spot); assertEquals(Spot.INTRO, calm.entry.spot); assertEquals(0.0, calm.exits.first().second, 0.0)
        }
        // An outro too short for a mix, loud songs: the end of the last chorus goes into the drop.
        val short = cues(CueKind.INTRO to 0, CueKind.CHORUS to 60, CueKind.VERSE to 100, CueKind.CHORUS to 150, CueKind.VERSE to 182, CueKind.OUTRO to 220)
        val dance = cues(CueKind.INTRO to 0, CueKind.BUILD to 24, CueKind.DROP to 32, CueKind.OUTRO to 200)
        for (seed in 0..30) { val hot = AutoCues.pair(song(short), song(dance), 150_000, dance = true, seed = seed); assertEquals(Spot.MIX_OUT, hot.exits.first().first.spot); assertEquals(Spot.DROP, hot.entry.spot) }
        // A drop that is very far into the song is not jumped to.
        assertEquals(Spot.INTRO, AutoCues.pair(song(pop), song(cues(CueKind.INTRO to 0, CueKind.DROP to 120)), 150_000, dance = true).entry.spot)
    }

    @Test fun voicesMoveTheExit() {
        val cues = cues(CueKind.INTRO to 0, CueKind.CHORUS to 150, CueKind.VERSE to 182, CueKind.OUTRO to 200)
        val late = lines(*(202..226 step 4).toList().toIntArray()); val early = lines(*(0..60 step 4).toList().toIntArray())
        val with = AutoCues.pair(song(cues, voices = late), song(pop, energy = 4.0, voices = early), 150_000)
        assertEquals(Spot.MIX_OUT, with.exits.first().first.spot)
    }

    private val rate = 48_000
    @Test fun theMixUsesTheChosenSpots() {
        val beat = 24_000.0
        fun summary(cues: List<CueMark>) = TrackSummary(BeatAnalysis(120.0, beat, 0.0, 0, .9f), "8A", 7.0, 0.0, cues, genre = MusicGenre.POP)
        val a = summary(listOf(CueMark(CueKind.OUTRO, 440 * beat))); val b = summary(emptyList())
        for (seed in 0..30) {
            val c = MixContext(0, 1, MixPlanner.decide(a, b, rate, rate), a, b, rate, rate, rate, 300 * beat, 600 * beat, 0.0, exits = listOf(MixSpot(Spot.MIX_OUT, 352 * beat), MixSpot(Spot.OUTRO, 440 * beat, .8)), entry = MixSpot(Spot.CHORUS, 96 * beat), seed = seed)
            val p = RecipePlanner.plan(c)!!
            assertEquals(Spot.MIX_OUT, p.exit); assertEquals(Spot.CHORUS, p.entry); assertTrue(p.startOutgoing >= 351 * beat && p.startOutgoing < 400 * beat)
            // The chorus comes as the bass changes hands.
            val script = MixScript(p); assertEquals("${p.recipe}", 96.0, p.startIncoming / beat + script.songBeat(true, p.blendBeats.toDouble()), 1e-6)
        }
    }

    @Test fun aSoftBlendLandsOnTheSpotsToo() {
        val beat = 24_000.0
        val a = TrackSummary(BeatAnalysis(120.0, beat, 0.0, 0, .9f), "8A", 4.0, 0.0); val b = TrackSummary(BeatAnalysis(91.0, rate * 60 / 91.0, 0.0, 0, .9f), "3B", 4.0, 0.0)
        val c = MixContext(0, 1, MixPlanner.decide(a, b, rate, rate), a, b, rate, rate, rate, 300 * beat, 600 * beat, 0.0, exits = listOf(MixSpot(Spot.MIX_OUT, 384 * beat)), entry = MixSpot(Spot.CHORUS, 60.0 * rate))
        val p = RecipePlanner.plan(c)!!
        assertEquals(384 * beat, p.startOutgoing + p.lengthOut / 2.0, 2.0); assertEquals(60.0 * rate, p.startIncoming + p.lengthOut / 2.0, 2.0)
    }
}
