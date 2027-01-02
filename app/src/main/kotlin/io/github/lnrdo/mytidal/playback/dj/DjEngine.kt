package io.github.lnrdo.mytidal.playback.dj

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.lnrdo.mytidal.core.dj.BeatAnalysis
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.CueKind
import io.github.lnrdo.mytidal.core.dj.CueMark
import io.github.lnrdo.mytidal.core.dj.EnergyArc
import io.github.lnrdo.mytidal.core.dj.Candidate
import io.github.lnrdo.mytidal.core.dj.KickAligner
import io.github.lnrdo.mytidal.core.dj.PcmRing
import io.github.lnrdo.mytidal.core.dj.MixDecision
import io.github.lnrdo.mytidal.core.dj.MixKind
import io.github.lnrdo.mytidal.core.dj.MixPlan
import io.github.lnrdo.mytidal.core.dj.MixPlanner
import io.github.lnrdo.mytidal.core.dj.MixScheduler
import io.github.lnrdo.mytidal.core.dj.SongBeats
import io.github.lnrdo.mytidal.core.dj.TrackSummary
import io.github.lnrdo.mytidal.core.dj.Urgency
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The file in which what the listening ahead learned about songs is kept between sessions, in the files folder. */
const val DJAI_PROFILE_FILE = "djai_profiles.tsv"

/** The tempo, the key and the genre of a song that an online catalogue gave, so that it can be scored before it is listened to. */
class OnlineHint(val bpm: Double?, val camelot: String?, val genre: io.github.lnrdo.mytidal.core.dj.MusicGenre? = null)

/** What the listener chose about how D'JAI works: its effects, how it chooses the next song, and how far ahead it listens. */
class DjOptions(
    val roll: Boolean = true, val cues: Boolean = true, val echo: Boolean = true, val filters: Boolean = true,
    val groove: Boolean = true, val arc: Boolean = true,
    val minMatch: Double = io.github.lnrdo.mytidal.core.dj.MixPlanner.MIN_MATCH,
    val listenAhead: Int = 12,
    val revalidate: Boolean = true,
    val beatFirst: Boolean = true,
    /** The rhythm model reads the songs ahead whole. */
    val neural: Boolean = false,
    /** The genre model reads the style of the songs ahead. */
    val genreAi: Boolean = false,
    /** D'JAI picks among its ways of mixing. */
    val recipes: Boolean = false,
    /** Voices are kept apart, with the lyrics and the stems. */
    val voices: Boolean = false,
)

/** The tempo that TIDAL gave for the song of a media item, in its data, or null. */
fun catalogBpm(item: MediaItem?): Double? =
    item?.mediaMetadata?.extras?.getString("track")?.let { runCatching { io.github.lnrdo.mytidal.core.JsonCodec.decodeTrack(org.json.JSONObject(it)).bpm }.getOrNull() }

/** What the engine needs from the playback service. */
@UnstableApi
interface DjHost {
    val player: ExoPlayer
    /** Builds a player with the same settings as the main one, bound to the deck [slot] and without audio focus. */
    fun buildDeck(slot: Int): ExoPlayer
    /** Builds a hidden player that only feeds the ring of [slot]: nothing of it is heard, and it decodes as fast as the settings allow. */
    fun buildAnalysis(slot: Int): ExoPlayer
    /** Makes [next] the player of the media session. */
    fun adopt(next: ExoPlayer)
    fun gainFor(item: MediaItem?): Float
    fun titleOf(item: MediaItem?): String?
    /** Whether the phone is cool enough, and not saving power, for the listening ahead and the preparing of songs. */
    val comfortable: Boolean get() = true
    val sleepAtTrackEnd: Boolean
    /** True while the queue is one album, which plays as released. */
    fun albumQueue(): Boolean
    /** The file in which what the listening ahead found out about songs is kept between sessions. */
    fun profileFile(): java.io.File
    /** The cue points that were found in the song with [id] on an earlier playthrough, in milliseconds. */
    fun cuesOf(id: String): List<Cue>
    /** The listener's own cues in the song with [id]. */
    fun hotCuesOf(id: String): List<io.github.lnrdo.mytidal.core.dj.HotCue> = emptyList()
    /** The beats of the song with [id], with the corrections of the listener, if they are in memory. It does not wait. */
    fun beatsOf(id: String): SongBeats? = null
    /** The same, read from the database. */
    suspend fun loadBeats(id: String): SongBeats? = null
    /** The songs whose beats are needed now: the store may forget others. */
    fun keepBeats(ids: Set<String>) {}
    /** Keeps the cue points that were found in the song with [id]. */
    fun saveCues(id: String, cues: List<Cue>)
    /** The timed lyrics of the song with [id], from the device or, when it is allowed, from TIDAL, or null when it has none. */
    suspend fun lyricsOf(id: String): List<io.github.lnrdo.mytidal.core.LyricLine>?
    /** Keeps the song of [item] in the library, so that lists that D'JAI builds can show it. */
    fun rememberTrack(item: MediaItem)
    /** The tempo and key of [item] from an online catalogue, or null. It may take a network request. */
    suspend fun onlineHint(item: MediaItem): OnlineHint?
}

/**
 * Runs the automix. While the track plays, the engine waits for the last minute of it, then starts the next track on a second deck
 * that decodes silently into a ring. It reads the tempo and the key of both tracks from their rings, plans the transition on the beat grids,
 * gives the plan to the mixer, and at the bass swap makes the second deck's player the one of the media session. When the mix ends,
 * the first deck is released.
 *
 * Any seek, skip or change of the queue while a transition is prepared or running cancels it, and the track plays on normally.
 */
@UnstableApi
class DjEngine(private val host: DjHost, private val scope: CoroutineScope) {
    private enum class State { OFF, IDLE, PREPARING, CUEING, READY, MIXING }

    private val output = DjOutput()
    private val analyzers = arrayOf(DeckAnalyzer(0, scope, songMs = { songPosition(0) }), DeckAnalyzer(1, scope, songMs = { songPosition(1) }))
    /** The analyzer of the hidden deck that listens ahead. */
    private val scoutAnalyzer = DeckAnalyzer(DjMix.SCOUT_SLOT, scope)

    /**
     * The position of the song of a deck in milliseconds, as the last tick saw it. A player may only be asked on the main thread, and the analyzers
     * ask from their own, so the main thread keeps the numbers here.
     */
    private val positions = LongArray(2) { -1L }
    private fun songPosition(slot: Int): Long = positions[slot]

    /** Reads the players, on the main thread. The session player is the deck of the session slot, and the other deck is the one that is prepared or listened to. */
    private fun readPositions() {
        val session = DjMix.sessionSlot
        positions[session] = host.player.currentPosition
        positions[1 - session] = (incoming ?: scout)?.currentPosition ?: -1L
    }

    /** Whether D'JAI uses loop rolls and cue points inside its transitions. */
    @Volatile private var options = DjOptions()
    /** Where the incoming song began, in milliseconds, and its cue points, for the transition that is prepared. */
    private var incomingStartMs = 0L
    private var incomingCues: List<Cue> = emptyList()
    /** The listener's cue that the incoming song is entered at. */
    private var entryMs: Long? = null
    /** What the plan of this transition does that is more than a mix, for the strip. */
    private var planEffects = ""
    /** Where D'JAI leaves the song that plays and enters the next one, when the listener has not said it with a cue. See [AutoCues]. */
    private var pairing: io.github.lnrdo.mytidal.core.dj.Pairing? = null
    /** How long before the end the next song is started for the song [leadFor], so that it can be left at the end of its last chorus. */
    private var leadFor: String? = null
    private var leadAt = 0L
    private var leadMs = PREROLL_MS
    /**
     * The cue of the incoming song. After the plan, the incoming player is sent back to a little before the point where the mix will enter it ([cueMs]) and
     * held there, paused, until just before the mix: then it plays from there, and the song that the mixer reads is the song that the player plays. Without it
     * the incoming player would run on from its preparation, tens of seconds ahead of what is heard, and the mix would read an old part of the ring, or one that
     * was already overwritten, and the next mix would be timed by a player that was ahead of the music.
     */
    private var incomingHeld = false
    private var pending: MixPlan? = null
    private var enterMs = 0.0
    private var cueMs = 0L
    private var cueDiscontinuity = 0L
    private var cueSince = 0L
    private var placedDiscontinuity = 0L
    /** What the plan knew of the incoming song, for the strip while its analyzer starts again after the cue. */
    private var planBpmIn: Double? = null
    private var planKeyIn: String? = null
    /** The match that the choice saw for the song that it left in the next place, by song, and the song for which another has been chosen already. */
    private val choiceMatch = HashMap<String, Double>()
    private var rechosenFor: String? = null
    /** The incoming song whose match for the mix was logged last. */
    private var checkedFor: String? = null
    /** After a change by hand the whole queue is checked again: since when, and with how many songs known at the last check. */
    private var revalidating = false
    private var revalidateSince = 0L
    private var revalidatedWith = -1
    /** The energies of the songs that played last, the oldest first, for the arc of the set. */
    private val played = ArrayDeque<Double>()
    /** The steps of the transition that is prepared, and what the last ones were. */
    private var script: io.github.lnrdo.mytidal.core.dj.MixScript? = null
    private var cuesOut: List<MixCue> = emptyList()
    private var cuesIn: List<MixCue> = emptyList()
    private var lastRecipe: io.github.lnrdo.mytidal.core.dj.Recipe? = null
    private var lastMix: LastMix? = null
    private var loopFilled = false
    /** Where songs are sung, for those that were asked about: null for a song without timed lyrics. */
    private val voices = HashMap<String, io.github.lnrdo.mytidal.core.dj.VocalMap?>()
    /** The loop of the listener: where it starts in the song, and how much the ring held when it began. [ownSeek] marks the seeks that the engine makes itself. */
    private var loopStartMs = 0.0
    private var loopBase = 0L
    private var ownSeek = false
    private var state = State.OFF
    private var tick: Job? = null

    private var outgoing: ExoPlayer? = null
    private var incoming: ExoPlayer? = null
    private var outSlot = 0
    private var inSlot = 1
    private var plan: MixPlan? = null
    private var decision: MixDecision? = null
    private var swapped = false
    private var finishedBase = 0
    private var itemId: String? = null
    private var attempted: String? = null
    private var nextTitle: String? = null
    /** What the listening ahead found out about a track that is not playing yet. */
    private class Profile(val summary: TrackSummary, val rate: Int)
    private val profiles = LinkedHashMap<String, Profile>().also { loadProfiles(it) }
    init { watchLabels() }
    /** What online catalogues said about the songs ahead, and the songs that were already asked about. */
    private val online = HashMap<String, OnlineHint>()
    private val asked = HashSet<String>()
    private var scout: ExoPlayer? = null
    private var scoutId: String? = null
    private var scoutSince = 0L
    private var scouted = 0
    private var scoutTotal = 0
    /** The item that the next track was already chosen for, and what the choice did, for the screen. */
    private var chosenFor: String? = null
    private var changedTitle: String? = null
    private var changedMatch: Double? = null
    /** True while an album plays: D'JAI keeps out of the way, and the players use their own audio path. */
    private var suspended = false
    /** True when D'JAI mixes. When it is off, the engine only crossfades for [crossfadeMs], and analyses nothing. */
    @Volatile private var djai = true
    @Volatile private var crossfadeMs = 0
    /** True when Tone Lab colours the sound. The mixer then also plays albums, which get no transitions. */
    @Volatile private var elzar = false
    private var albumNow = false

