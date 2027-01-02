package io.github.lnrdo.mytidal.playback.dj

import kotlinx.coroutines.asCoroutineDispatcher

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import io.github.lnrdo.mytidal.core.dj.DjMixer
import io.github.lnrdo.mytidal.core.dj.MixKind
import io.github.lnrdo.mytidal.core.dj.PcmRing
import io.github.lnrdo.mytidal.core.dj.RingSource
import io.github.lnrdo.mytidal.playback.AudioSpectrum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where D'JAI is in the life of one transition. */
enum class DjPhase { OFF, WAITING, READING, PLANNED, MIXING }

/** What the interface shows about the mix. */
data class DjUi(
    val phase: DjPhase = DjPhase.OFF,
    val kind: MixKind? = null,
    /** The beats of the whole transition, the beats of the blend before the swap, and the fraction of the length at which the swap falls. */
    val beats: Int = 48,
    val blendBeats: Int = 32,
    val swap: Double = 2.0 / 3.0,
    val bpmOut: Double? = null,
    val bpmIn: Double? = null,
    val keyOut: String? = null,
    val keyIn: String? = null,
    val keyScore: Double = 0.5,
    /** The energy of the two tracks on a scale of 1 to 10, and how well the pair goes together from 0 to 1. */
    val energyOut: Double? = null,
    val energyIn: Double? = null,
    val match: Double? = null,
    /** The tempo factor applied to the incoming track. */
    val speed: Double = 1.0,
    /** Milliseconds until the transition starts. Zero while it runs. */
    val startsInMs: Long = 0,
    /** Length of the transition in milliseconds. */
    val lengthMs: Long = 0,
    /** Milliseconds until the next song has taken over, while the transition runs, measured from where the decks are. */
    val mixLeftMs: Long = 0,
    /** True while the music moves: the countdown stands still while the player is paused or waits for data. */
    val running: Boolean = false,
    val nextTitle: String? = null,
    /** True while an album plays. D'JAI is then off for the queue. */
    val album: Boolean = false,
    /** The title of the song that D'JAI moved to the next place because it matches better, and how well it matches. */
    val changed: String? = null,
    val changedMatch: Double? = null,
    /** The family of style of the song that plays and of the song that comes next, when known. */
    val genreOut: io.github.lnrdo.mytidal.core.dj.MusicGenre? = null,
    /** The ids of the song that plays and of the one that comes next, for correcting their genre. */
    val idOut: String? = null,
    val idIn: String? = null,
    val genreIn: io.github.lnrdo.mytidal.core.dj.MusicGenre? = null,
    /** How many of the next songs were listened to, out of how many. */
    val scouted: Int = 0,
    val scoutTotal: Int = 0,
    /** What the planned or running transition does besides the mix, for example ROLL and DROP. Empty when nothing. */
    val effects: String = "",
    /** The way of mixing that was chosen, its steps, and the step that runs now. */
    val recipe: io.github.lnrdo.mytidal.core.dj.Recipe? = null,
    val steps: List<io.github.lnrdo.mytidal.core.dj.MixStep> = emptyList(),
    val step: io.github.lnrdo.mytidal.core.dj.MixStep? = null,
    /** Why the songs go together: tempo, key, energy and style, each from 0 to 1, when known. */
    val tempoScore: Double? = null, val energyScore: Double? = null, val genreScore: Double? = null,
    /** The cue points of the two songs inside the transition, by its beats. */
    val cuesOut: List<MixCue> = emptyList(), val cuesIn: List<MixCue> = emptyList(),
    /** Where D'JAI leaves the song and enters the next one. Null where a cue of the listener says it. */
    val exit: io.github.lnrdo.mytidal.core.dj.Spot? = null, val entry: io.github.lnrdo.mytidal.core.dj.Spot? = null,
    /** The last transition that was made. */
    val last: LastMix? = null,
    /** Whether the planned mix is a golden one, what it is short of when it is not, and whether the listener chose the next song. */
    val gold: Boolean = false, val lack: io.github.lnrdo.mytidal.core.dj.Lack? = null, val pinned: Boolean = false,
)

