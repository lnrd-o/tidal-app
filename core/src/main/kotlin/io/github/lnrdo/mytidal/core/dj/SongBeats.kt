package io.github.lnrdo.mytidal.core.dj

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** A place where the listener said "this is the one". Nothing that the app works out ever changes or removes it. */
data class BeatMark(
    val atMs: Long,
    /** When it was set, in milliseconds since 1970. Of two marks for the same place the later one counts. */
    val markedAt: Long,
    /** How the mark was made: it goes up if the button ever means something else. */
    val annotation: Int = ANNOTATION,
) {
    companion object {
        const val ANNOTATION = 1
        const val SOURCE = "MANUAL"
        /** Two marks closer than this speak of the same place, and the later one corrects the earlier. */
        const val SAME_PLACE_MS = 8_000L

        /** Puts [incoming] into [own]. Where both speak of one place, the later one stays. */
        fun merge(own: List<BeatMark>, incoming: List<BeatMark>): List<BeatMark> {
            val out = ArrayList<BeatMark>()
            for (mark in (own + incoming).distinct().sortedByDescending { it.markedAt }) if (out.none { abs(it.atMs - mark.atMs) < SAME_PLACE_MS }) out.add(mark)
            return out.sortedBy { it.atMs }
        }
    }
}

/** The beats near one place of a song, as a straight line: for a song that speeds up or slows down it is the tempo of that place and not of the whole song. */
class LocalGrid(
    val anchorMs: Double, val periodMs: Double,
    /** The place of the beat at [anchorMs] in its bar. */
    val anchorInBar: Int, val perBar: Int,
    /** The mean distance of the real beats from the line. */
    val errorMs: Double, val confidence: Double,
) {
    val bpm: Double get() = 60_000.0 / periodMs
}

/**
 * Every beat of a song: when it falls, its place in the bar, and how sure that place is. The tempo and the grid are read from here, never the other way round.
 * An object never changes once it is made, so that the audio thread, the screens and the analysis can hold it without a lock.
 */
