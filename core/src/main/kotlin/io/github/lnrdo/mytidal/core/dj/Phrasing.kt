package io.github.lnrdo.mytidal.core.dj

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Where the first phrase of a track begins. Dance, pop and hip-hop are built from blocks of 32 beats (8 bars), and the first drum hit
 * of a track starts the first block. Every later phrase begins a whole number of 32 beats after it.
 */
object PhraseOrigin {
    /**
     * [head] is the onset envelope from the start of the analysis, [headFirstSample] the ring frame of its first value.
     * Returns the ring frame of the beat of [beat]'s grid that carries the first strong onset, or null when there is none.
     */
    fun detect(head: FloatArray, headFirstSample: Double, beat: BeatAnalysis, rate: Int): Double? {
        val fps = rate.toDouble() / OnsetEnvelope.HOP
        val limit = min(head.size, (fps * 24).toInt())
        if (limit < fps * 4) return null
        val sorted = head.copyOfRange(0, limit).sortedArray()
        val level = sorted[(limit * 0.95).toInt().coerceIn(0, limit - 1)]
        if (level <= 0f) return null
        val threshold = level * 0.4f
        for (f in 2 until limit - 2) {
            val v = head[f]
            if (v < threshold) continue
            if (v < head[f - 1] || v < head[f + 1] || v < head[f - 2] || v < head[f + 2]) continue
            val sample = headFirstSample + f.toDouble() * OnsetEnvelope.HOP
            val j = ((sample - beat.anchorSample) / beat.periodSamples).roundToLong()
            val snapped = beat.anchorSample + j * beat.periodSamples
            // An onset that is far from the grid is not a beat of the groove, so it does not start the phrase.
            if (abs(sample - snapped) > 0.3 * beat.periodSamples) continue
            return snapped
        }
        return null
    }
}

/** How much a stretch of a track is going on, from 1 (a quiet pad) to 10 (a loud, dense drop). */
object Energy {
    private const val FLUX_REFERENCE = 12.0

    /** The loudness of the frames from [from] to [to] of a ring, in decibels relative to full scale, sampling every fourth frame. */
    fun rmsDb(ring: PcmRing, from: Long, to: Long): Double {
        val start = max(from, ring.oldest()); val end = min(to, ring.written)
        if (end - start < ring.rate / 4) return -90.0
        var sum = 0.0; var count = 0
        var f = start
        while (f < end) { val m = (ring.left(f) + ring.right(f)) * 0.5; sum += m * m; count++; f += 4 }
        val rms = sqrt(sum / count)
        return if (rms <= 1e-6) -90.0 else 20.0 * log10(rms)
    }

    /** Combines loudness and the density of onsets: loud and busy is high, quiet and sparse is low. */
    fun score(rmsDb: Double, meanFlux: Double): Double {
        val loud = ((rmsDb + 30.0) / 22.0).coerceIn(0.0, 1.0)
        val rhythm = (meanFlux / FLUX_REFERENCE).coerceIn(0.0, 1.0)
        return 1.0 + 9.0 * (0.6 * loud + 0.4 * rhythm)
    }
}

/**
 * Finds where the bass drums sit against the beat grid. The grid comes from the onset envelope, which sees all of the music below 4 kHz,
 * so its beats can lie a few milliseconds from the kick. Measuring the kick itself, in the low band, lets two tracks be put kick on kick.
 */
object KickAligner {
    private const val WARM_SECONDS = 0.06
    /** A kick is looked for this far to each side of the beat, in seconds. What is further off is another note. */
    private const val REACH_SECONDS = 0.085
    /** The kicks of a song must lie this close together, in seconds, to say where they are. */
    private const val STEADY_SECONDS = 0.010
    /** What the last measurement found, for the log. */
    @Volatile var last: String = ""
        private set

