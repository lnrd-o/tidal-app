package io.github.lnrdo.mytidal.core.stems

import io.github.lnrdo.mytidal.core.dj.neural.SincKernel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The stems of a song at 44.1 kHz, at full scale. [read] fills [into] with [count] samples of one channel of a stem from [from]; outside the song there is silence. */
interface StemSamples {
    fun read(stem: Int, channel: Int, from: Long, count: Int, into: FloatArray)
}

/**
 * Mixes the stems of a song into the song as it plays.
 *
 * The stems alone are a poorer copy of the song: 16 bits at 44.1 kHz, without what the separation lost. So the song itself is kept, and the stems only change
 * it: with r the level that the song is kept at, the mix is r × song + Σ (level of the stem − r) × stem. With every stem at 100% nothing is added and the
 * song is heard exactly as it is; with the voice muted, the voice is taken out of the song and everything else stays untouched. r is the second lowest of the
 * four levels, which is 1 with one stem muted, the common level when all are equal, and 0 with a solo, where only the stem is wanted.
 *
 * Taking a stem out of a song only works when both are at the same place to the sample, and the place that a player gives after a seek can be off by a block
 * of the decoder. So the place is checked against the sound, looked for when it is wrong ([align]), and checked again now and then. While it is not known the
 * mix is made of the stems alone.
 *
 * The output is [delay] frames late, by the limiter. Turning the mix on and off is faded.
 */
class StemBlender(private val rate: Int) {
    private val limiter = Limiter(rate, ceiling = 1f)
    val delay get() = limiter.delay

    /** Where the stems are read, and whether that place is known to be right. */
    private class Place(val offset: Int, val exact: Boolean)
    private var place = Place(0, false)
    private var left: Place? = null
    private var fading = 0
    private val fadeFrames = max(1, rate / 50)

    /** How much of the mix is heard against the song as it came, from 0 to 1. */
    private var wet = 0f
    private val wetStep = 1f / max(1, rate / 100)

    private var last: FloatArray? = null
    private var mixed = FloatArray(0)
    private var other = FloatArray(0)
    private var scratch = FloatArray(0)
    private var stem = FloatArray(0)

    // The last frames of the song, which the limiter starts from when the mix is turned on.
    private val tail = FloatArray(limiter.delay * 2)

    // The sound that the place is checked with.
    private val probe = FloatArray(PROBE)
    private var probeAt = 0L
    private var probed = 0
    private var nextCheck = 0L
    private var checks = 0
    private var failures = 0

    /** Whether the mix is made on the song itself, for the log. */
    val onTheSong get() = place.exact
    val offset get() = place.offset

    /** Starts at another place, or with another song. */
    fun reset() {
        place = Place(0, false); left = null; fading = 0; wet = 0f; last = null; limiter.reset(); tail.fill(0f)
        probed = 0; nextCheck = 0; checks = 0; failures = 0
    }

    /** Whether the song passes as it is: the mix is off and has faded out. */
    fun idle(on: Boolean) = !on && wet == 0f

    /** Keeps the end of a block that passed as it is, for a mix that is turned on next. */
    fun passed(song: FloatArray, frames: Int) {
        probed = 0
        val n = min(frames, tail.size / 2)
        if (n * 2 < tail.size) System.arraycopy(tail, n * 2, tail, 0, tail.size - n * 2)
        System.arraycopy(song, (frames - n) * 2, tail, tail.size - n * 2, n * 2)
    }

    /**
     * Mixes [frames] interleaved stereo frames of [song] in place, which are at [frame] of the song by the player. [levels] are the levels of the four stems;
     * with [on] off the mix fades out.
     */
    fun process(song: FloatArray, frames: Int, frame: Long, stems: StemSamples, levels: FloatArray, on: Boolean) {
        val n = frames * 2
        if (mixed.size < n) { mixed = FloatArray(n); other = FloatArray(n) }
        // Off means the song as it is, which the mix reaches by itself when its place is known.
        val to = if (on || !place.exact) levels.copyOf() else FloatArray(4) { 1f }
        val from = last ?: to
        if (wet == 0f) { limiter.reset(); limiter.process(tail, tail.size / 2) }
        check(song, frames, frame, stems)
        render(mixed, song, frames, frame, stems, place, from, to)
        left?.let { old ->
            render(other, song, frames, frame, stems, old, from, to)
            for (i in 0 until frames) {
                val w = min(1f, (fading + i).toFloat() / fadeFrames)
                mixed[2 * i] = other[2 * i] + (mixed[2 * i] - other[2 * i]) * w
                mixed[2 * i + 1] = other[2 * i + 1] + (mixed[2 * i + 1] - other[2 * i + 1]) * w
            }
            fading += frames
            if (fading >= fadeFrames) left = null
        }
        last = to
        limiter.process(mixed, frames)
        if (on && wet >= 1f) System.arraycopy(mixed, 0, song, 0, n)
        else for (i in 0 until frames) {
            wet = if (on) min(1f, wet + wetStep) else max(0f, wet - wetStep)
            song[2 * i] += (mixed[2 * i] - song[2 * i]) * wet
            song[2 * i + 1] += (mixed[2 * i + 1] - song[2 * i + 1]) * wet
        }
    }

