package io.github.lnrdo.mytidal.core.dj

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Where the beats and the marks are kept. The beats can be worked out again; the marks cannot, so nothing here removes one unless the listener asks. */
interface BeatRows {
    fun beats(song: String): SongBeats?
    fun saveBeats(song: String, beats: SongBeats, usedAt: Long)
    fun touchBeats(song: String, usedAt: Long)
    /** Keeps the newest songs up to the two limits. Songs in [keep] stay whatever their age. Returns how many were removed. */
    fun pruneBeats(maxSongs: Int, maxBytes: Long, keep: Set<String>): Int
    fun marks(song: String): List<BeatMark>
    fun setMarks(song: String, marks: List<BeatMark>)
}

/**
 * The one place that knows the beats of the songs. All writes go through one lane ([lane], which runs one thing at a time), and each ends in a new [SongBeats] that
 * is put in place of the old one. Who reads takes the object that is there and waits for nobody.
 *
 * The analysis and the listener write to different tables. A mark that is set while the song is being analysed is in its own table before the analysis ends, and
 * the merge at the end reads it: the mark always wins.
 */
class BeatLibrary(private val rows: BeatRows, lane: CoroutineDispatcher, private val now: () -> Long = System::currentTimeMillis) {
    private val lane = lane.limitedParallelism(1)
    private val loaded = ConcurrentHashMap<String, SongBeats>()
    private val revisions = AtomicLong(); private val tickets = AtomicLong()
    private val written = HashMap<String, Long>()
    private val mutableChanges = MutableStateFlow(0L)
    /** Counts the changes, so that a screen can look again. */
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    /** The beats of a song with the listener's marks, if they are in memory. It never waits, so any thread may ask. */
    fun peek(song: String): SongBeats? = loaded[song]

    /** The same, read from the database when needed. */
    suspend fun get(song: String): SongBeats? = loaded[song] ?: withContext(lane) { loaded[song] ?: rows.beats(song)?.let { rows.touchBeats(song, now()); publish(song, it) } }

    /** Called when an analysis of a song starts. Of two that overlap, the one that began later is kept, whichever ends first. */
    fun begin(): Long = tickets.incrementAndGet()

    /** Keeps what an analysis found. Returns the beats with the marks of the listener, or null when a later analysis is there already. */
    suspend fun record(song: String, found: SongBeats, ticket: Long): SongBeats? = withContext(lane) {
        if ((written[song] ?: 0L) > ticket) return@withContext null
        written[song] = ticket
        rows.saveBeats(song, found, now())
        publish(song, found)
    }

    /** The listener says that the beat nearest to [ms] is the first of its bar. */
    suspend fun mark(song: String, ms: Double): SongBeats? = withContext(lane) {
        val beats = rows.beats(song)
        // The mark is the time of the beat itself, so that it stays true when the beats are found again. Without beats yet, it waits for them as it is.
        val at = beats?.let { b -> b.nearest(ms).takeIf { it >= 0 }?.let(b::timeMs) } ?: ms
        rows.setMarks(song, BeatMark.merge(rows.marks(song), listOf(BeatMark(at.toLong(), now()))))
        if (beats != null) publish(song, beats) else { mutableChanges.value++; null }
    }

    /** The listener takes back the marks of a song. */
    suspend fun clearMarks(song: String): SongBeats? = withContext(lane) { rows.setMarks(song, emptyList()); rows.beats(song)?.let { publish(song, it) } }

    suspend fun marks(song: String): List<BeatMark> = withContext(lane) { rows.marks(song) }

    /** Marks from a backup. For each place the later mark stays. */
    suspend fun restoreMarks(song: String, marks: List<BeatMark>) = withContext(lane) {
        rows.setMarks(song, BeatMark.merge(rows.marks(song), marks))
        rows.beats(song)?.let { publish(song, it) }
        Unit
    }

    suspend fun prune(keep: Set<String>, maxSongs: Int = MAX_SONGS, maxBytes: Long = MAX_BYTES): Int = withContext(lane) {
        for (song in loaded.keys) if (song !in keep) loaded.remove(song)
        rows.pruneBeats(maxSongs, maxBytes, keep)
    }

    /** Runs in the lane: nothing else can change the marks between reading them and putting the result in place. */
    private fun publish(song: String, beats: SongBeats): SongBeats {
        val merged = beats.withMarks(rows.marks(song), revisions.incrementAndGet())
        loaded[song] = merged; mutableChanges.value++
        return merged
    }

    companion object {
        const val MAX_SONGS = 5_000
        const val MAX_BYTES = 20L * 1024 * 1024
    }
}