    /**
     * The distance in seconds from the beats of the grid to the start of the kick at them, over [beats] beats from [fromFrame]. A positive value means that the kick
     * comes after the grid. Returns null when the ring does not hold enough of the music, when there is no kick on most of these beats, or when what is there does not
     * stay in one place: a bass that is held over the beat is no kick, and a wrong answer would pull two songs apart that are together.
     */
    fun offsetSeconds(ring: PcmRing, anchor: Double, period: Double, fromFrame: Double, beats: Int = 8): Double? {
        val rate = ring.rate
        val reach = (min(period * 0.35, REACH_SECONDS * rate)).toInt()
        val warm = (WARM_SECONDS * rate).toInt(); val lag = (0.012 * rate).toInt()
        var n = ceil((fromFrame - anchor) / period).toLong(); var heard = 0
        val first = Biquad(false, rate, 140.0); val second = Biquad(false, rate, 140.0)
        val smooth = 1.0 - Math.exp(-1.0 / (0.002 * rate))
        val length = warm + period.toInt()
        // The beats are laid on each other before anything is measured: a bass that sounds with the kick, now with it and now against it, then cancels out. The even and the
        // odd beats are also kept apart, to check the answer.
        val halves = Array(2) { DoubleArray(length) }
        for (i in 0 until beats) {
            val center = anchor + n * period; n++
            val exact = center - reach - warm
            val start = Math.round(exact)
            if (start < ring.oldest() || start + length >= ring.written) continue
            first.reset(); second.reset()
            var level = 0.0; val sum = halves[heard++ % 2]
            for (k in 0 until length) {
                val x = (ring.left(start + k) + ring.right(start + k)) * 0.5
                level += (abs(second.process(first.process(x.toDouble()))) - level) * smooth
                sum[k] += level
            }
        }
        last = "$heard beats"
        if (heard < 4) return null
        /** Where the low band rises most steeply over the beat, in seconds from the beat, if that is at the beat and not at a note of the bass between two beats. */
        fun rise(envelope: DoubleArray): Double? {
            var steepest = -1; var best = 0.0; var most = 0.0; var anywhere = 0.0
            for (k in warm until length) {
                val rise = envelope[k] - envelope[k - lag]
                if (rise > anywhere) anywhere = rise
                // The grid is right within a few milliseconds most of the time: of two rises the nearer one is the kick, unless the other is much steeper.
                val off = (k - lag / 2 - warm - reach) / reach.toDouble(); val weighed = rise * (1 - .6 * off * off)
                if (k < warm + 2 * reach && weighed > best) { best = weighed; most = rise; steepest = k }
            }
            last += ", %.0f ms at %.2f of the strongest and %.2f of its level".format((steepest - warm - reach) * 1000.0 / rate, most / max(1e-9, anywhere), most / max(1e-9, if (steepest < 0) 1.0 else envelope[steepest]))
            if (most <= 1e-4 * heard || most < 0.5 * anywhere || most < 0.15 * envelope[steepest]) return null
            val threshold = envelope[steepest - lag] + most * 0.5
            var k = steepest - lag + 1
            while (k < steepest && envelope[k] < threshold) k++
            // At the edge of what was looked at the rise may have begun before it.
            if (k <= warm + 2) return null
            val before = envelope[k - 1]; val after = envelope[k]
            val fraction = if (after > before) ((threshold - before) / (after - before)).coerceIn(0.0, 1.0) else 0.0
            return (k - 1 + fraction - warm - reach) / rate
        }
        // All the beats together say where the kick is, and one of the halves must say the same: a fill or a note of the bass may lead the other one astray.
        val all = rise(DoubleArray(length) { halves[0][it] + halves[1][it] }) ?: return null
        return all.takeIf { halves.any { half -> rise(half)?.let { abs(it - all) <= STEADY_SECONDS } == true } }
    }
}

/** How loud a stretch of a song is, for putting two songs at the same level. */
object Loudness {
    /** The level in decibels of [frames] frames from [from], without the lowest bass, which is felt more than heard. Null when the ring does not hold them or they are silent. */
    fun db(ring: PcmRing, from: Double, frames: Int): Double? {
        val start = from.toLong()
        if (frames <= 0 || start < ring.oldest() || start + frames >= ring.written) return null
        val high = Biquad(true, ring.rate, 120.0)
        var sum = 0.0
        for (k in 0 until frames) { val y = high.process((ring.left(start + k) + ring.right(start + k)) * 0.5); sum += y * y }
        val mean = sum / frames
        return if (mean < 1e-7) null else 10 * kotlin.math.log10(mean)
    }

    /**
     * The gain at which a song at [incoming] decibels comes into one at [outgoing]: most of the way to the same level, but never far up, which would clip, or so far down
     * that its entry is lost.
     */
    fun trim(outgoing: Double?, incoming: Double?): Double = if (outgoing == null || incoming == null) 1.0 else Math.pow(10.0, ((outgoing - incoming) * .75).coerceIn(-5.0, 1.5) / 20)
}
