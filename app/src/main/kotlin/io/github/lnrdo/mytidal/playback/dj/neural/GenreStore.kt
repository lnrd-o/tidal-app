package io.github.lnrdo.mytidal.playback.dj.neural

import android.content.Context
import android.util.Log
import io.github.lnrdo.mytidal.core.dj.MusicGenre
import io.github.lnrdo.mytidal.core.dj.neural.GenreExample
import io.github.lnrdo.mytidal.core.dj.neural.GenreFusion
import io.github.lnrdo.mytidal.core.dj.neural.GenreHead
import io.github.lnrdo.mytidal.core.dj.neural.GenreLog
import io.github.lnrdo.mytidal.core.dj.neural.GenreReading
import io.github.lnrdo.mytidal.core.dj.neural.HeardSong
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The genre of a song that someone said it is, and whether that was the listener (who wins) or a catalogue. */
class GenreLabel(val genre: MusicGenre, val fromListener: Boolean)

/**
 * What D'JAI knows about the genres of the songs: what a network heard in each song it listened to, the labels (the listener's corrections and the genres that a
 * catalogue gave), and the head ([GenreHead]) that learns from the labelled songs to name the genre of the others. [reading] brings all of it together. It is read
 * and learned in the background, and everything is kept in the app's folder.
 */
object GenreStore {
    private const val TAG = "OpenTuneGenres"
    private const val SONGS = "djai_genre_songs.bin"
    private const val OLD_EMBEDDINGS = "djai_genre_embeddings.bin"
    private const val LABELS = "djai_genre_labels.tsv"
    private const val MAX_SONGS = 2000
    /** Several songs are often labelled one after the other: it learns from all of them once, a moment after the last. */
    private const val LEARN_DELAY_MS = 2_500L

    private lateinit var dir: File
    private lateinit var log: GenreLog
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private var learning: Job? = null

    private val heard = LinkedHashMap<Pair<String, String>, HeardSong>()
    private val labels = ConcurrentHashMap<String, GenreLabel>()
    private val readings = ConcurrentHashMap<String, GenreReading>()
    @Volatile private var head: GenreHead? = null
    @Volatile private var loaded = false

    /** The network whose hearing is used. */
    @Volatile var model: GenreNetwork = GenreNetwork.YAMNET
        private set

    /** Told when the listener labels a song, so that D'JAI keeps the genre with it, and when what was learned changes the genres of songs. Set by the engine. */
    @Volatile var onLabel: ((String, MusicGenre) -> Unit)? = null
    @Volatile var onLearned: (() -> Unit)? = null

    private val mutableStats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = mutableStats.asStateFlow()

    /**
     * The songs listened to, the labels, and how often the network alone and what was learned name the genre that the listener gave ([learned] and [alone], from 0 to 1,
     * or null with too few songs). [right] has, for each network, how many corrected songs it names right, of how many that it heard.
     */
    data class Stats(val songs: Int = 0, val labels: Int = 0, val corrections: Int = 0, val ready: Boolean = false, val learned: Double? = null, val alone: Double? = null,
        val right: Map<GenreNetwork, Pair<Int, Int>> = emptyMap())

    /** Forgets what the networks heard, before [init] reads it. The labels stay. */
    fun dropHeard(context: Context) { if (!::dir.isInitialized) { File(context.filesDir, SONGS).delete(); File(context.filesDir, OLD_EMBEDDINGS).delete() } }

    fun init(context: Context) {
        synchronized(this) { if (::dir.isInitialized) return; dir = context.filesDir; log = GenreLog(File(dir, SONGS)) }
        // The labels are few and are needed at once; the songs are read in the background.
        runCatching {
            File(dir, LABELS).takeIf(File::exists)?.readLines()?.forEach { line ->
                val f = line.split('\t')
                val genre = f.getOrNull(1)?.let { n -> MusicGenre.entries.firstOrNull { it.name == n } } ?: return@forEach
                labels[f[0]] = GenreLabel(genre, f.getOrNull(2) == "1")
            }
        }
        scope.launch {
            val songs = runCatching { log.read() }.onFailure { Log.w(TAG, "the songs could not be read", it) }.getOrDefault(emptyList())
            synchronized(heard) { for (song in songs) heard.putIfAbsent(song.id to song.model, song) }
            takeOverOldFile()
            loaded = true
            learn()
        }
    }

