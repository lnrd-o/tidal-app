package io.github.lnrdo.mytidal.stems

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.core.stems.Stem
import io.github.lnrdo.mytidal.core.stems.StemBlender
import io.github.lnrdo.mytidal.core.stems.StemSamples
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The stems mix of the app, as the listener set it: on or off, and the level, mute and solo of each stem. It stays on for every song that has stems until the
 * listener turns it off, so the player of the app plays the mix: pausing, seeking, the notification and the next song work as always.
 */
object StemSwitch {
    @Volatile var store: StemStore? = null

    /** For each player, the offset that it adds to the positions of the stream that it plays (the audio processors see the shifted ones). */
    val streamOffsets = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    /** The place at which each player started its stream: the song and the milliseconds. The tap of D'JAI takes it. */
    val starts = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, Double>>()

    /** What a transition of D'JAI does with the stems of the song of each player. */
    val rides = java.util.concurrent.ConcurrentHashMap<Int, io.github.lnrdo.mytidal.core.stems.StemRide>()
    @Volatile var enabled = false
    @Volatile var gains = floatArrayOf(1f, 1f, 1f, 1f)
        private set
    @Volatile var muted = 0
        private set
    @Volatile var solo = -1
        private set

    /** Sets the mix: [levels] for each stem, [mutedBits] with a bit for each muted stem, and the soloed stem or -1. */
    fun set(levels: FloatArray, mutedBits: Int, soloStem: Int) {
        gains = FloatArray(4) { levels.getOrElse(it) { 1f }.coerceIn(0f, 1.5f) }
        muted = mutedBits
        solo = soloStem
    }

    /** What each stem is heard at now. */
    fun target(stem: Int): Float = if (solo >= 0) (if (stem == solo) gains[stem] else 0f) else if (muted and (1 shl stem) != 0) 0f else gains[stem]

    fun encode(levels: FloatArray, mutedBits: Int, soloStem: Int) = levels.joinToString(",") + ";" + mutedBits + ";" + soloStem

    /** The mix kept in the settings by [encode]; the default (all at 100%) when it cannot be read. */
    fun decode(text: String): Triple<FloatArray, Int, Int> = runCatching {
        val parts = text.split(';')
        Triple(parts[0].split(',').map { it.toFloat() }.toFloatArray(), parts[1].toInt(), parts[2].toInt())
    }.getOrElse { Triple(floatArrayOf(1f, 1f, 1f, 1f), 0, -1) }
}

/** The stems of one song, read from their files at any place. */
private class StemReader(store: StemStore, id: String) : StemSamples {
    private val frames = store.length(id)
    private val scale = store.gain(id) / 32768f
    private val files = Array(4) { s -> Array(2) { c -> RandomAccessFile(store.file(id, Stem.entries[s], c), "r") } }
    private var bytes = ByteBuffer.allocateDirect(0)
    private var shorts = ShortArray(0)

    override fun read(stem: Int, channel: Int, from: Long, count: Int, into: FloatArray) {
        // What lies before the song and after it is silence.
        val first = from.coerceIn(0L, frames.toLong()); val end = (from + count).coerceIn(first, frames.toLong())
        val n = (end - first).toInt(); val lead = (first - from).toInt().coerceIn(0, count)
        java.util.Arrays.fill(into, 0, lead, 0f)
        var got = 0
        if (n > 0) {
            if (bytes.capacity() < n * 2) { bytes = ByteBuffer.allocateDirect(n * 2 + 8192).order(ByteOrder.LITTLE_ENDIAN); shorts = ShortArray(n + 4096) }
            bytes.clear(); bytes.limit(n * 2)
            var at = first * 2L
            while (bytes.hasRemaining()) { val read = files[stem][channel].channel.read(bytes, at); if (read <= 0) break; at += read }
            bytes.flip()
            got = bytes.remaining() / 2
            bytes.asShortBuffer().get(shorts, 0, got)
            for (i in 0 until got) into[lead + i] = shorts[i] * scale
        }
        java.util.Arrays.fill(into, lead + got, count, 0f)
    }

    fun close() = files.forEach { s -> s.forEach { runCatching { it.close() } } }
}

/**
 * Replaces the audio of a song that has stems with the mix of [StemSwitch] while it is on. It knows the song and the place from what the player tells it when
 * a stream starts (the period and its position), and counts the samples from there. The mix itself is made by [StemBlender], on the song as it was decoded.
 * When off, the audio passes through unchanged.
 */
