package io.github.lnrdo.mytidal.core.dj.eval

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A count of the beats of a song, as some method gives it. Times in seconds. */
class BeatCount(
    val times: DoubleArray, val inBar: IntArray, val perBar: Int,
    /** For each beat, how sure the method is that its place in the bar is right, from 0 to 1. */
    val confidence: DoubleArray,
    /** The index of a beat that opens a phrase of 8 bars, or -1 when the method does not say. */
    val phraseAt: Int = -1,
    /** The beats at which the count was changed on purpose, with why. */
    val reasons: Map<Int, String> = emptyMap(),
) {
    val downbeats: DoubleArray get() = times.filterIndexed { i, _ -> inBar[i] == 0 }.toDoubleArray()
}

/** One method that counts beats. */
fun interface Counter { fun count(song: SynthSong): BeatCount? }

/** What the meter found in one song. Shares are from 0 to 1. */
class SongScore(
    val id: String, val bucket: String,
    val beatF1: Double, val beatF1Strict: Double, val downbeatF1: Double, val downbeatF1Wide: Double,
    val cmlt: Double, val amlt: Double,
    /** The share of the song that would be right if the bar were moved by half. */
    val halfBar: Double,
    /** How many beats the count is away from the truth in most of the song: 0 is right, 1 means that the second beat is counted as the first. Null when nothing matched. */
    val offset: Int?,
    val meterWrong: Boolean,
    /** The same for the stretch where a mix comes in and the one where it goes out. */
    val entryOffset: Int?, val exitOffset: Int?,
    val jumps: Int, val jumpReasons: List<String>,
    /** The mean distance to the true phrase, in beats, for phrases of 8, 16 and 32 bars. */
    val phraseError: Map<Int, Double?>,
    val phaseMedianMs: Double, val phaseP95Ms: Double,
    /** For each bar: how sure, and whether its first beat was right. */
    val bars: List<Pair<Double, Boolean>>,
    val firstErrorAt: Double?, val ambiguous: Boolean, val steady: Boolean,
) {
    val flipped: Boolean get() = meterWrong || offset != 0
    val confidence: Double get() = if (bars.isEmpty()) 0.0 else bars.map { it.first }.average()
    val windowFlips: Int get() = listOf(entryOffset, exitOffset).count { it != 0 }
}

object Metrics {
    private const val WINDOW_BEATS = 64

    fun f1(found: DoubleArray, truth: DoubleArray, tolerance: Double): Double {
        if (found.isEmpty() || truth.isEmpty()) return 0.0
        var i = 0; var j = 0; var hits = 0
        while (i < found.size && j < truth.size) {
            val d = found[i] - truth[j]
            if (abs(d) <= tolerance) { hits++; i++; j++ } else if (d < 0) i++ else j++
        }
        return 2.0 * hits / (found.size + truth.size)
    }

    /** The share of [truth] covered by pulses that are right together with the one before them, as mir_eval counts continuity (17.5 % in time and in period). */
    fun continuity(found: DoubleArray, truth: DoubleArray): Double {
        if (found.size < 2 || truth.size < 2) return 0.0
        val right = BooleanArray(found.size)
        for (i in found.indices) {
            val j = nearest(truth, found[i])
            val k = max(j, 1)
            val period = truth[k] - truth[k - 1]
            if (abs(found[i] - truth[j]) > .175 * period) continue
            val own = if (i > 0) found[i] - found[i - 1] else found[1] - found[0]
            if (abs(1 - own / period) > .175) continue
            right[i] = i == 0 || j == 0 || abs(found[i - 1] - truth[max(0, j - 1)]) <= .175 * period
        }
        return right.count { it }.toDouble() / max(found.size, truth.size)
    }

    /** As [continuity], also right when the bars are counted twice as fast or as slow. A shift of half a bar is not forgiven: it has a column of its own. */
    fun continuityAnyLevel(found: DoubleArray, truth: DoubleArray): Double {
        val double = DoubleArray(max(0, truth.size * 2 - 1)) { if (it % 2 == 0) truth[it / 2] else (truth[it / 2] + truth[it / 2 + 1]) / 2 }
        val even = truth.filterIndexed { i, _ -> i % 2 == 0 }.toDoubleArray(); val odd = truth.filterIndexed { i, _ -> i % 2 == 1 }.toDoubleArray()
        return listOf(truth, double, even, odd).maxOf { continuity(found, it) }
    }

    fun nearest(sorted: DoubleArray, x: Double): Int {
        val p = java.util.Arrays.binarySearch(sorted, x)
        if (p >= 0) return p
        val i = -p - 1
        return if (i == 0) 0 else if (i == sorted.size) i - 1 else if (x - sorted[i - 1] <= sorted[i] - x) i - 1 else i
    }