class SongBeats(
    /** The beats in tenths of a millisecond from the start of the song, in order. */
    private val tenths: IntArray,
    private val places: ByteArray,
    /** From 0 to 100. */
    private val sure: ByteArray,
    val perBar: Int,
    /** The beat that opens a phrase of eight bars, or -1. */
    val phraseAt: Int = -1,
    /** Which generation of the analysis made it. A lower one than [VERSION] is worked out again when the song comes near. */
    val version: Int = VERSION,
    val source: String = "AUTO",
    /** Goes up each time the beats or the marks of the song change. */
    val revision: Long = 0,
    /** The listener has said where the one is. */
    val corrected: Boolean = false,
) {
    init { require(tenths.size == places.size && tenths.size == sure.size && perBar in 2..7) }

    val size: Int get() = tenths.size
    fun timeMs(i: Int): Double = tenths[i] / 10.0
    fun inBar(i: Int): Int = places[i].toInt()
    fun confidence(i: Int): Double = sure[i] / 100.0

    private val barNumbers = IntArray(tenths.size).also { b -> var n = -1; for (i in b.indices) { if (places[i].toInt() == 0 || i == 0) n++; b[i] = n } }
    /** The bar that holds beat [i], counted from 0 at the first beat. */
    fun bar(i: Int): Int = barNumbers[i]

    /** How sure the bar is over the whole song: the middle value, which a break without drums does not pull down. */
    val confidence: Double = if (sure.isEmpty()) 0.0 else sure.sortedArray()[sure.size / 2] / 100.0

    val bpm: Double? = if (size < 8) null else (1 until size).map { tenths[it] - tenths[it - 1] }.sorted().let { gaps ->
        // The middle half of the gaps, averaged: finer than one gap, and blind to a missed beat.
        val middle = gaps.subList(gaps.size / 4, gaps.size - gaps.size / 4); 600_000.0 / middle.average()
    }

    /** The last beat at or before [ms], or -1 before the first. */
    fun beatAt(ms: Double): Int {
        val x = (ms * 10).roundToInt(); var low = 0; var high = size
        while (low < high) { val mid = (low + high) ushr 1; if (tenths[mid] <= x) low = mid + 1 else high = mid }
        return low - 1
    }

    fun nearest(ms: Double): Int {
        if (size == 0) return -1
        val i = beatAt(ms).coerceIn(0, size - 1)
        return if (i + 1 < size && timeMs(i + 1) - ms < ms - timeMs(i)) i + 1 else i
    }

    /** The first beat of a bar at or after [ms], or -1. */
    fun nextOne(ms: Double): Int { var i = beatAt(ms - .06) + 1; while (i < size && places[i].toInt() != 0) i++; return if (i < size) i else -1 }

    /** The straight grid through the beats around [ms], [reach] beats each way. Null where the song has too few beats. */
    fun gridAt(ms: Double, reach: Int = 16): LocalGrid? {
        if (size < 8) return null
        val centre = nearest(ms)
        val from = (centre - reach).coerceAtLeast(0); val to = (centre + reach).coerceAtMost(size - 1)
        val n = to - from + 1
        if (n < 8) return null
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0; var c = 0.0
        for (i in from..to) { val x = (i - centre).toDouble(); val y = timeMs(i); sx += x; sy += y; sxx += x * x; sxy += x * y; c += confidence(i) }
        val period = (n * sxy - sx * sy) / (n * sxx - sx * sx)
        if (period <= 0) return null
        val anchor = (sy - period * sx) / n
        var error = 0.0
        for (i in from..to) error += abs(timeMs(i) - anchor - (i - centre) * period)
        return LocalGrid(anchor, period, inBar(centre), perBar, error / n, c / n)
    }

    /** The length of a beat in a song that keeps its tempo all through, as most that are made with a machine do, or null in one that does not. */
    private val steady: Double? by lazy {
        val periods = (16 until size - 16 step 8).mapNotNull { gridAt(timeMs(it))?.periodMs }.sorted()
        if (periods.size < 12) return@lazy null
        val middle = periods[periods.size / 2]
        middle.takeIf { periods.count { abs(it / middle - 1) < STEADY } >= .8 * periods.size }
    }

    /**
     * Where to read the grid for [ms]: there, or, when the beats there run at another tempo than a song that is else steady, at the nearest place where they do not. An
     * intro without drums is misheard like that, and a grid of it would put the next song out of step.
     */
    private fun readAt(ms: Double, reach: Int): Double {
        val beat = steady ?: return ms
        fun off(at: Double) = gridAt(at, reach)?.let { abs(it.periodMs / beat - 1) } ?: 0.0
        if (off(ms) < 2.5 * STEADY) return ms
        val centre = nearest(ms)
        for (d in 4 until size step 4) for (i in intArrayOf(centre + d, centre - d)) if (i in reach until size - reach && off(timeMs(i)) < STEADY) {
            // A little further on, so that none of the beats that were misheard is among those that are read.
            val clear = if (i > centre) i + reach else i - reach
            return timeMs(if (clear in reach until size - reach && off(timeMs(clear)) < STEADY) clear else i)
        }
        return ms
    }

    /** The one nearest to [ms], in milliseconds, or null when no bar begins within [within] of it. */
    fun oneNear(ms: Double, within: Double = Double.MAX_VALUE): Double? {
        val after = nextOne(ms)
        var before = beatAt(ms); while (before >= 0 && places[before].toInt() != 0) before--
        val best = listOf(before, after).filter { it >= 0 }.minByOrNull { abs(timeMs(it) - ms) } ?: return null
        return timeMs(best).takeIf { abs(it - ms) <= within }
    }

    /** The start of the bar that holds [ms], or null before the first bar. A moment just before a one belongs to it. */
    fun oneBefore(ms: Double): Double? { var i = beatAt(ms + 60); while (i >= 0 && places[i].toInt() != 0) i--; return if (i >= 0) timeMs(i) else null }

    /**
     * Where the phrase of [bars] bars begins that the first hit of the song, at [hitMs], opens: a one on the grid of the phrases, and the one nearest to the hit.
     */
    fun phraseNear(hitMs: Double, bars: Int = 4): Double? {
        if (phraseAt < 0) return oneNear(hitMs)
        val one = oneNear(hitMs)?.let(::nearest) ?: return null
        val target = bar(phraseAt) + Math.round((bar(one) - bar(phraseAt)) / bars.toDouble()).toInt() * bars
        val ones = (0 until size).filter { places[it].toInt() == 0 }
        return ones.filter { Math.floorMod(bar(it) - target, bars) == 0 }.minByOrNull { abs(bar(it) - target) }?.let(::timeMs) ?: timeMs(one)
    }

    /**
     * The grid around [ms] as the mixer reads it: in frames of a ring at [rate] in which the song begins at [zeroFrame]. A bar that is not sure gets so low a
     * confidence that the planner makes a soft blend, without the basses on top of each other and without loops.
     */
    fun analysis(ms: Double, zeroFrame: Double, rate: Int, reach: Int = 16): BeatAnalysis? {
        val g = gridAt(readAt(ms, reach), reach) ?: return null
        val sure = g.confidence >= SURE
        return BeatAnalysis(g.bpm, g.periodMs * rate / 1000.0, zeroFrame + g.anchorMs * rate / 1000.0, g.anchorInBar, (if (sure) maxOf(.6, g.confidence) else UNSURE).toFloat(), perBar, sure)
    }

    /** The first beat of the phrase of eight bars that the beats at [ms] belong to, on the straight grid of that place and in the same frames as [analysis]. */
    fun phraseFrame(ms: Double, zeroFrame: Double, rate: Int, reach: Int = 16): Double? {
        val at = readAt(ms, reach)
        val g = gridAt(at, reach) ?: return null
        if (phraseAt < 0) return null
        // On the straight grid the phrase begins on a one, also when the beats in between were not counted right.
        var away = phraseAt - nearest(at)
        val over = Math.floorMod(g.anchorInBar + away, perBar)
        if (at != ms) away += if (over * 2 <= perBar) -over else perBar - over
        return zeroFrame + (g.anchorMs + away * g.periodMs) * rate / 1000.0
    }

    /**
     * The same beats, counted so that each of [marks] falls on a one. A mark moves the count of its own stretch: where two marks do not agree, the song itself has a
     * cut between them, and the count changes at the least sure beat between the two.
     */
    fun withMarks(marks: List<BeatMark>, revision: Long = this.revision): SongBeats {
        if (marks.isEmpty() || size == 0) return if (revision == this.revision) this else SongBeats(tenths, places, sure, perBar, phraseAt, version, source, revision, corrected)
        val at = marks.sortedBy { it.atMs }.map { nearest(it.atMs.toDouble()) }.distinct()
        val shift = at.map { Math.floorMod(-inBar(it), perBar) }
        val placed = ByteArray(size); val certain = ByteArray(size)
        var k = 0; var change = boundary(at, shift, 0)
        for (i in 0 until size) {
            while (k + 1 < at.size && i >= change) { k++; change = boundary(at, shift, k) }
            placed[i] = ((inBar(i) + shift[k]) % perBar).toByte(); certain[i] = 100
        }
        val phrase = if (phraseAt < 0) -1 else (0..perBar).firstNotNullOfOrNull { d -> listOf(phraseAt - d, phraseAt + d).firstOrNull { it in 0 until size && placed[it].toInt() == 0 } } ?: -1
        return SongBeats(tenths, placed, certain, perBar, phrase, version, source, revision, true)
    }

    private fun boundary(at: List<Int>, shift: List<Int>, k: Int): Int {
        if (k + 1 >= at.size) return Int.MAX_VALUE
        if (shift[k] == shift[k + 1]) return at[k + 1]
        val middle = (at[k] + at[k + 1]) / 2
        return ((at[k] + 1)..at[k + 1]).minWith(compareBy({ sure[it].toInt() }, { abs(it - middle) }))
    }

    /** A compact form for the database: about three bytes for each beat. */
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream(size * 4 + 16); val out = DataOutputStream(bytes)
        out.writeByte(FORMAT); out.writeByte(perBar); out.writeInt(size); out.writeInt(phraseAt)
        var last = 0
        for (i in 0 until size) {
            var gap = tenths[i] - last; last = tenths[i]
            while (gap >= 0x80) { out.writeByte((gap and 0x7f) or 0x80); gap = gap ushr 7 }
            out.writeByte(gap); out.writeByte(places[i].toInt() or (sure[i] / 4 shl 3))
        }
        return bytes.toByteArray()
    }

    companion object {
        /** Goes up when the analysis gets better: songs of an older one are heard again when they come near. */
        const val VERSION = 1
        /** A bar that is less sure than this is not built on. */
        const val SURE = .5
        private const val UNSURE = .2
        /** Two stretches of a song whose beats differ by less than this are at the same tempo. */
        private const val STEADY = .004
        private const val FORMAT = 1

        fun of(timesMs: DoubleArray, inBar: IntArray, confidence: DoubleArray, perBar: Int, phraseAt: Int = -1): SongBeats {
            val tenths = IntArray(timesMs.size) { (timesMs[it] * 10).roundToInt().coerceAtLeast(0) }
            for (i in 1 until tenths.size) require(tenths[i] > tenths[i - 1]) { "the beats must be in order" }
            return SongBeats(tenths, ByteArray(inBar.size) { inBar[it].toByte() }, ByteArray(confidence.size) { (confidence[it] * 100).roundToInt().coerceIn(0, 100).toByte() }, perBar, phraseAt)
        }

        /** Reads what [encode] wrote, or null when it cannot be read. */
        fun decode(bytes: ByteArray, version: Int, source: String = "AUTO"): SongBeats? = runCatching {
            val s = DataInputStream(ByteArrayInputStream(bytes))
            require(s.readByte().toInt() == FORMAT)
            val perBar = s.readByte().toInt(); val n = s.readInt(); val phrase = s.readInt()
            require(n in 0..100_000)
            val tenths = IntArray(n); val places = ByteArray(n); val sure = ByteArray(n); var at = 0
            for (i in 0 until n) {
                var gap = 0; var bits = 0
                while (true) { val b = s.readUnsignedByte(); gap = gap or ((b and 0x7f) shl bits); bits += 7; if (b < 0x80) break }
                at += gap; tenths[i] = at
                val packed = s.readUnsignedByte(); places[i] = (packed and 7).toByte(); sure[i] = (packed shr 3 shl 2).toByte()
            }
            SongBeats(tenths, places, sure, perBar, phrase, version, source)
        }.getOrNull()
    }
}
