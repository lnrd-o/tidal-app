package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts that the player shows, for songs with words: each begins where it begins and ends where it ends. */
class PartsTest {
    private val bpm = 120.0
    private val bar = 2.0

    private class Part(val name: String, val bars: Int, val level: Double, val bass: Double, val words: String? = null)

    /** What is shown, as "VERSE 8", with the bar at which it begins. The words begin [early] seconds before their bar, as singers do. */
    private fun shown(parts: List<Part>, early: Double = .4, kinds: Boolean = true): List<String> {
        val slices = ArrayList<SliceFeatures>(); val lines = ArrayList<LyricLine>(); var at = 0; val times = HashMap<String, Int>()
        for (p in parts) {
            repeat((p.bars * bar / SectionAccumulator.SLICE_SECONDS).toInt()) { k -> slices.add(SliceFeatures(-50 + 25 * p.bass + (k % 3) * .2, -40 + 20 * p.level + (k % 2) * .2, 1 + 9 * p.level, highDb = -60 + 25 * p.level)) }
            // A chorus has the same words each time; a verse has its own.
            p.words?.let { w -> val n = times.merge(w, 1, Int::plus)!!; for (l in 0 until p.bars / 2) lines.add(LyricLine(((at + l * 2) * bar * 1000 - early * 1000).toLong(), if (w.startsWith("same")) "$w line ${"abcdefghijkl"[l]}" else "$w ${"first second third fourth fifth".split(' ')[n - 1]} words ${"abcdefghijkl"[l]}")) }
            at += p.bars
        }
        val cues = SectionDetector.detect(slices, bpm, 0.0, 4, lines.ifEmpty { null })
        val total = (at * bar * 1000).toLong()
        return SongPhases.build(cues, total).map { "${it.kind} ${Math.round(it.startMs / 1000.0 / bar)}" }.also { println(it) }
    }

    @Test fun aPopSong() {
        val song = listOf(Part("intro", 8, .2, .1), Part("verse", 16, .45, .5, "a story"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 16, .45, .5, "a story"), Part("chorus", 16, .95, .95, "same chorus"),
            Part("bridge", 8, .4, .3, "another thing"), Part("chorus", 16, .95, .95, "same chorus"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "CHORUS 24", "VERSE 40", "CHORUS 56", "BRIDGE 72", "CHORUS 80", "OUTRO 96"), shown(song))
    }

    @Test fun theLinesBeforeTheChorusAreNotTheChorus() {
        // The eight bars before the chorus have the same words each time as well.
        val song = listOf(Part("intro", 8, .2, .1), Part("verse", 16, .45, .5, "a story"), Part("pre", 8, .5, .4, "same lead"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 16, .45, .5, "a story"), Part("pre", 8, .5, .4, "same lead"),
            Part("chorus", 16, .95, .95, "same chorus"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "BUILD 24", "CHORUS 32", "VERSE 48", "BUILD 64", "CHORUS 72", "OUTRO 88"), shown(song))
    }

    @Test fun aVerseWhoseDrumsStepBackStaysAVerse() {
        val song = listOf(Part("intro", 8, .5, .6), Part("verse", 8, .6, .7, "a story"), Part("verse", 8, .25, .1, "a story"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 8, .25, .1, "a story"), Part("verse", 8, .6, .7, "a story"),
            Part("chorus", 16, .95, .95, "same chorus"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "CHORUS 24", "VERSE 40", "CHORUS 56", "OUTRO 72"), shown(song))
    }

    @Test fun aDanceSongThatIsSungOverTheBuild() {
        // The chorus is sung softly, and then the drop comes without words: it is a drop to its end, and no break.
        val song = listOf(Part("intro", 16, .3, .5), Part("verse", 16, .4, .3, "a story"), Part("chorus", 8, .45, .1, "same chorus"), Part("drop", 16, .95, .95), Part("break", 8, .2, .05), Part("verse", 16, .4, .3, "a story"),
            Part("chorus", 8, .45, .1, "same chorus"), Part("drop", 16, .95, .95), Part("outro", 16, .25, .1))
        val found = shown(song)
        assertEquals("INTRO 0", found.first()); assertEquals("OUTRO 104", found.last())
        for (part in listOf("VERSE 16", "CHORUS 32", "DROP 40", "BREAK 56", "VERSE 64", "CHORUS 80", "DROP 88")) assertTrue("$part in $found", part in found)
        assertEquals("$found", 9, found.size)
    }

    @Test fun versesAndABridgeThatComeBackAreNotTheChorus() {
        // The verse is sung twice with the same words and runs on into the chorus, and so does a bridge: all the words of the song are heard more than once.
        val song = listOf(Part("intro", 8, .3, .3), Part("verse", 16, .5, .5, "same story"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 16, .5, .5, "same story"), Part("chorus", 16, .95, .95, "same chorus"),
            Part("break", 12, .3, .1), Part("chorus", 16, .95, .95, "same chorus"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "CHORUS 24", "VERSE 40", "CHORUS 56", "BREAK 72", "BUILD 76", "CHORUS 84", "OUTRO 100"), shown(song))
        // And without a pause anywhere the lines that are sung most are the chorus.
        val dense = listOf(Part("intro", 8, .3, .3), Part("verse", 16, .5, .5, "same story"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 16, .5, .5, "same story"), Part("chorus", 16, .95, .95, "same chorus"),
            Part("chorus", 16, .95, .95, "same chorus"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "CHORUS 24", "VERSE 40", "CHORUS 56", "OUTRO 88"), shown(dense))
    }

    @Test fun aLastChorusWithOtherWordsIsAChorus() {
        val song = listOf(Part("intro", 8, .3, .3), Part("verse", 16, .5, .5, "a story"), Part("chorus", 16, .95, .95, "same chorus"), Part("verse", 16, .5, .5, "a story"), Part("chorus", 16, .95, .95, "same chorus"),
            Part("bridge", 16, .4, .3, "another thing"), Part("chorus", 24, .95, .95, "all the way"), Part("outro", 8, .2, .1))
        assertEquals(listOf("INTRO 0", "VERSE 8", "CHORUS 24", "VERSE 40", "CHORUS 56", "BRIDGE 72", "CHORUS 88", "OUTRO 112"), shown(song))
    }

    @Test fun aPartIsNeverOverBeforeItBegins() {
        val song = listOf(Part("intro", 6, .3, .3), Part("verse", 10, .5, .5, "a story"), Part("fill", 2, .1, 0.0), Part("chorus", 14, .95, .95, "same chorus"), Part("fill", 2, .2, .1), Part("verse", 16, .5, .5, "a story"), Part("chorus", 16, .95, .95, "same chorus"), Part("end", 6, .2, .1))
        val found = shown(song).map { it.substringAfter(' ').toInt() }
        for (i in 1 until found.size) assertTrue("$found", found[i] - found[i - 1] >= 4)
        assertTrue("$found", found.any { abs(it - 18) <= 1 } && found.any { abs(it - 50) <= 1 })
    }
}
