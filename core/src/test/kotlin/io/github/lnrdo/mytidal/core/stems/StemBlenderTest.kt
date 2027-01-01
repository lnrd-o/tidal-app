package io.github.lnrdo.mytidal.core.stems

import io.github.lnrdo.mytidal.core.dj.neural.SincKernel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/** The mix of the stems is made on the song itself: what the listener does not touch must come out as it was. */
class StemBlenderTest {
    private val n = 44_100 * 6

    /** Four stems that are unlike each other, each of one channel used for both. */
    private fun parts(n: Int): Array<FloatArray> {
        val rng = java.util.Random(7)
        var slow = 0.0
        return arrayOf(
            FloatArray(n) { i -> (.2 * sin(2 * PI * (300 + 40 * sin(2 * PI * 3.0 * i / 44_100)) * i / 44_100)).toFloat() },
            FloatArray(n) { i -> (rng.nextGaussian() * .08 * Math.exp(-(i % 15_000) / 900.0)).toFloat() },
            FloatArray(n) { i -> (.25 * sin(2 * PI * (55 + (i / 30_000) * 7) * i / 44_100)).toFloat() },
            FloatArray(n) { slow += .2 * (rng.nextGaussian() * .1 - slow); slow.toFloat() },
        )
    }

    private class Kept(val parts: Array<FloatArray>, val quantize: Boolean = false) : StemSamples {
        var reads = 0
        override fun read(stem: Int, channel: Int, from: Long, count: Int, into: FloatArray) {
            reads++
            for (i in 0 until count) {
                val p = from + i
                val v = if (p in 0 until parts[stem].size) parts[stem][p.toInt()] else 0f
                into[i] = if (quantize) Math.round(v * 16384f) / 16384f else v
            }
        }
    }

    private fun song(parts: Array<FloatArray>) = FloatArray(parts[0].size) { i -> parts.sumOf { it[i].toDouble() }.toFloat() }

    /** Plays [song] from frame [begin], which the player believes to be [said], in blocks; returns one channel. */
    private fun play(blender: StemBlender, song: FloatArray, stems: StemSamples, levels: FloatArray, begin: Int = 0, said: Int = begin, on: (Int) -> Boolean = { true }): FloatArray {
        val out = FloatArray(song.size - begin)
        val block = 1152
        var at = 0
        while (at < out.size) {
            val m = minOf(block, out.size - at)
            val buffer = FloatArray(m * 2) { song[begin + at + it / 2] }
            if (blender.idle(on(at))) blender.passed(buffer, m) else blender.process(buffer, m, (said + at).toLong(), stems, levels, on(at))
            for (i in 0 until m) out[at + i] = buffer[2 * i]
            at += m
        }
        return out
    }

    /** How far [out], which is [late] frames late, is below [wanted], in dB, from [from] on. */
    private fun error(out: FloatArray, wanted: (Int) -> Float, late: Int, from: Int): Double {
        var e = 0.0; var p = 0.0
        for (i in from until out.size) { val w = wanted(i - late).toDouble(); e += (out[i] - w) * (out[i] - w); p += w * w }
        return 10 * log10(e / p + 1e-20)
    }

    @Test fun withEveryStemAtFullTheSongIsHeardExactlyAsItIs() {
        val parts = parts(n); val x = FloatArray(n).also { s -> song(parts).forEachIndexed { i, v -> s[i] = Math.round(v * 32768f).coerceIn(-32768, 32767) / 32768f } }
        val blender = StemBlender(44_100)
        val stems = Kept(parts, quantize = true)
        val out = play(blender, x, stems, floatArrayOf(1f, 1f, 1f, 1f))
        assertTrue(blender.onTheSong)
        for (i in 20_000 until n) assertEquals(x[i - blender.delay], out[i], 0f)
    }

    @Test fun aMutedVoiceLeavesEverythingElseOfTheSong() {
        val parts = parts(n)
        // What the separation lost: the song has it, and no stem does.
        val air = FloatArray(n) { i -> (.02 * sin(2 * PI * 17_000.0 * i / 44_100)).toFloat() }
        val x = song(parts).also { for (i in it.indices) it[i] += air[i] }
        val blender = StemBlender(44_100)
        val out = play(blender, x, Kept(parts, true), floatArrayOf(0f, 1f, 1f, 1f))
        val kept = error(out, { parts[1][it] + parts[2][it] + parts[3][it] + air[it] }, blender.delay, 20_000)
        assertTrue("error $kept dB", kept < -60)
        // A solo is only its stem.
        val solo = StemBlender(44_100)
        val alone = play(solo, x, Kept(parts, true), floatArrayOf(1f, 0f, 0f, 0f))
        assertTrue(error(alone, { parts[0][it] }, solo.delay, 20_000) < -60)
    }