    /** The truth ends with the last beat of the song, so what a method counts in the silence after it is neither right nor wrong. */
    private fun within(c: BeatCount, t: Truth): BeatCount {
        val n = c.times.count { it <= t.beats.last() + .2 }
        return BeatCount(c.times.copyOf(n), c.inBar.copyOf(n), c.perBar, c.confidence.copyOf(n), c.phraseAt, c.reasons)
    }

    fun score(song: SynthSong, all: BeatCount?): SongScore {
        val t = song.truth
        val count = all?.let { within(it, t) }
        if (count == null || count.times.size < 2) return SongScore(song.id, song.bucket, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null, true, null, null, 0, emptyList(),
            mapOf(8 to null, 16 to null, 32 to null), 0.0, 0.0, emptyList(), t.beats.first(), t.ambiguous, t.steady)
        val trueDown = t.beats.filterIndexed { i, _ -> t.inBar[i] == 0 }.toDoubleArray()
        val down = count.downbeats
        // Each true beat with the counted beat on it.
        val offsets = arrayOfNulls<Int>(t.beats.size); val errors = ArrayList<Double>()
        for (i in t.beats.indices) {
            val j = nearest(count.times, t.beats[i])
            val d = abs(count.times[j] - t.beats[i])
            if (d <= .07) { errors.add(d * 1000); offsets[i] = Math.floorMod(t.inBar[i] - count.inBar[j], t.perBar) }
        }
        val meterWrong = count.perBar != t.perBar
        fun common(range: IntRange): Int? = range.mapNotNull { offsets[it] }.takeIf { it.size >= range.count() / 2 }?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key
        // A drum before the first bar belongs to no phrase, so the mix comes in at the first phrase.
        val first = t.phrases.first(); val last = t.beats.size - 1
        val jumps = (1 until count.times.size).filter { count.inBar[it] != (count.inBar[it - 1] + 1) % count.perBar }
        // Right for a whole bar before it is called a first error.
        val wrongAt = (0..last).firstOrNull { i -> i + t.perBar <= last && (i until i + t.perBar).all { offsets[it] != 0 } }
        val half = DoubleArray(max(0, trueDown.size - 1)) { (trueDown[it] + trueDown[it + 1]) / 2 }
        errors.sort()
        val bars = count.times.indices.filter { count.inBar[it] == 0 && count.times[it] >= t.beats.first() - .1 && count.times[it] <= t.beats.last() + .1 }.map { i ->
            val j = nearest(trueDown, count.times[i]); count.confidence[i] to (abs(trueDown[j] - count.times[i]) <= .07)
        }
        return SongScore(song.id, song.bucket, f1(count.times, t.beats, .07), f1(count.times, t.beats, .035), f1(down, trueDown, .07), f1(down, trueDown, .1),
            continuity(down, trueDown), continuityAnyLevel(down, trueDown), continuity(down, half), common(0..last), meterWrong,
            common(first..min(last, first + WINDOW_BEATS - 1)), common(max(0, last - WINDOW_BEATS + 1)..last),
            jumps.size, jumps.map { count.reasons[it] ?: "unexplained" }, listOf(8, 16, 32).associateWith { phraseError(t, count, it) },
            errors.getOrElse(errors.size / 2) { 0.0 }, errors.getOrElse((errors.size * .95).toInt()) { 0.0 }, bars, wrongAt?.let { t.beats[it] }, t.ambiguous, t.steady)
    }

    /** How far, in beats, the nearest boundary of a phrase of [bars] bars lies from the true ones, in the last 64 beats and wherever a phrase opens the drums. */
    private fun phraseError(t: Truth, count: BeatCount, bars: Int): Double? {
        if (count.phraseAt < 0) return null
        val every = bars * count.perBar
        val boundaries = count.times.indices.filter { Math.floorMod(it - count.phraseAt, every) == 0 }.map { count.times[it] }.toDoubleArray()
        if (boundaries.isEmpty()) return null
        val asked = t.phrases.filterIndexed { i, _ -> i % (bars / 8) == 0 }
        val beat = (t.beats.last() - t.beats.first()) / (t.beats.size - 1)
        return asked.map { abs(boundaries[nearest(boundaries, t.beats[it])] - t.beats[it]) / beat }.average()
    }

    /** The mean square distance between how sure a method is and whether it was right, for each bar. */
    fun brier(bars: List<Pair<Double, Boolean>>): Double = if (bars.isEmpty()) 0.0 else bars.map { (c, ok) -> (c - if (ok) 1.0 else 0.0).let { it * it } }.average()

    /** The expected calibration error over five groups of confidence. */
    fun ece(bars: List<Pair<Double, Boolean>>): Double {
        if (bars.isEmpty()) return 0.0
        return bars.groupBy { min(4, (it.first * 5).toInt()) }.values.sumOf { g -> abs(g.map { it.first }.average() - g.count { it.second }.toDouble() / g.size) * g.size } / bars.size
    }
}
