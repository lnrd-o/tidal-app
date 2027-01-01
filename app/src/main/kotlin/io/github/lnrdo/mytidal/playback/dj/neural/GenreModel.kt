package io.github.lnrdo.mytidal.playback.dj.neural

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.asStateFlow
import io.github.lnrdo.mytidal.core.dj.MusicGenre
import io.github.lnrdo.mytidal.core.dj.neural.GenreVerdict
import io.github.lnrdo.mytidal.core.dj.neural.Resampler
import io.github.lnrdo.mytidal.core.dj.neural.YamnetFeatures
import io.github.lnrdo.mytidal.core.dj.neural.YamnetGenres
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * The genre model: YAMNet (Google, Apache 2.0), a small convolutional network that knows 521 sounds of AudioSet, among them pop, hip-hop, rock, house, techno,
 * drum and bass, reggae, salsa, jazz and classical music. It listens to a whole song in patches of about a second, and the scores of the styles, averaged
 * over the song, are voted into the genres of D'JAI ([YamnetGenres]). It runs on the CPU: it is small enough that a song takes about a second.
 */
/** What the genre model did last: where it runs, the accelerators that failed, how long the last song's network took, and how busy it kept the GPU in the last minute. */
data class GenreModelState(
    val loaded: Accelerator? = null,
    val failed: Set<Accelerator> = emptySet(),
    val lastMs: Long? = null,
    val lastPatches: Int = 0,
    val busyPercent: Double = 0.0,
)

object GenreModel {
    private const val TAG = "OpenTuneGenreModel"
    /** At most this many patches of a song are read: one every [YamnetFeatures.PATCH_HOP] frames would be 500 for a long song, and 120 spread over it are enough. */
    private const val MAX_PATCHES = 120

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var session: OrtSession? = null
    private var sessionOn: Accelerator? = null

    private val mutableState = kotlinx.coroutines.flow.MutableStateFlow(GenreModelState())
    val state: kotlinx.coroutines.flow.StateFlow<GenreModelState> = mutableState.asStateFlow()
    private val runs = ArrayDeque<Pair<Long, Long>>()
    private var features: YamnetFeatures? = null
    private var table: Array<MusicGenre?> = emptyArray()

    private fun crashMark(context: Context) = java.io.File(context.filesDir, "yamnet_trying_GPU_${io.github.lnrdo.mytidal.BuildConfig.VERSION_CODE}")