    /** Older versions kept all embeddings of YAMNet in one file, without its scores. They still teach the head. */
    private fun takeOverOldFile() {
        val old = File(dir, OLD_EMBEDDINGS)
        if (!old.exists()) return
        runCatching {
            DataInputStream(old.inputStream().buffered()).use { input ->
                repeat(input.readInt()) {
                    val song = HeardSong(input.readUTF(), GenreNetwork.YAMNET.id, emptyMap(), FloatArray(input.readInt()) { input.readFloat() })
                    synchronized(heard) { heard.putIfAbsent(song.id to song.model, song) }
                }
            }
        }.onFailure { Log.w(TAG, "the older file ends early", it) }
        runCatching { log.write(synchronized(heard) { heard.values.toList() }); old.delete(); File(dir, "djai_genre_head.json").delete() }
    }

    /** Chooses the network to go by. What was heard by another one stays. */
    fun use(network: GenreNetwork) {
        if (network == model) return
        model = network; head = null; readings.clear()
        scheduleLearning(0)
    }

    private fun song(id: String, network: GenreNetwork = model) = synchronized(heard) { heard[id to network.id] }

    /** Whether the network in use should listen to a song: it has not, or only an older version that kept no scores. A genre that is only guessed does not stop it. */
    fun wantsListening(id: String): Boolean = loaded && song(id)?.scores.isNullOrEmpty()

    /** Keeps what a network heard in a song. */
    fun record(song: HeardSong) {
        synchronized(heard) {
            heard.remove(song.id to song.model); heard[song.id to song.model] = song
            // The oldest songs go first, but those that the listener labelled stay: the head learns from them.
            val spare = heard.size - MAX_SONGS
            if (spare > 0) heard.keys.filter { labels[it.first]?.fromListener != true }.take(spare).forEach(heard::remove)
        }
        readings.remove(song.id)
        scope.launch { runCatching { log.add(song, synchronized(heard) { heard.values.toList() }) }.onFailure { Log.w(TAG, "a song could not be kept", it) } }
        if (labels.containsKey(song.id)) scheduleLearning() else publish()
    }

    /** The label of a song, from the listener or a catalogue. */
    fun labelOf(trackId: String): GenreLabel? = labels[trackId]

    private fun saveLabels() {
        scope.launch {
            runCatching {
                val next = File(dir, "$LABELS.new")
                next.writeText(labels.entries.joinToString("\n") { (id, l) -> listOf(id.replace('\t', ' ').replace('\n', ' '), l.genre.name, if (l.fromListener) "1" else "0").joinToString("\t") })
                if (!next.renameTo(File(dir, LABELS))) { File(dir, LABELS).delete(); next.renameTo(File(dir, LABELS)) }
            }
        }
    }

    /** A catalogue gave the genre of a song, which is that of its album: a hint, which never replaces what the listener said. */
    fun fromCatalogue(trackId: String, genre: MusicGenre) {
        val now = labels[trackId]
        if (now?.fromListener == true || now?.genre == genre) return
        labels[trackId] = GenreLabel(genre, false); readings.remove(trackId)
        saveLabels(); scheduleLearning()
    }

    /** The listener says what the genre of a song is. It wins over everything, and the head learns from it. */
    fun fromListener(trackId: String, genre: MusicGenre) {
        labels[trackId] = GenreLabel(genre, true); readings.remove(trackId)
        onLabel?.invoke(trackId, genre)
        saveLabels(); scheduleLearning()
    }

    /** The listener takes a correction back: the song has no label, and what the network heard is used again. */
    fun forgetLabel(trackId: String) {
        if (labels.remove(trackId) == null) return
        readings.remove(trackId)
        saveLabels(); scheduleLearning(0)
    }

    private fun scheduleLearning(after: Long = LEARN_DELAY_MS) {
        publish()
        if (!loaded) return
        synchronized(this) { learning?.cancel(); learning = scope.launch { delay(after); learn() } }
    }

    private fun examples(network: GenreNetwork): List<GenreExample> = synchronized(heard) { labels.mapNotNull { (id, l) -> heard[id to network.id]?.let { GenreExample(id, it.embedding, l.genre, l.fromListener) } } }

