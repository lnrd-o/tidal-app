package io.github.lnrdo.mytidal.core.dj.eval

import io.github.lnrdo.mytidal.core.dj.BeatAnalysis
import io.github.lnrdo.mytidal.core.dj.OnsetEnvelope
import io.github.lnrdo.mytidal.core.dj.PcmRing
import io.github.lnrdo.mytidal.core.dj.PhraseOrigin
import kotlin.math.ceil

/**
 * The count of 1.6.0, as the phone made it: a new grid every two seconds from the last twenty, the bar read from the last 64 beats, and the count of the moment
 * taken from the newest grid. Before the first grid (at ten seconds) that one is carried back. It is only a yes or a no about the bar, read here as .9 and .3.
 */
object BaselineCounter : Counter {
    override fun count(song: SynthSong): BeatCount? {
        val rate = SynthSongs.RATE; val audio = song.audio()
        val ring = PcmRing(50 * rate, rate); val envelope = OnsetEnvelope(rate); envelope.reset(0)
        val fps = rate.toDouble() / OnsetEnvelope.HOP
        val step = 2 * rate
        val times = ArrayList<Double>(); val inBar = ArrayList<Int>(); val sure = ArrayList<Double>()
        var firstHit: Double? = null; var origin: Double? = null; var perBar = 4; var last: BeatAnalysis? = null
        var fed = 0
        val stereo = FloatArray(step * 2); val mono = FloatArray(step)
        fun emit(grid: BeatAnalysis, from: Double, to: Double) {
            var j = ceil((from - grid.anchorSample) / grid.periodSamples).toLong()
            while (true) {
                val at = grid.anchorSample + j * grid.periodSamples
                if (at >= to) return
                // A beat that two grids both claim is one beat.
                if (times.isEmpty() || at / rate - times.last() > .5 * grid.periodSamples / rate) {
                    times.add(at / rate); inBar.add(Math.floorMod(j + grid.beatsSinceDownbeat, grid.beatsPerBar.toLong()).toInt()); sure.add(if (grid.barKnown) .9 else .3)
                }
                j++
            }
        }
        while (fed < audio.size) {
            val n = minOf(step, audio.size - fed)
            for (i in 0 until n) { mono[i] = audio[fed + i]; stereo[2 * i] = mono[i]; stereo[2 * i + 1] = mono[i] }
            ring.write(stereo, n); envelope.feed(mono, n)
            val before = fed; fed += n
            if (fed < 10 * rate) continue
            val (tail, first) = envelope.tail((fps * 20).toInt())
            val tracked = BaselineBeatTracker.analyze(tail, envelope.timeOf(first), rate, kick = envelope.lowTail((fps * 20).toInt()))
            if (tracked != null) {
                if (firstHit == null) envelope.head((fps * 24).toInt())?.let { firstHit = PhraseOrigin.detect(it, envelope.timeOf(0), tracked, rate) }
                val grid = BaselineBarFinder.refine(ring, tracked, firstHit ?: ring.oldest().toDouble(), firstHit)
                if (last == null) emit(grid, 0.0, before.toDouble())
                last = grid; perBar = grid.beatsPerBar
                val hit = firstHit
                if (origin == null && hit != null && (grid.barKnown || fed >= 24 * rate)) origin = BaselineBarFinder.origin(grid, hit)
            }
            last?.let { emit(it, before.toDouble(), fed.toDouble()) }
        }
        if (times.isEmpty()) return null
        val phrase = origin?.let { Metrics.nearest(times.toDoubleArray(), it / rate) } ?: -1
        return BeatCount(times.toDoubleArray(), IntArray(inBar.size) { inBar[it] % perBar }, perBar, sure.toDoubleArray(), phrase)
    }
}
