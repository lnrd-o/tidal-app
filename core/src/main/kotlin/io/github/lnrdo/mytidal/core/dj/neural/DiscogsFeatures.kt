package io.github.lnrdo.mytidal.core.dj.neural

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The input of Discogs-EffNet, as Essentia computes it: mono audio at 16 kHz, frames of 512 samples every 256 with a Hann window, the first one centred on the
 * first sample, the magnitude of their transform, 96 mel bands (Slaney's scale, each of unit area) up to 8 kHz, and log10(1 + 10000 x). The network takes patches
 * of 128 frames, about two seconds.
 */
object DiscogsFeatures {
    const val SAMPLE_RATE = 16_000
    const val FFT = 512
    const val HOP = 256
    const val BINS = FFT / 2 + 1
    const val BANDS = 96
    const val PATCH = 128
    const val PATCH_HOP = 62

    private val window = DoubleArray(FFT) { 0.5 - 0.5 * cos(2 * PI * it / (FFT - 1)) }
    private val cosTable = DoubleArray(FFT / 2) { cos(2 * PI * it / FFT) }
    private val sinTable = DoubleArray(FFT / 2) { -sin(2 * PI * it / FFT) }
    private val reversed = IntArray(FFT) { Integer.reverse(it) ushr 23 }

    private fun mel(hz: Double) = if (hz < 1000) hz * 3 / 200 else 15 + ln(hz / 1000) * 27 / ln(6.4)
    private fun hertz(mel: Double) = if (mel < 15) mel * 200 / 3 else 1000 * exp((mel - 15) * ln(6.4) / 27)

    private class Band(val from: Int, val weights: DoubleArray)

    private val bands: List<Band> = run {
        val top = mel(SAMPLE_RATE / 2.0)
        val edges = DoubleArray(BANDS + 2) { hertz(top * it / (BANDS + 1)) }
        List(BANDS) { b ->
            val all = DoubleArray(BINS) { k ->
                val hz = k * SAMPLE_RATE.toDouble() / FFT
                max(0.0, min((hz - edges[b]) / (edges[b + 1] - edges[b]), (edges[b + 2] - hz) / (edges[b + 2] - edges[b + 1]))) * 2 / (edges[b + 2] - edges[b])
            }
            val from = all.indexOfFirst { it > 0 }.coerceAtLeast(0); val until = all.indexOfLast { it > 0 } + 1
            Band(from, if (until > from) all.copyOfRange(from, until) else DoubleArray(0))
        }
    }

    fun frames(samples: Int): Int = if (samples < FFT / 2) 0 else 1 + (samples - FFT / 2) / HOP

    fun patches(samples: Int): Int = frames(samples).let { if (it < PATCH) 0 else 1 + (it - PATCH) / PATCH_HOP }

    /** Patch [index] of [audio]: 128 rows of 96 bands, written into [out] from [at]. Only these frames are computed, so a long song can be read in samples. */
    fun patch(audio: FloatArray, index: Int, out: FloatArray = FloatArray(PATCH * BANDS), at: Int = 0): FloatArray {
        val re = DoubleArray(FFT); val im = DoubleArray(FFT); val magnitude = DoubleArray(BINS)
        for (row in 0 until PATCH) {
            val start = (index * PATCH_HOP + row) * HOP - FFT / 2
            java.util.Arrays.fill(im, 0.0)
            for (i in 0 until FFT) re[reversed[i]] = (if (start + i in audio.indices) audio[start + i] else 0f) * window[i]
            fft(re, im)
            for (k in 0 until BINS) magnitude[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            for (b in 0 until BANDS) {
                val band = bands[b]
                var sum = 0.0
                for (k in band.weights.indices) sum += magnitude[band.from + k] * band.weights[k]
                out[at + row * BANDS + b] = log10(1 + 10_000 * sum).toFloat()
            }
        }
        return out
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        var size = 2
        while (size <= FFT) {
            val half = size / 2; val step = FFT / size
            var start = 0
            while (start < FFT) {
                for (j in 0 until half) {
                    val c = cosTable[j * step]; val s = sinTable[j * step]
                    val a = start + j; val b = a + half
                    val tr = re[b] * c - im[b] * s; val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += size
            }
            size *= 2
        }
    }
}