    @Test fun aPlaceThatThePlayerGotWrongIsFound() {
        val parts = parts(n); val x = song(parts)
        for (wrong in intArrayOf(-4096, -1, 37, 9001)) {
            val begin = 60_000
            val blender = StemBlender(44_100)
            val out = play(blender, x, Kept(parts, true), floatArrayOf(0f, 1f, 1f, 1f), begin, begin - wrong)
            assertTrue("off by $wrong", blender.onTheSong)
            assertEquals(wrong, blender.offset)
            val e = error(out, { val p = begin + it; parts[1][p] + parts[2][p] + parts[3][p] }, blender.delay, 30_000)
            assertTrue("off by $wrong: $e dB", e < -60)
        }
    }

    @Test fun stemsOfAnotherSongAreNotTakenOutOfThisOne() {
        val parts = parts(n); val rng = java.util.Random(1)
        val x = FloatArray(n) { (rng.nextGaussian() * .1).toFloat() }
        val blender = StemBlender(44_100)
        val out = play(blender, x, Kept(parts), floatArrayOf(0f, 1f, 1f, 1f))
        assertFalse(blender.onTheSong)
        assertTrue(error(out, { parts[1][it] + parts[2][it] + parts[3][it] }, blender.delay, 30_000) < -60)
    }

    @Test fun aSongAtAnotherRateKeepsItsOwnHighs() {
        val parts = parts(n); val rate = 96_000
        val frames = (n.toLong() * rate / 44_100).toInt()
        // The same stems at 96 kHz, made by the kernel in double precision, and a tone that 44.1 kHz cannot hold.
        val kernel = SincKernel(44_100, rate)
        fun up(x: FloatArray) = FloatArray(frames) { o ->
            val row = kernel.weights[kernel.phaseOf(o.toLong())]; val c = kernel.centreOf(o.toLong()).toInt()
            var sum = 0.0; var w = 0.0
            for (t in row.indices) { val p = c - kernel.half + t; w += row[t]; if (p in x.indices) sum += x[p] * row[t] }
            (sum / w).toFloat()
        }
        val high = parts.map(::up)
        val x = FloatArray(frames) { i -> (high.sumOf { it[i].toDouble() } + .02 * sin(2 * PI * 30_000.0 * i / rate)).toFloat() }
        val blender = StemBlender(rate)
        val begin = 100_000
        val out = play(blender, x, Kept(parts, true), floatArrayOf(0f, 1f, 1f, 1f), begin, begin - 3000)
        assertEquals(3000, blender.offset)
        val e = error(out, { val p = begin + it; (high[1][p] + high[2][p] + high[3][p] + .02 * sin(2 * PI * 30_000.0 * p / rate)).toFloat() }, blender.delay, 60_000)
        assertTrue("error $e dB", e < -60)
    }

    @Test fun turningTheMixOnAndOffDoesNotClick() {
        val x = FloatArray(n) { i -> (.5 * sin(2 * PI * 200.0 * i / 44_100)).toFloat() }
        val parts = Array(4) { s -> if (s == 2) x else FloatArray(n) }
        val out = play(StemBlender(44_100), x, Kept(parts), floatArrayOf(1f, 1f, 1f, 1f)) { it / 30_000 % 2 == 1 }
        // The steepest step of the tone itself is .0143.
        for (i in 1 until n) assertTrue("step at $i: ${abs(out[i] - out[i - 1])}", abs(out[i] - out[i - 1]) < .025f)
    }

    @Test fun onlyTheStemsThatChangeTheSongAreRead() {
        val parts = parts(n); val x = song(parts)
        val all = Kept(parts); play(StemBlender(44_100), x, all, floatArrayOf(1f, 1f, 1f, 1f))
        val one = Kept(parts); play(StemBlender(44_100), x, one, floatArrayOf(0f, 1f, 1f, 1f))
        val blocks = n / 1152
        // The mix of the stems alone would read eight channels for every block.
        assertTrue("${all.reads} reads", all.reads < blocks)
        assertTrue("${one.reads} reads", one.reads < blocks * 3)
    }
}
