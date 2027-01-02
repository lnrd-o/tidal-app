package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.Spectrum
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the music itself says on each beat, apart from the network. All are standard scores: 0 is usual for the song, 1 is clearly more than usual. */
class BarEvidence(
    val kick: DoubleArray, val snare: DoubleArray,
    /** How much the chord and the bass note change on the beat. */
    val harmony: DoubleArray,
    /** How much the loudness changes from the four beats before to the four after. */
    val energy: DoubleArray,
) {
    companion object {
        /** Listens to [mono] at [rate] around each of [beats], in seconds. */
        fun listen(mono: FloatArray, rate: Int, beats: DoubleArray): BarEvidence {
            val n = beats.size
            val step = max(1, rate / 200)
            val kickLevel = envelope(mono, rate, step, false, 140.0); val snareLevel = envelope(mono, rate, step, true, 1_500.0)
            fun period(i: Int) = if (i + 1 < n) beats[i + 1] - beats[i] else if (i > 0) beats[i] - beats[i - 1] else .5
            fun hit(level: FloatArray, i: Int): Double {
                val at = beats[i]; val p = period(i); val perSecond = rate.toDouble() / step
                val from = ((at - .12 * p) * perSecond).toInt().coerceIn(0, max(0, level.size - 1)); val to = ((at + .2 * p) * perSecond).toInt().coerceIn(0, level.size)
                var low = Float.MAX_VALUE; var rise = 0f
                for (k in from until to) { low = min(low, level[k]); rise = max(rise, level[k] - low) }
                return ln(1.0 + 200.0 * rise)
            }
            // The harmony and the loudness of each beat, from a spectrum every 1024 samples.
            val size = Spectrum.SIZE; val half = size / 2
            val window = FloatArray(size); val power = FloatArray(half); val re = FloatArray(half); val im = FloatArray(half)
            val hz = rate.toDouble() / size
            val chords = Array(n) { DoubleArray(12) }; val basses = Array(n) { DoubleArray(BASS_BINS) }; val loud = DoubleArray(n); val frames = IntArray(n)
            val pitch = IntArray(half) { b -> val f = b * hz; if (f < 200 || f > 2_500) -1 else Math.floorMod((12 * ln(f / 440.0) / ln(2.0)).roundToInt() + 69, 12) }
            val bassFrom = (45 / hz).roundToInt().coerceAtLeast(2)
            var beat = 0; var at = 0
            while (at + size <= mono.size) {
                val centre = (at + half) / rate.toDouble()
                while (beat + 1 < n && centre >= beats[beat + 1]) beat++
                if (n > 0 && centre >= beats[0]) {
                    System.arraycopy(mono, at, window, 0, size); Spectrum.powerSpectrum(window, power, re, im)
                    var total = 0.0
                    for (b in 2 until half) { total += power[b]; if (pitch[b] >= 0) chords[beat][pitch[b]] += sqrt(power[b].toDouble()); if (b - bassFrom in 0 until BASS_BINS) basses[beat][b - bassFrom] += sqrt(power[b].toDouble()) }
                    loud[beat] += total; frames[beat]++
                }
                at += 1024
            }
            for (i in 0 until n) loud[i] = ln(1e-3 + if (frames[i] > 0) loud[i] / frames[i] else 0.0)
            val harmony = DoubleArray(n) { i -> change(chords, i, 2) + .7 * change(basses, i, 1) }
            val energy = DoubleArray(n) { i -> if (i < 4 || i + 4 > n) 0.0 else abs((i until i + 4).sumOf { loud[it] } - (i - 4 until i).sumOf { loud[it] }) / 4 }
            return BarEvidence(standard(DoubleArray(n) { hit(kickLevel, it) }), standard(DoubleArray(n) { hit(snareLevel, it) }), standard(harmony), standard(energy))
        }

        private const val BASS_BINS = 18

        /**
         * How far the start of the kick lies from the beats, in seconds: the middle value over the beats that have a clear one. The network places its beats within
         * a frame or so, and a mix needs kick on kick. Null when the kick does not come at a steady distance, as where it is syncopated.
         */
        fun kickOffset(mono: FloatArray, rate: Int, beats: DoubleArray): Double? {
            val step = max(1, rate / 500); val perSecond = rate.toDouble() / step
            val level = envelope(mono, rate, step, false, 140.0)
            val found = ArrayList<Pair<Double, Float>>()
            for (at in beats) {
                val from = ((at - .07) * perSecond).toInt(); val to = ((at + .09) * perSecond).toInt()
                if (from < 1 || to >= level.size) continue
                var base = Float.MAX_VALUE; var top = 0f
                for (k in from until to) { base = min(base, level[k]); top = max(top, level[k]) }
                if (top < 2 * base + 1e-4f) continue
                val half = (base + top) / 2; var k = from
                while (k < to && level[k] < half) k++
                if (k == from || k >= to) continue
                found.add((k - 1 + (half - level[k - 1]) / (level[k] - level[k - 1])) / perSecond - at to top - base)
            }
            val strong = found.map { it.second }.sorted().getOrNull(found.size * 3 / 4) ?: return null
            val times = found.filter { it.second > strong * .4f }.map { it.first }.sorted()
            if (times.size < 16 || times[times.size * 3 / 4] - times[times.size / 4] > .02) return null
            return times[times.size / 2] - KICK_RISE
        }

        /** The smoothed level of a kick is half way up this long after the kick begins. */
        private const val KICK_RISE = .004

        private fun envelope(mono: FloatArray, rate: Int, step: Int, high: Boolean, hz: Double): FloatArray {
            val a = Biquad(high, rate, hz); val b = Biquad(high, rate, hz); val smooth = 1 - exp(-1.0 / (.003 * rate))
            val out = FloatArray(mono.size / step); var level = 0.0
            for (i in 0 until out.size * step) { level += (abs(b.process(a.process(mono[i].toDouble()))) - level) * smooth; if (i % step == step - 1) out[i / step] = level.toFloat() }
            return out
        }

        /** One less the likeness of the [reach] beats before and the [reach] from beat [i] on, 0 when either side is silent. */
        private fun change(rows: Array<DoubleArray>, i: Int, reach: Int): Double {
            if (i < reach || i + reach > rows.size) return 0.0
            val width = rows[0].size; var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (k in 0 until width) {
                var a = 0.0; var b = 0.0
                for (r in 1..reach) { a += rows[i - r][k]; b += rows[i + r - 1][k] }
                ab += a * b; aa += a * a; bb += b * b
            }
            return if (aa < 1e-9 || bb < 1e-9) 0.0 else 1 - ab / sqrt(aa * bb)
        }

        /** Scaled by the song's own spread. Extremes are held back, so that one loud beat does not decide a song. */
        private fun standard(x: DoubleArray): DoubleArray {
            if (x.isEmpty()) return x
            val mean = x.average(); val spread = sqrt(x.sumOf { (it - mean) * (it - mean) } / x.size)
            return if (spread < 1e-6) DoubleArray(x.size) else DoubleArray(x.size) { ((x[it] - mean) / spread).coerceIn(-2.0, 2.0) }
        }
    }
}