    private fun render(out: FloatArray, song: FloatArray, frames: Int, frame: Long, stems: StemSamples, at: Place, from: FloatArray, to: FloatArray) {
        val r0 = if (at.exact) kept(from) else 0f
        val r1 = if (at.exact) kept(to) else 0f
        if (r0 == 1f && r1 == 1f) System.arraycopy(song, 0, out, 0, frames * 2)
        else for (i in 0 until frames) { val r = r0 + (r1 - r0) * (i + 1) / frames; out[2 * i] = song[2 * i] * r; out[2 * i + 1] = song[2 * i + 1] * r }
        if (stem.size < frames) stem = FloatArray(frames)
        for (s in 0 until 4) {
            val a = from[s] - r0; val b = to[s] - r1
            // A stem that the mix neither adds nor takes away is not even read.
            if (abs(a) < 1e-4f && abs(b) < 1e-4f) continue
            for (c in 0 until 2) {
                resample(stems, s, c, frame + at.offset, frames, stem)
                for (i in 0 until frames) out[2 * i + c] += (a + (b - a) * (i + 1) / frames) * stem[i]
            }
        }
    }

    /** The level that the song is kept at for [levels]: the second lowest of them, at most 1. */
    private fun kept(levels: FloatArray): Float {
        var low = Float.MAX_VALUE; var second = Float.MAX_VALUE
        for (v in levels) if (v < low) { second = low; low = v } else if (v < second) second = v
        return min(1f, second)
    }

    // Brings the stems to the rate of the song, with a windowed sinc.
    private val rows: Array<FloatArray>?
    private val kernel: SincKernel?
    init {
        if (rate == STEM_RATE) { kernel = null; rows = null }
        else {
            val k = SincKernel(STEM_RATE, rate)
            kernel = k
            rows = Array(k.phases) { p -> val w = k.weights[p]; val sum = w.sum(); FloatArray(w.size) { (w[it] / sum).toFloat() } }
        }
    }

    /** [count] samples of a stem at the rate of the song, from its frame [from]. */
    private fun resample(stems: StemSamples, s: Int, c: Int, from: Long, count: Int, out: FloatArray) {
        val k = kernel
        if (k == null) { stems.read(s, c, from, count, out); return }
        val first = span(k, from, count)
        stems.read(s, c, first, spanned, scratch)
        filter(k, scratch, first, from, count, out)
    }

    private var spanned = 0
    /** The first stem sample that [count] frames from [from] need; [spanned] is how many, and [scratch] holds as many. */
    private fun span(k: SincKernel, from: Long, count: Int): Long {
        val first = Math.floorDiv(from * STEM_RATE, rate.toLong()) - k.half
        spanned = (Math.floorDiv((from + count - 1) * STEM_RATE, rate.toLong()) + k.half - first + 1).toInt()
        if (scratch.size < spanned) scratch = FloatArray(spanned)
        return first
    }

    private fun filter(k: SincKernel, input: FloatArray, first: Long, from: Long, count: Int, out: FloatArray) {
        val table = rows!!
        val unit = rate / k.phases
        for (i in 0 until count) {
            val at = (from + i) * STEM_RATE
            val row = table[(Math.floorMod(at, rate.toLong()) / unit).toInt()]
            val base = (Math.floorDiv(at, rate.toLong()) - k.half - first).toInt()
            var sum = 0f
            for (t in row.indices) sum += input[base + t] * row[t]
            out[i] = sum
        }
    }

