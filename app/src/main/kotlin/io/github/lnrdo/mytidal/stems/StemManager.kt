package io.github.lnrdo.mytidal.stems

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.Track
import io.github.lnrdo.mytidal.core.stems.ScnetNetwork
import io.github.lnrdo.mytidal.core.stems.ScnetSeparator
import io.github.lnrdo.mytidal.core.stems.StageClock
import io.github.lnrdo.mytidal.core.stems.Stem
import io.github.lnrdo.mytidal.core.stems.StemSeparator
import io.github.lnrdo.mytidal.core.stems.StemSink
import io.github.lnrdo.mytidal.perf.ThermalGovernor
import io.github.lnrdo.mytidal.playback.dj.neural.Accelerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** How much lower than the separation gives them the stems are kept: 6 dB, room for the peaks that pass full scale. */
const val HEADROOM = .5f

/** The stems of songs, kept on the device: for each song a folder with the left and the right channel of each stem as 16-bit samples at 44.1 kHz. */
class StemStore(private val context: Context) {
    private val root get() = File(context.filesDir, "stems/tracks").apply { mkdirs() }

    private companion object { const val UNFINISHED = ".new" }

    // What a separation that the system cut short left behind.
    init { runCatching { root.listFiles()?.filter { it.name.endsWith(UNFINISHED) }?.forEach { it.deleteRecursively() } } }

