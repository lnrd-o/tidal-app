package io.github.lnrdo.mytidal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LyricTimingTest {
    @Test fun syllablesAreCountedInSeveralScripts() {
        assertEquals(1, LyricTiming.syllables("night")); assertEquals(3, LyricTiming.syllables("lanterna"))
        assertEquals(2, LyricTiming.syllables("canción")); assertEquals(1, LyricTiming.syllables("mmm")); assertEquals(3, LyricTiming.syllables("さくら"))
        assertTrue(LyricTiming.syllables("حبيبي") >= 2)
    }

    @Test fun theWordsOfALineFollowEachOtherInsideIt() {
        for (text in listOf("Walk with me past the closing shops", "a", "さくら さく", "  dos   espacios ", "حبيبي يا نور العين")) for (room in listOf(300L, 2_000L, 30_000L)) {
            val words = LyricTiming.words(text, 10_000, 10_000 + room)
            assertEquals(10_000, words.first().fromMs)
            assertTrue(words.zipWithNext().all { (a, b) -> a.toMs == b.fromMs && a.end <= b.start })
            assertTrue(words.all { it.toMs >= it.fromMs && it.end > it.start }); assertTrue(words.last().toMs <= 10_000 + room)
        }
        assertTrue(LyricTiming.words("   ", 0, 1_000).isEmpty())
    }

    @Test fun aLongWaitIsNotSung() {
        assertTrue(LyricTiming.words("Hold on", 0, 40_000).last().toMs < 3_000)
        assertTrue(LyricTiming.words("Every window has a different tide", 0, 3_000).last().toMs in 2_500..3_000)
    }

    @Test fun whatIsSungOnlyGrows() {
        val text = "Footsteps keeping time on the stone"
        val words = LyricTiming.words(text, 1_000, 5_000)
        var last = -1f
        for (now in 0L..6_000L step 50) { val sung = LyricTiming.sungCharacters(words, now); assertTrue(sung >= last); last = sung }
        assertEquals(0f, LyricTiming.sungCharacters(words, 0), 0f); assertEquals(text.length.toFloat(), LyricTiming.sungCharacters(words, 9_000), 0f)
        var before = 0L
        for (i in text.indices) { val at = LyricTiming.characterMs(words, i); assertTrue(at >= before); before = at }
    }

    @Test fun restsAreAddedOnlyWhereNobodySings() {
        val lines = listOf(LyricLine(12_000, "One two three"), LyricLine(15_000, "Four five six"), LyricLine(40_000, "Seven"), LyricLine(42_000, ""), LyricLine(43_000, ""), LyricLine(60_000, "Eight"))
        val rests = LyricTiming.withRests(lines)
        assertEquals(listOf("", "One two three", "Four five six", "", "Seven", "", "Eight"), rests.map { it.text })
        assertTrue(rests.zipWithNext().all { (a, b) -> a.timeMs <= b.timeMs })
        assertEquals(rests, LyricTiming.withRests(rests)); assertTrue(LyricTiming.withRests(emptyList()).isEmpty())
    }

    @Test fun thePosterFitsThePageAndKeepsEveryWord() {
        for (count in 1..14) {
            val weights = List(count) { 1f + (it * 7 % 5) }
            val rows = PosterRows.of(weights, .3f, 360f, 420f, 140f)
            assertEquals((0 until count).toList(), rows.flatMap { it.from until it.until })
            assertTrue(rows.sumOf { it.size * 1.02 } <= 420.5)
            for (row in rows) assertTrue(row.size * (weights.subList(row.from, row.until).sum() + .3f * (row.until - row.from - 1)) <= 360.5f)
        }
    }

    @Test fun theBassMeterFollowsTheLowEndOnly() {
        fun tone(hz: Double) = FloatArray(4_096) { (.5 * sin(2 * PI * hz * it / 44_100)).toFloat() }
        val low = BassMeter(); repeat(30) { low.feed(tone(60.0), 44_100, .016f) }
        assertTrue(low.level > .8f)
        repeat(60) { low.feed(tone(6_000.0), 44_100, .016f) }
        assertTrue(low.level < .2f)
        repeat(60) { low.rest(.016f) }
        assertEquals(0f, low.level, 0f)
    }
}
