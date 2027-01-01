package io.github.lnrdo.mytidal.playback.dj.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.lnrdo.mytidal.core.dj.MusicGenre
import io.github.lnrdo.mytidal.core.dj.neural.DiscogsFeatures
import io.github.lnrdo.mytidal.core.dj.neural.DiscogsGenres
import io.github.lnrdo.mytidal.core.dj.neural.GenreVerdict
import io.github.lnrdo.mytidal.core.dj.neural.Resampler
import java.io.File
import java.nio.FloatBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The networks that can hear the genre of a song. [strong] is the score of a genre at which a network is fully believed: the two speak on different scales.
 */
enum class GenreNetwork(val id: String, val strong: Float) { YAMNET("yamnet", .15f), DISCOGS("discogs", .30f) }

/**
 * Discogs-EffNet (Music Technology Group, Universitat Pompeu Fabra, CC BY-NC-SA 4.0): a network that learned 400 styles from the catalogue of Discogs. The listener
 * downloads it; it is not a part of the app. It runs on the CPU, over parts of the song that are spread from its start to its end.
 */
object DiscogsModel {
    private const val TAG = "OpenTuneGenreModel"
    /** Parts of two seconds: enough of them to hear the verse, the chorus and the break, and few enough to take about a second or two. */
    private const val MAX_PATCHES = 64
    private const val BATCH = 8
    const val STYLES = 400
    const val EMBEDDING = 1280

    fun file(context: Context) = File(context.filesDir, "genre/discogs-effnet.onnx")
    fun installed(context: Context) = file(context).length() > 1_000_000

    private var session: OrtSession? = null
    private var table: Array<MusicGenre?> = emptyArray()
    private val mutableLast = MutableStateFlow<Long?>(null)

    /** How long the last song took, in milliseconds. */
    val lastMs: StateFlow<Long?> = mutableLast.asStateFlow()

    private fun open(context: Context): OrtSession = session ?: run {
        if (table.isEmpty()) table = DiscogsGenres.table(context.assets.open("discogs/discogs_classes.json").use { it.readBytes().decodeToString() }
            .let { text -> Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(text).map { it.groupValues[1] }.toList() })
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2); addConfigEntry("session.intra_op.allow_spinning", "0") }
        OrtEnvironment.getEnvironment().createSession(file(context).path, options).also { session = it }
    }

    /** Gives back the memory of the network, before its file is deleted or while another one is used. */
    @Synchronized
    fun close() { session?.close(); session = null }

    /** What the network hears in a song of mono audio at [rate], or null when it is too short. */
    @Synchronized
    fun analyze(context: Context, mono: FloatArray, rate: Int): GenreVerdict? {
        val began = SystemClock.elapsedRealtime()
        val audio = Resampler.resample(mono, rate, DiscogsFeatures.SAMPLE_RATE)
        val count = DiscogsFeatures.patches(audio.size)
        if (count == 0) return null
        val network = open(context)
        val read = minOf(count, MAX_PATCHES)
        val size = DiscogsFeatures.PATCH * DiscogsFeatures.BANDS
        val sum = FloatArray(STYLES); val embedding = FloatArray(EMBEDDING)
        val batch = FloatArray(BATCH * size)
        var done = 0
        while (done < read) {
            val n = minOf(BATCH, read - done)
            for (i in 0 until n) DiscogsFeatures.patch(audio, if (read == 1) 0 else ((done + i).toLong() * (count - 1) / (read - 1)).toInt(), batch, i * size)
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(batch, 0, n * size), longArrayOf(n.toLong(), DiscogsFeatures.PATCH.toLong(), DiscogsFeatures.BANDS.toLong())).use { input ->
                network.run(mapOf(network.inputNames.first() to input)).use { result ->
                    // The two outputs are told apart by their width.
                    for (entry in result) {
                        @Suppress("UNCHECKED_CAST") val rows = entry.value.value as Array<FloatArray>
                        val into = if (rows[0].size == STYLES) sum else if (rows[0].size == EMBEDDING) embedding else continue
                        for (row in rows) for (k in into.indices) into[k] += row[k]
                    }
                }
            }
            done += n
        }
        for (k in sum.indices) sum[k] /= read
        for (k in embedding.indices) embedding[k] /= read
        val scores = DiscogsGenres.scores(sum, table)
        val top = scores.maxByOrNull { it.value }
        mutableLast.value = SystemClock.elapsedRealtime() - began
        Log.i(TAG, "discogs: %s from %d parts in %d ms".format(scores.entries.sortedByDescending { it.value }.take(3).joinToString { "%s %.2f".format(it.key, it.value) }, read, mutableLast.value))
        return GenreVerdict(top?.key, top?.value ?: 0f, scores, embedding)
    }
}
