package io.github.lnrdo.mytidal.core.dj.eval

import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** What is known for certain about a song of the meter: every beat with its place in the bar, and where its phrases of 8 bars begin. Times in seconds. */
class Truth(
    val beats: DoubleArray, val inBar: IntArray, val perBar: Int,
    /** The index of the beat that opens each phrase of 8 bars. */
    val phrases: IntArray,
    /** The tempo does not change and the bar is never cut: a count that jumps here is wrong. */
    val steady: Boolean,
    /** Nothing in the music tells the bar: the right answer is a low confidence, not a guess. */
    val ambiguous: Boolean = false,
)

/** A song that is made by rule, always the same for the same [id]. */
class SynthSong(val id: String, val bucket: String, val truth: Truth, private val render: () -> FloatArray) {
    /** The audio, mono, at [SynthSongs.RATE]. It is made each time it is asked for, so that the whole set does not sit in memory. */
    fun audio(): FloatArray = render()
}

/** The synthetic layer of the meter: the cases in which a count of beats goes wrong, each one in several tempos and with its own small irregularities. */
object SynthSongs {
    const val RATE = 44_100
    /** Goes up when the audio changes, so that recorded answers of the network for other audio are not used. */
    const val VERSION = 1

    /** What sounds on a beat: strengths from 0 to 1, at fractions of the beat. */
    private class Pattern(val kick: List<Pair<Double, Double>>, val snare: List<Pair<Double, Double>>, val hats: Boolean = true)

    private val rock = Pattern(listOf(0.0 to 1.0, 2.0 to .9), listOf(1.0 to 1.0, 3.0 to 1.0))
    private val house = Pattern(listOf(0.0 to 1.0, 1.0 to 1.0, 2.0 to 1.0, 3.0 to 1.0), listOf(1.0 to .8, 3.0 to .8))
    /** House without the clap: every beat has the same drum, and only the harmony says where the bar begins. */
    private val deep = Pattern(listOf(0.0 to 1.0, 1.0 to 1.0, 2.0 to 1.0, 3.0 to 1.0), emptyList())
    private val trap = Pattern(listOf(0.0 to 1.0, 1.5 to .7, 3.5 to .6), listOf(2.0 to 1.0))
    private val dembow = Pattern(listOf(0.0 to 1.0, 1.0 to .9, 2.0 to 1.0, 3.0 to .9), listOf(.75 to .8, 1.5 to .9, 2.75 to .8, 3.5 to .9))
    private val waltz = Pattern(listOf(0.0 to 1.0), listOf(1.0 to .6, 2.0 to .6))
    private val pulse = Pattern(listOf(0.0 to 1.0, 1.0 to 1.0, 2.0 to 1.0, 3.0 to 1.0), emptyList(), hats = false)

    private class Shape(
        val bucket: String, val pattern: Pattern, val bpm: Double, val perBar: Int = 4, val bars: Int = 40,
        /** Beats of drums before the first bar, and whether they are kicks. */
        val pickup: Int = 0, val pickupKicks: Boolean = false,
        /** Bars with no drums, and bars with no sound at all. */
        val quiet: IntRange = IntRange.EMPTY, val silent: IntRange = IntRange.EMPTY,
        /** The change of tempo from the first beat to the last, as a share. */
        val drift: Double = 0.0,
        /** The voice enters this many beats before each phrase, 0 for no voice. */
        val voiceLead: Int = 0, val harmony: Boolean = true,
        /** A bar that has this many beats more, and which one: a real cut in the song. */
        val cutBar: Int = -1, val cutBeats: Int = 0, val ambiguous: Boolean = false,
    )

    fun all(): List<SynthSong> = buildList {
        for ((n, bpm) in listOf(96.0, 118.0, 132.0).withIndex()) {
            fun add(s: Shape, tag: String = "") = add(song("${s.bucket}$tag-${bpm.toInt()}", s, 1_000L * n + s.bucket.hashCode() + tag.hashCode()))
            add(Shape("pickup", rock, bpm, pickup = 1, pickupKicks = true), "1")
            add(Shape("pickup", rock, bpm, pickup = 2, pickupKicks = true), "2")
            add(Shape("kick_1_3", rock, bpm))
            add(Shape("four_on_floor", house, bpm))
            // The file opens in the middle of a bar: the first drum is the second or the fourth beat.
            add(Shape("cut_start", deep, bpm, pickup = 3, pickupKicks = true), "3")
            add(Shape("cut_start", deep, bpm, pickup = 1, pickupKicks = true), "1")
            add(Shape("halftime", trap, bpm + 30))
            add(Shape("dembow", dembow, bpm - 8))
            add(Shape("3_4", waltz, bpm, perBar = 3, bars = 52))
            add(Shape("ambient_intro", house, bpm, quiet = 0..7))
            add(Shape("break", rock, bpm, quiet = 16..19), "16")
            add(Shape("break", house, bpm, quiet = 16..23), "32")
            add(Shape("silence", rock, bpm, silent = 20..21))
            add(Shape("drift", rock, bpm, drift = if (n % 2 == 0) .03 else -.03), "3")
            add(Shape("drift", house, bpm, drift = if (n % 2 == 0) -.05 else .05), "5")
            add(Shape("vocal_intro", rock, bpm, quiet = 0..3, voiceLead = 1 + n % 2))
            add(Shape("edit", rock, bpm, cutBar = 20, cutBeats = 2))
            add(Shape("ambiguous", pulse, bpm, harmony = false, ambiguous = true))
        }
    }

