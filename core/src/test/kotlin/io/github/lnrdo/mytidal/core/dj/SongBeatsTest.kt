package io.github.lnrdo.mytidal.core.dj

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongBeatsTest {
    /** [shift] says how many beats the count is late: 1 counts the second beat as the first. */
    private fun beats(n: Int = 400, bpm: Double = 120.0, shift: Int = 0, sure: Double = .6, start: Double = 300.0) =
        SongBeats.of(DoubleArray(n) { start + it * 60_000.0 / bpm }, IntArray(n) { Math.floorMod(it - shift, 4) }, DoubleArray(n) { sure }, 4, shift)

    private class Rows : BeatRows {
        val beats = HashMap<String, Triple<ByteArray, Int, Long>>(); val marks = HashMap<String, List<BeatMark>>()
        override fun beats(song: String) = beats[song]?.let { SongBeats.decode(it.first, it.second) }
        override fun saveBeats(song: String, beats: SongBeats, usedAt: Long) { this.beats[song] = Triple(beats.encode(), beats.version, usedAt) }
        override fun touchBeats(song: String, usedAt: Long) { beats[song]?.let { beats[song] = it.copy(third = usedAt) } }
        override fun pruneBeats(maxSongs: Int, maxBytes: Long, keep: Set<String>): Int { val out = beats.keys.filter { it !in keep }.sortedByDescending { beats[it]!!.third }.drop(maxSongs); out.forEach(beats::remove); return out.size }
        override fun marks(song: String) = marks[song].orEmpty()
        override fun setMarks(song: String, marks: List<BeatMark>) { this.marks[song] = marks }
    }

    @Test fun anIntroThatWasMisheardIsReadOnTheGridOfTheRestOfTheSong() {
        // A song at 124 whose first 40 beats, without drums, were heard at 128.3 and a beat too many.
        val beat = 60_000 / 124.0; val start = 1_000.0 + 39 * beat
        val times = DoubleArray(400) { if (it < 40) start - (40 - it) * 60_000 / 128.3 else start + (it - 40) * beat }
        val b = SongBeats.of(times, IntArray(400) { it % 4 }, DoubleArray(400) { .8 }, 4, 0)
        val g = b.analysis(5_000.0, 0.0, 48_000)!!
        assertEquals(124.0, g.bpm, .1)
        val off = Math.floorMod(Math.round((g.anchorSample / 48 - start) / beat * 1000), 1000L); assertTrue("its beats are those of the song: $off", off < 15 || off > 985)
        val phrase = b.phraseFrame(5_000.0, 0.0, 48_000)!! / 48
        assertEquals("the phrase begins on a one", 0.0, ((phrase - start) / (4 * beat)).let { it - Math.round(it) }, .02)
        // A song that really changes its tempo half way is read as it is, on both sides.
        val two = DoubleArray(400) { if (it < 200) it * 500.0 else 100_000 + (it - 200) * 480.0 }; val c = SongBeats.of(two, IntArray(400) { it % 4 }, DoubleArray(400) { .8 }, 4, 0)
        assertEquals(120.0, c.analysis(30_000.0, 0.0, 48_000)!!.bpm, .1); assertEquals(125.0, c.analysis(170_000.0, 0.0, 48_000)!!.bpm, .1)
    }

    @Test fun theBeatsComeBackFromTheirCompactForm() {
        val b = beats(2_000, 127.3); val bytes = b.encode(); val again = SongBeats.decode(bytes, 1)!!
        assertEquals(b.size, again.size); assertEquals(b.phraseAt, again.phraseAt)
        for (i in 0 until b.size) { assertEquals(b.timeMs(i), again.timeMs(i), 0.0); assertEquals(b.inBar(i), again.inBar(i)); assertEquals(b.confidence(i), again.confidence(i), .04) }
        assertTrue("${bytes.size} bytes", bytes.size < 4 * b.size)
        assertEquals(127.3, again.bpm!!, .01)
        assertNull(SongBeats.decode(byteArrayOf(9, 9, 9), 1))
    }

    @Test fun beatsAndBarsAreFoundByTime() {
        val b = beats()
        assertEquals(-1, b.beatAt(100.0)); assertEquals(0, b.beatAt(300.0)); assertEquals(0, b.beatAt(799.0)); assertEquals(1, b.beatAt(800.0))
        assertEquals(4, b.nextOne(301.0)); assertEquals(0, b.nextOne(300.0)); assertEquals(-1, b.nextOne(1e9)); assertEquals(1, b.bar(7))
        val grid = b.gridAt(50_000.0)!!
        assertEquals(500.0, grid.periodMs, .01); assertEquals(50_300.0, grid.anchorMs + 500 * Math.round((50_300 - grid.anchorMs) / 500), .05)
    }

    @Test fun theGridOfAPlaceFollowsASongThatSlowsDown() {
        var t = 300.0
        val times = DoubleArray(400) { i -> t.also { t += 500 * (1 + .05 * i / 400) } }
        val b = SongBeats.of(times, IntArray(400) { it % 4 }, DoubleArray(400) { .8 }, 4)
        assertEquals(500.0 * (1 + .05 * 20 / 400), b.gridAt(times[20])!!.periodMs, .2)
        assertEquals(500.0 * (1 + .05 * 380 / 400), b.gridAt(times[380])!!.periodMs, .2)
        assertTrue(b.gridAt(times[200])!!.errorMs < 3)
    }

    @Test fun theMarkOfTheListenerMovesTheOne() {
        for (shift in 1..3) {
            val fixed = beats(shift = shift).withMarks(listOf(BeatMark(300 + 40 * 500, 1)))
            for (i in 0 until fixed.size) assertEquals(i % 4, fixed.inBar(i))
            assertTrue(fixed.corrected); assertEquals(1.0, fixed.confidence, 0.0); assertEquals(0, fixed.phraseAt % 4)
        }
    }

    @Test fun marksThatDisagreeShowACutInTheSong() {
        val n = 400
        // The song really has two beats more at beat 200, and the analysis did not see it. It was least sure there.
        val b = SongBeats.of(DoubleArray(n) { 300 + it * 500.0 }, IntArray(n) { it % 4 }, DoubleArray(n) { if (it == 200) .2 else .7 }, 4)
        val fixed = b.withMarks(listOf(BeatMark(300 + 20 * 500, 1), BeatMark(300 + 302 * 500, 2)))
        assertEquals(0, fixed.inBar(20)); assertEquals(0, fixed.inBar(302)); assertEquals(0, fixed.inBar(196)); assertEquals(0, fixed.inBar(202)); assertEquals(1, fixed.inBar(203))
    }

    @Test fun aLaterMarkCorrectsAnEarlierOneOfTheSamePlace() {
        val marks = BeatMark.merge(listOf(BeatMark(10_000, 5), BeatMark(90_000, 5)), listOf(BeatMark(11_500, 9), BeatMark(91_000, 2)))
        assertEquals(listOf(BeatMark(11_500, 9), BeatMark(90_000, 5)), marks)
    }

    @Test fun aMarkSetWhileTheSongIsAnalysedWins() = runBlocking {
        val rows = Rows(); val library = BeatLibrary(rows, Dispatchers.Default)
        library.record("a", beats(shift = 1), library.begin())
        val ticket = library.begin()
        library.mark("a", 300 + 40 * 500 + 120.0)
        assertEquals(0, library.peek("a")!!.inBar(40))
        // The analysis ends later, with the same mistake and a new version of its own.
        val after = library.record("a", beats(shift = 1), ticket)!!
        assertEquals(0, after.inBar(40)); assertTrue(after.corrected)
        assertEquals("what the analysis found is kept as it was, to measure it", 3, rows.beats("a")!!.inBar(40))
        assertEquals(1, rows.marks["a"]!!.size)
    }

    @Test fun anAnalysisThatBeganEarlierDoesNotReplaceALaterOne() = runBlocking {
        val library = BeatLibrary(Rows(), Dispatchers.Default)
        val first = library.begin(); val second = library.begin()
        assertNotNull(library.record("a", beats(bpm = 128.0), second)); assertNull(library.record("a", beats(bpm = 90.0), first))
        assertEquals(128.0, library.peek("a")!!.bpm!!, .1)
    }

    @Test fun manyMarksAndAnalysesAtOnceLoseNothing() = runBlocking {
        val rows = Rows(); val library = BeatLibrary(rows, Dispatchers.Default)
        library.record("a", beats(shift = 2), library.begin())
        (0 until 120).map { k -> async(Dispatchers.Default) { if (k % 12 == 0) library.mark("a", 300 + (k / 12 * 36 + 4) * 500.0) else library.record("a", beats(shift = k % 4), library.begin()); val seen = library.peek("a")!!; assertEquals(400, seen.size) } }.awaitAll()
        assertEquals(10, rows.marks["a"]!!.size)
        val last = library.peek("a")!!
        for (m in rows.marks["a"]!!) assertEquals(0, last.inBar(last.nearest(m.atMs.toDouble())))
        assertTrue(last.revision > 100)
    }

    @Test fun aMarkWithoutBeatsWaitsForThem() = runBlocking {
        val library = BeatLibrary(Rows(), Dispatchers.Default)
        assertNull(library.mark("a", 300 + 41 * 500 + 90.0))
        assertEquals(0, library.record("a", beats(), library.begin())!!.inBar(41))
        assertFalse(library.clearMarks("a")!!.corrected)
    }

    @Test fun cleaningKeepsTheMarksAndTheSongsInUse() = runBlocking {
        var clock = 0L; val rows = Rows(); val library = BeatLibrary(rows, Dispatchers.Default) { ++clock }
        for (k in 0 until 50) { library.record("s$k", beats(64), library.begin()); library.mark("s$k", 2_300.0) }
        assertEquals(39, library.prune(setOf("s0"), maxSongs = 10))
        assertNotNull(library.get("s0")); assertNotNull(library.get("s49")); assertNull(library.get("s10")); assertEquals(50, rows.marks.size)
        // Found again later, the song takes its mark back.
        assertTrue(library.record("s10", beats(64, shift = 1), library.begin())!!.corrected)
    }
}
