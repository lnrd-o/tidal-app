package io.github.lnrdo.mytidal.core.dj

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Plays a song faster or slower and keeps its pitch. The sound is read at its own speed, so it is untouched nearly all of the time; only when the reading is a few
 * milliseconds away from where the tempo wants it, it goes over to a place nearby where the wave looks the same (WSOLA). The beat is therefore never further than
 * [REACH_SECONDS] from its place, and a change of 8 percent needs about six such joins in a second.
 *
 * It is made for the audio thread: everything is reserved here, and nothing afterwards.
 */
class KeyLock {
    /** The frame of the ring that is read next. The tempo moves the deck; this head follows it. */
    var head = 0.0
        private set
    var on = false
        private set
    /** How many joins were made, for the tests. */
    var joins = 0
        private set

    private var fadeOld = 0.0
    private var fadeLeft = 0
    private var fadeLen = 1
    private var alike = 0f
    private var wait = 0
    private val own = FloatArray(MAX_WINDOW)
    private val near = FloatArray(MAX_WINDOW + MAX_LAG)

    fun start(at: Double) { on = true; head = at; fadeLeft = 0; wait = 0 }
    fun stop() { on = false; fadeLeft = 0 }

    /** True while the sound goes over from one place to another. */
    val joining: Boolean get() = fadeLeft > 0

    /** The same sound is now [frames] further on in the ring. */
    fun shift(frames: Double) { head += frames; fadeLeft = 0 }

    /** The deck went to another place: the sound goes there too, over a few milliseconds. */
    fun jump(r: PcmRing, to: Double, step: Double) = join(r, to, step, SPLICE_FRAMES)

    /** What must be in the ring beyond the frames that are read, in seconds. */
    val ahead: Double get() = REACH_SECONDS * 2 + WINDOW_SECONDS + .004

    /**
     * Reads [n] frames into [buf]. [pos] is where the tempo has the deck at the start of the block and [tempo] how many frames of the ring it moves for each frame of
     * the output; [step] is the same at the song's own speed. Inside a loop ([loopLen] above 0) the head turns at [loopEnd] too.
     */
    fun fetch(r: PcmRing, pos: Double, tempo: Double, step: Double, n: Int, buf: FloatArray, loopStart: Double, loopEnd: Double, loopLen: Double) {
        var drift = head - pos
        if (loopLen > 0.0) { if (drift > loopLen / 2) drift -= loopLen else if (drift < -loopLen / 2) drift += loopLen }
        // Something moved the deck without telling: the sound must not stay behind.
        if (abs(drift) > LOST_SECONDS * r.rate) { join(r, pos, step, SPLICE_FRAMES); drift = 0.0 }
        // Only a sound that is leaving its place is moved: one that has just been put on the far side is on its way back by itself.
        else if (fadeLeft == 0 && drift * (step - tempo) > 0 && --wait <= 0) { wait = EVERY; follow(r, drift, step, loopStart, loopEnd, loopLen) }
        var x = head
        for (i in 0 until n) {
            if (loopLen > 0.0 && x >= loopEnd) { join(r, x - loopLen, step, SPLICE_FRAMES, x); x = head }
            var left = Cubic.left(r, x); var right = Cubic.right(r, x)
            if (fadeLeft > 0) {
                val w = fadeLeft.toFloat() / fadeLen; val v = 1 - w
                val level = 1f / sqrt(v * v + w * w + 2 * v * w * alike)
                left = (left * v + Cubic.left(r, fadeOld) * w) * level
                right = (right * v + Cubic.right(r, fadeOld) * w) * level
                fadeOld += step; fadeLeft--
            }
            buf[i * 2] = left; buf[i * 2 + 1] = right
            x += step
        }
        head = x
    }