    /**
     * Watches the song that has taken over, until the transition has ended. The watcher of the outgoing song is gone at the swap, so without this a skip, a seek
     * or a new queue in the tail of a mix left the mixer running the old plan over music that had changed.
     */
    private val tailWatcher = object : Player.Listener {
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (swapped && (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SKIP || reason == Player.DISCONTINUITY_REASON_REMOVE)) userChangedSong()
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (swapped && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)) userChangedSong()
        }
    }

    private val watcher = object : Player.Listener {
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) { if (!swapped) abort("discontinuity $reason") }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { if (!swapped) abort("transition $reason") }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || swapped) return
            // Songs added to the queue, or moved after the next one, do not touch the transition that is prepared: they are carried over to the incoming deck at
            // the swap. Only a change to the song that plays or to the one that comes in drops it.
            val a = outgoing ?: return
            val b = incoming ?: return
            val stillSo = a.currentMediaItem?.mediaId == itemId && a.nextMediaItemIndex != C.INDEX_UNSET && a.getMediaItemAt(a.nextMediaItemIndex).mediaId == b.currentMediaItem?.mediaId
            if (!stillSo) abort("queue changed")
        }
    }
    private val mirrorOut = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (!incomingHeld) incoming?.let { if (it.playWhenReady != playWhenReady) it.playWhenReady = playWhenReady } }
    }
    private val mirrorIn = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (!incomingHeld) outgoing?.let { if (it.playWhenReady != playWhenReady) it.playWhenReady = playWhenReady } }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) { if (!swapped) abort("deck error") }
    }

    /** What was asked of the beats of each song: how urgently the song was sent to be read, or null while the database is looked at or when the beats are there. */
    private val beatsAsked = HashMap<String, Urgency?>()
    private var beatsFor: List<String> = emptyList()
    /** The beats that the transition was planned with: the revisions of the song that leaves and of the one that comes in. */
    private var plannedBeats: Pair<Long?, Long?>? = null
    /** How good the mix that is planned is. */
    private var quality: io.github.lnrdo.mytidal.core.dj.MixQuality? = null

    /**
     * Sees to it that the beats of the song that plays, of the next one and of those further down are known. What the database does not hold, or holds from an older
     * version, is sent to be read whole: first the song that the listener put next, then the next one, then the one that plays, then the rest.
     */
    private fun askForBeats(a: ExoPlayer) {
        if (!djai || !options.neural) return
        val now = a.currentMediaItem ?: return
        val next = a.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let(a::getMediaItemAt)
        val items = (listOfNotNull(now, next) + pinnedItems(a) + upcoming(a, options.listenAhead).map(a::getMediaItemAt)).distinctBy { it.mediaId }
        val ids = items.map { it.mediaId }
        if (ids != beatsFor) {
            beatsFor = ids
            val set = ids.toSet()
            // A song that left the queue is no longer read ahead, and may be asked for again if it comes back.
            beatsAsked.keys.retainAll(set); DjMix.wanted.value = set; host.keepBeats(set)
        }
        for (item in items) {
            val id = item.mediaId
            val urgency = when { id == now.mediaId -> Urgency.CURRENT; id in DjMix.pins.value -> Urgency.MANUAL; id == next?.mediaId -> Urgency.NEXT; else -> Urgency.AHEAD }
            if (id in beatsAsked) { val before = beatsAsked[id] ?: continue; if (urgency < before) readWhole(item, urgency); continue }
            beatsAsked[id] = null
            scope.launch {
                val kept = host.loadBeats(id)
                // The place in the queue may have changed while the database was read: the next tick makes the request more urgent when it must be.
                if ((kept == null || kept.version < SongBeats.VERSION) && id in beatsAsked) readWhole(item, urgency)
            }
        }
    }

    /** The songs that the listener put next, as they stand in the queue. */
    private fun pinnedItems(a: ExoPlayer): List<MediaItem> {
        val pins = DjMix.pins.value
        return if (pins.isEmpty()) emptyList() else upcoming(a, PINS_AHEAD).map(a::getMediaItemAt).filter { it.mediaId in pins }
    }

    /** Puts the songs of the listener where they were put, also when the queue is shuffled. */
    private fun keepPins(a: ExoPlayer) {
        if (DjMix.pins.value.isEmpty()) return
        val queue = (0 until a.mediaItemCount).mapTo(HashSet()) { a.getMediaItemAt(it).mediaId }
        val pins = io.github.lnrdo.mytidal.core.dj.Pins.within(DjMix.pins.value, queue)
        if (pins != DjMix.pins.value) DjMix.pins.value = pins
        val order = upcoming(a, PINS_AHEAD)
        val id = io.github.lnrdo.mytidal.core.dj.Pins.misplaced(pins, order.map { a.getMediaItemAt(it).mediaId }) ?: return
        promote(a, order.first { a.getMediaItemAt(it).mediaId == id })
    }

    private fun readWhole(item: MediaItem, urgency: Urgency) {
        beatsAsked[item.mediaId] = urgency
        DjMix.preprocess.tryEmit(PreprocessRequest(item.mediaId, host.titleOf(item) ?: item.mediaId, item, item.mediaMetadata.durationMs ?: 0L, urgency, quiet = true))
    }

    /** The frame of the ring at which the song of a deck begins. */
    private fun zeroOf(slot: Int, id: String?): Double? = DjMix.zeroOf(slot, id)

    /**
     * The grid of the song of a deck near [ms] of it, or near what is heard now: from its real beats when the song is known, and only else from what the deck has heard
     * so far. So the count is the same from the first second to the last, and the same on every screen and in the mix.
     */
    private fun gridOf(slot: Int, id: String?, ms: Double? = null): BeatAnalysis? = beatsIn(slot, id, ms)?.first ?: analyzers[slot].beat

    /**
     * The key of a song, the same at the choice, at the plan and on the screen: that of the catalogue, else that of the whole song, and only else what this deck has
     * heard of it so far ([live]), which changes as the song goes on.
     */
    private fun keyOf(id: String?, live: String?): String? = id?.let { online[it]?.camelot ?: profiles[it]?.summary?.camelot } ?: live

    /** The same from the real beats only, with the start of the phrase. */
    private fun beatsIn(slot: Int, id: String?, ms: Double? = null): Pair<BeatAnalysis, Double?>? {
        val beats = id?.let(host::beatsOf) ?: return null
        val zero = zeroOf(slot, id) ?: return null
        val rate = DjMix.streams[slot].ring?.rate ?: return null
        val at = ms ?: ((DjMix.mixer.position(slot) - zero) * 1000 / rate)
        val grid = beats.analysis(at, zero, rate) ?: return null
        return grid.scaled(Preprocessor.octave(grid.bpm, io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore.bpmFor(id))) to beats.phraseFrame(at, zero, rate)
    }

    /** A new track started on the session player without a flush (a gapless change). Its analysis starts again from just before now. */
    /**
     * The listener changed the song by hand (skip, jump, a new queue) or moved inside it. Everything that D'JAI had worked out for the song that was playing is
     * dropped, and it starts again for the song that plays now: a transition that was prepared or running goes, the listening ahead ends and counts from nothing,
     * the choice of the next song and what the strip showed about it are forgotten, and the analysis of the song begins again. What was learned about songs stays.
     */
    fun userChangedSong() {
        if (state == State.OFF) return
        dropLoop()
        if (state != State.IDLE) abort("changed by hand")
        endScout()
        chosenFor = null; attempted = null; rechosenFor = null; checkedFor = null
        scouted = 0; scoutTotal = 0; changedTitle = null; changedMatch = null; planEffects = ""
        asked.clear()
        // The song that was asked to play next has played, or has been replaced: the pin goes.
        DjMix.unpin(host.player.currentMediaItem?.mediaId)
        revalidating = options.revalidate && djai
        revalidateSince = System.currentTimeMillis(); revalidatedWith = -1
        if (djai) {
            val slot = DjMix.sessionSlot
            analyzers[slot].hintBpm = hintFor(host.player.currentMediaItem)
            DjMix.streams[slot].ring?.let { analyzers[slot].restart(maxOf(it.discontinuity, it.written - (0.3 * it.rate).toLong())) }
        }
        publish()
    }

    /** The listener moved inside the song: a transition that was planned for the old position is dropped, and the planning is open again. */
    fun userSeeked() {
        if (state == State.OFF) return
        if (!ownSeek) dropLoop()
        if (state != State.IDLE) abort("seek")
        attempted = null; rechosenFor = null; checkedFor = null
        publish()
    }

    fun onTrackChanged() {
        DjMix.unpin(host.player.currentMediaItem?.mediaId)
        dropLoop()
        if (state != State.IDLE) return
        val slot = DjMix.sessionSlot
        analyzers[slot].hintBpm = hintFor(host.player.currentMediaItem)
        DjMix.streams[slot].ring?.let { analyzers[slot].restart(maxOf(it.discontinuity, it.written - (0.3 * it.rate).toLong())) }
    }

    /** Sets what the engine does: D'JAI automix, or only a crossfade of [crossfadeSeconds]. Call it before [setEnabled]. */
    fun configure(djai: Boolean, crossfadeSeconds: Int, elzar: Boolean = false, options: DjOptions = DjOptions()) {
        val wasDjai = this.djai
        this.options = options
        DjMix.mixer.filters = options.filters
        this.elzar = elzar
        this.djai = djai; crossfadeMs = crossfadeSeconds * 1000
        if (state == State.OFF || wasDjai == djai) return
        if (!djai) {
            // With D'JAI off nothing of it runs in the background: a transition that is prepared is dropped, the listening ahead ends, the analyzers stop,
            // and what the strip showed about the next song goes away. Songs that were learned stay learned.
            if (state == State.PREPARING || state == State.READY) abort("D'JAI off")
            endScout()
            analyzers.forEach { it.stop() }
            scouted = 0; scoutTotal = 0; changedTitle = null; changedMatch = null
        } else if (!suspended) {
            // With D'JAI on again everything starts again for the song that plays now: its analysis, the listening ahead and the questions to the catalogue.
            chosenFor = null; attempted = null; asked.clear(); online.clear()
            analyzers[DjMix.sessionSlot].start()
        }
    }

    fun setEnabled(on: Boolean) {
        if (on == (state != State.OFF)) return
        if (on) enable() else disable()
    }

    private fun enable() {
        suspended = host.albumQueue() && !elzar
        if (!suspended) startRouting()
        state = State.IDLE
        tick = scope.launch { while (isActive) { runCatching { step() }.onFailure { android.util.Log.w("OpenTune", "D'JAI step failed", it); abort("error") }; delay(TICK_MS) } }
    }

    private fun startRouting() {
        val slot = DjMix.sessionSlot
        for (deck in 0..1) DjMix.streams[deck].clear()
        DjMix.mixer.cancel(slot)
        DjMix.mixer.setSource(slot, DjMix.streams[slot])
        DjMix.mixer.setSource(1 - slot, null)
        DjMix.mixer.setGain(slot, host.gainFor(host.player.currentMediaItem))
        DjMix.routing = true
        analyzers[slot].hintBpm = hintFor(host.player.currentMediaItem)
        if (djai) analyzers[slot].start()
        output.start()
    }

    private fun stopRouting() {
        dropLoop()
        endScout()
        DjMix.routing = false
        output.stop()
        analyzers.forEach { it.stop() }
        DjMix.mixer.setSource(0, null); DjMix.mixer.setSource(1, null)
        for (deck in 0..1) DjMix.streams[deck].clear()
    }

    private fun disable() {
        abort("off")
        tick?.cancel(); tick = null
        stopRouting()
        suspended = false
        state = State.OFF
        DjMix.publish(DjUi())
    }

    private fun step() {
        readPositions()
        // A paused player holds the mixer too: it must not play on from what the ring still holds.
        DjMix.mixer.setHold(!host.player.playWhenReady)
        // An album plays as released: the mixer stops and the player uses its own audio path until the queue is mixed again.
        val album = host.albumQueue()
        albumNow = album
        // An album plays untouched, unless Tone Lab colours it: then the mixer plays it too, but without any transition.
        val untouched = album && !elzar
        if (untouched != suspended) { suspended = untouched; if (untouched) { abort("album"); stopRouting() } else startRouting() }
        if (suspended) { publish(); return }
        if (album) { publish(); return }
        // A phone that gets hot, or cannot keep up, lets the pitch go with the tempo from here on; the speed stays, so the beats do too.
        DjMix.mixer.keyLock = mayLock()
        when (state) {
            State.IDLE -> idle()
            State.PREPARING -> preparing()
            State.CUEING -> cueing()
            State.READY -> ready()
            State.MIXING -> mixing()
            State.OFF -> Unit
        }
        publish()
    }

    // The track plays. While it does, the next songs of the queue are listened to one after the other. A little before the last minute the
    // best match among them is moved to the next place, and then the next track is started on the other deck.
    private fun idle() {
        val a = host.player
        if (a.repeatMode != Player.REPEAT_MODE_ONE) keepPins(a)
        askForBeats(a)
        if (!a.isPlaying) return
        // While the listener loops a part of the song nothing is planned.
        if (DjMix.loop.value != null) { watchLoop(a); return }
        val duration = a.duration
        if (duration == C.TIME_UNSET || duration < (if (djai) MIN_TRACK_MS else 20_000L)) return
        val next = a.nextMediaItemIndex
        if (next == C.INDEX_UNSET || a.repeatMode == Player.REPEAT_MODE_ONE || host.sleepAtTrackEnd) { endScout(); return }
        val id = a.currentMediaItem?.mediaId
        if (id == null || id == attempted) return
        val remaining = duration - a.currentPosition
        if (!djai) {
            // Crossfade only: the next track starts a few seconds before the blend, and nothing is analysed.
            if (crossfadeMs > 0 && remaining <= crossfadeMs + CROSSFADE_PREROLL_MS && remaining >= crossfadeMs + 2_000L) startPreroll(a, next, id)
            return
        }
        if (revalidating) revalidate(a, remaining)
        // Listening goes on until the choice is due, unless every song ahead is already known: then the choice is made at once.
        val everythingKnown = scout == null && scoutTotal > 0 && scouted >= scoutTotal
        val preroll = prerollFor(a, id)
        if (remaining > preroll + CHOOSE_MS && !everythingKnown) { scouting(a, id); return }
        endScout()
        if (remaining < MIN_REMAINING_MS) return
        if (chosenFor != id) { chosenFor = id; chooseNext(a) }
        if (remaining > preroll) return
        startPreroll(a, a.nextMediaItemIndex, id)
    }

    /** A song as [AutoCues] reads it: its parts, its words and its beats, from what is known of it now. */
    private fun mapOf(id: String, durationMs: Long, beat: io.github.lnrdo.mytidal.core.dj.BeatAnalysis?) = io.github.lnrdo.mytidal.core.dj.SongMap(host.cuesOf(id), durationMs, beat?.bpm ?: profiles[id]?.summary?.beat?.bpm ?: online[id]?.bpm,
        beat?.beatsPerBar ?: profiles[id]?.summary?.beat?.beatsPerBar ?: 4, voices[id], energy = profiles[id]?.summary?.energy, beats = host.beatsOf(id))

    /** How long before the end of the song the next one is started. A song that can be left at the end of its last chorus needs it sooner than one that is left on its outro. */
    private fun prerollFor(a: ExoPlayer, id: String): Long {
        val now = System.currentTimeMillis()
        if (!options.cues) return PREROLL_MS
        if (leadFor == id && now - leadAt < 10_000) return leadMs
        leadFor = id; leadAt = now
        readVoices(id)
        // A cue of the listener says it alone, however early it is.
        io.github.lnrdo.mytidal.core.dj.HotCues.exit(host.hotCuesOf(id), a.duration, a.currentPosition)?.let { leadMs = maxOf(PREROLL_MS, a.duration - it.atMs + EXIT_LEAD_MS); return leadMs }
        val first = io.github.lnrdo.mytidal.core.dj.AutoCues.exits(mapOf(id, a.duration, gridOf(DjMix.sessionSlot, id)), a.currentPosition).minOfOrNull { it.atMs }
        leadMs = if (first == null) PREROLL_MS else (a.duration - first + EXIT_LEAD_MS).coerceIn(PREROLL_MS, MAX_PREROLL_MS)
        return leadMs
    }

    /** The indexes of the songs that come after the current one, in the order in which they will play, with shuffle and repeat. */
    private fun upcoming(a: ExoPlayer, limit: Int = if (revalidating) maxOf(options.listenAhead, REVALIDATE_AHEAD) else options.listenAhead): List<Int> {
        val timeline = a.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val list = ArrayList<Int>()
        var i = a.currentMediaItemIndex
        val first = i
        while (list.size < limit) {
            i = timeline.getNextWindowIndex(i, a.repeatMode, a.shuffleModeEnabled)
            if (i == C.INDEX_UNSET || i == first || i in list) break
            list.add(i)
        }
        return list
    }

    /** Makes the song at [index] the next one to play. With shuffle on, a plain move would put it at a random place, so the shuffle order is set. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun promote(a: ExoPlayer, index: Int) {
        if (!a.shuffleModeEnabled) { a.moveMediaItem(index, a.nextMediaItemIndex); return }
        val timeline = a.currentTimeline
        val order = ArrayList<Int>()
        var i = timeline.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET) { order.add(i); i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true) }
        order.remove(index)
        order.add(order.indexOf(a.currentMediaItemIndex) + 1, index)
        a.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
    }

    /** Listens to the first seconds of the next songs on the idle deck, one at a time, and remembers their tempo, key and energy. */
    private fun scouting(a: ExoPlayer, id: String) {
        // A phone that is hot or saving power does not listen ahead: the songs are read when it is comfortable again, or when their turn comes.
        if (scout == null && !host.comfortable) return
        // The tempo and key of the songs ahead are asked from the catalogue at once: they give a first score before any song is listened to.
        for (i in upcoming(a)) {
            val item = a.getMediaItemAt(i)
            val key = item.mediaId
            if ((key in profiles && io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.reading(key)?.genre != null) || !asked.add(key)) continue
            host.rememberTrack(item)
            scope.launch { host.onlineHint(item)?.let { hint -> online[key] = hint; hint.genre?.let { io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.fromCatalogue(key, it); genreRead(key) } } }
        }
        // The listening starts at once, also right after the listener changed the song: it does not wait for the song that plays to be analysed.
        val scoutSlot = DjMix.SCOUT_SLOT
        val s = scout
        if (s != null) {
            val result = scoutAnalyzer
            val done = result.seconds >= SCOUT_SECONDS || System.currentTimeMillis() - scoutSince > SCOUT_TIMEOUT_MS || s.playerError != null
            if (done) {
                val key = scoutId
                if (key != null) remember(key, Profile(TrackSummary(result.beat, result.key?.camelot, result.energyIntro ?: result.energyRecent, result.origin, swing = result.swing), result.rate))
                // A song ahead whose style was never heard is also read whole. Its beats are asked for elsewhere: see [askForBeats].
                val item = scout?.currentMediaItem
                if (key != null && item != null && options.genreAi && io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.wantsListening(key))
                    { genreAsked.add(key); DjMix.preprocess.tryEmit(PreprocessRequest(key, host.titleOf(item) ?: key, item, s.duration.coerceAtLeast(0L), Urgency.AHEAD, quiet = true)) }
                endScout()
            }
            return
        }
        val ahead = upcoming(a)
        scouted = ahead.count { a.getMediaItemAt(it).mediaId in profiles }; scoutTotal = ahead.size
        for (i in ahead) {
            val item = a.getMediaItemAt(i)
            if (item.mediaId in profiles || item.mediaId == id) continue
            startScout(item, scoutSlot)
            return
        }
        // Every song ahead is known: one whose genre was never heard, only guessed or taken from its album, is listened to now. Each is asked once.
        if (options.genreAi) for (i in ahead) {
            val item = a.getMediaItemAt(i)
            if (item.mediaId == id || !io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.wantsListening(item.mediaId) || !genreAsked.add(item.mediaId)) continue
            DjMix.preprocess.tryEmit(PreprocessRequest(item.mediaId, host.titleOf(item) ?: item.mediaId, item, item.mediaMetadata.durationMs ?: 0L, Urgency.AHEAD, quiet = true))
            return
        }
    }

    /**
     * The song was changed by hand: all the songs in the queue are scored again against the song that plays now, and the one that mixes best goes next, if it
     * is clearly better than the one that is there ([REVALIDATE_GAIN] more, or the next one is below the limit). It runs each time that the listening has learned
     * more songs, until all of them are known, or after [REVALIDATE_MS], or when the normal choice is due. A song that the listener put next is not moved.
     */
    private fun revalidate(a: ExoPlayer, remaining: Long) {
        val slot = DjMix.sessionSlot
        val ahead = upcoming(a)
        val known = ahead.count { a.getMediaItemAt(it).mediaId in profiles }
        val everything = scout == null && ahead.isNotEmpty() && known >= ahead.size
        if (everything || System.currentTimeMillis() - revalidateSince > REVALIDATE_MS || remaining <= leadMs + CHOOSE_MS) revalidating = false
        if (known == revalidatedWith && !everything) return
        revalidatedWith = known
        val current = a.currentMediaItem?.mediaId?.let { profiles[it] }
        val out = analyzers[slot]
        // The song that plays is known from what was heard of it so far, or from what was learned of it before.
        val heard = gridOf(slot, a.currentMediaItem?.mediaId)
        val outgoing = (if (heard != null) TrackSummary(heard, keyOf(a.currentMediaItem?.mediaId, out.key?.camelot), out.energyRecent, out.origin, swing = out.swing.takeIf { options.groove })
            else current?.summary?.let { if (options.groove) it else it.withoutSwing() } ?: return).let { it.withGenre(genreOf(a.currentMediaItem?.mediaId, it)) }
        val rate = DjMix.streams[slot].ring?.rate ?: current?.rate ?: 44_100
        val next = a.nextMediaItemIndex
        if (next == C.INDEX_UNSET || a.getMediaItemAt(next).mediaId in DjMix.pins.value) return
        val arc = if (options.arc) EnergyArc(played.toList() + listOfNotNull(outgoing.energy)) else null
        val scored = ahead.mapNotNull { i ->
            val measured = profiles[a.getMediaItemAt(i).mediaId] ?: return@mapNotNull null
            val summary = (if (options.groove) measured.summary else measured.summary.withoutSwing()).let { it.withKey(keyOf(a.getMediaItemAt(i).mediaId, it.camelot)) }
            val d = MixPlanner.decide(outgoing, summary, rate, measured.rate, rising(outgoing), tempoLimit())
            Triple(i, d.match, d.match + MixPlanner.rankBonus(d.kind, options.beatFirst) + 0.1 * (arc?.score(summary.energy) ?: 0.5))
        }
        val here = scored.firstOrNull { it.first == next } ?: return
        val best = scored.filter { it.first != next && it.second >= options.minMatch }.maxByOrNull { it.third } ?: return
        if (here.second >= options.minMatch && best.third < here.third + REVALIDATE_GAIN) return
        android.util.Log.i("OpenTune", "D'JAI checked the queue: %s goes next, %.0f%% against %.0f%% for %s".format(host.titleOf(a.getMediaItemAt(best.first)), best.second * 100, here.second * 100, host.titleOf(a.getMediaItemAt(next))))
        promote(a, best.first)
        changedTitle = host.titleOf(a.getMediaItemAt(a.nextMediaItemIndex)); changedMatch = best.second
        choiceMatch[a.getMediaItemAt(a.nextMediaItemIndex).mediaId] = best.second
    }

    private fun startScout(item: MediaItem, scoutSlot: Int) {
        val b = host.buildAnalysis(scoutSlot)
        DjMix.streams[scoutSlot].clear()
        // The mixer never reads this deck. It only decodes, so that the analyzer can listen.
        b.setMediaItem(item)
        scoutAnalyzer.hintBpm = hintFor(item)
        // Nobody hears this deck, so it plays at the fastest speed that the player allows. The tap sits before the speed change, so the analyzer still sees
        // every frame of the song at its own speed: twenty seconds of it are read in a few seconds.
        b.setPlaybackParameters(androidx.media3.common.PlaybackParameters(SCOUT_SPEED))
        b.playWhenReady = true
        b.prepare()
        scoutAnalyzer.stop(); scoutAnalyzer.start()
        scout = b; scoutId = item.mediaId; scoutSince = System.currentTimeMillis()
    }

    private fun endScout() {
        val s = scout ?: return
        scout = null; scoutId = null
        s.stop(); s.release()
        scoutAnalyzer.stop()
        DjMix.streams[DjMix.SCOUT_SLOT].clear()
    }

    /**
     * Reads what was learned about songs in earlier sessions. Only what scoring needs is kept: the tempo, the key, the energy and the bar.
     * A song that is known is not listened to again, so it is ready the moment the queue shows it.
     */
    private fun loadProfiles(into: MutableMap<String, Profile>) {
        runCatching {
            val file = host.profileFile()
            if (!file.exists()) return
            val lines = file.readLines()
            if (lines.firstOrNull() != PROFILE_VERSION) return
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                if (f.size < 8) continue
                val bpm = f[1].toDoubleOrNull()
                val beat = if (bpm == null) null else BeatAnalysis(bpm, f[2].toDouble(), 0.0, 0, f[3].toFloat(), f[4].toInt(), false)
                // Older files named a family of style here; a name that is not a genre is read as no genre, and is learned again.
                val genre = f.getOrNull(9)?.let { name -> io.github.lnrdo.mytidal.core.dj.MusicGenre.entries.firstOrNull { it.name == name } }
                into[f[0]] = Profile(TrackSummary(beat, f[5].takeIf { it != "-" }, f[6].toDoubleOrNull(), null, swing = f.getOrNull(8)?.toDoubleOrNull(), genre = genre), f[7].toInt())
            }
        }
    }

    private var saveJob: Job? = null

    /** The ids of the songs that have cue points, and the job that publishes what is known, a moment after the last change. */
    private val cueIds = HashSet<String>()
    private var knownJob: Job? = null

    /** The songs that the genre model was asked to hear since the app started. */
    private val genreAsked = HashSet<String>()

    private fun publishKnown() {
        if (knownJob?.isActive == true) return
        knownJob = scope.launch {
            delay(KNOWN_DELAY_MS)
            val map = HashMap<String, DjMix.SongInfo>(profiles.size + cueIds.size)
            for ((id, p) in profiles) map[id] = DjMix.SongInfo(p.summary.beat?.bpm, p.summary.camelot, p.summary.energy, id in cueIds, keptGenre(id))
            for (id in cueIds) if (id !in map) map[id] = DjMix.SongInfo(null, null, null, true)
            DjMix.known.value = map
        }
    }

    /** Tells the engine which songs have cue points, when the app starts. */
    fun refreshKnown(withCues: Collection<String>) { cueIds.clear(); cueIds.addAll(withCues); publishKnown() }

    /** Forgets all that D'JAI kept about songs: the profiles and the cue points. */
    fun forgetAll() { profiles.clear(); cueIds.clear(); runCatching { host.profileFile().delete() }; publishKnown() }

    /** A song got cue points. */
    fun noteCues(id: String) { cueIds.add(id); publishKnown() }

    /**
     * Writes the profiles to the file. Several songs are often learned within seconds of each other, so the write waits a moment and then writes them all
     * at once, and not one file for each song.
     */
    private fun saveProfiles() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            writeProfiles()
        }
    }

    private suspend fun writeProfiles() {
        val lines = ArrayList<String>(profiles.size + 1)
        lines.add(PROFILE_VERSION)
        for ((id, p) in profiles) {
            val b = p.summary.beat
            lines.add(listOf(id.replace('\t', '_').replace('\n', '_'), b?.bpm?.toString() ?: "-", b?.periodSamples?.toString() ?: "0", b?.confidence?.toString() ?: "0",
                b?.beatsPerBar?.toString() ?: "4", p.summary.camelot ?: "-", p.summary.energy?.toString() ?: "-", p.rate.toString(), p.summary.swing?.toString() ?: "-", p.summary.genre?.name ?: "-").joinToString("\t"))
        }
        val file = host.profileFile()
        withContext(Dispatchers.IO) { runCatching { synchronized(this@DjEngine) { file.writeText(lines.joinToString("\n")) } } }
    }

    /** Forgets what was learned about songs. */
    fun forgetProfiles() { profiles.clear(); runCatching { host.profileFile().delete() }; publishKnown() }

    /** A profile from the catalogue: the tempo and the key are known, the energy and the grid are not. */
    private fun provisional(hint: OnlineHint): Profile? {
        val bpm = hint.bpm
        if (bpm == null && hint.camelot == null) return null
        val beat = bpm?.let { BeatAnalysis(it, 60.0 / it * PROVISIONAL_RATE, 0.0, 0, 0.6f) }
        return Profile(TrackSummary(beat, hint.camelot, null, null, genre = hint.genre), PROVISIONAL_RATE)
    }

    /** The songs whose catalogue tempo was logged. */
    private val hintLogged = HashSet<String>()

    /** The tempo that a catalogue gives for the song of [item]: from TIDAL's data, or what was asked of the catalogues. The log says whether there is one. */
    private fun hintFor(item: MediaItem?): Double? {
        val bpm = item?.mediaId?.let { io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore.bpmFor(it) } ?: catalogBpm(item) ?: item?.mediaId?.let { online[it]?.bpm }
        item?.mediaId?.let { if (hintLogged.add(it)) android.util.Log.i("OpenTune", "D'JAI catalogue tempo of ${host.titleOf(item)}: ${bpm?.let { b -> "%.1f".format(b) } ?: "none"}") }
        return bpm
    }

    /** How sure the genre of a song is, from 0 to 1. One that is only guessed from the sound counts for little. */
    private fun sureOf(id: String?): Double = id?.let { io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.reading(it) }?.let { if (it.fromListener) 1.0 else (it.confidence * 1.4).coerceIn(.2, 1.0) } ?: .4

    /** Whether the set climbs: the last songs each had as much energy as the one before, or more, and the last clearly more than the first. */
    private fun rising(now: TrackSummary): Boolean = (played.toList().takeLast(2) + listOfNotNull(now.energy)).let { e -> e.size >= 2 && e.zipWithNext().all { (x, y) -> y >= x - .2 } && e.last() > e.first() + .3 }

    private fun readVoices(id: String?) {
        if (id == null || !options.voices || id in voices) return
        voices[id] = null
        if (voices.size > 64) voices.remove(voices.keys.first())
        scope.launch { runCatching { host.lyricsOf(id) }.getOrNull()?.let { io.github.lnrdo.mytidal.core.dj.VocalMap.of(it) }?.let { voices[id] = it } }
    }

    /** The genre that is known of a song, or null. What was heard, learned or said goes before the older file, whose genre may have been a guess. */
    private fun keptGenre(id: String): io.github.lnrdo.mytidal.core.dj.MusicGenre? = io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.reading(id).let { if (it != null) it.genre else profiles[id]?.summary?.genre }

    /** The genre of the song [id], for a summary built from what is being heard. Last comes a guess from the sound, when it is a clear case; it is used and not kept. */
    private fun genreOf(id: String?, heard: TrackSummary?): io.github.lnrdo.mytidal.core.dj.MusicGenre? =
        id?.let(::keptGenre) ?: io.github.lnrdo.mytidal.core.dj.MusicGenre.guess(heard?.beat?.bpm, heard?.swing, heard?.energy)

    /** More is known of the genre of a song: it is kept with the song. */
    fun genreRead(id: String) { io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.reading(id)?.let { setGenre(id, it.genre) } }

    /** Starts listening to the labels: a correction by the listener is kept with the song at once. */
    private fun watchLabels() {
        io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.onLabel = { id, genre -> scope.launch { setGenre(id, genre); publishKnown(); publish() } }
        // What was learned may change the genres of songs that were heard before.
        io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.onLearned = { scope.launch { profiles.keys.toList().forEach(::genreRead); publishKnown() } }
    }

    /** A genre was given for a song that is known already: it replaces what was kept. */
    private fun setGenre(id: String, genre: io.github.lnrdo.mytidal.core.dj.MusicGenre?) {
        val p = profiles[id] ?: return
        if (p.summary.genre == genre) return
        profiles[id] = Profile(p.summary.withGenre(genre), p.rate)
        saveProfiles(); publishKnown()
    }

    /** Keeps what a song that was prepared on request taught: it replaces what the short listening found. */
    fun learn(id: String, summary: TrackSummary, rate: Int) { remember(id, Profile(summary, rate)) }

    private fun remember(id: String, profile: Profile) {
        publishKnown()
        // A guess from the sound is not kept: it would pass for something known.
        val s = profile.summary
        val genre = keptGenre(id)
        profiles.remove(id)
        profiles[id] = if (genre == s.genre) profile else Profile(s.withGenre(genre), profile.rate)
        while (profiles.size > MAX_PROFILES) profiles.remove(profiles.keys.first())
        saveProfiles()
    }

    /**
     * Makes sure that the next track is a good one. The songs after the current one that were listened to are scored against the end of the
     * current track. When the next one matches by less than 70 percent, the best match takes its place in the queue.
     */
    private fun chooseNext(a: ExoPlayer) {
        val slot = DjMix.sessionSlot
        val out = analyzers[slot]
        val rate = DjMix.streams[slot].ring?.rate ?: return
        val outgoing = TrackSummary(gridOf(slot, a.currentMediaItem?.mediaId), keyOf(a.currentMediaItem?.mediaId, out.key?.camelot), out.energyRecent, out.origin, swing = out.swing.takeIf { options.groove })
            .let { it.withGenre(genreOf(a.currentMediaItem?.mediaId, it), sureOf(a.currentMediaItem?.mediaId)) }
        val next = a.nextMediaItemIndex
        if (next == C.INDEX_UNSET) return
        if (a.getMediaItemAt(next).mediaId in DjMix.pins.value) return
        // A song that was listened to is scored from what was heard, and one that was not from what the catalogue says.
        val candidates = upcoming(a).mapNotNull { i ->
            val key = a.getMediaItemAt(i).mediaId
val measured = profiles[key]
            (measured ?: online[key]?.let(::provisional))?.let { Candidate(i, (if (options.groove) it.summary else it.summary.withoutSwing()).let { s -> s.withGenre(s.genre, sureOf(key)).withKey(keyOf(key, s.camelot)) }, it.rate, verified = measured != null) }
        }
        android.util.Log.i("OpenTune", "D'JAI scores: " + candidates.joinToString { c ->
            "%s%s %.0f%%".format(if (c.index == next) "*" else "", host.titleOf(a.getMediaItemAt(c.index)), MixPlanner.decide(outgoing, c.summary, rate, c.rate, rising(outgoing), tempoLimit()).match * 100)
        })
        // The songs that played last shape the choice: a run of loud songs, or of quiet ones, gives way to one that breaks it.
        val arc = if (options.arc) EnergyArc(played.toList() + listOfNotNull(outgoing.energy)) else null
        val best = MixPlanner.choose(outgoing, rate, candidates, next, arc, options.minMatch, options.beatFirst, rising(outgoing), tempoLimit(), onward = true) ?: return
        val match = MixPlanner.decide(outgoing, best.summary, rate, best.rate, rising(outgoing), tempoLimit()).match
        if (best.index != next) {
            promote(a, best.index)
            changedTitle = host.titleOf(a.getMediaItemAt(a.nextMediaItemIndex)); changedMatch = match
            android.util.Log.i("OpenTune", "D'JAI changed the next song for a better match: %.0f%%".format(match * 100))
        } else { changedTitle = null; changedMatch = match }
        a.getMediaItemAt(a.nextMediaItemIndex).mediaId.let { choiceMatch[it] = match }
        if (choiceMatch.size > 64) choiceMatch.remove(choiceMatch.keys.first())
    }

    /**
     * Looks again for a better next song, with what was read of the outgoing song and of the next one while they decoded. The songs ahead that were listened to
     * are scored against the outgoing song, and the best one that goes clearly better than [current] takes the place of the next one. Returns whether it did.
     */
    private fun rechoose(a: ExoPlayer, outgoing: TrackSummary, current: Double, rate: Int): Boolean {
        val next = a.nextMediaItemIndex
        if (a.getMediaItemAt(next).mediaId in DjMix.pins.value) return false
        val best = upcoming(a).filter { it != next }.mapNotNull { i ->
            a.getMediaItemAt(i).mediaId.let { key -> profiles[key]?.let { Triple(i, (if (options.groove) it.summary else it.summary.withoutSwing()).let { s -> s.withGenre(s.genre, sureOf(key)).withKey(keyOf(key, s.camelot)) }, it.rate) } }
        }.map { (i, summary, r) -> MixPlanner.decide(outgoing, summary, rate, r, rising(outgoing), tempoLimit()).let { d -> Triple(i, d.match, d.match + MixPlanner.rankBonus(d.kind, options.beatFirst)) } }
            .filter { it.second >= maxOf(options.minMatch, current + RECHOOSE_GAIN) }.maxByOrNull { it.third }?.let { Pair(it.first, it.second) } ?: return false
        android.util.Log.i("OpenTune", "D'JAI changed the next song: %.0f%% on the mix, %.0f%% for %s".format(current * 100, best.second * 100, host.titleOf(a.getMediaItemAt(best.first))))
        promote(a, best.first)
        changedTitle = host.titleOf(a.getMediaItemAt(a.nextMediaItemIndex)); changedMatch = best.second
        choiceMatch[a.getMediaItemAt(a.nextMediaItemIndex).mediaId] = best.second
        return true
    }

    private fun startPreroll(a: ExoPlayer, next: Int, id: String) {
        outSlot = DjMix.sessionSlot; inSlot = 1 - outSlot
        val items = (0 until a.mediaItemCount).map(a::getMediaItemAt)
        val b = host.buildDeck(inSlot)
        b.shuffleModeEnabled = a.shuffleModeEnabled
        b.repeatMode = a.repeatMode
        b.pauseAtEndOfMediaItems = a.pauseAtEndOfMediaItems
        // A song whose drop is far into it starts a little before the blend that leads to the drop, so that it will have been decoded in time.
        incomingCues = if (options.cues && djai) host.cuesOf(items[next].mediaId) else emptyList()
        entryMs = if (options.cues && djai) io.github.lnrdo.mytidal.core.dj.HotCues.entry(host.hotCuesOf(items[next].mediaId), items[next].mediaMetadata.durationMs ?: 0L)?.atMs else null
        readVoices(id); readVoices(items[next].mediaId)
        pairing = if (!options.cues || !djai) null else pairUp(a, id, items[next])
        incomingStartMs = entryMs?.let { if (it > DROP_FAR_MS) it - DROP_LEAD_MS else 0L } ?: pairing?.entry?.let { if (it.spot == io.github.lnrdo.mytidal.core.dj.Spot.INTRO) 0L else startBefore(items[next].mediaId, it.atMs) }
            ?: startForDrop(items[next].mediaId, incomingCues)
        b.setMediaItems(items, next, incomingStartMs)
        analyzers[inSlot].hintBpm = hintFor(items[next])
        DjMix.streams[inSlot].clear()
        DjMix.mixer.setSource(inSlot, DjMix.streams[inSlot])
        DjMix.mixer.setGain(inSlot, host.gainFor(items[next]))
        if (djai) { analyzers[inSlot].stop(); analyzers[inSlot].start(); analyzers[outSlot].start() }
        b.playWhenReady = a.playWhenReady
        b.addListener(mirrorIn)
        b.prepare()
        a.addListener(watcher); a.addListener(mirrorOut)
        outgoing = a; incoming = b
        itemId = id
        nextTitle = host.titleOf(items[next])
        plan = null; decision = null; quality = null; swapped = false; plannedBeats = null
        state = State.PREPARING
    }

    /** Where to start the incoming song: at the beginning, or before the blend into its drop when the drop is too far to be decoded in time. */
    private fun startForDrop(id: String, cues: List<Cue>): Long {
        return startBefore(id, (cues.firstOrNull { it.kind == CueKind.DROP } ?: return 0L).atMs)
    }

    private fun startBefore(id: String, atMs: Long): Long {
        if (atMs <= DROP_FAR_MS) return 0L
        val bpm = profiles[id]?.summary?.beat?.bpm ?: online[id]?.bpm ?: DEFAULT_BPM
        val blendMs = (32 * 60_000.0 / bpm).toLong()
        return (atMs - blendMs - DROP_LEAD_MS).coerceAtLeast(0L)
    }

    /** Sets the cues of both songs and picks the exit of the one and the entry of the other that fit. Without the parts of a song there is nothing to pick from. */
    private fun pairUp(a: ExoPlayer, id: String, next: MediaItem): io.github.lnrdo.mytidal.core.dj.Pairing? {
        val nextId = next.mediaId
        val outBeat = gridOf(DjMix.sessionSlot, id)
        val out = mapOf(id, a.duration, outBeat); val into = mapOf(nextId, next.mediaMetadata.durationMs ?: 0L, null)
        if (out.cues.isEmpty() && into.cues.isEmpty()) return null
        val one = out.bpm; val two = into.bpm
        val beat = one == null || two == null || listOf(1.0, 2.0, .5).any { kotlin.math.abs(two / one * it - 1) <= tempoLimit() }
        val genres = listOfNotNull(keptGenre(id), keptGenre(nextId))
        val dance = genres.size == 2 && genres.all { it.family == io.github.lnrdo.mytidal.core.dj.GenreFamily.ELECTRONIC || it.family == io.github.lnrdo.mytidal.core.dj.GenreFamily.BASS }
        return io.github.lnrdo.mytidal.core.dj.AutoCues.pair(out, into, a.currentPosition, beat, dance, (id + nextId).hashCode()).also { p ->
            android.util.Log.i("OpenTune", "D'JAI cues for the mix: leaves at " + p.exits.joinToString { (m, c) -> "%s %d s (%.1f)".format(m.spot, m.atMs / 1000, c) }.ifEmpty { "the end" } + ", enters on ${p.entry.spot} ${p.entry.atMs / 1000} s")
        }
    }

    // The next track decodes. When its tempo, key and energy are known, the transition is planned.
    private fun preparing() {
        val a = outgoing ?: return abort("lost")
        val b = incoming ?: return abort("lost")
        if (b.playerError != null) return abort("deck error")
        val remaining = a.duration - a.currentPosition
        if (remaining < (if (djai) 16_000L else crossfadeMs + 1_500L)) return abort("too late")
        val analysisIn = analyzers[inSlot]; val analysisOut = analyzers[outSlot]
        val ringOut = DjMix.streams[outSlot].ring ?: return
        val ringIn = DjMix.streams[inSlot].ring ?: return
        if (!djai) {
            // A plain crossfade needs only a few seconds of the next track in its ring.
            if (ringIn.written - ringIn.discontinuity < 2.5 * ringIn.rate) return
            // The song that plays may still be on its way back to its own tempo: a new mix waits until it is there.
            val pos = planFrom(ringOut)
            val end = soundEnd(a, ringOut, outSlot, itemId) ?: pos + (remaining / 1000.0 - END_BIAS_SECONDS) * ringOut.rate
            val lengthOut = (crossfadeMs.toLong() * DjMix.OUT_RATE / 1000).toInt()
            val span = lengthOut.toDouble() * ringOut.rate / DjMix.OUT_RATE
            val start = end - 0.3 * ringOut.rate - span
            if (start < pos + 0.3 * ringOut.rate) return abort("too late")
            val simple = MixPlan(outSlot, inSlot, start, ringIn.oldest().toDouble(), lengthOut, 1.0, MixKind.CROSSFADE, 0, 0, 0.5)
            plan = simple; decision = null; quality = null
            cue(b, ringIn, simple)
            return
        }
        val enough = analysisIn.seconds >= READ_SECONDS
        val short = remaining < SOFT_FALLBACK_MS && analysisIn.seconds >= 5f
        if (!enough && !short) return
        val inCues = incomingCues.filter { it.atMs >= incomingStartMs }
            .map { CueMark(it.kind, ringIn.discontinuity + (it.atMs - incomingStartMs) * ringIn.rate / 1000.0) }
        // What the listening ahead learned about the song, from more of it than is decoded now, goes first: the choice and the plan then see the same song.
        val incomingId = b.currentMediaItem?.mediaId
        val known = incomingId?.let { profiles[it] }?.summary
        // Where the start of each song is in its ring, for the beats, the lyrics, and the listener's own places to leave the one and to enter the other.
        val zeroOut = zeroOf(outSlot, itemId) ?: (ringOut.written - a.currentPosition * ringOut.rate / 1000.0)
        val zeroIn = zeroOf(inSlot, incomingId) ?: (ringIn.discontinuity - incomingStartMs * ringIn.rate / 1000.0)
        val heardOut = heardMs(a)
        // The cue points of the songs, as frames of their rings.
        val outCues = if (options.cues) host.cuesOf(itemId.orEmpty()).filter { it.atMs > heardOut }.map { CueMark(it.kind, zeroOut + it.atMs * ringOut.rate / 1000.0) } else emptyList()
        val exit = if (options.cues) io.github.lnrdo.mytidal.core.dj.HotCues.exit(host.hotCuesOf(itemId.orEmpty()), a.duration, heardOut) else null
        // The grids are read from the real beats near the place where the songs meet, so that a song that speeds up or slows down is still met on its beat.
        fun summaryOfOut(ms: Double): TrackSummary {
            val beats = beatsIn(outSlot, itemId, ms)
            return TrackSummary(beats?.first ?: analysisOut.beat, keyOf(itemId, analysisOut.key?.camelot), analysisOut.energyRecent, if (beats != null) beats.second else analysisOut.origin, outCues, analysisOut.swing.takeIf { options.groove })
                .let { it.withGenre(genreOf(itemId, it), sureOf(itemId)) }
        }
        fun summaryOfIn(ms: Double): TrackSummary {
            val grid = beatsIn(inSlot, incomingId, ms)?.first
            // The song is begun at the bar in which its drums come in.
            val hit = analysisIn.origin
            val origin = if (grid == null || hit == null) hit else io.github.lnrdo.mytidal.core.dj.BarFinder.origin(grid, hit + grid.periodSamples * grid.beatsPerBar / 2)
            return TrackSummary(grid ?: analysisIn.beat, keyOf(incomingId, analysisIn.key?.camelot), known?.energy ?: (analysisIn.energyIntro ?: analysisIn.energyRecent), origin, inCues,
                (known?.swing ?: analysisIn.swing).takeIf { options.groove }).let { it.withGenre(known?.genre ?: genreOf(incomingId, it), sureOf(incomingId)) }
        }
        var summaryOut = summaryOfOut((exit?.atMs ?: pairing?.exits?.firstOrNull { it.first.atMs > heardOut }?.first?.atMs ?: (a.duration - 30_000L)).toDouble())
        var summaryIn = summaryOfIn((entryMs ?: pairing?.entry?.atMs ?: (incomingStartMs + 10_000L)).toDouble())
        val lock = mayLock()
        val limit = tempoLimit()
        val settled = planFrom(ringOut)
        // The end is placed a little early: a song fades before its file ends.
        val end = soundEnd(a, ringOut, outSlot, itemId) ?: settled + (remaining / 1000.0 - END_BIAS_SECONDS) * ringOut.rate
        val first = ringIn.oldest().toDouble() + ringIn.rate * 0.1
        var chosen = MixPlanner.decide(summaryOut, summaryIn, ringOut.rate, ringIn.rate, rising(summaryOut), limit)
        // A song at twice or half the tempo is mixed on the beat with its grid read at half or double time: the plan and the kick lock use that grid.
        fun readAt(d: MixDecision, s: TrackSummary) = if (d.gridFactor != 1.0) s.withBeat(s.beat?.scaled(d.gridFactor)) else s
        var gridIn = if (chosen.gridFactor != 1.0) summaryIn.withBeat(summaryIn.beat?.scaled(chosen.gridFactor)) else summaryIn
        if (chosen.gridFactor != 1.0 && checkedFor != incomingId) android.util.Log.i("OpenTune", "D'JAI mixes the next song at %s time".format(if (chosen.gridFactor > 1.0) "half" else "double"))
        if (checkedFor != incomingId) android.util.Log.i("OpenTune", "D'JAI styles: %s into %s".format(summaryOut.genre ?: "unknown", summaryIn.genre ?: "unknown"))
        if (checkedFor != incomingId) android.util.Log.i("OpenTune", "D'JAI match for the mix %.0f%% (%.1f and %.1f BPM, swing %.2f and %.2f, tempo %.2f, key %.2f, energy %.2f, groove %s), at the choice %s".format(chosen.match * 100, summaryOut.beat?.bpm ?: 0.0, summaryIn.beat?.bpm ?: 0.0, summaryOut.swing ?: 0.0, summaryIn.swing ?: 0.0, chosen.tempoScore,
            chosen.keyScore, chosen.energyScore, chosen.grooveScore?.let { "%.2f".format(it) } ?: "unknown", incomingId?.let { choiceMatch[it] }?.let { "%.0f%%".format(it * 100) } ?: "unknown"))
        // A mix whose match is low, with what is known now, is given another song when there is time and a better one: it must be a good mix.
        checkedFor = incomingId
        if (chosen.match < options.minMatch && rechosenFor != itemId && remaining > RECHOOSE_MS) {
            // The songs ahead are looked at again once for each song, whether or not a better one is found.
            rechosenFor = itemId
            if (rechoose(a, summaryOut, chosen.match, ringOut.rate)) {
                abort("a better song")
                attempted = null
                return
            }
        }
        val store = io.github.lnrdo.mytidal.stems.StemSwitch.store
        fun context(d: MixDecision, next: TrackSummary) = io.github.lnrdo.mytidal.core.dj.MixContext(outSlot, inSlot, d, summaryOut, next, ringOut.rate, ringIn.rate, DjMix.OUT_RATE,
            // A song that is played faster is let go sooner, so that it does not run dry: the mix leaves time for that.
            settled + extraLead(d.speedIncoming, if (d.blendBeats >= 32) LONGEST_BEATS else d.blendBeats + MixScheduler.TAIL_BEATS, summaryOut.beat?.bpm) * ringOut.rate, end, first,
            voicesOut = itemId?.let { voices[it] }?.takeIf { options.voices }?.let { io.github.lnrdo.mytidal.core.dj.DeckVoices(it, zeroOut, ringOut.rate) },
            voicesIn = incomingId?.let { voices[it] }?.takeIf { options.voices }?.let { io.github.lnrdo.mytidal.core.dj.DeckVoices(it, zeroIn, ringIn.rate) },
            stemsOut = options.voices && itemId?.let { store?.has(it) } == true, stemsIn = options.voices && incomingId?.let { store?.has(it) } == true,
            enterAt = entryMs?.let { maxOf(first, zeroIn + it * ringIn.rate / 1000.0) }, exitAt = exit?.let { zeroOut + it.atMs * ringOut.rate / 1000.0 },
            exits = pairing?.exits.orEmpty().map { (m, cost) -> io.github.lnrdo.mytidal.core.dj.MixSpot(m.spot, zeroOut + m.atMs * ringOut.rate / 1000.0, cost) },
            entry = pairing?.takeIf { entryMs == null && incomingCues.isNotEmpty() }?.entry?.let { io.github.lnrdo.mytidal.core.dj.MixSpot(it.spot, zeroIn + it.atMs * ringIn.rate / 1000.0) },
            recipes = options.recipes, last = lastRecipe, seed = (itemId + incomingId).hashCode(), keyLock = lock)
        var found: MixPlan? = null
        if (chosen.kind == MixKind.BEAT) {
            found = io.github.lnrdo.mytidal.core.dj.RecipePlanner.plan(context(chosen, gridIn))
            // A phrase boundary may be a few seconds away, so the planner waits for one unless the track is nearly over.
            if (found == null && !short) return
            // The place is known now: the grids are read again just there, and the mix is planned on them, until they stay as they are.
            for (turn in 0 until 2) {
                val p = found ?: break
                val swapBeats = p.blendBeats
                val a1 = summaryOut.beat ?: break; val b1 = gridIn.beat ?: break
                val atOut = p.startOutgoing + swapBeats * a1.periodSamples; val atIn = p.startIncoming + swapBeats * b1.periodSamples
                val nextOut = summaryOfOut((atOut - zeroOut) * 1000 / ringOut.rate); val nextIn = summaryOfIn((atIn - zeroIn) * 1000 / ringIn.rate)
                val decided = MixPlanner.decide(nextOut, nextIn, ringOut.rate, ringIn.rate, rising(nextOut), limit); val read = readAt(decided, nextIn)
                val a2 = nextOut.beat ?: break; val b2 = read.beat ?: break
                fun off(x: BeatAnalysis, frame: Double, rate: Int) = ((frame - x.anchorSample) / x.periodSamples).let { kotlin.math.abs(it - Math.round(it)) * x.periodSamples * 1000 / rate }
                if (decided.kind == MixKind.BEAT && off(a2, atOut, ringOut.rate) < GRID_STAYS_MS && off(b2, atIn, ringIn.rate) < GRID_STAYS_MS && kotlin.math.abs(a2.periodSamples / a1.periodSamples - 1) < .0005 && kotlin.math.abs(b2.periodSamples / b1.periodSamples - 1) < .0005) break
                // Just there the bar may be unsure, or the tempos too far apart: then the songs are blended softly.
                if (decided.kind != MixKind.BEAT) { found = null; break }
                summaryOut = nextOut; summaryIn = nextIn; chosen = decided; gridIn = read
                found = io.github.lnrdo.mytidal.core.dj.RecipePlanner.plan(context(decided, read)) ?: break
            }
        }
        if (found == null) {
            // The songs are as alike as they were: a mix that did not fit on the beat is soft, but its match is not lowered.
            chosen = MixDecision(MixKind.SOFT, 1.0, chosen.keyScore, chosen.bpmOutgoing, chosen.bpmIncoming, chosen.energyOutgoing, chosen.energyIncoming, chosen.energyScore, chosen.tempoScore, 16, chosen.grooveScore, chosen.genreScore, genreSure = chosen.genreSure,
                tempoKnown = chosen.tempoKnown, keyKnown = chosen.keyKnown, energyKnown = chosen.energyKnown)
            found = io.github.lnrdo.mytidal.core.dj.RecipePlanner.plan(context(chosen, summaryIn)) ?: return
        } else {
            found = lockKicks(found, summaryOut.beat!!, gridIn.beat!!, ringOut, ringIn)
        }
        found = level(found, ringOut, ringIn, host.gainFor(b.currentMediaItem))
        // With the filters off they are no steps of the mix either, so that the picture does not show what is not heard.
        if (!options.filters) found = found.copy(steps = found.steps.ifEmpty { io.github.lnrdo.mytidal.core.dj.MixScript.standard(found.blendBeats, found.tailBeats) }
            .filterNot { it.move == io.github.lnrdo.mytidal.core.dj.MixMove.LOWPASS || it.move == io.github.lnrdo.mytidal.core.dj.MixMove.HIGHPASS })
        script = io.github.lnrdo.mytidal.core.dj.MixScript(found); loopFilled = false
        val beatSeconds = found.lengthOut.toDouble() / DjMix.OUT_RATE / found.beats.coerceAtLeast(1)
        fun marks(cues: List<CueMark>, start: Double, rate: Double) = cues.filter { it.kind != CueKind.START && it.kind != CueKind.END }.map { MixCue(it.kind, (it.frame - start) / rate / beatSeconds) }.filter { it.beat >= 0 && it.beat < found.beats }
        cuesOut = marks(outCues, found.startOutgoing, ringOut.rate.toDouble()); cuesIn = marks(inCues, found.startIncoming, ringIn.rate * found.speedIncoming)
        android.util.Log.i("OpenTune", "D'JAI mixes by %s, %d and %d beats%s, for %.0f s".format(found.recipe, found.blendBeats, found.tailBeats, if (found.apart) ", the voices apart" else "", found.lengthOut.toDouble() / DjMix.OUT_RATE))
        if (found.kind == MixKind.BEAT) android.util.Log.i("OpenTune", "D'JAI puts the next song at %.2f BPM on %.2f, at %.4f times its speed".format(gridIn.beat?.bpm ?: 0.0, summaryOut.beat?.bpm ?: 0.0, found.speedIncoming))
        rideOut(found, zeroOut, ringOut.rate, beatSeconds)
        plan = found; decision = chosen
        // What is shown is how good this mix is, and not only how alike the songs are.
        quality = io.github.lnrdo.mytidal.core.dj.MixJudge.of(found, context(chosen, if (found.kind == MixKind.BEAT) gridIn else summaryIn)).also { q ->
            android.util.Log.i("OpenTune", "D'JAI plans a mix of %.0f%%%s%s, %.0f%% of it known, voices together for %.1f s".format(q.match * 100, if (q.gold) ", gold" else "", q.lack?.let { ", short of $it" }.orEmpty(), q.known * 100, q.voices))
        }
        planEffects = listOfNotNull(if (exit != null || entryMs != null) "YOUR CUE" else null, if (found.kind == MixKind.BEAT && chosen.gridFactor > 1.0) "HALF" else if (found.kind == MixKind.BEAT && chosen.gridFactor < 1.0) "DOUBLE" else null,
            if (found.roll != null) "ROLL" else null, if (found.dropEntry) "DROP" else null, if (found.echo != null) "ECHO" else null,
            if (found.exit == io.github.lnrdo.mytidal.core.dj.Spot.OUTRO) "OUTRO" else null).joinToString(" ")
        if (planEffects.isNotEmpty()) android.util.Log.i("OpenTune", "D'JAI effects: $planEffects")
        planBpmIn = summaryIn.beat?.bpm; planKeyIn = summaryIn.camelot
        plannedBeats = beatsNow(incomingId)
        cue(b, ringIn, found, zeroIn)
    }

    /** Where the song of a deck is heard, in milliseconds. Its player is ahead of that. */
    private fun heardMs(p: ExoPlayer): Long = SongClock.nowMs(p.currentMediaItem?.mediaId, p.currentPosition)

    /** The first frame from which a mix may be planned: the song that plays must be at its own tempo by then. */
    private fun planFrom(ring: PcmRing): Double = DjMix.mixer.position(outSlot) + DjMix.mixer.settling.toDouble() * ring.rate / DjMix.OUT_RATE * maxOf(1.0, DjMix.mixer.speed(outSlot))

    /** The frame at which a song ends, a little early, or null when its place in the ring is not known. */
    private fun soundEnd(p: ExoPlayer, ring: PcmRing, slot: Int, id: String?): Double? = if (p.duration <= 0) null else zeroOf(slot, id)?.let { it + (p.duration / 1000.0 - END_BIAS_SECONDS) * ring.rate }

    private fun extraLead(speed: Double, beats: Int, bpm: Double?): Double = (60.0 / (bpm ?: DEFAULT_BPM)).let { beat -> io.github.lnrdo.mytidal.core.dj.MixSync.extraSeconds(speed, beats * beat, beat) }

    private var tiredUntil = 0L
    /** Whether the phone can keep the pitch of a song now: it is not hot, does not save power, and the mixer has time to spare. */
    private fun mayLock(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (output.load > MAX_LOAD && now > tiredUntil) { tiredUntil = now + TIRED_MS; android.util.Log.i("OpenTune", "D'JAI lets the pitch go with the tempo: the mixer needs %.0f%% of the time".format(output.load * 100)) }
        return now >= tiredUntil && host.comfortable
    }

    private fun tempoLimit() = if (mayLock()) MixPlanner.MAX_TEMPO_LOCKED else MixPlanner.MAX_TEMPO_CHANGE

    private fun beatsNow(incomingId: String?) = itemId?.let(host::beatsOf)?.revision to incomingId?.let(host::beatsOf)?.revision

    /** Sends the incoming player back to a little before where the mix enters it, and holds it there. The plan goes to the mixer once the player is there. */
    private fun cue(b: ExoPlayer, ringIn: io.github.lnrdo.mytidal.core.dj.PcmRing, found: MixPlan, zero: Double = ringIn.discontinuity - incomingStartMs * ringIn.rate / 1000.0) {
        // Where the mix enters the song, in milliseconds of the song.
        enterMs = (found.startIncoming - zero) * 1000.0 / ringIn.rate
        cueMs = (enterMs - CUE_LEAD_MS).toLong().coerceAtLeast(0L)
        cueDiscontinuity = ringIn.discontinuity
        cueSince = System.currentTimeMillis()
        pending = found
        incomingHeld = true
        b.playWhenReady = false
        script?.steps?.filter { it.move == io.github.lnrdo.mytidal.core.dj.MixMove.STEM && it.incoming }?.takeIf { it.isNotEmpty() }?.let { steps ->
            val beatMs = found.lengthOut * 1000.0 / DjMix.OUT_RATE / found.beats * found.speedIncoming
            b.currentMediaItem?.mediaId?.let { id -> io.github.lnrdo.mytidal.stems.StemSwitch.rides[inSlot] = io.github.lnrdo.mytidal.core.stems.StemRide(id, steps.map { io.github.lnrdo.mytidal.core.stems.StemRamp(it.stem, enterMs + it.from * beatMs, enterMs + it.to * beatMs, true) }) }
        }
        // The analyzer of the deck starts again after the seek, and reads where in the song it starts from here: the song is learned from its start.
        positions[inSlot] = cueMs
        b.seekTo(cueMs)
        android.util.Log.i("OpenTune", "D'JAI cue: the incoming song enters at %.1f s, held at %.1f s".format(enterMs / 1000, cueMs / 1000.0))
        state = State.CUEING
    }

    /** The fades of the stems of the song that leaves. The song is decoded a little ahead of what is heard, so they are set by the place in the song. */
    private fun rideOut(p: MixPlan, zero: Double, rate: Int, beatSeconds: Double) {
        val steps = p.steps.filter { it.move == io.github.lnrdo.mytidal.core.dj.MixMove.STEM && !it.incoming }
        val id = itemId
        if (steps.isEmpty() || id == null) return
        val start = (p.startOutgoing - zero) * 1000.0 / rate
        io.github.lnrdo.mytidal.stems.StemSwitch.rides[outSlot] = io.github.lnrdo.mytidal.core.stems.StemRide(id, steps.map { io.github.lnrdo.mytidal.core.stems.StemRamp(it.stem, start + it.from * beatSeconds * 1000, start + it.to * beatSeconds * 1000, false) })
    }

    /**
     * Lets the incoming player go a little before its song is needed: at the start of the mix, or at the cut of one that has one. A song that repeats its start is
     * held again once the loop is in the ring, until the loop lets go, so that the player does not run ahead of what is heard.
     */
    private fun feedIncoming(a: ExoPlayer, p: MixPlan, ringOut: PcmRing) {
        val b = incoming ?: return
        val beatMs = p.lengthOut * 1000.0 / DjMix.OUT_RATE / p.beats.coerceAtLeast(1)
        val mixing = DjMix.mixer.mixing
        val now = if (mixing) DjMix.mixer.progress * p.beats * beatMs else -(p.startOutgoing - DjMix.mixer.position(outSlot)) / ringOut.rate * 1000.0
        val loop = script?.steps?.firstOrNull { it.move == io.github.lnrdo.mytidal.core.dj.MixMove.LOOP && it.incoming }
        val ringIn = DjMix.streams[inSlot].ring
        val margin = RELEASE_MARGIN_MS + extraLead(p.speedIncoming, p.beats, 60_000.0 / beatMs) * 1000
        if (incomingHeld) {
            val wait = if (loopFilled) loop!!.to * beatMs - margin else (script?.cut ?: 0.0) * beatMs - (enterMs - cueMs) - margin
            if (now >= wait) { incomingHeld = false; b.playWhenReady = a.playWhenReady }
        } else if (loop != null && !loopFilled && ringIn != null && ringIn.written >= p.startIncoming + (loop.loopBeats * beatMs * p.speedIncoming + LOOP_SPARE_MS) * ringIn.rate / 1000.0) {
            loopFilled = true
            if (now < loop.to * beatMs - margin - RELEASE_MARGIN_MS) { incomingHeld = true; b.playWhenReady = false }
        }
    }

    /** Waits for the seek of the cue to reach the ring, then gives the mixer the plan with the entry at its new frame. */
    private fun cueing() {
        val a = outgoing ?: return abort("lost")
        val b = incoming ?: return abort("lost")
        val found = pending ?: return abort("lost")
        if (b.playerError != null) return abort("deck error")
        if (a.duration - a.currentPosition < 2_000) return abort("missed")
        val ringIn = DjMix.streams[inSlot].ring ?: return
        // The seek flushes the ring: frames from the new discontinuity on are the song from the cue on.
        if (ringIn.discontinuity == cueDiscontinuity) {
            if (System.currentTimeMillis() - cueSince > CUE_TIMEOUT_MS) abort("cue")
            return
        }
        val placed = found.copy(startIncoming = ringIn.discontinuity + (enterMs - cueMs) * ringIn.rate / 1000.0)
        placedDiscontinuity = ringIn.discontinuity
        plan = placed; pending = null
        finishedBase = DjMix.mixer.finishedSeq
        DjMix.mixer.setPlan(placed)
        state = State.READY
    }

    /**
     * Puts the kicks of the two tracks on top of each other. The grids come from all of the music below 4 kHz, so they can lie a few
     * milliseconds from the bass drum. The kick is measured in the low band of each track against its own grid, and the incoming track is shifted by the
     * difference.
     */
    private fun lockKicks(plan: MixPlan, a: BeatAnalysis, b: BeatAnalysis, ringOut: PcmRing, ringIn: PcmRing): MixPlan {
        // The kicks are measured where both are heard, around the change, or as near to it as there is music.
        val tried = StringBuilder()
        fun near(ring: PcmRing, grid: BeatAnalysis, at: Double): Double? {
            val last = ring.written - 17.5 * grid.periodSamples
            for (back in intArrayOf(8, 24, 40, 56)) {
                val from = minOf(at, last + 8 * grid.periodSamples) - back * grid.periodSamples
                if (from < ring.oldest()) break
                KickAligner.offsetSeconds(ring, grid.anchorSample, grid.periodSamples, from, 16)?.let { return it }
                tried.append(" [").append(KickAligner.last).append(']')
            }
            return null
        }
        val kickOut = near(ringOut, a, plan.startOutgoing + plan.blendBeats * a.periodSamples)
        val kickIn = near(ringIn, b, plan.startIncoming + plan.blendBeats * b.periodSamples)
        if (kickOut == null || kickIn == null) {
            android.util.Log.i("OpenTune", "D'JAI kick lock: no clear kick in %s, the grids are kept:%s".format(if (kickOut == null && kickIn == null) "both songs" else if (kickOut == null) "the song that leaves" else "the next song", tried))
            return plan
        }
        // The incoming grid beat must fall d seconds after the outgoing one, so that kick meets kick.
        val d = (kickOut - kickIn / plan.speedIncoming).coerceIn(-MAX_KICK_SHIFT, MAX_KICK_SHIFT)
        android.util.Log.i("OpenTune", "D'JAI kick lock: out %.1f ms, in %.1f ms, shift %.1f ms".format(kickOut * 1000, kickIn * 1000, d * 1000))
        return plan.copy(startIncoming = plan.startIncoming - d * plan.speedIncoming * ringIn.rate)
    }

    /** Lets the next song come in as loud as this one is where they meet. */
    private fun level(plan: MixPlan, ringOut: PcmRing, ringIn: PcmRing, gainIn: Float): MixPlan {
        val seconds = plan.lengthOut.toDouble() / DjMix.OUT_RATE; val swap = seconds * plan.swap
        val span = minOf(8.0, seconds - swap).coerceAtLeast(3.0)
        val out = io.github.lnrdo.mytidal.core.dj.Loudness.run {
            db(ringOut, plan.startOutgoing + (swap - span) * ringOut.rate, (span * ringOut.rate).toInt()) ?: db(ringOut, ringOut.written - (span + .1) * ringOut.rate, (span * ringOut.rate).toInt()) }
        val into = io.github.lnrdo.mytidal.core.dj.Loudness.db(ringIn, plan.startIncoming + swap * plan.speedIncoming * ringIn.rate, (span * ringIn.rate).toInt())
            // The change may lie beyond what is decoded: then the last that there is before it.
            ?: (ringIn.written - (span + .1) * ringIn.rate).takeIf { it > plan.startIncoming }?.let { io.github.lnrdo.mytidal.core.dj.Loudness.db(ringIn, it, (span * ringIn.rate).toInt()) }
        fun gain(g: Float) = 20 * kotlin.math.log10(g.coerceAtLeast(.01f).toDouble())
        val trim = io.github.lnrdo.mytidal.core.dj.Loudness.trim(out?.plus(gain(host.gainFor(outgoing?.currentMediaItem))), into?.plus(gain(gainIn)))
        if (trim != 1.0) android.util.Log.i("OpenTune", "D'JAI lets the next song in at %.1f dB, as loud as this one".format(20 * kotlin.math.log10(trim)))
        return plan.copy(trim = trim)
    }

    private fun ready() {
        val a = outgoing ?: return abort("lost")
        if (incoming?.playerError != null) return abort("deck error")
        var p = plan
        val ringOut = DjMix.streams[outSlot].ring
        // A second flush of the incoming deck (the player can flush again on its way) moves the entry with it, as long as the mix has not begun.
        val ringIn = DjMix.streams[inSlot].ring
        if (p != null && ringIn != null && ringIn.discontinuity != placedDiscontinuity && !DjMix.mixer.mixing) {
            p = p.copy(startIncoming = ringIn.discontinuity + (enterMs - cueMs) * ringIn.rate / 1000.0)
            placedDiscontinuity = ringIn.discontinuity
            plan = p
            DjMix.mixer.setPlan(p)
        }
        if (incomingHeld && p != null && ringOut != null) {
            // The player decodes in real time, so it is let go a little more than the lead before the mix: the entry is in the ring when the mix reads it.
            feedIncoming(a, p, ringOut)
        }
        if (DjMix.mixer.mixing) { state = State.MIXING; return }
        // The phone got hot, or slow, after the mix was planned: one that needs the pitch to be kept is planned again without it, and is soft when the tempos are too far apart.
        if (djai && p != null && !p.startsWith(mayLock())) { abort("the pitch cannot be kept"); attempted = null; return }
        // The beats of a song were found, or corrected by the listener, after the mix was planned: it is planned again. One that is heard already is left as it is.
        val incomingId = incoming?.currentMediaItem?.mediaId
        if (djai && p != null && plannedBeats != null && beatsNow(incomingId) != plannedBeats) {
            val byHand = listOfNotNull(itemId, incomingId).any { host.beatsOf(it)?.corrected == true }
            if (byHand || a.duration - a.currentPosition > MIN_REMAINING_MS) { abort("the beats changed"); attempted = null; return }
            plannedBeats = beatsNow(incomingId)
        }
        if (a.duration - a.currentPosition < 2_000) abort("missed")
    }

    private fun mixing() {
        val from = outgoing; val p = plan; val ring = DjMix.streams[outSlot].ring
        if (!swapped && from != null && p != null && ring != null) feedIncoming(from, p, ring)
        if (!swapped && DjMix.mixer.progress >= (plan?.swap ?: 0.5)) swap()
        if (DjMix.mixer.finishedSeq != finishedBase) finish()
    }

    /**
     * The incoming deck was given the queue as it was when the song was prepared. If the listener changed the queue since (added, moved or removed songs
     * after the next one), the deck takes the queue of the song that is leaving, so that nothing that was added is lost when the deck becomes the player.
     */
    private fun syncQueue(a: ExoPlayer, b: ExoPlayer) {
        val items = (0 until a.mediaItemCount).map(a::getMediaItemAt)
        if (items.map { it.mediaId } == (0 until b.mediaItemCount).map { b.getMediaItemAt(it).mediaId }) return
        val target = a.nextMediaItemIndex
        val at = b.currentMediaItemIndex
        if (target == C.INDEX_UNSET || items.getOrNull(target)?.mediaId != b.currentMediaItem?.mediaId) return
        runCatching {
            b.replaceMediaItems(at + 1, b.mediaItemCount, items.subList(target + 1, items.size))
            if (at > 0) b.replaceMediaItems(0, at, items.subList(0, target))
        }
    }

    // The bass has changed hands: the second deck now carries the music, so its player becomes the one of the session.
    private fun swap() {
        val a = outgoing ?: return
        val b = incoming ?: return
        a.removeListener(watcher); a.removeListener(mirrorOut)
        // The last bars of this song may still repeat: its player must not go on to the next song, and into the same ring.
        a.pauseAtEndOfMediaItems = true
        // The outgoing song has been heard from its start: its cue points are found now and kept for the next time it plays.
        // The song that just played goes into the history of the set.
        (decision?.energyOutgoing ?: analyzers[outSlot].energyRecent)?.let { played.addLast(it); while (played.size > EnergyArc.MAX) played.removeFirst() }
        val heardId = itemId
        if (heardId != null && djai) {
            val input = analyzers[outSlot].sectionInput(a.duration)
            if (input != null) {
                // What was read from the whole song stays: this deck has not heard the end, and would give other parts to the same song.
                val length = a.duration
                if (host.cuesOf(heardId).isEmpty()) scope.launch {
                    val lyrics = runCatching { host.lyricsOf(heardId) }.getOrNull()
                    val found = detectCues(input, lyrics, host.beatsOf(heardId))
                    // After a jump back the deck has heard more than the song is long: nothing of that is kept.
                    if (found.isNotEmpty() && found.all { it.atMs <= length } && host.cuesOf(heardId).isEmpty()) {
                        host.saveCues(heardId, found)
                        noteCues(heardId)
                        android.util.Log.i("OpenTune", "D'JAI cues of the song: " + found.joinToString { "${it.kind} ${it.atMs / 1000}s" })
                    }
                }
            }
        }
        plan?.let { p ->
            lastRecipe = p.recipe
            if (djai) lastMix = LastMix(p.recipe, host.titleOf(a.currentMediaItem), nextTitle, quality?.match ?: decision?.match)
        }
        DjMix.sessionSlot = inSlot
        DjMix.unpin(b.currentMediaItem?.mediaId)
        syncQueue(a, b)
        host.adopt(b)
        swapped = true
        b.addListener(tailWatcher)
    }

    private fun finish() {
        incoming?.removeListener(tailWatcher)
        val a = outgoing
        a?.let { it.removeListener(watcher); it.removeListener(mirrorOut); it.stop(); it.release() }
        incoming?.removeListener(mirrorIn)
        DjMix.mixer.setSource(outSlot, null)
        DjMix.streams[outSlot].clear()
        analyzers[outSlot].stop()
        io.github.lnrdo.mytidal.stems.StemSwitch.rides.clear(); script = null; cuesOut = emptyList(); cuesIn = emptyList()
        outgoing = null; incoming = null; plan = null; decision = null; quality = null; swapped = false; plannedBeats = null
        incomingHeld = false; pending = null; planBpmIn = null; planKeyIn = null
        attempted = null
        state = State.IDLE
    }

    /** Cancels a prepared or running transition. The track that is heard keeps playing. */
    private fun abort(reason: String) {
        if (state == State.IDLE || state == State.OFF) return
        android.util.Log.i("OpenTune", "D'JAI aborted: $reason")
        val a = outgoing; val b = incoming
        if (swapped) {
            // The second deck is already the session player. The mixer hears it alone from now on.
            b?.removeListener(tailWatcher)
            DjMix.mixer.cancel(inSlot)
            a?.let { it.removeListener(mirrorOut); it.stop(); it.release() }
            b?.removeListener(mirrorIn)
            DjMix.mixer.setSource(outSlot, null); DjMix.streams[outSlot].clear(); analyzers[outSlot].stop()
        } else {
            DjMix.mixer.cancel(outSlot)
            a?.removeListener(watcher); a?.removeListener(mirrorOut)
            b?.let { it.removeListener(mirrorIn); it.stop(); it.release() }
            DjMix.mixer.setSource(inSlot, null); DjMix.streams[inSlot].clear(); analyzers[inSlot].stop()
            attempted = itemId
        }
        io.github.lnrdo.mytidal.stems.StemSwitch.rides.clear(); script = null; cuesOut = emptyList(); cuesIn = emptyList()
        outgoing = null; incoming = null; plan = null; decision = null; quality = null; swapped = false; plannedBeats = null
        incomingHeld = false; pending = null; planBpmIn = null; planKeyIn = null
        state = if (state == State.OFF) State.OFF else State.IDLE
    }

    /** Does what the listener asks with the song that plays. A transition that is prepared or runs is ended first, and planned again when the song goes on as usual. */
    fun act(action: DeckAction) {
        val p = host.player
        if (state != State.OFF && state != State.IDLE && action !is DeckAction.Release) { abort("by hand"); attempted = null }
        val slot = DjMix.sessionSlot
        val id = p.currentMediaItem?.mediaId
        val heard = SongClock.heardMs(slot, id) ?: p.currentPosition.toDouble()
        val grid = DjMix.songGrid.value?.takeIf { it.song == id }
        when (action) {
            is DeckAction.Cue -> jump(p, action.atMs.toDouble(), keepTime = false)
            is DeckAction.Beats -> if (grid != null) jump(p, heard + action.count * grid.periodMs, keepTime = true)
            is DeckAction.Loop -> if (DjMix.loop.value?.let { !it.roll && it.beats == action.beats } == true) release(p) else if (grid != null) startLoop(grid, heard, action.beats, roll = false)
            is DeckAction.Roll -> if (grid != null) startLoop(grid, heard, action.beats, roll = true)
            DeckAction.Release -> release(p)
        }
        publish()
    }

    private fun jump(p: ExoPlayer, ms: Double, keepTime: Boolean) {
        val slot = DjMix.sessionSlot
        val last = p.duration.takeIf { it != C.TIME_UNSET }?.let { it - 500L } ?: Long.MAX_VALUE
        if (keepTime && (ms < 0 || ms > last)) return
        DjMix.loop.value = null
        if (DjMix.routing) DjMix.streams[slot].ring?.let { ring -> DjMix.mixer.endLoop(slot, false); DjMix.mixer.rejoin(slot, ring.discontinuity, keepTime) }
        seekSelf(p, ms.toLong().coerceIn(0L, last.coerceAtLeast(0L)))
    }

    private fun seekSelf(p: ExoPlayer, ms: Long) { ownSeek = true; try { p.seekTo(ms) } finally { ownSeek = false } }

    private fun startLoop(grid: SongGrid, heard: Double, beats: Double, roll: Boolean) {
        val slot = DjMix.sessionSlot
        val ring = DjMix.streams[slot].ring ?: return
        if (!DjMix.routing) return
        // A loop that is made longer or shorter keeps its start.
        if (DjMix.loop.value == null) { loopStartMs = grid.before(heard); loopBase = ring.written }
        val position = DjMix.mixer.position(slot)
        val start = position + (loopStartMs - heard) * ring.rate / 1000.0
        val length = beats * grid.periodMs * ring.rate / 1000.0
        if (length > MAX_LOOP_SECONDS * ring.rate || start < ring.oldest()) return
        DjMix.mixer.setLoop(slot, start, length)
        DjMix.loop.value = DeckLoop(beats, roll)
    }

    /** Lets a loop go. A roll goes on where the song would be; any other loop goes on from its end, and the player is brought back to there. */
    private fun release(p: ExoPlayer) {
        val loop = DjMix.loop.value ?: return
        val slot = DjMix.sessionSlot
        if (loop.roll) { DjMix.loop.value = null; DjMix.mixer.endLoop(slot, true); return }
        val heard = SongClock.heardMs(slot, p.currentMediaItem?.mediaId)
        if (heard == null) { dropLoop(); return }
        jump(p, heard, keepTime = true)
    }

    private fun dropLoop() {
        if (DjMix.loop.value == null) return
        DjMix.loop.value = null
        DjMix.mixer.endLoop(DjMix.sessionSlot, false)
    }

    /** The player runs on while a loop plays. Before the loop leaves the ring, or the song ends, the player is sent back to the start of the loop, which goes on. */
    private fun watchLoop(p: ExoPlayer) {
        val slot = DjMix.sessionSlot
        val ring = DjMix.streams[slot].ring ?: return
        if (ring.written - loopBase < LOOP_ROOM_SECONDS * ring.rate && p.duration - p.currentPosition > 4_000) return
        if (DjMix.loop.value?.roll == true) { release(p); return }
        DjMix.mixer.rejoin(slot, ring.discontinuity, keepTime = false, keepLoop = true)
        loopBase = ring.written
        seekSelf(p, loopStartMs.toLong().coerceAtLeast(0L))
    }

    private fun publishGrid() {
        val id = host.player.currentMediaItem?.mediaId
        val kept = DjMix.songGrid.value
        if (kept != null && kept.song != id) DjMix.songGrid.value = null
        // While it loops, and just after a jump, the analysis has too little to go by: the beats that were found before are still right.
        if (id == null || !DjMix.routing || DjMix.loop.value != null) return
        val slot = DjMix.sessionSlot
        val beats = host.beatsOf(id)
        if (beats != null) {
            val heard = SongClock.heardMs(slot, id) ?: host.player.currentPosition.toDouble()
            // The grid is read again every few bars, from the real beats there.
            val near = beats.beatAt(heard).coerceAtLeast(0) / GRID_BEATS * GRID_BEATS + GRID_BEATS / 2
            beats.gridAt(if (near < beats.size) beats.timeMs(near) else heard)?.let { g -> DjMix.songGrid.value = SongGrid(id, g.anchorMs, g.periodMs, g.perBar, g.anchorInBar, g.confidence); return }
        }
        val beat = analyzers[slot].beat ?: return
        if (beat.confidence < MixPlanner.MIN_CONFIDENCE) return
        val anchor = DjMix.msOf(slot, id, beat.anchorSample) ?: return
        DjMix.songGrid.value = SongGrid(id, anchor, beat.periodSamples * 1000.0 / analyzers[slot].rate, beat.beatsPerBar, beat.beatsSinceDownbeat.takeIf { beat.barKnown }, if (beat.barKnown) LIVE_SURE else 0.0)
    }

    private fun publish() {
        publishGrid()
        val p = plan
        val rate = DjMix.streams[outSlot].ring?.rate ?: 44_100
        val idle = state == State.IDLE
        val out = if (idle) analyzers[DjMix.sessionSlot] else analyzers[outSlot]
        val inn = analyzers[inSlot]
        val slotOut = if (idle) DjMix.sessionSlot else outSlot
        val idOut = if (idle) host.player.currentMediaItem?.mediaId else itemId; val idIn = incoming?.currentMediaItem?.mediaId
        val beatOut = gridOf(slotOut, idOut); val beatIn = if (idle) null else gridOf(inSlot, idIn)
        DjMix.gridOut = beatOut?.let { DjMix.LiveGrid(slotOut, it.anchorSample, it.periodSamples, out.rate) }
        DjMix.gridIn = beatIn?.let { DjMix.LiveGrid(inSlot, it.anchorSample, it.periodSamples, inn.rate) }
        val phase = when (state) {
            State.OFF -> DjPhase.OFF
            State.IDLE -> DjPhase.WAITING
            State.PREPARING -> DjPhase.READING
            State.CUEING, State.READY -> DjPhase.PLANNED
            State.MIXING -> DjPhase.MIXING
        }
        val d = decision
        val starts = if (p != null && state == State.READY) ((p.startOutgoing - DjMix.mixer.position(outSlot)) / rate * 1000).toLong().coerceAtLeast(0) else 0L
        DjMix.publish(DjUi(
            phase = phase, kind = p?.kind, beats = p?.beats ?: 48, blendBeats = p?.blendBeats ?: 32, swap = p?.swap ?: (2.0 / 3.0),
            bpmOut = beatOut?.bpm, bpmIn = if (idle) null else beatIn?.bpm ?: planBpmIn,
            keyOut = out.key?.camelot, keyIn = if (idle) null else inn.key?.camelot ?: planKeyIn,
            energyOut = if (idle) out.energyRecent else (d?.energyOutgoing ?: out.energyRecent),
            energyIn = if (idle) null else (d?.energyIncoming ?: inn.energyIntro),
            keyScore = d?.keyScore ?: 0.5, match = quality?.match ?: d?.match, gold = quality?.gold == true, lack = quality?.lack,
            pinned = (if (idle) host.player.let { pl -> pl.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { pl.getMediaItemAt(it).mediaId } } else incoming?.currentMediaItem?.mediaId).let { it != null && it in DjMix.pins.value }, speed = p?.speedIncoming ?: 1.0, startsInMs = starts,
            lengthMs = p?.let { it.lengthOut * 1000L / DjMix.OUT_RATE } ?: 0L,
            mixLeftMs = if (p != null && state == State.MIXING)
                // The mixer's own progress: it counts the frames that it rendered, so a loop roll on the outgoing deck does not move it back.
                ((1f - DjMix.mixer.progress) * (p.lengthOut * 1000L / DjMix.OUT_RATE)).toLong().coerceAtLeast(0) else 0L,
            running = host.player.playWhenReady && (host.player.isPlaying || incoming?.isPlaying == true),
            nextTitle = if (idle) null else nextTitle, album = albumNow, effects = if (state == State.READY || state == State.MIXING) planEffects else "",
            recipe = p?.recipe.takeIf { djai }, steps = if (djai) script?.steps.orEmpty() else emptyList(), step = if (state == State.MIXING) stepNow() else null,
            tempoScore = d?.tempoScore, energyScore = d?.energyScore, genreScore = d?.genreScore, cuesOut = cuesOut, cuesIn = cuesIn, last = lastMix, exit = p?.exit, entry = p?.entry,
            changed = changedTitle, changedMatch = changedMatch, scouted = scouted, scoutTotal = scoutTotal,
            genreOut = host.player.currentMediaItem?.mediaId?.let { genreOf(it, null) }, idOut = host.player.currentMediaItem?.mediaId,
            idIn = if (idle) host.player.let { pl -> pl.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { pl.getMediaItemAt(it).mediaId } } else incoming?.currentMediaItem?.mediaId,
            genreIn = if (idle) host.player.let { pl -> pl.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { pl.getMediaItemAt(it).mediaId } }?.let { genreOf(it, null) }
                else incoming?.currentMediaItem?.mediaId?.let { genreOf(it, null) },
        ))
    }
    /** The step to tell of now: of those that run, the one that began last, and the plain blend only when nothing else does. */
    private fun stepNow(): io.github.lnrdo.mytidal.core.dj.MixStep? {
        val s = script ?: return null
        val beat = DjMix.mixer.progress * s.beats
        return s.steps.filter { beat >= it.from && beat < maxOf(it.to, it.from + 1) }.maxByOrNull { it.from + if (it.move == io.github.lnrdo.mytidal.core.dj.MixMove.BLEND || it.move == io.github.lnrdo.mytidal.core.dj.MixMove.LEAVE) -1000.0 else 0.0 }
    }

    private companion object {
        /** The longest loop, how much is decoded during a loop before the player is sent back, and what is decoded past a loop on the song that comes in. */
        const val MAX_LOOP_SECONDS = 17.0
        const val LOOP_ROOM_SECONDS = 18L
        const val LOOP_SPARE_MS = 1_500.0
        const val TICK_MS = 200L
        const val PREROLL_MS = 75_000L
        /** The time that the next song needs before the spot at which the one that plays is left, and the earliest that it is started. */
        const val EXIT_LEAD_MS = 34_000L
        const val MAX_PREROLL_MS = 135_000L
        /** The cue sits this long before the entry, and the held player is let go this long, and the margin, before the mix. */
        const val CUE_LEAD_MS = 1_500.0
        const val RELEASE_MARGIN_MS = 1_000.0
        /** A seek that has not reached the ring after this long gives up the transition. */
        const val CUE_TIMEOUT_MS = 4_000L
        const val MIN_REMAINING_MS = 34_000L
        const val MIN_TRACK_MS = 90_000L
        const val SOFT_FALLBACK_MS = 38_000L
        const val READ_SECONDS = 18f
        const val END_BIAS_SECONDS = 0.4
        /** The mixer may need this much of the time. Beyond it the pitch is not kept for so long. */
        const val MAX_LOAD = 0.5f
        /** The beats of the longest mix there is. */
        const val LONGEST_BEATS = 80
        const val TIRED_MS = 600_000L
        /** A crossfade starts the next track this long before the blend begins. */
        const val CROSSFADE_PREROLL_MS = 9_000L
        /** How many of the next songs are listened to, how long each is listened to, and how long before the last minute the best match is chosen. */
        /** The seconds of each song that are listened to. */
        const val SCOUT_SECONDS = 20f
        /** A song that is not read in this time is skipped. At 8 times the speed it takes a few seconds. */
        const val SCOUT_TIMEOUT_MS = 30_000L
        /** The speed of the player that listens, the fastest that the audio chain allows. */
        const val SCOUT_SPEED = 8f
        const val CHOOSE_MS = 6_000L
        const val MAX_PROFILES = 1500
        /** The profiles are written this long after the first change, and all together. */
        const val SAVE_DELAY_MS = 3_000L
        /** What is known is published this long after the first change, and all together. */
        const val KNOWN_DELAY_MS = 500L
        /** A drop further into the song than this is reached by starting the song later. */
        const val DROP_FAR_MS = 40_000L
        /** How much of the song before the blend into the drop is decoded first, enough for the tempo to be read. */
        const val DROP_LEAD_MS = 16_000L
        /** A plan that cannot enter at the drop yet is put off until the outgoing song has this little time left. */
        const val DROP_WAIT_MS = 35_000L
        /** A mix whose match turns out low is given another song only while the outgoing song has this much time left. */
        const val RECHOOSE_MS = 48_000L
        /** After a change by hand, this many songs of the queue are checked, for at most this long, and a song replaces the next one if it is this much better. */
        const val REVALIDATE_AHEAD = 30
        const val REVALIDATE_MS = 45_000L
        const val REVALIDATE_GAIN = 0.08
        /** The song that replaces a next song with a low match must go at least this much better. */
        const val RECHOOSE_GAIN = 0.05
        const val DEFAULT_BPM = 124.0
        /** Both songs need this much energy, on the scale of 1 to 10, for a roll. */
        const val ROLL_ENERGY = 5.0
        private const val PROVISIONAL_RATE = 44_100
        /** The version of the profile file. Version 2 follows the kick for the tempo, so tempos that were kept at double or half are read again. */
        /** Goes up when what is kept there was worked out wrong: up to v3 the groove of dance songs was often wrong. */
        private const val PROFILE_VERSION = "v4"
        const val MAX_KICK_SHIFT = 0.045
        /** A grid that moved by less than this at the place of the mix is the same grid. */
        const val GRID_STAYS_MS = 3.0
        /** The beats of the song that plays are put on a straight line over so many beats at a time. */
        const val GRID_BEATS = 16
        /** How far down the queue the songs of the listener are looked for. */
        const val PINS_AHEAD = 500
        /** How sure the bar of a song is that is only known from listening to it as it plays. */
        const val LIVE_SURE = 0.4
    }
}