/** What [BarTracker] found: every beat of the song, and the places where the count had to be changed, with the reason. */
class BarTrack(val beats: SongBeats, val reasons: Map<Int, String>) {
    /**
     * How far the ones after the change at beat [at] lie from those before it, in beats of [periodMs]: 0 when the bars go on in the same place, because the change
     * makes up for a beat that was heard twice or not at all, and 1, 2 or 3 when the count really moved. The places are compared over up to [bars] bars each way.
     */
    fun moved(at: Int, periodMs: Double, bars: Int = 8): Double? {
        val ones = (0 until beats.size).filter { beats.inBar(it) == 0 }
        val before = ones.filter { it < at }.takeLast(bars); val after = ones.filter { it >= at }.take(bars)
        if (before.size < 2 || after.size < 2) return null
        val bar = beats.perBar * periodMs; val origin = beats.timeMs(before.last())
        // The mean place in the bar, on a circle, so that a place just before the one and one just after it do not meet half way.
        fun place(list: List<Int>): Double { var x = 0.0; var y = 0.0; for (i in list) { val a = (beats.timeMs(i) - origin) / bar * 2 * Math.PI; x += kotlin.math.cos(a); y += kotlin.math.sin(a) }; return kotlin.math.atan2(y, x) }
        val turn = (place(after) - place(before)) / (2 * Math.PI) * beats.perBar
        return turn - kotlin.math.floor(turn / beats.perBar + .5 / beats.perBar) * beats.perBar
    }
}

