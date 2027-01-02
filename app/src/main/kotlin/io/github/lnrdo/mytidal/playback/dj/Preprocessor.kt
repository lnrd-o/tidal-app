package io.github.lnrdo.mytidal.playback.dj

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.BarTracker
import io.github.lnrdo.mytidal.core.dj.BeatLibrary
import io.github.lnrdo.mytidal.core.dj.PriorityWork
import io.github.lnrdo.mytidal.core.dj.TrackSummary
import io.github.lnrdo.mytidal.core.dj.Urgency
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A song that the listener asked D'JAI to prepare: [id] is its track id, and [item] the media item that plays it. */
class PreprocessRequest(val id: String, val title: String, val item: MediaItem, val durationMs: Long, val urgency: Urgency = Urgency.CURRENT,
    /** Nobody asked for it on the screen, so nobody is told when it is done. */
    val quiet: Boolean = false)

/** What came of a [PreprocessRequest]. [ok] is false when the song could not be read. */
class PreprocessResult(val title: String, val ok: Boolean, val bpm: Double?, val key: String?, val cues: List<Cue>)

/**
 * Prepares a song for D'JAI without playing it: a hidden player reads the whole song at four times its speed, through the same tap and analyzer
 * as a song that plays, and what comes out is its tempo, its key, its energy and its cue points. The songs are done on a deck of their
 * own, the one that the listener put next before all others: it stops the one that is being read, which is read again later. So this works whether or not D'JAI is on and does not touch what is playing.
 */