data class MixCue(val kind: io.github.lnrdo.mytidal.core.dj.CueKind, val beat: Double)
data class LastMix(val recipe: io.github.lnrdo.mytidal.core.dj.Recipe, val from: String?, val to: String?, val match: Double?)

/** What the listener does by hand with the song that plays. */
sealed interface DeckAction {
    /** Goes to a place of the song. */
    data class Cue(val atMs: Long) : DeckAction
    /** Jumps so many beats forward, or back, without losing the beat. */
    data class Beats(val count: Int) : DeckAction
    /** Repeats so many beats from the last one. The same again lets go. */
    data class Loop(val beats: Double) : DeckAction
    /** Repeats while it is held, and then goes on from where the song would be. */
    data class Roll(val beats: Double) : DeckAction
    data object Release : DeckAction
}

data class DeckLoop(val beats: Double, val roll: Boolean)

/** The beats of the song that plays, by its own clock. */
data class SongGrid(val song: String, val anchorMs: Double, val periodMs: Double, val beatsPerBar: Int,
    /** The place in the bar of the beat at [anchorMs], and how sure it is, or null when only the beats are known and not the bar. */
    val anchorInBar: Int? = null, val confidence: Double = 0.0) {
    /** The beat of the bar that is heard at [ms], from 0, or null. */
    fun inBar(ms: Double): Int? = anchorInBar?.let { Math.floorMod(it + kotlin.math.floor((ms - anchorMs) / periodMs + 1e-6).toLong(), beatsPerBar.toLong()).toInt() }

    /** The beat nearest to [ms]. */
    fun snap(ms: Long): Long = (anchorMs + Math.round((ms - anchorMs) / periodMs) * periodMs).toLong().coerceAtLeast(0L)
    fun before(ms: Double): Double = anchorMs + kotlin.math.floor((ms - anchorMs) / periodMs + 1e-6) * periodMs
}

/**
 * The state that the decks, the mixer thread, the engine and the screens share. The decks write PCM into [streams],
 * the mixer reads them and plays the result through its own audio track, and the screens read [ui] and the live gains.
 */
object DjMix {
    /** The audio that one deck decoded. The ring is replaced when the sample rate of the track changes. */
    class Stream(private val seconds: Int = RING_SECONDS) : RingSource {
        @Volatile var ring: PcmRing? = null
        override fun ring(): PcmRing? = ring
        /** The ring frame up to which the analyzer of this slot has read. The sink of a hidden player waits when it is far behind. */
        @Volatile var readMark = 0L

        /** Makes sure that a ring of the given rate exists. A new one starts empty. */
        fun ensure(rate: Int): PcmRing {
            val existing = ring
            if (existing != null && existing.rate == rate) return existing
            return PcmRing(rate * seconds, rate).also { ring = it }
        }

        fun clear() { ring = null; readMark = 0L }
    }

    const val RING_SECONDS = 50
    const val OUT_RATE = 48_000

    /** The two decks of the mixer, then the hidden decks that prepare songs (from [ANALYSIS_SLOT], [MAX_WORKERS] of them), and last the deck that listens ahead. */
    const val ANALYSIS_SLOT = 2
    const val MAX_WORKERS = 3
    const val SCOUT_SLOT = ANALYSIS_SLOT + MAX_WORKERS
    // The decks keep 50 s for the mix; the hidden decks only feed an analyzer that keeps up, and keep 20 s: 19 MB less each at 48 kHz.
    val streams = Array(SCOUT_SLOT + 1) { if (it < ANALYSIS_SLOT) Stream() else Stream(ANALYSIS_RING_SECONDS) }
    const val ANALYSIS_RING_SECONDS = 20