/**
 * Counts the beats of a whole song, and keeps the count.
 *
 * The Beat This! network gives a chance of a beat and of a downbeat for each moment. Taken one by one, its peaks can miss a beat or call the wrong one the first.
 * Here two Viterbi searches, as in the bar-pointer models of the literature, look for the one path through the whole song that explains them best:
 *
 * 1. The **beats**: a pulse whose tempo may bend but not leap, so it goes on through a break, a silence or a syncopated bar.
 * 2. The **bar**: 1, 2, 3, 4 and again 1. Leaving that order costs as much as several bars of clear evidence, so one odd beat never moves the count, while a
 *    song that was really cut can still be followed. The evidence is the network's downbeat, the kick without a snare, the changes of chord and bass, and,
 *    with little weight, the sections and the lines of the lyrics.
 *
 * The confidence is the chance of the chosen place in the bar against the others, over all paths and not only the best one.
 */
object BarTracker {
    const val FPS = 50.0
    private const val SHORTEST = 15
    private const val LONGEST = 55
    /** How unwilling the tempo is to change from one beat to the next. */
    private const val TEMPO_STIFFNESS = 70.0
    /** A beat takes this share of its interval in the model of the network's answer. */
    private const val BEAT_SHARE = 6
    /** The chance that the count changes at a beat: about once in several hundred songs, unless the music insists. */
    private val JUMP = ln(1e-7)
    private const val NETWORK = .30
    private const val DRUMS = .16
    private const val HARMONY = .22
    private const val SECTIONS = .10
    private const val WORDS = .05
    /** Evidence of neighbouring bars is not independent, so the sum is believed this much. */
    private const val BELIEF = .35

    /**
     * [beat] and [down] are the network's logits, [FPS] a second. [mono] at [rate] is the song, for the evidence of the drums and the harmony, or null.
     * [lines] are the starts of the sung lines, in seconds. Returns null when there is no pulse.
     */
    fun track(beat: FloatArray, down: FloatArray, mono: FloatArray? = null, rate: Int = 0, lines: DoubleArray? = null): BarTrack? {
        val heard = beats(beat) ?: return null
        val shift = mono?.let { BarEvidence.kickOffset(it, rate, heard) } ?: 0.0
        val times = DoubleArray(heard.size) { heard[it] + shift }.filter { it >= 0 }.toDoubleArray()
        val evidence = mono?.let { BarEvidence.listen(it, rate, times) }
        val fits = listOf(4, 3).map { count(times, down, evidence, lines, it) }
        // Four is by far the more common bar: three must explain the song better, not just as well.
        val best = if (fits[1].likelihood > fits[0].likelihood + 3.0) fits[1] else fits[0]
        val other = if (best === fits[0]) fits[1] else fits[0]
        val meterSure = 1 / (1 + exp((other.likelihood - best.likelihood).coerceIn(-30.0, 30.0)))
        val confidence = DoubleArray(times.size) { best.chance[it] * meterSure }
        val phrase = phrase(best, evidence, times.size)
        return BarTrack(SongBeats.of(DoubleArray(times.size) { times[it] * 1000 }, best.places, confidence, best.perBar, phrase), best.reasons)
    }

    private fun chance(logit: Float): Double = (1 / (1 + exp(-logit.toDouble()))).coerceIn(.002, .998)

