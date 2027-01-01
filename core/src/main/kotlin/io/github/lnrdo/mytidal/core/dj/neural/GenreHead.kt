package io.github.lnrdo.mytidal.core.dj.neural

import io.github.lnrdo.mytidal.core.dj.MusicGenre
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A song as the genre head sees it: the embedding that a network makes of it (its mean over the song), and the style that someone said it is. */
class GenreExample(val trackId: String, val embedding: FloatArray, val genre: MusicGenre, val fromListener: Boolean)

/**
 * The part of the genre model that learns. On top of a network's embedding of each song sits a small classifier (softmax regression, one weight vector for each
 * genre). It learns from the styles that are known for songs: the ones that the listener corrected, and with less weight those of a catalogue. A genre with few
 * songs counts as much as one with many. Until it has seen enough of them it says nothing, and [measure] tells whether it does better than the network alone.
 */
class GenreHead(val dim: Int = 1024) {
    private val families = MusicGenre.entries
    private val weights = Array(families.size) { DoubleArray(dim + 1) }
    /** The number of examples that it learned from, and how many different genres they had. */
    var examples = 0
        private set
    var classes = 0
        private set

    /** True when it has seen enough to be believed: [MIN_EXAMPLES] songs of at least [MIN_CLASSES] genres. */
    val ready: Boolean get() = examples >= MIN_EXAMPLES && classes >= MIN_CLASSES

    private fun scaled(e: FloatArray): DoubleArray {
        var norm = 0.0
        for (v in e) norm += v.toDouble() * v
        val k = SCALE / max(sqrt(norm), 1e-6)
        return DoubleArray(dim + 1) { if (it < dim) e[it] * k else 1.0 }
    }

    private fun probabilities(x: DoubleArray): DoubleArray {
        val scores = DoubleArray(families.size) { f -> var s = 0.0; val w = weights[f]; for (j in x.indices) s += w[j] * x[j]; s }
        val top = scores.max()
        val e = DoubleArray(scores.size) { exp(scores[it] - top) }
        val z = e.sum()
        return DoubleArray(e.size) { e[it] / z }
    }

    /** How likely each genre is for an embedding, or null when the head is not ready. */
    fun likely(embedding: FloatArray): Map<MusicGenre, Double>? {
        if (!ready || embedding.size != dim) return null
        val p = probabilities(scaled(embedding))
        return families.indices.filter { p[it] > .01 }.associate { families[it] to p[it] }
    }

    /** The style for a song's embedding and how sure the head is of it, or null when it is not ready or not sure. */
    fun predict(embedding: FloatArray): Pair<MusicGenre, Double>? = likely(embedding)?.maxByOrNull { it.value }?.takeIf { it.value >= MIN_PROBABILITY }?.toPair()

    /**
     * Learns from [data]. With [warm] the weights it has are kept and trained a little more; otherwise it starts again. Examples of the listener count three times
     * as much as those of a catalogue, whose genre is the album's, and each genre counts alike however many songs it has.
     */
    fun train(data: List<GenreExample>, warm: Boolean = false, epochs: Int = if (warm) 40 else 150, rate: Double = 0.05, decay: Double = 0.002) {
        val usable = data.filter { it.embedding.size == dim }
        examples = usable.size; classes = usable.map { it.genre }.distinct().size
        if (!warm) for (w in weights) java.util.Arrays.fill(w, 0.0)
        if (usable.isEmpty()) return
        val xs = usable.map { scaled(it.embedding) }
        val said = DoubleArray(usable.size) { if (usable[it].fromListener) 1.5 else 0.5 }
        val mass = DoubleArray(families.size); for (i in usable.indices) mass[usable[i].genre.ordinal] += said[i]
        val even = mass.sum() / classes
        val weight = DoubleArray(usable.size) { said[it] * (even / mass[usable[it].genre.ordinal]).coerceIn(0.3, 3.0) }
        val order = usable.indices.toMutableList()
        val random = java.util.Random(11)
        // A large library needs fewer rounds: what counts is how many songs were looked at.
        repeat(min(epochs, max(12, 24_000 / usable.size))) {
            order.shuffle(random)
            for (i in order) {
                val p = probabilities(xs[i]); val target = usable[i].genre.ordinal; val x = xs[i]
                for (f in families.indices) {
                    val g = (p[f] - (if (f == target) 1.0 else 0.0)) * weight[i]
                    val w = weights[f]
                    for (j in x.indices) w[j] -= rate * (g * x[j] + decay * w[j])
                }
            }
        }
    }

    fun toJson(): String = buildString {
        append("{\"format\":\"opentune-genre\",\"version\":1,\"dim\":$dim,\"examples\":$examples,\"classes\":$classes,\"weights\":[")
        append(weights.joinToString(",") { row -> row.joinToString(",", "[", "]") { "%.5f".format(java.util.Locale.ROOT, it) } })
        append("]}")
    }

    companion object {
        const val MIN_EXAMPLES = 20
        const val MIN_CLASSES = 3
        const val MIN_PROBABILITY = 0.45
        /** The embeddings are brought to this length, so that the weights do not depend on how loud a song is. */
        private const val SCALE = 8.0
        private const val FOLDS = 4

        /**
         * How often the head and the network alone are right, on songs that the head did not learn from: the songs are split in four, and each part is named by a
         * head that learned from the other three. The listener's own answers are the measure when there are enough of them. Null when there are too few songs.
         */
        fun measure(data: List<GenreExample>, network: (GenreExample) -> MusicGenre?): Pair<Double, Double>? {
            val dim = data.firstOrNull()?.embedding?.size ?: return null
            val usable = data.filter { it.embedding.size == dim }
            if (usable.size < MIN_EXAMPLES + 4) return null
            val judges = if (usable.count { it.fromListener } >= 10) usable.filter { it.fromListener }.toSet() else usable.toSet()
            // Every genre is spread over the parts.
            val parts = usable.groupBy { it.genre }.values.flatMap { songs -> songs.mapIndexed { i, song -> song to i % FOLDS } }
            var head = 0; var alone = 0; var asked = 0
            for (fold in 0 until FOLDS) {
                val tests = parts.filter { it.second == fold && it.first in judges }.map { it.first }
                if (tests.isEmpty()) continue
                val trained = GenreHead(dim).apply { train(parts.filter { it.second != fold }.map { it.first }, epochs = 50) }
                for (song in tests) {
                    asked++
                    if (trained.likely(song.embedding)?.maxByOrNull { it.value }?.key == song.genre) head++
                    if (network(song) == song.genre) alone++
                }
            }
            return if (asked == 0) null else head.toDouble() / asked to alone.toDouble() / asked
        }

        fun fromJson(text: String): GenreHead? {
            val dim = Regex("\"dim\":(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: 1024
            if (dim !in 1..4096) return null
            val head = GenreHead(dim)
            val rows = Regex("\\[([^\\[\\]]*)]").findAll(text.substringAfter("\"weights\":")).map { m -> m.groupValues[1].split(',').map { it.trim().toDoubleOrNull() ?: Double.NaN } }.toList()
            if (rows.size != head.families.size || rows.any { it.size != dim + 1 || it.any(Double::isNaN) }) return null
            for ((f, row) in rows.withIndex()) for (j in row.indices) head.weights[f][j] = row[j]
            head.examples = Regex("\"examples\":(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: 0
            head.classes = Regex("\"classes\":(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: 0
            return head
        }
    }
}