    /**
     * The threads for the analysis of songs that are not playing: they run at background priority, so that they give way to the audio, the screen and the
     * decks that are heard, and there are at most [ANALYSIS_THREADS] of them, however many songs are being read.
     */
    const val ANALYSIS_THREADS = 3
    val analysisDispatcher: kotlinx.coroutines.CoroutineDispatcher by lazy {
        java.util.concurrent.Executors.newFixedThreadPool(ANALYSIS_THREADS) { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "djai-analysis").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    /** The beat grid of a deck: its first beat and the length of a beat, in frames of the ring of [slot]. */
    class LiveGrid(val slot: Int, val anchor: Double, val period: Double, val rate: Int)

    /** The grids of the song that plays and of the song that comes in, for the blink of their tempos. The engine writes them on each tick. */
    @Volatile var gridOut: LiveGrid? = null
    @Volatile var gridIn: LiveGrid? = null

    /** The time from the mixer reading a frame to the frame being heard: the buffer of the output and of the device, roughly. */
    private const val HEARD_LATER_SECONDS = 0.1

    /**
     * Where the music that is heard now is in its beat, from 0 at a beat to 1 just before the next, by the grid [grid] and the position of its deck in the
     * mixer. Null when the deck is not heard: no grid, or the mixer is not playing.
     */
    fun beatPhase(grid: LiveGrid?): Double? {
        if (grid == null || !routing) return null
        val heard = mixer.position(grid.slot) - HEARD_LATER_SECONDS * grid.rate
        val beats = (heard - grid.anchor) / grid.period
        return beats - kotlin.math.floor(beats)
    }

    /** Which place of a song a frame of a ring is: [ms] of [song] was written at [frame]. */
    class SongAnchor(val song: String, val frame: Long, val ms: Double)
    val anchors = java.util.concurrent.atomic.AtomicReferenceArray<SongAnchor?>(SCOUT_SLOT + 1)

    /** The place in the song [song] of a frame of the deck [slot], in milliseconds, or null when it is not known. */
    fun msOf(slot: Int, song: String?, frame: Double): Double? {
        val a = anchors[slot] ?: return null
        val ring = streams[slot].ring ?: return null
        return if (a.song != song || a.frame < ring.discontinuity) null else a.ms + (frame - a.frame) * 1000.0 / ring.rate
    }

    /** The frame of the ring of [slot] at which the song [song] begins, which may lie before the ring, or null when it is not known. */
    fun zeroOf(slot: Int, song: String?): Double? {
        val a = anchors[slot] ?: return null
        val ring = streams[slot].ring ?: return null
        return if (a.song != song || a.frame < ring.discontinuity) null else a.frame - a.ms * ring.rate / 1000.0
    }

    /** The beats of the song that plays, and the loop that the listener has set. */
    val songGrid = MutableStateFlow<SongGrid?>(null)
    val loop = MutableStateFlow<DeckLoop?>(null)
    val actions = kotlinx.coroutines.flow.MutableSharedFlow<DeckAction>(extraBufferCapacity = 16)

    /** What D'JAI has kept about a song: its tempo, key and energy when known, and whether its cue points are kept. */
    class SongInfo(val bpm: Double?, val key: String?, val energy: Double?, val cues: Boolean, val genre: io.github.lnrdo.mytidal.core.dj.MusicGenre? = null)

    /** The songs that the listener chose to play next, in order. D'JAI does not move them: they were asked for. */
    val pins = MutableStateFlow<List<String>>(emptyList())
    fun unpin(id: String?) { pins.value = io.github.lnrdo.mytidal.core.dj.Pins.without(pins.value, id) }

    /** The listener asked D'JAI to forget what it kept about songs. The service reads it. */
    val forgetRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The songs that D'JAI has kept something about, by track id. The lists read it to mark them. */
    val known = kotlinx.coroutines.flow.MutableStateFlow<Map<String, SongInfo>>(emptyMap())

    /** Songs that the listener asked to prepare, and what came of them. The screen sends the first and reads the second. */
    /** The songs that are still wanted: one further down the queue that is no longer there need not be read. */
    val wanted = MutableStateFlow<Set<String>>(emptySet())
    val preprocess = kotlinx.coroutines.flow.MutableSharedFlow<PreprocessRequest>(extraBufferCapacity = 256)
    val preprocessResults = kotlinx.coroutines.flow.MutableSharedFlow<PreprocessResult>(extraBufferCapacity = 64)
    val mixer = DjMixer(OUT_RATE)

    /** True while the mixer plays instead of the players: the decks then decode into the rings and output silence. */
    @Volatile var routing = false
    /** The deck whose player the media session shows. */
    @Volatile var sessionSlot = 0

    private val mutableUi = MutableStateFlow(DjUi())
    val ui: StateFlow<DjUi> = mutableUi.asStateFlow()
    fun publish(next: DjUi) { if (next != mutableUi.value) mutableUi.value = next }
}

/** Plays what the mixer renders through an audio track of its own. */
class DjOutput {
    @Volatile private var running = false
    /** How much of the time that a block lasts is needed to make it, as an average of the last second or so. Near 1 the sound breaks up. */
    @Volatile var load = 0f
        private set
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "djai-mixer").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val rate = DjMix.OUT_RATE
        val chunk = 480
        val buffer = FloatArray(chunk * 2)
        var failed = false
        // The track is made again when the surround upmix is turned on or off, or changes its layout.
        // The layout and who renders it, in one number: a change of either makes the track again.
        fun layout() = io.github.lnrdo.mytidal.playback.SpatialState.let { s -> if (s.mode != null && s.layout != 0) s.layout * 10 + s.render.ordinal else 0 }
        while (running && !failed) {
            val key = layout()
            val upmix = key / 10
            val render = io.github.lnrdo.mytidal.playback.SpatialRender.entries[key % 10]
            val virtual = upmix != 0 && render != io.github.lnrdo.mytidal.playback.SpatialRender.SYSTEM
            val layout = if (virtual) 0 else upmix
            val channels = if (layout == 0) 2 else layout
            val mask = when (layout) { 0 -> AudioFormat.CHANNEL_OUT_STEREO; 6 -> AudioFormat.CHANNEL_OUT_5POINT1; else -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND }
            val upmixer = if (upmix == 0) null else io.github.lnrdo.mytidal.core.spatial.Upmixer(rate, upmix)
            val virtualizer = if (virtual) io.github.lnrdo.mytidal.core.spatial.Virtualizer(rate, upmix, render == io.github.lnrdo.mytidal.playback.SpatialRender.SPEAKERS) else null
            val surround = FloatArray(chunk * maxOf(channels, upmix))
            val rendered = FloatArray(chunk * 2)
            val minimum = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_FLOAT)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(maxOf(minimum, chunk * channels * 4 * 6))
                .setTransferMode(AudioTrack.MODE_STREAM)
                // A low-latency ("fast") track never reaches the system's spatializer: with the upmix on, the track asks for the deep buffer instead.
                .apply { if (layout != 0) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING) }
                .build()
            if (upmixer != null) io.github.lnrdo.mytidal.playback.SpatialState.upmixer = upmixer
            try {
                track.play()
                while (running && layout() == key) {
                    val began = System.nanoTime()
                    DjMix.mixer.render(buffer, chunk)
                    load += ((System.nanoTime() - began) * 1e-9f * rate / chunk - load) * .01f
                    if (AudioSpectrum.enabled) for (i in 0 until chunk) AudioSpectrum.write((buffer[i * 2] + buffer[i * 2 + 1]) * 0.5f, rate)
                    val out: FloatArray
                    if (upmixer == null) out = buffer else {
                        io.github.lnrdo.mytidal.playback.SpatialState.mode?.let { upmixer.mode = it }
                        upmixer.process(buffer, 0, chunk, surround, 0)
                        out = if (virtualizer != null) { virtualizer.process(surround, 0, chunk, rendered, 0); rendered } else surround
                    }
                    if (track.write(out, 0, chunk * channels, AudioTrack.WRITE_BLOCKING) < 0) { failed = true; break }
                }
            } finally {
                runCatching { track.stop() }
                track.release()
            }
        }
    }
}