    private fun key(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    fun folder(id: String) = File(root, key(id))
    fun file(id: String, stem: Stem, channel: Int) = File(folder(id), "${stem.id}_${if (channel == 0) "l" else "r"}.pcm")
    private fun meta(id: String) = File(folder(id), "meta.txt")

    /** The number of samples (per channel) of the song's stems, or 0 when it has none. */
    /**
     * What the samples of the song's stems are multiplied by when they are played: they are kept 6 dB down ([HEADROOM]), because a stem can peak above
     * full scale (a voice cut out of a loud master), and 16 bits would cut its top off, which is heard as a crack. Stems kept before this have 1.
     */
    fun gain(id: String): Float = runCatching { meta(id).readLines().firstOrNull { it.startsWith("gain=") }?.substringAfter('=')?.toFloat() }.getOrNull() ?: 1f

    fun length(id: String): Int = runCatching { meta(id).readLines().firstOrNull { it.startsWith("length=") }?.substringAfter('=')?.toInt() ?: 0 }.getOrDefault(0)
    /** Whether the song's stems are all there: the record, and the eight files with the length that the record gives. */
    fun has(id: String): Boolean {
        val n = length(id)
        return n > 0 && Stem.entries.all { s -> (0..1).all { c -> file(id, s, c).let { f -> f.isFile && f.length() >= n * 2L } } }
    }
    fun model(id: String): String? = runCatching { meta(id).readLines().firstOrNull { it.startsWith("model=") }?.substringAfter('=') }.getOrNull()

    /** A song whose stems are kept: its details (null for stems kept before they were written down), the model, the space and when it was separated. */
    data class Kept(val folder: File, val track: Track?, val model: String?, val bytes: Long, val created: Long)

    /** The songs whose stems are all here, separated last first. */
    fun list(): List<Kept> = root.listFiles()?.filter { it.isDirectory }?.mapNotNull { folder ->
        val values = runCatching { File(folder, "meta.txt").readLines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') } }.getOrNull() ?: return@mapNotNull null
        val length = values["length"]?.toIntOrNull() ?: return@mapNotNull null
        val whole = Stem.entries.all { s -> listOf("l", "r").all { c -> File(folder, "${s.id}_$c.pcm").let { it.isFile && it.length() >= length * 2L } } }
        if (!whole) return@mapNotNull null
        val track = values["id"]?.let { id ->
            Track(id = id, title = values["title"].orEmpty(), artist = values["artist"].orEmpty(), album = values["album"].orEmpty(), albumId = values["albumId"].orEmpty(),
                artwork = values["artwork"]?.takeIf { it.isNotBlank() }, durationMs = values["durationMs"]?.toLongOrNull() ?: 0, artistId = values["artistId"].orEmpty(),
                localUri = values["localUri"]?.takeIf { it.isNotBlank() })
        }
        Kept(folder, track, values["model"], folder.walkTopDown().filter(File::isFile).sumOf { it.length() }, values["created"]?.toLongOrNull() ?: folder.lastModified())
    }?.sortedByDescending { it.created }.orEmpty()

    /** Removes the stems of every song. */
    fun clear() { root.deleteRecursively() }

    fun delete(id: String) { folder(id).deleteRecursively() }

    fun sizeBytes(): Long = root.walkTopDown().filter(File::isFile).sumOf { it.length() }

    /** Removes the songs used longest ago until the stems take at most [limitBytes]. */
    fun evict(limitBytes: Long, keep: String? = null) {
        val folders = root.listFiles()?.filter { it.isDirectory && it != keep?.let(::folder) }?.sortedBy { f -> (f.listFiles()?.maxOfOrNull { it.lastModified() } ?: 0L) } ?: return
        var total = sizeBytes()
        for (f in folders) { if (total <= limitBytes) break; total -= f.walkTopDown().filter(File::isFile).sumOf { it.length() }; f.deleteRecursively() }
    }

    /**
     * Writes the stems of [track] as the separation hands them over, in a folder of their own. The song counts as separated only when [finish] is called: until
     * then the stems that it had stay as they are.
     */
    inner class Writer(private val track: Track, private val model: String) : StemSink {
        private val id = track.id
        private val target = folder(id)
        private val work = File(target.path + UNFINISHED)
        // The folder is made once, empty: making it again for each file would delete the files that were already open.
        private val streams = work.also { it.deleteRecursively(); it.mkdirs() }.let { _ ->
            Array(4) { s -> Array(2) { c -> BufferedOutputStream(FileOutputStream(File(work, file(id, Stem.entries[s], c).name)), 1 shl 16) } }
        }
        private var length = 0
        private var buffer = ByteArray(1 shl 16)

        override fun write(stem: Int, channel: Int, offset: Int, samples: FloatArray, count: Int) {
            if (buffer.size < count * 2) buffer = ByteArray(count * 2)
            // To the nearest step and at the scale that it is read back with: cut off instead, the error is four times as strong and follows the music.
            for (i in 0 until count) { val v = Math.round(samples[i] * 32768f * HEADROOM).coerceIn(-32768, 32767); buffer[2 * i] = v.toByte(); buffer[2 * i + 1] = (v shr 8).toByte() }
            streams[stem][channel].write(buffer, 0, count * 2)
            length = maxOf(length, offset + count)
        }

        fun finish() {
            streams.forEach { s -> s.forEach { it.close() } }
            // The song's details go with its stems, so that the list of separated songs can show them and open them.
            fun clean(value: String?) = value.orEmpty().replace('\n', ' ').replace('\r', ' ')
            // Read before buildString: inside it, "length" would be the length of the text being built.
            val samples = length
            File(work, meta(id).name).writeText(buildString {
                append("gain=${1f / HEADROOM}\n")
                append("length=$samples\nmodel=$model\ncreated=${System.currentTimeMillis()}\n")
                append("id=${clean(track.id)}\ntitle=${clean(track.title)}\nartist=${clean(track.artist)}\nalbum=${clean(track.album)}\nalbumId=${clean(track.albumId)}\n")
                append("artistId=${clean(track.artistId)}\nartwork=${clean(track.artwork)}\ndurationMs=${track.durationMs}\nlocalUri=${clean(track.localUri)}\n")
            })
            target.deleteRecursively()
            if (!work.renameTo(target)) throw java.io.IOException("the stems could not be moved into place")
        }
        fun abort() { runCatching { streams.forEach { s -> s.forEach { it.close() } } }; work.deleteRecursively() }
    }
}

/** What a song's separation is doing now. */
data class StemProgress(val phase: Phase, val progress: Float = 0f, val model: StemModel = StemModel.SPLEETER, val ranOn: Accelerator? = null, val seconds: Float = 0f) {
    /** [PREPARING]: the NPU graph of SCNet is built, once, which takes a few seconds. */
    enum class Phase { WAITING, PREPARING, READING, SEPARATING, DONE, FAILED }
}

/**
 * Separates songs one at a time in the background: the song is read at full speed by a hidden player, separated by the chosen network (Spleeter on the NPU,
 * Open-Unmix on the CPU), and its stems are kept in the [store]. The progress of every song is in [state].
 */
@UnstableApi
class StemManager(private val app: OpenTuneApp) {
    val store = StemStore(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val one = Mutex()
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val mutable = MutableStateFlow<Map<String, StemProgress>>(emptyMap())
    val state: StateFlow<Map<String, StemProgress>> = mutable.asStateFlow()

    private fun set(id: String, p: StemProgress?) = mutable.update { if (p == null) it - id else it + (id to p) }

    /** Separates [track] with [model]; with [npu] off every network runs on the CPU. */
    fun separate(track: Track, model: StemModel, limitMb: Int = 1500, power: Int = 2, npu: Boolean = true, fast: Boolean = false, cool: Boolean = false) {
        val wanted = if (npu) Accelerator.NPU else Accelerator.CPU
        if (jobs[track.id]?.isActive == true) return
        if (StemBattery.low(app, app.settings.state.value.stemsMinBattery)) { set(track.id, StemProgress(StemProgress.Phase.FAILED, model = model)); return }
        set(track.id, StemProgress(StemProgress.Phase.WAITING, model = model))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val me = coroutineContext[Job]!!
            // What was opened for the song, whatever becomes of it: a song cancelled while its network is being built would else keep it, and its gigabytes, for good.
            val leases = java.util.concurrent.ConcurrentLinkedQueue<AutoCloseable>()
            one.withLock {
                val began = System.currentTimeMillis()
                // The files of the song while they are not whole: whatever stops the work, they do not stay behind.
                var unfinished: StemStore.Writer? = null
                try { coroutineScope {
                    // The first time, SCNet's NPU graph is built before anything else, with its own progress.
                    val prepared: AutoCloseable? = if (npu && model == StemModel.SCNET && StemNetworks.scnetNeedsPreparing(app)) {
                        set(track.id, StemProgress(StemProgress.Phase.PREPARING, 0f, model, Accelerator.NPU))
                        StemNetworks.openScnet(app, Accelerator.NPU, fast) { set(track.id, StemProgress(StemProgress.Phase.PREPARING, it, model, Accelerator.NPU)) }
                    } else null
                    prepared?.let(leases::add)
                    set(track.id, StemProgress(StemProgress.Phase.READING, 0f, model))
                    // The network is opened while the song is read: on the NPU it takes several seconds to build, and the song takes longer to arrive.
                    val opening = async<AutoCloseable?>(Dispatchers.Default) {
                        prepared ?: (if (model == StemModel.SCNET) StemNetworks.openScnet(app, wanted, fast) else StemNetworks.open(app, model, if (model == StemModel.OPEN_UNMIX) Accelerator.CPU else wanted))?.also(leases::add)
                    }
                    // The song is read while it is separated: the separation reads what has arrived and waits for the rest, so reading costs no time of its own.
                    val song = LiveSong(SongCapture.estimate(track))
                    val reading = async(Dispatchers.Default) { SongCapture.capture(app, track, song, { if (song.length == 0) set(track.id, StemProgress(StemProgress.Phase.READING, it * .2f, model)) }, { !me.isActive }) }
                    val network = opening.await()
                    if (network == null) { reading.cancel(); return@coroutineScope set(track.id, StemProgress(StemProgress.Phase.FAILED, model = model)) }
                    val writer = store.Writer(track, model.id).also { unfinished = it }
                    val where = (network as? OpenNetwork)?.where ?: (network as? OpenScnet)?.where ?: Accelerator.CPU
                    // Called after each chunk: with "keep cool", a rest as long as the phone's heat asks for before the next one.
                    var lastChunk = System.currentTimeMillis()
                    var rested = 0L
                    val progress = { it: Float ->
                        set(track.id, StemProgress(StemProgress.Phase.SEPARATING, it, model, where))
                        val work = System.currentTimeMillis() - lastChunk
                        val rest = if (cool) ThermalGovernor.restMs(work) else 0L
                        if (rest > 0) { Thread.sleep(rest); rested += rest }
                        lastChunk = System.currentTimeMillis()
                    }
                    ThermalGovernor.separating = true
                    val battery = BatteryWatch()
                    val cancelled = { !me.isActive || song.failed || battery.low() }
                    val clock = StageClock(ScnetSeparator.STAGES)
                    val separated = when (network) {
                        is ScnetNetwork -> ScnetSeparator(network, clock = clock).separate(song, writer, progress, cancelled)
                        else -> StemSeparator(network as OpenNetwork, power = power.coerceIn(2, 4)).separate(song, writer, progress, cancelled)
                    }
                    ThermalGovernor.separating = false
                    if (rested > 0) Log.i("OpenTuneThermal", "rested ${rested / 1000} s while separating, to stay below throttling")
                    // Stopped on the way (the battery ran low): the song need not be read to its end.
                    val broken = song.failed
                    if (!separated) reading.cancel()
                    val ok = separated && reading.await() && !song.failed
                    Log.i("OpenTuneStems", "${track.title}: ${model.id} in ${(System.currentTimeMillis() - began) / 1000.0} s" + (if (network is ScnetNetwork) " ($clock)" else ""))
                    if (ok) {
                        writer.finish(); unfinished = null; store.evict(limitMb * 1_000_000L, keep = track.id)
                        set(track.id, StemProgress(StemProgress.Phase.DONE, 1f, model, where, (System.currentTimeMillis() - began) / 1000f))
                    } else set(track.id, if (broken || separated) StemProgress(StemProgress.Phase.FAILED, model = model) else null)
                } } catch (e: CancellationException) { set(track.id, null); throw e }
                catch (e: Throwable) { Log.w("OpenTuneStems", "separating ${track.title} failed", e); set(track.id, StemProgress(StemProgress.Phase.FAILED, model = model)) }
                finally { unfinished?.abort(); leases.forEach { runCatching { it.close() } }; ThermalGovernor.separating = false; freeLater() }
            }
        }
        jobs[track.id] = job
        job.invokeOnCompletion { jobs.remove(track.id, job) }
        job.start()
    }

    /** The guard of the battery, asked once for every chunk of a song: the charge moves slowly, and asking the system for it is not free. */
    private inner class BatteryWatch {
        private var at = 0L
        private var low = false
        fun low(): Boolean {
            val now = android.os.SystemClock.elapsedRealtime()
            if (at == 0L || now - at > 15_000) { at = now; low = StemBattery.low(app, app.settings.state.value.stemsMinBattery) }
            return low
        }
    }

    /** The networks stay built for the next song, and are freed when none has been separated for a while. */
    private fun freeLater() { scope.launch { delay(IDLE_MS); StemNetworks.closeIfIdle(IDLE_MS) } }

    private companion object { const val IDLE_MS = 120_000L }

    fun cancelAll() { jobs.keys.toList().forEach(::cancel) }

    fun cancel(id: String) { jobs.remove(id)?.cancel(); set(id, null) }

    fun delete(id: String) { cancel(id); store.delete(id); set(id, null) }
}