    private fun song(id: String, s: Shape, seed: Long): SynthSong {
        val random = Random(seed)
        val lengths = IntArray(s.bars) { if (it == s.cutBar) s.perBar + s.cutBeats else s.perBar }
        val total = lengths.sum()
        val lead = s.pickup
        val beats = DoubleArray(lead + total); val inBar = IntArray(lead + total); val barOf = IntArray(lead + total)
        var t = .35 + random.nextDouble() * .4
        for (i in beats.indices) {
            beats[i] = t
            t += 60.0 / (s.bpm * (1 + s.drift * i / beats.size))
        }
        for (i in 0 until lead) { inBar[i] = Math.floorMod(i - lead, s.perBar); barOf[i] = -1 }
        var at = lead
        val phrases = ArrayList<Int>()
        for (bar in 0 until s.bars) { if (bar % 8 == 0) phrases.add(at); for (k in 0 until lengths[bar]) { inBar[at] = k % s.perBar; barOf[at] = bar; at++ } }
        val truth = Truth(beats, inBar, s.perBar, phrases.toIntArray(), s.drift == 0.0 && s.cutBar < 0, s.ambiguous)
        return SynthSong(id, s.bucket, truth) { render(s, truth, barOf, seed) }
    }

    private fun render(s: Shape, truth: Truth, barOf: IntArray, seed: Long): FloatArray {
        val random = Random(seed xor 0x5bd1e995)
        val beats = truth.beats
        fun length(i: Int) = if (i + 1 < beats.size) beats[i + 1] - beats[i] else beats[i] - beats[i - 1]
        val out = FloatArray(((beats.last() + 1.5) * RATE).toInt())
        val roots = intArrayOf(45, 41, 48, 43)
        for (i in beats.indices) {
            val bar = barOf[i]; val beat = truth.inBar[i]
            if (bar in s.silent) continue
            val drums = bar !in s.quiet
            // Players are never exact: a few milliseconds and a little strength either way.
            fun place(fraction: Double) = beats[i] + fraction * length(i) + random.nextGaussian() * .0025
            fun vary(strength: Double) = (strength * (1 + random.nextGaussian() * .08)).coerceIn(.05, 1.2)
            if (bar < 0) { if (s.pickupKicks) kick(out, place(0.0), vary(1.0)) else snare(out, place(0.0), vary(1.0), random) }
            else if (drums) {
                for ((where, strength) in s.pattern.kick) if (where.toInt() == beat) kick(out, place(where - beat), vary(strength))
                for ((where, strength) in s.pattern.snare) if (where.toInt() == beat) snare(out, place(where - beat), vary(strength), random)
                if (s.pattern.hats) { hat(out, place(0.0), vary(.12), random); hat(out, place(.5), vary(.18), random) }
            }
            if (bar >= 0 && s.harmony) {
                // A chord and a bass note for each bar, as in most songs: the harmony changes on the first beat.
                val root = roots[bar % 4]
                if (beat == 0) { val held = (0 until s.perBar).sumOf { length(min(i + it, beats.size - 1)) }; for (note in intArrayOf(12, 16, 19)) tone(out, place(0.0), held, root + note, .035, 4) }
                if (drums) tone(out, place(0.0), length(i) * .8, root, if (beat == 0) .16 else .1, 3)
            }
            // The voice starts before the phrase does, as singers do, and holds its notes over the beat.
            if (s.voiceLead > 0 && truth.phrases.any { i in (it - s.voiceLead)..(it + 24) }) tone(out, place(random.nextInt(2) * .5), length(i) * .9, 64 + random.nextInt(5) * 2, .09, 6, vibrato = .006)
        }
        for (k in out.indices) out[k] = (out[k] * .8f + random.nextGaussian().toFloat() * .0006f).coerceIn(-1f, 1f)
        return out
    }

    private fun kick(out: FloatArray, at: Double, strength: Double) {
        val start = (at * RATE).toInt(); var phase = 0.0
        for (i in 0 until (.16 * RATE).toInt()) {
            val t = i / RATE.toDouble()
            phase += 2 * PI * (48 + 110 * exp(-t / .018)) / RATE
            if (start + i in out.indices) out[start + i] += (strength * .75 * exp(-t / .05) * sin(phase)).toFloat()
        }
    }

    private fun snare(out: FloatArray, at: Double, strength: Double, random: Random) {
        val start = (at * RATE).toInt(); var last = 0.0
        for (i in 0 until (.16 * RATE).toInt()) {
            val t = i / RATE.toDouble(); val white = random.nextGaussian() * .35
            val bright = white - last * .7; last = white
            if (start + i in out.indices) out[start + i] += (strength * .5 * (bright * exp(-t / .045) + .5 * sin(2 * PI * 190 * t) * exp(-t / .03))).toFloat()
        }
    }

    private fun hat(out: FloatArray, at: Double, strength: Double, random: Random) {
        val start = (at * RATE).toInt(); var last = 0.0
        for (i in 0 until (.04 * RATE).toInt()) {
            val white = random.nextGaussian() * .4; val bright = white - last; last = white
            if (start + i in out.indices) out[start + i] += (strength * bright * exp(-i / (.01 * RATE))).toFloat()
        }
    }

    private fun tone(out: FloatArray, at: Double, seconds: Double, midi: Int, level: Double, partials: Int, vibrato: Double = 0.0) {
        val start = (at * RATE).toInt(); val n = (seconds * RATE).toInt(); val hz = 440.0 * 2.0.pow((midi - 69) / 12.0); var phase = 0.0
        for (i in 0 until n) {
            val t = i / RATE.toDouble()
            phase += 2 * PI * hz * (1 + vibrato * sin(2 * PI * 5.5 * t)) / RATE
            val envelope = min(1.0, t / .012) * min(1.0, (n - i) / (.03 * RATE))
            var v = 0.0
            for (p in 1..partials) v += sin(phase * p) / (p * p.toDouble().pow(.3))
            if (start + i in out.indices) out[start + i] += (level * envelope * v).toFloat()
        }
    }
}
