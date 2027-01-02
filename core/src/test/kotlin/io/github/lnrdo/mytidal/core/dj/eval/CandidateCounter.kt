package io.github.lnrdo.mytidal.core.dj.eval

import io.github.lnrdo.mytidal.core.dj.BarTrack
import io.github.lnrdo.mytidal.core.dj.BarTracker
import io.github.lnrdo.mytidal.core.dj.neural.LogMel
import io.github.lnrdo.mytidal.core.dj.neural.Resampler
import java.util.Random
import kotlin.math.abs

fun BarTrack.toCount() = BeatCount(DoubleArray(beats.size) { beats.timeMs(it) / 1000 }, IntArray(beats.size) { beats.inBar(it) }, beats.perBar, DoubleArray(beats.size) { beats.confidence(it) }, beats.phraseAt, reasons)

/** The count of 1.7.0, from what the real network answered for the song and from its audio, as the phone does it. */
object CandidateCounter : Counter {
    override fun count(song: SynthSong): BeatCount? {
        val answer = NetworkAnswers.of(song) ?: error("no answer of the network for ${song.id}: run tools/model/record_meter_logits.py")
        val audio = Resampler.resample(song.audio(), SynthSongs.RATE, LogMel.SAMPLE_RATE)
        return BarTracker.track(answer.beat, answer.down, audio, LogMel.SAMPLE_RATE)?.toCount()
    }
}

/** The same search on made-up answers: a network that is right most of the time, misses one beat in ten, and hears a downbeat where there is none one time in eight. */
object CurveCounter : Counter {
    override fun count(song: SynthSong): BeatCount? {
        val t = song.truth; val random = Random(song.id.hashCode().toLong()); val n = ((t.beats.last() + 1.5) * BarTracker.FPS).toInt()
        fun noise() = FloatArray(n) { (-5 + random.nextGaussian() * .8).toFloat() }
        val beat = noise(); val down = noise()
        fun put(curve: FloatArray, at: Double, height: Double) { for (k in -3..3) { val f = Math.round(at * BarTracker.FPS).toInt() + k; if (f in 0 until n) curve[f] = maxOf(curve[f], (height - 4 * abs(f - at * BarTracker.FPS)).toFloat()) } }
        for (i in t.beats.indices) {
            if (random.nextDouble() > .1) put(beat, t.beats[i] + random.nextGaussian() * .006, 2.5 + random.nextGaussian())
            if (t.inBar[i] == 0 && !t.ambiguous && random.nextDouble() > .25) put(down, t.beats[i], 1.5 + random.nextGaussian())
            else if (random.nextDouble() < .125) put(down, t.beats[i], 1.0 + random.nextGaussian())
        }
        return BarTracker.track(beat, down)?.toCount()
    }
}