    /** Looks for a place where the sound can go over to the other side of the beat's place without being heard, and goes there when it is good or can wait no longer. */
    private fun follow(r: PcmRing, drift: Double, step: Double, loopStart: Double, loopEnd: Double, loopLen: Double) {
        val reach = REACH_SECONDS * r.rate
        if (abs(drift) < reach * SOON) return
        // The turn of the loop is a join of its own.
        if (loopLen > 0.0 && (loopEnd - head < 4 * reach || head - loopStart < 4 * reach)) { if (abs(drift) < 1.5 * reach) return }
        val thin = max(1, r.rate / 12_000)
        val window = min(MAX_WINDOW, (WINDOW_SECONDS * r.rate / thin).toInt())
        val lags = min(MAX_LAG, (reach / thin).toInt())
        // From the far side of the place up to the place itself.
        val first = floor(head - drift + if (drift > 0) -reach else 0.0).toLong()
        if (first < r.oldest() || first + (window + lags + 1L) * thin >= r.written || head + window * thin >= r.written) return
        val base = floor(head).toLong()
        var power = 0f
        for (i in 0 until window) { val v = mono(r, base + i.toLong() * thin, thin); own[i] = v; power += v * v }
        var energy = 0f
        for (i in 0 until window + lags) { val v = mono(r, first + i.toLong() * thin, thin); near[i] = v; if (i < window) energy += v * v }
        var best = -2f; var at = 0
        for (lag in 0 until lags) {
            var sum = 0f
            for (i in 0 until window) sum += own[i] * near[lag + i]
            val score = sum / sqrt(power * energy + 1e-12f)
            if (score > best) { best = score; at = lag }
            energy = max(0f, energy + near[lag + window] * near[lag + window] - near[lag] * near[lag])
        }
        if (best < GOOD && abs(drift) < reach && power > 1e-7f * window) return
        // The thinned wave tells the place to within a few frames; the last step is made on the whole one.
        var place = first + at.toLong() * thin
        if (thin > 1 && power > 1e-7f * window) {
            val count = min(window * thin, FINE)
            var top = -Double.MAX_VALUE; var fine = place
            for (d in -thin + 1 until thin) {
                var gap = 0.0
                // No range with a step: it would be an object for each turn.
                var i = 0
                while (i < count) { val a = r.left(base + i) + r.right(base + i) - r.left(max(0L, place + d) + i) - r.right(max(0L, place + d) + i); gap -= a * a; i += 2 }
                if (gap > top) { top = gap; fine = place + d }
            }
            place = fine
        }
        joins++
        join(r, place + (head - base), step, min(MAX_FADE, (FADE_SECONDS * r.rate / step).toInt()))
    }

    private fun mono(r: PcmRing, frame: Long, thin: Int): Float { var v = 0f; for (k in 0 until thin) v += r.left(frame + k) + r.right(frame + k); return v / (2 * thin) }

    private fun join(r: PcmRing, to: Double, step: Double, frames: Int, from: Double = head) {
        fadeOld = from; fadeLen = frames; fadeLeft = frames
        alike = Cubic.alike(r, from, to, (frames * step).toInt())
        head = to
    }

    companion object {
        const val REACH_SECONDS = .010
        /** From this part of the reach on, a good place is taken. */
        private const val SOON = .5
        private const val GOOD = .92f
        private const val WINDOW_SECONDS = .020
        private const val FADE_SECONDS = .008
        private const val LOST_SECONDS = .05
        private const val EVERY = 4
        private const val FINE = 512
        private const val MAX_WINDOW = 512
        private const val MAX_LAG = 256
        private const val MAX_FADE = 2_048
        const val SPLICE_FRAMES = 240
    }
}

/** Reads a ring between its frames. */
internal object Cubic {
    fun left(r: PcmRing, pos: Double): Float {
        val base = floor(pos).toLong(); val t = (pos - base).toFloat()
        return of(r.left(if (base > 0) base - 1 else 0L), r.left(base), r.left(base + 1), r.left(base + 2), t)
    }

    fun right(r: PcmRing, pos: Double): Float {
        val base = floor(pos).toLong(); val t = (pos - base).toFloat()
        return of(r.right(if (base > 0) base - 1 else 0L), r.right(base), r.right(base + 1), r.right(base + 2), t)
    }

    private fun of(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val a = -0.5f * p0 + 1.5f * p1 - 1.5f * p2 + 0.5f * p3
        val b = p0 - 2.5f * p1 + 2f * p2 - 0.5f * p3
        val c = -0.5f * p0 + 0.5f * p2
        return ((a * t + b) * t + c) * t + p1
    }

    /**
     * How alike the sound is at two places, from 0 to 1. A crossfade of sounds that are alike keeps its level by itself, and one of sounds that are not must be an equal
     * power one: the two weights are divided by the root of v² + w² + 2vw times this.
     */
    fun alike(r: PcmRing, a: Double, b: Double, frames: Int): Float {
        val x = max(0L, a.toLong()); val y = max(0L, b.toLong())
        if (max(x, y) + frames >= r.written || min(x, y) < r.written - r.capacity) return 0f
        var xy = 0f; var xx = 1e-9f; var yy = 1e-9f
        var i = 0
        while (i < frames) { val p = r.left(x + i) + r.right(x + i); val q = r.left(y + i) + r.right(y + i); xy += p * q; xx += p * p; yy += q * q; i += 2 }
        return (xy / sqrt(xx * yy)).coerceIn(0f, 1f)
    }
}