    /** Learns from all labelled songs, and keeps what it learned only when it names songs that it did not see better than the network alone. */
    private fun learn() {
        val network = model
        val data = examples(network)
        val measured = runCatching { GenreHead.measure(data) { example -> song(example.trackId, network)?.scores?.maxByOrNull { it.value }?.key } }.getOrNull()
        val better = measured != null && measured.first > measured.second
        val next = if (better) GenreHead(data.first().embedding.size).apply { train(data) } else null
        if (network != model) return
        head = next
        readings.clear()
        publish(measured)
        if (data.isNotEmpty()) Log.i(TAG, "learned from ${data.size} songs for ${network.id}: ${measured?.let { "%.0f%% right, the network alone %.0f%%".format(it.first * 100, it.second * 100) } ?: "too few to tell"}")
        onLearned?.invoke()
    }

    private fun publish(measured: Pair<Double, Double>? = mutableStats.value.let { s -> s.learned?.let { it to (s.alone ?: 0.0) } }) {
        val corrected = labels.filterValues { it.fromListener }
        val right = GenreNetwork.entries.associateWith { network ->
            val named = corrected.mapNotNull { (id, l) -> song(id, network)?.scores?.takeIf { it.isNotEmpty() }?.maxByOrNull { it.value }?.key?.let { it == l.genre } }
            named.count { it } to named.size
        }.filterValues { it.second > 0 }
        mutableStats.value = Stats(synchronized(heard) { heard.keys.count { it.second == model.id } }, labels.size, corrected.size, head != null, measured?.first, measured?.second, right)
    }

    /** All that is known of the genre of a song that was listened to or labelled, or null. */
    fun reading(trackId: String): GenreReading? = readings[trackId] ?: run {
        // A song that only another network heard keeps what that one said, until the one in use has listened to it.
        val label = labels[trackId]; val network = (listOf(model) + GenreNetwork.entries).firstOrNull { song(trackId, it) != null }
        val song = network?.let { song(trackId, it) }
        if (label == null && song == null) return null
        GenreFusion.decide(label?.genre?.takeIf { label.fromListener }, song?.scores?.takeIf { it.isNotEmpty() }, (network ?: model).strong, song?.embedding?.takeIf { network == model }?.let { head?.likely(it) }, label?.genre?.takeIf { !label.fromListener }, null)
            ?.also { readings[trackId] = it }
    }

    /** The labels and the embeddings of the labelled songs, as JSON, for export. */
    fun export(): String = buildString {
        append("{\"format\":\"opentune-genres\",\"version\":2,\"model\":\"${model.id}\",\"labels\":[")
        append(labels.entries.joinToString(",") { (id, l) ->
            "{\"id\":\"${id.replace("\\", "\\\\").replace("\"", "\\\"")}\",\"genre\":\"${l.genre.name}\",\"listener\":${l.fromListener},\"embedding\":" +
                (song(id)?.embedding?.joinToString(",", "[", "]") { "%.4f".format(java.util.Locale.ROOT, it) } ?: "null") + "}"
        })
        append("]}")
    }

    /** Reads a file that [export] wrote, and joins its labels and embeddings with the ones here. Returns the number of labels read. */
    fun import(json: String): Int {
        val from = Regex("\"model\":\"([a-z]+)\"").find(json.take(200))?.groupValues?.get(1) ?: GenreNetwork.YAMNET.id
        var read = 0
        for (m in Regex("\\{\"id\":\"((?:\\\\.|[^\"\\\\])*)\",\"genre\":\"([A-Z_]+)\",\"listener\":(true|false),\"embedding\":(null|\\[[^\\]]*])}").findAll(json)) {
            val id = m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
            val genre = MusicGenre.entries.firstOrNull { it.name == m.groupValues[2] } ?: continue
            labels[id] = GenreLabel(genre, m.groupValues[3] == "true")
            m.groupValues[4].takeIf { it != "null" }?.let { list ->
                val values = list.trim('[', ']').split(',').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
                synchronized(heard) { heard.putIfAbsent(id to from, HeardSong(id, from, emptyMap(), values)) }
            }
            read++
        }
        if (read > 0) { readings.clear(); saveLabels(); scope.launch { runCatching { log.write(synchronized(heard) { heard.values.toList() }) } }; scheduleLearning(0) }
        return read
    }

    /** Forgets every label and everything learned. What the networks heard stays. */
    fun forgetAll() {
        labels.clear(); head = null; readings.clear()
        saveLabels(); publish(null)
    }
}