@UnstableApi
class StemProcessor(private val slot: Int) : BaseAudioProcessor() {
    private var encoding = C.ENCODING_PCM_16BIT
    private var rate = 44_100
    private var blenderRate = 0
    private var frame = 0L
    /** The position that the stream started at, as the player gave it (shifted), until [frame] is worked out from it at the first samples. */
    private var startUs = -1L
    private var song: String? = null
    private var reader: StemReader? = null
    private var lookAgain = 0L
    private var blender: StemBlender? = null
    private var mix = FloatArray(0)
    private val levels = FloatArray(4)
    private var told = ""

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.channelCount != 2 || (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)) return AudioFormat.NOT_SET
        encoding = inputAudioFormat.encoding
        rate = inputAudioFormat.sampleRate
        if (blender == null || blenderRate != rate) { blender = StemBlender(rate); blenderRate = rate }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        val timeline = streamMetadata.timeline
        val uid = streamMetadata.periodUid
        var id: String? = null
        val offsetUs = streamMetadata.positionOffsetUs
        if (uid != null && !timeline.isEmpty) {
            val index = timeline.getIndexOfPeriod(uid)
            if (index != C.INDEX_UNSET) {
                val period = timeline.getPeriod(index, Timeline.Period())
                id = timeline.getWindow(period.windowIndex, Timeline.Window()).mediaItem.mediaId
            }
        }
        if (id != song) { reader?.close(); reader = null; song = id; lookAgain = 0 }
        startUs = offsetUs
        blender?.reset()
        told = ""
        Log.i("OpenTuneStems", "player $slot: ${id ?: "no song"}")
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        if (startUs >= 0) {
            // The player's offset is taken here and not at the flush: for the next song it is set between the two.
            val offset = StemSwitch.streamOffsets[slot] ?: 0L
            var position = startUs - offset
            if (position < 0 || position > DAY_US) position = (startUs % FIRST_OFFSET_US).coerceAtLeast(0)
            frame = position * rate / 1_000_000L
            lookAgain = minOf(lookAgain, frame)
            startUs = -1
            song?.let { StemSwitch.starts[slot] = it to position / 1000.0 }
            Log.i("OpenTuneStems", "player $slot: $song from ${position / 1000} ms")
        }
        val bytes = if (encoding == C.ENCODING_PCM_16BIT) 2 else 4
        val frames = size / (2 * bytes)
        val blend = blender
        val ms = frame * 1000.0 / rate
        val ride = StemSwitch.rides[slot]?.takeIf { it.song == song && it.active(ms) }
        val listener = StemSwitch.enabled
        val on = listener || ride != null
        val out = replaceOutputBuffer(size)
        // While the mix fades out after it was turned off, it is still made.
        val stems = if (blend != null && (on || !blend.idle(on))) readerFor(frame) else null
        if (mix.size < frames * 2) mix = FloatArray(frames * 2)
        val short = encoding == C.ENCODING_PCM_16BIT
        if (reader != null || stems != null) {
            val at = inputBuffer.position()
            if (short) for (i in 0 until frames * 2) mix[i] = inputBuffer.getShort(at + 2 * i) * (1f / 32768f) else for (i in 0 until frames * 2) mix[i] = inputBuffer.getFloat(at + 4 * i)
        }
        // A failure in the mix must not stop the music: the song plays as it is then.
        val mixed = stems != null && blend != null && runCatching {
            for (s in 0 until 4) levels[s] = (if (listener) StemSwitch.target(s) else 1f) * (ride?.level(s, ms) ?: 1f)
            blend.process(mix, frames, frame, stems, levels, on)
        }.onFailure { Log.w("OpenTuneStems", "the stems mix failed", it); reader?.close(); reader = null; blend.reset(); lookAgain = frame + rate * 30L }.isSuccess
        if (!mixed) {
            if (reader != null) blend?.passed(mix, frames)
            out.put(inputBuffer)
        } else {
            inputBuffer.position(inputBuffer.limit())
            // Rounded to the nearest: a song that the mix leaves as it is comes out with the very same samples.
            if (short) for (i in 0 until frames * 2) out.putShort(Math.round(mix[i] * 32768f).coerceIn(-32768, 32767).toShort()) else for (i in 0 until frames * 2) out.putFloat(mix[i])
            val now = if (blend!!.onTheSong) "on the song itself, ${blend.offset} frames from where the player said" else "from the stems alone"
            if (now != told) { told = now; Log.i("OpenTuneStems", "player $slot: the mix of $song is made $now") }
        }
        out.flip()
        frame += frames
    }

    /** The reader of the song's stems, or null while it has none (looked for again every few seconds: they may be made while the song plays). */
    private fun readerFor(at: Long): StemReader? {
        reader?.let { return it }
        if (at < lookAgain) return null
        lookAgain = at + rate * 3L
        val store = StemSwitch.store ?: return null
        val id = song ?: return null
        if (!store.has(id)) return null
        return runCatching { StemReader(store, id) }.getOrNull()?.also { reader = it }
    }

    override fun onReset() { reader?.close(); reader = null; song = null }

    private companion object {
        /** The player's first offset, in microseconds, used when it has not given one. */
        const val FIRST_OFFSET_US = 1_000_000_000_000L
        const val DAY_US = 86_400_000_000L
    }
}
