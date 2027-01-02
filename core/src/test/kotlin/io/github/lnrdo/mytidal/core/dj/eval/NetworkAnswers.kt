package io.github.lnrdo.mytidal.core.dj.eval

import io.github.lnrdo.mytidal.core.dj.neural.LogMel
import io.github.lnrdo.mytidal.core.dj.neural.Resampler
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * What the real Beat This! network answered for each song of the meter: its chance of a beat and of a downbeat, as logits, 50 times a second. They were recorded
 * on a PC with tools/model/record_meter_logits.py, because the tests have no runtime for the network.
 */
object NetworkAnswers {
    class Answer(val beat: FloatArray, val down: FloatArray)

    private val all: Map<String, Answer> by lazy {
        val stream = NetworkAnswers::class.java.getResourceAsStream("/djai/meter_logits.bin.gz") ?: return@lazy emptyMap()
        DataInputStream(GZIPInputStream(stream).buffered()).use { s ->
            check(s.readInt() == SynthSongs.VERSION) { "the recorded answers are for other songs: run tools/model/record_meter_logits.py again" }
            buildMap { repeat(s.readInt()) {
                val id = s.readUTF(); val n = s.readInt()
                fun series() = ByteArray(n).also(s::readFully).let { b -> FloatArray(n) { b[it] / 8f } }
                put(id, Answer(series(), series()))
            } }
        }
    }

    fun of(song: SynthSong): Answer? = all[song.id]
}

/** Writes the spectrogram of each song for the recorder. It runs only when DJAI_MELS names a folder. */
class MeterSpectrograms {
    @Test fun export() {
        val folder = System.getenv("DJAI_MELS"); assumeTrue(folder != null)
        val bytes = File("../app/src/main/assets/beatthis/mel_fb_513x128.bin").readBytes()
        val bank = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }
        File(folder!!).mkdirs()
        File(folder, "version").writeText(SynthSongs.VERSION.toString())
        SynthSongs.all().parallelStream().forEach { song ->
            val (spect, _) = LogMel(bank).compute(Resampler.resample(song.audio(), SynthSongs.RATE, LogMel.SAMPLE_RATE))
            val out = ByteBuffer.allocate(spect.size * 4).order(ByteOrder.LITTLE_ENDIAN); out.asFloatBuffer().put(spect)
            File(folder, song.id + ".mel").writeBytes(out.array())
        }
    }
}