    /** The beats in seconds. */
    internal fun beats(logits: FloatArray): DoubleArray? {
        val n = logits.size
        if (n < 8 * FPS) return null
        val tempos = LONGEST - SHORTEST + 1
        // One ring of scores for each tempo: the place in the beat moves by one each frame, so nothing is copied.
        val rings = Array(tempos) { DoubleArray(SHORTEST + it) { -ln(tempos.toDouble()) - ln((SHORTEST + it).toDouble()) } }
        val from = Array(n) { ByteArray(tempos) }
        val move = Array(tempos) { to -> DoubleArray(tempos) { f -> -TEMPO_STIFFNESS * abs((SHORTEST + to).toDouble() / (SHORTEST + f) - 1) } }
        // The cost of the same tempo is 0; what the others take away is small, and the same for all.
        val ending = DoubleArray(tempos)
        for (t in 0 until n) {
            val p = chance(logits[t]); val on = ln(p); val off = ln((1 - p) / (BEAT_SHARE - 1))
            for (k in 0 until tempos) { val length = SHORTEST + k; ending[k] = rings[k][Math.floorMod(length - 1 - (t - 1), length)] }
            var best = Double.NEGATIVE_INFINITY
            for (k in 0 until tempos) {
                val length = SHORTEST + k; val ring = rings[k]
                var top = Double.NEGATIVE_INFINITY; var source = k
                for (f in 0 until tempos) { val s = ending[f] + move[k][f]; if (s > top) { top = s; source = f } }
                from[t][k] = source.toByte()
                // Place q of the beat at frame t lives in cell (q - t) mod length.
                ring[Math.floorMod(-t, length)] = top
                val share = length / BEAT_SHARE.toDouble()
                for (q in 0 until length) { val cell = Math.floorMod(q - t, length); ring[cell] += if (q < share) on else off; if (ring[cell] > best) best = ring[cell] }
            }
            if (t % 256 == 0) for (ring in rings) for (i in ring.indices) ring[i] -= best
        }
        // Back from the best end.
        var tempo = 0; var place = 0; var top = Double.NEGATIVE_INFINITY
        for (k in 0 until tempos) { val length = SHORTEST + k; for (q in 0 until length) { val v = rings[k][Math.floorMod(q - (n - 1), length)]; if (v > top) { top = v; tempo = k; place = q } } }
        val found = ArrayList<Int>(); var t = n - 1 - place
        while (t >= 0) { found.add(t); val k = from[t][tempo].toInt(); tempo = k; t -= SHORTEST + k }
        found.reverse()
        if (found.size < 8) return null
        // Each beat goes to the peak of the network's answer next to it; where there is none, it goes where its neighbours say.
        val exact = DoubleArray(found.size) { peak(logits, found[it]) }
        for (i in exact.indices) if (exact[i].isNaN()) {
            var a = i - 1; while (a >= 0 && exact[a].isNaN()) a--
            var b = i + 1; while (b < exact.size && exact[b].isNaN()) b++
            exact[i] = when {
                a >= 0 && b < exact.size -> exact[a] + (exact[b] - exact[a]) * (i - a) / (b - a)
                a >= 1 -> exact[a] + (exact[a] - exact[a - 1]) * (i - a)
                else -> found[i].toDouble()
            }
        }
        // A beat before the first clear one keeps the tempo of those after it.
        val first = (0 until exact.size).firstOrNull { peak(logits, found[it]).isNaN().not() } ?: 0
        if (first > 0 && first + 8 < exact.size) { val p = (exact[first + 8] - exact[first]) / 8; for (i in first - 1 downTo 0) exact[i] = exact[i + 1] - p }
        val smooth = smooth(exact)
        return smooth.filter { it >= 0 }.map { it / FPS }.toDoubleArray()
    }

    private fun peak(logits: FloatArray, at: Int): Double {
        var best = -1; var top = -2.5f
        for (k in max(1, at - 3)..min(logits.size - 2, at + 3)) if (logits[k] > top && logits[k] >= logits[k - 1] && logits[k] >= logits[k + 1]) { top = logits[k]; best = k }
        if (best < 0) return Double.NaN
        val a = logits[best - 1].toDouble(); val b = logits[best].toDouble(); val c = logits[best + 1].toDouble(); val bend = a - 2 * b + c
        return best + if (bend < -1e-6) (.5 * (a - c) / bend).coerceIn(-.5, .5) else 0.0
    }

    /** Frames are 20 ms apart, which is coarse for a mix: each beat is moved toward the straight line through the eight around it. */
    private fun smooth(x: DoubleArray): DoubleArray {
        val out = DoubleArray(x.size)
        for (i in x.indices) {
            val from = max(0, i - 4); val to = min(x.size - 1, i + 4); val n = to - from + 1
            var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
            for (k in from..to) { val a = (k - i).toDouble(); sx += a; sy += x[k]; sxx += a * a; sxy += a * x[k] }
            val slope = (n * sxy - sx * sy) / (n * sxx - sx * sx)
            out[i] = .25 * x[i] + .75 * (sy - slope * sx) / n
        }
        for (i in 1 until out.size) if (out[i] <= out[i - 1]) out[i] = out[i - 1] + 1
        return out
    }

    private class Fit(val perBar: Int, val places: IntArray, val chance: DoubleArray, val likelihood: Double, val reasons: Map<Int, String>)