    /** Collects the sound that the place is checked with, and checks it when there is enough. */
    private fun check(song: FloatArray, frames: Int, frame: Long, stems: StemSamples) {
        if (failures >= MAX_FAILURES || left != null) return
        if (probed == 0) { if (frame < nextCheck) return; probeAt = frame }
        val n = min(frames, PROBE - probed)
        for (i in 0 until n) probe[probed + i] = (song[2 * i] + song[2 * i + 1]) * .5f
        probed += n
        if (probed < PROBE) return
        probed = 0
        var energy = 0.0
        for (v in probe) energy += v * v
        // Silence tells nothing: it is looked at again soon.
        if (energy / PROBE < QUIET) { nextCheck = frame + rate / 4; return }
        val found = align(stems, energy)
        if (found != null) {
            failures = 0; checks++
            // A steady tone fits in many places, so the first checks come soon after each other.
            nextCheck = frame + rate * min(8L, 1L shl min(checks - 1, 3))
            if (!place.exact || found != place.offset) go(Place(found, true))
        } else {
            failures++; checks = 0
            nextCheck = frame + rate * 2L
            if (place.exact) go(Place(place.offset, false))
        }
    }

    private fun go(next: Place) { left = place; place = next; fading = 0 }

    /** The offset between the frames of the song and those of its stems, at which the four stems add up to the sound in [probe]; null when there is none. */
    private fun align(stems: StemSamples, energy: Double): Int? {
        // The place that is used now is tried first: it costs little and is nearly always right. It must fit better than the frames next to it, because in a
        // song with little but bass, one frame off still fits well, and would leave some of the highs of a muted stem.
        val near = FloatArray(PROBE + 2)
        sum(stems, probeAt + place.offset - 1, PROBE + 2, near)
        fun rest(shift: Int): Double { var e = 0.0; for (i in 0 until PROBE) { val d = (probe[i] - near[i + shift]).toDouble(); e += d * d }; return e }
        val here = rest(1)
        if (here < energy * MATCH && here <= rest(0) && here <= rest(2)) return place.offset

        val reach = if (rate > 50_000) 32_768 else 16_384
        val span = PROBE + 2 * reach
        val size = Integer.highestOneBit(span - 1) * 2
        val around = FloatArray(span)
        sum(stems, probeAt - reach, span, around)
        // The correlation of the two, from one transform: the stems in the real part and the song in the imaginary part.
        val fft = Fft(size)
        val re = DoubleArray(size); val im = DoubleArray(size)
        for (i in 0 until span) re[i] = around[i].toDouble()
        for (i in 0 until PROBE) im[i] = probe[i].toDouble()
        fft.transform(re, im)
        val xr = DoubleArray(size); val xi = DoubleArray(size)
        for (k in 0 until size) {
            val m = (size - k) and (size - 1)
            val sr = (re[k] + re[m]) * .5; val si = (im[k] - im[m]) * .5
            val pr = (im[k] + im[m]) * .5; val pi = (re[m] - re[k]) * .5
            xr[k] = sr * pr + si * pi; xi[k] = si * pr - sr * pi
        }
        fft.transform(xr, xi, inverse = true)
        var window = 0.0
        for (i in 0 until PROBE) window += around[i].toDouble() * around[i]
        var best = Double.MAX_VALUE; var at = 0
        for (k in 0..2 * reach) {
            // What is left of the song when the stems at this place are taken from it. Of places as good as each other, the nearest is taken.
            val rest = energy + window - 2 * xr[k]
            if (rest < best - energy * 1e-6 || (rest < best + energy * 1e-6 && abs(k - reach) < abs(at - reach))) { best = min(best, rest); at = k }
            if (k < 2 * reach) window += around[k + PROBE].toDouble() * around[k + PROBE] - around[k].toDouble() * around[k]
        }
        return if (best < energy * MATCH) at - reach else null
    }

    /** The four stems added up, as one channel, at the rate of the song. */
    private fun sum(stems: StemSamples, from: Long, count: Int, out: FloatArray) {
        val k = kernel
        val first = if (k == null) from else span(k, from, count)
        val n = if (k == null) count else spanned
        val one = FloatArray(n); val all = FloatArray(n)
        for (s in 0 until 4) for (c in 0 until 2) { stems.read(s, c, first, n, one); for (i in 0 until n) all[i] += one[i] * .5f }
        if (k == null) System.arraycopy(all, 0, out, 0, count) else filter(k, all, first, from, count, out)
    }

    private companion object {
        const val STEM_RATE = 44_100
        /** The frames that a check looks at: about a sixth of a second. */
        const val PROBE = 8192
        /** The mean square below which the sound is too quiet to check with (-60 dB). */
        const val QUIET = 1e-6
        /** The stems fit when what they leave of the song has less than this part of its energy (10 dB below). */
        const val MATCH = .1
        /** Stems that fit nowhere so many times are of another version of the song: the mix is then made of them alone. */
        const val MAX_FAILURES = 6
    }
}