@UnstableApi
class Preprocessor(
    private val scope: CoroutineScope,
    /** Builds the hidden player of an analysis slot. */
    private val build: (Int) -> ExoPlayer,
    private val learn: (String, TrackSummary, Int) -> Unit,
    private val saveCues: (String, List<Cue>) -> Unit,
    /** Whether D'JAI is on. While it is off nothing is prepared: a song that is being read is put back, and the queue waits. */
    private val enabled: () -> Boolean = { true },
    /** The timed lyrics of a song, by its id, or null. */
    private val lyrics: suspend (String) -> List<io.github.lnrdo.mytidal.core.LyricLine>? = { null },
    /** How many songs are prepared at once, each by its own player and analyzer, from 1 to [DjMix.MAX_WORKERS]. */
    private val workers: () -> Int = { 1 },
    /** The app, for the rhythm model's files. */
    private val context: android.content.Context? = null,
    /** Where the rhythm model runs, or null when it is off. */
    private val neural: () -> io.github.lnrdo.mytidal.playback.dj.neural.Accelerator? = { null },
    /** Whether the genre model reads the style of each song. */
    private val genreAi: () -> Boolean = { false },
    /** Whether the genre model runs on the GPU. */
    private val genreOnGpu: () -> Boolean = { false },
    /** Told when the genre model has heard a song. */
    private val genreRead: (String) -> Unit = {},
    /** Whether the phone is cool enough, and not saving power, for work that nobody asked to see: when it is not, the queue waits. */
    private val comfortable: () -> Boolean = { true },
    /** Where the beats of the songs are kept. */
    private val library: BeatLibrary? = null,
) {
    private val work = PriorityWork<PreprocessRequest> { it.id }
    /** The songs that the listener asked for on the screen and waits to hear of. */
    private val loud = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        // One worker for each slot. A worker past the number that the listener chose waits, so that the setting acts at once.
        for (w in 0 until DjMix.MAX_WORKERS) scope.launch {
            while (true) {
                if (w >= workers().coerceIn(1, DjMix.MAX_WORKERS)) { delay(1_000); continue }
                if (!enabled() || !comfortable()) { delay(2_000); continue }
                work.workers = workers().coerceIn(1, DjMix.MAX_WORKERS)
                val job = work.take()
                val request = job.item
                val result = try { run(request, DjMix.ANALYSIS_SLOT + w) { enabled() && comfortable() && !work.shouldYield(job) } } catch (stop: kotlinx.coroutines.CancellationException) { throw stop } catch (error: Exception) {
                    android.util.Log.w("OpenTune", "D'JAI could not prepare ${request.title}", error); PreprocessResult(request.title, false, null, null, emptyList())
                } catch (full: OutOfMemoryError) { android.util.Log.w("OpenTune", "no room to prepare ${request.title}"); PreprocessResult(request.title, false, null, null, emptyList()) }
                if (result == null) { work.putBack(job); continue }
                work.done(job)
                if (loud.remove(request.id)) DjMix.preprocessResults.tryEmit(result)
            }
        }
    }

    fun add(request: PreprocessRequest) { if (!request.quiet) loud.add(request.id); work.add(request, request.urgency) }

    /** Forgets the songs that were only to be read ahead and are not in [wanted]. */
    fun keep(wanted: Set<String>) { work.dropAhead(wanted) }

    /** Reads the song and returns what came of it, or null when [goOn] said to stop on the way: the song is then read again later. */
    private suspend fun run(request: PreprocessRequest, slot: Int, goOn: () -> Boolean): PreprocessResult? {
        val failed = PreprocessResult(request.title, false, null, null, emptyList())
        val analyzer = DeckAnalyzer(slot, scope, { 0L }, estimateEvery = ESTIMATE_SECONDS)
        val accelerator = neural()
        val ticket = library?.begin() ?: 0L
        val wantGenre = genreAi() && io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.wantsListening(request.id)
        analyzer.collectAudio = (accelerator != null || wantGenre) && context != null
        analyzer.hintBpm = catalogBpm(request.item)
        DjMix.streams[slot].clear()
        val player = runCatching { build(slot) }.getOrNull() ?: return failed
        try {
            player.volume = 0f
            player.setPlaybackParameters(PlaybackParameters(SPEED))
            player.setMediaItem(request.item)
            player.playWhenReady = true
            player.prepare()
            analyzer.start()
            val started = SystemClock.elapsedRealtime()
            // A song is read in a quarter of its length or less. Twice that, and some seconds, is the most that it may take.
            val limit = 45_000L + (if (request.durationMs > 0) request.durationMs else 600_000L) / 2
            while (player.playbackState != Player.STATE_ENDED && player.playerError == null && SystemClock.elapsedRealtime() - started < limit) {
                if (!goOn()) return null
                delay(100)
            }
            if (player.playbackState != Player.STATE_ENDED) return failed
            // The analyzer is still catching up with the end of the ring: it makes one more estimate when it has.
            val before = analyzer.estimates
            analyzer.requestEstimate()
            val waited = SystemClock.elapsedRealtime()
            while (analyzer.estimates == before && SystemClock.elapsedRealtime() - waited < 4_000L) delay(100)
            val duration = if (request.durationMs > 0) request.durationMs else player.duration.coerceAtLeast(0L)
            val beat = analyzer.beat
            val key = analyzer.key
            val sections = analyzer.sectionInput(duration)
            val words = runCatching { lyrics(request.id) }.getOrNull()
            var beats: io.github.lnrdo.mytidal.core.dj.SongBeats? = null
            var summary = TrackSummary(beat, key?.camelot, analyzer.energyIntro ?: analyzer.energyRecent, analyzer.origin, swing = analyzer.swing)
            // The rhythm model reads the whole song: its tempo is kept, and it settles the octave of the tempo that the listening found.
            val heard = if (context != null && (accelerator != null || wantGenre))
                // A long song takes tens of megabytes. Without room for them it is left at what the listening found, and the app goes on.
                try { kotlinx.coroutines.withContext(DjMix.analysisDispatcher) { analyzer.collected() } } catch (full: OutOfMemoryError) { android.util.Log.w("OpenTune", "no room to keep all of ${request.title}"); null }
            else null
            // The style of the song: the genre model listens to the same audio, and the style family is kept with the song.
            if (heard != null && wantGenre && context != null) {
                val song = kotlinx.coroutines.withContext(DjMix.analysisDispatcher) { io.github.lnrdo.mytidal.playback.dj.neural.GenreModel.hear(context, request.id, heard, io.github.lnrdo.mytidal.core.dj.neural.LogMel.SAMPLE_RATE, genreOnGpu()) }
                if (song != null) { io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.record(song); genreRead(request.id) }
            }
            if (accelerator != null && context != null) heard?.let { audio ->
                val rate = io.github.lnrdo.mytidal.core.dj.neural.LogMel.SAMPLE_RATE
                val answer = kotlinx.coroutines.withContext(DjMix.analysisDispatcher) {
                    runCatching { io.github.lnrdo.mytidal.playback.dj.neural.BeatModel.analyze(context, accelerator, audio, rate, goOn) }.getOrNull()
                }
                if (answer == null && !goOn()) return null
                val found = answer?.beats
                // The bars are counted over the whole song, and every beat is kept. What the listener marked by hand is put on top of it and is never replaced.
                if (answer != null && library != null) {
                    val counted = kotlinx.coroutines.withContext(DjMix.analysisDispatcher) {
                        runCatching { BarTracker.track(answer.beatCurve, answer.downCurve, audio, rate, words?.map { it.timeMs / 1000.0 }?.toDoubleArray()) }.onFailure { android.util.Log.w("OpenTune", "D'JAI could not count ${request.title}", it) }.getOrNull()
                    }
                    if (counted != null) {
                        counted.reasons.forEach { (at, why) -> 
                            val moved = (beat?.bpm?.let { b -> listOf(b, b * 1.5, b * 2, b / 2).minByOrNull { kotlin.math.abs(it - (found?.bpm ?: b)) } })?.let { counted.moved(at, 60_000 / it) }
                            android.util.Log.i("OpenTune", "D'JAI count of %s changes at %.1f s, the one moves by %s beats: %s".format(request.title, counted.beats.timeMs(at) / 1000, moved?.let { "%.1f".format(it) } ?: "?", why)) }
                        beats = library.record(request.id, counted.beats, ticket) ?: library.peek(request.id)
                    }
                }
                if (found?.bpm != null) {
                    val where = io.github.lnrdo.mytidal.playback.dj.neural.BeatModel.state.value.loaded?.name ?: accelerator.name
                    io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore.record(request.id, found, 0L, where, beat?.bpm, analyzer.hintBpm, analyzer.swing, summary.energy)
                    val bpm = io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore.bpmFor(request.id)
                    if (bpm != null && beat != null) {
                        val factor = beat.bpm / bpm
                        if (kotlin.math.abs(factor - 1) > 0.04 && listOf(0.5, 2.0 / 3.0, 1.5, 2.0).any { kotlin.math.abs(factor / it - 1) < 0.05 }) {
                            summary = summary.withBeat(beat.scaled(factor))
                            android.util.Log.i("OpenTune", "D'JAI rhythm model: %s is %.1f BPM, the listening said %.1f".format(request.title, bpm, beat.bpm))
                        }
                    }
                }
            }
            if (beat == null && key == null) return failed
            val cues = sections?.let { detectCues(it, words, beats) }.orEmpty()
            // The tempo that is kept with the song is the one of its real beats, at the octave that the listener confirmed.
            beats?.let { b -> b.analysis(duration / 2.0, 0.0, analyzer.rate, reach = 32)?.let { g -> summary = summary.withBeat(g.scaled(octave(g.bpm, io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore.bpmFor(request.id)))) } }
            val took = SystemClock.elapsedRealtime() - started
            android.util.Log.i("OpenTune", "D'JAI prepared %s on slot %d: %.0f s of music in %.1f s (%.1f times its speed)".format(request.title, slot, duration / 1000.0, took / 1000.0,
                if (took > 0) duration.toDouble() / took else 0.0))
            learn(request.id, summary, analyzer.rate)
            if (cues.isNotEmpty()) saveCues(request.id, cues)
            val bar = beats?.bpm?.let { b -> 60.0 / b * beats.perBar }
            android.util.Log.i("OpenTune", "D'JAI parts of %s (%s, %.1f BPM): %s".format(request.title, if (words.isNullOrEmpty()) "no words" else "with words", beats?.bpm ?: 0.0,
                io.github.lnrdo.mytidal.core.dj.SongPhases.build(cues, duration).joinToString { p -> "${p.kind} ${p.startMs / 1000}s" + (bar?.let { " %.1f bars".format((p.endMs - p.startMs) / 1000.0 / it) } ?: "") }))
            return PreprocessResult(request.title, true, summary.beat?.bpm, key?.camelot, cues)
        } finally {
            analyzer.stop()
            runCatching { player.release() }
            DjMix.streams[slot].clear()
        }
    }

    companion object {
        /** How the beats are read for a song whose tempo is [wanted]: 2 at half time, 0.5 at double time, else 1. */
        fun octave(bpm: Double, wanted: Double?): Double = if (wanted == null) 1.0 else listOf(1.0, 2.0, .5).firstOrNull { kotlin.math.abs(bpm / it / wanted - 1) < .05 } ?: 1.0

        /** The speed of the hidden player. Fast enough to be quick, slow enough for the analyzer to keep up with it. */
        private const val SPEED = 4f
        /** The analyzer makes a full estimate every so many seconds of the song, and not every two, so that it keeps up with the speed. */
        private const val ESTIMATE_SECONDS = 20f
    }
}