    private fun count(times: DoubleArray, down: FloatArray, e: BarEvidence?, lines: DoubleArray?, perBar: Int): Fit {
        val n = times.size
        // How much the music is in favour of each beat being the first of a bar.
        val network = DoubleArray(n) { i ->
            val c = (times[i] * FPS).roundToInt(); var top = -8f
            for (k in max(0, c - 2)..min(down.size - 1, c + 2)) top = max(top, down[k])
            top.toDouble().coerceIn(-5.0, 5.0)
        }
        val words = DoubleArray(n)
        // Singers come in with the bar or a little before it: a line speaks for the beat that it starts on or runs into.
        lines?.forEach { s -> val i = times.indexOfFirst { it >= s - .08 }; if (i >= 0 && times[i] - s < .9 * (if (i > 0) times[i] - times[i - 1] else .5)) words[i] = 1.0 }
        val one = DoubleArray(n) { i -> NETWORK * network[i] + (e?.let { DRUMS * (it.kick[i] - it.snare[i]) + HARMONY * it.harmony[i] + SECTIONS * it.energy[i] } ?: 0.0) + WORDS * words[i] }
        // Each bar has one first beat: what counts is how much it stands out from the others near it.
        val lead = DoubleArray(n) { i -> val from = max(0, i - perBar + 1); val to = min(n - 1, i + perBar - 1); one[i] - (from..to).sumOf { one[it] } / (to - from + 1) }
        val emission = DoubleArray(n) { BELIEF * lead[it] * perBar / (perBar - 1.0) }

        // The best path.
        val score = DoubleArray(perBar) { 0.0 }; val back = Array(n) { IntArray(perBar) }
        for (i in 0 until n) {
            val next = DoubleArray(perBar); val best = score.indices.maxByOrNull { score[it] }!!
            for (k in 0 until perBar) {
                val before = Math.floorMod(k - 1, perBar)
                val stay = score[before]; val jump = score[best] + JUMP * BELIEF
                if (i == 0) { next[k] = 0.0; back[i][k] = before } else if (stay >= jump) { next[k] = stay; back[i][k] = before } else { next[k] = jump; back[i][k] = best }
                if (k == 0) next[k] += emission[i]
            }
            next.copyInto(score)
        }
        val places = IntArray(n); places[n - 1] = score.indices.maxByOrNull { score[it] }!!
        for (i in n - 1 downTo 1) places[i - 1] = back[i][places[i]]

        // The chance of every place at every beat, over all paths (forward and backward sums).
        val jump = exp(JUMP * BELIEF); val stay = 1 - jump * (perBar - 1)
        val forward = Array(n) { DoubleArray(perBar) }; var total = 0.0
        for (i in 0 until n) {
            var sum = 0.0
            for (k in 0 until perBar) {
                var v = if (i == 0) 1.0 / perBar else { val before = Math.floorMod(k - 1, perBar); forward[i - 1][before] * stay + (1 - forward[i - 1][before]) * jump }
                if (k == 0) v *= exp(emission[i])
                forward[i][k] = v; sum += v
            }
            for (k in 0 until perBar) forward[i][k] /= sum
            total += ln(sum)
        }
        val chance = DoubleArray(n); var behind = DoubleArray(perBar) { 1.0 }
        for (i in n - 1 downTo 0) {
            var sum = 0.0
            for (k in 0 until perBar) sum += forward[i][k] * behind[k]
            chance[i] = forward[i][places[i]] * behind[places[i]] / sum
            if (i > 0) {
                val seen = DoubleArray(perBar) { behind[it] * if (it == 0) exp(emission[i]) else 1.0 }; val all = seen.sum()
                val now = DoubleArray(perBar) { k -> val after = (k + 1) % perBar; seen[after] * stay + (all - seen[after]) * jump }
                val scale = now.sum(); for (k in now.indices) now[k] /= scale
                behind = now
            }
        }
        val reasons = (1 until n).filter { places[it] != (places[it - 1] + 1) % perBar }.associateWith { i ->
            "the bar of ${places[i - 1] + 1} beats ends here: the evidence after it outweighs the count before by ${"%.1f".format(java.util.Locale.ROOT, (i until min(n, i + 32)).sumOf { if (places[it] == 0) emission[it] else 0.0 })}"
        }
        return Fit(perBar, places, chance, total, reasons)
    }

    /** The beat that opens a phrase of eight bars: where the sound changes, with a preference for the first bar and for the one on which the drums come in. */
    private fun phrase(fit: Fit, e: BarEvidence?, n: Int): Int {
        val ones = (0 until n).filter { fit.places[it] == 0 }
        if (ones.size < 8) return ones.firstOrNull() ?: -1
        if (e == null) return ones.first()
        // Each clear change of the sound votes for the phrase that it would open. The first bar and the entry of the drums have votes of their own.
        val votes = DoubleArray(8)
        for ((b, i) in ones.withIndex()) if (e.energy[i] > 1.3) votes[b % 8] += e.energy[i] - .6
        val entry = ones.indexOfFirst { i -> (i until min(n, i + fit.perBar * 2)).map { e.kick[it] }.average() > -.2 }.coerceAtLeast(0)
        votes[0] += 2.0; votes[entry % 8] += 1.5
        val best = votes.indices.maxByOrNull { votes[it] }!!
        return ones[best]
    }
}