    /** Opens the network on the GPU when [gpu] is asked and the GPU can run it, else on the CPU. A GPU that failed, or crashed the app, is not tried again. */
    @Synchronized
    private fun open(context: Context, gpu: Boolean): OrtSession {
        // Before the choice: a GPU that took the app down the last time must not be tried once more. The mark stays, so that it holds until the app is updated.
        if (Accelerator.GPU !in mutableState.value.failed && crashMark(context).exists()) mutableState.value = mutableState.value.copy(failed = mutableState.value.failed + Accelerator.GPU)
        val wanted = if (gpu && Accelerator.GPU !in mutableState.value.failed) Accelerator.GPU else Accelerator.CPU
        session?.let { if (sessionOn == wanted || wanted == Accelerator.CPU && sessionOn != null && !gpu) return it }
        session?.close(); session = null; sessionOn = null
        val bytes = context.assets.open("yamnet/yamnet.onnx").use { it.readBytes() }
        val mel = context.assets.open("yamnet/yamnet_mel_257x64.bin").use { it.readBytes() }.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer() }
        features = YamnetFeatures(FloatArray(mel.remaining()).also { mel.get(it) })
        val names = context.assets.open("yamnet/yamnet_classes.json").use { it.readBytes().decodeToString() }
            .let { text -> Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(text).map { it.groupValues[1] }.toList() }
        table = YamnetGenres.table(names)
        if (wanted == Accelerator.GPU) {
            // A build that takes the whole app down leaves its mark: found at the next start, the GPU is not tried again until the app is updated.
            val mark = crashMark(context); runCatching { mark.writeText("trying") }
            val opened = runCatching {
                env.createSession(bytes, OrtSession.SessionOptions().apply { setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT); addQnn(mapOf("backend_path" to "libQnnGpu.so")) })
            }
            mark.delete()
            opened.onSuccess { s -> session = s; sessionOn = Accelerator.GPU; mutableState.value = mutableState.value.copy(loaded = Accelerator.GPU); Log.i(TAG, "the genre model runs on the GPU"); return s }
                .onFailure { Log.w(TAG, "the genre model cannot run on the GPU: ${it.message}"); mutableState.value = mutableState.value.copy(failed = mutableState.value.failed + Accelerator.GPU) }
        }
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2); addConfigEntry("session.intra_op.allow_spinning", "0") }
        return env.createSession(bytes, options).also { session = it; sessionOn = Accelerator.CPU; mutableState.value = mutableState.value.copy(loaded = Accelerator.CPU) }
    }

    /** What the network in use hears in the song [id]. When the downloaded network cannot run, the one of the app is used. */
    fun hear(context: Context, id: String, mono: FloatArray, rate: Int, gpu: Boolean): io.github.lnrdo.mytidal.core.dj.neural.HeardSong? {
        if (GenreStore.model == GenreNetwork.DISCOGS && DiscogsModel.installed(context)) {
            runCatching { DiscogsModel.analyze(context, mono, rate) }.onFailure { Log.w(TAG, "the downloaded network could not hear a song", it) }.getOrNull()
                ?.let { return io.github.lnrdo.mytidal.core.dj.neural.HeardSong(id, GenreNetwork.DISCOGS.id, it.scores, it.embedding ?: return null) }
        }
        return runCatching { analyze(context, mono, rate, gpu) }.onFailure { Log.w(TAG, "a song could not be heard", it) }.getOrNull()
            ?.let { io.github.lnrdo.mytidal.core.dj.neural.HeardSong(id, GenreNetwork.YAMNET.id, it.scores, it.embedding ?: return null) }
    }

    /**
     * The network for a [choice] of the settings. Without a choice it is the downloaded one, unless the songs that the listener corrected show that it is right less
     * often than the one of the app.
     */
    fun networkFor(context: Context, choice: String): GenreNetwork = when {
        choice == GenreNetwork.YAMNET.id || !DiscogsModel.installed(context) -> GenreNetwork.YAMNET
        choice == GenreNetwork.DISCOGS.id -> GenreNetwork.DISCOGS
        else -> GenreStore.stats.value.right.let { right ->
            val small = right[GenreNetwork.YAMNET]; val large = right[GenreNetwork.DISCOGS]
            if (small != null && large != null && small.second >= 8 && large.second >= 8 && small.first * large.second > large.first * small.second) GenreNetwork.YAMNET else GenreNetwork.DISCOGS
        }
    }

    /**
     * The style of a song from its mono audio at [rate]. Returns null when the audio is too short to read. The song is read as the network wants it: 16 kHz, in
     * patches of 96 frames of 64 mel bands.
     */
    @Synchronized
    fun analyze(context: Context, mono: FloatArray, rate: Int, gpu: Boolean = false): GenreVerdict? {
        val s = open(context, gpu)
        val f = features ?: return null
        val began = SystemClock.elapsedRealtime()
        val audio = Resampler.resample(mono, rate, YamnetFeatures.SAMPLE_RATE)
        val resampled = SystemClock.elapsedRealtime()
        val (logMel, frames) = f.logMel(audio)
        val featured = SystemClock.elapsedRealtime()
        val count = f.patchCount(frames)
        if (count == 0) return null
        val step = maxOf(1, count / MAX_PATCHES)
        val sum = FloatArray(521); val embedding = FloatArray(1024); var read = 0
        var index = 0
        while (index < count) {
            val patch = f.patch(logMel, index)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(patch), longArrayOf(1, YamnetFeatures.PATCH.toLong(), YamnetFeatures.BANDS.toLong())).use { input ->
                s.run(mapOf("patch" to input)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val scores = (result.get(0).value as Array<FloatArray>)[0]
                    for (k in sum.indices) sum[k] += scores[k]
                    @Suppress("UNCHECKED_CAST")
                    val vector = (result.get(1).value as Array<FloatArray>)[0]
                    for (k in embedding.indices) embedding[k] += vector[k]
                }
            }
            read++; index += step
        }
        val ranMs = SystemClock.elapsedRealtime() - featured
        runs.addLast(featured to ranMs)
        val nowMs = SystemClock.elapsedRealtime()
        while (runs.isNotEmpty() && runs.first().first < nowMs - 60_000) runs.removeFirst()
        mutableState.value = mutableState.value.copy(busyPercent = runs.sumOf { it.second } / 600.0, lastMs = ranMs, lastPatches = read)
        for (k in sum.indices) sum[k] /= read
        for (k in embedding.indices) embedding[k] /= read
        val verdict = YamnetGenres.decide(sum, table, embedding)
        Log.i(TAG, "the genre of a song of %.0f s: %s (%.2f), from %d patches in %d ms (resampling %d, features %d, network %d); %s".format(mono.size.toDouble() / rate, verdict.genre ?: "not sure", verdict.confidence, read,
            SystemClock.elapsedRealtime() - began, resampled - began, featured - resampled, SystemClock.elapsedRealtime() - featured, verdict.scores.entries.sortedByDescending { it.value }.take(3).joinToString { "%s %.2f".format(it.key, it.value) }))
        return verdict
    }
}
