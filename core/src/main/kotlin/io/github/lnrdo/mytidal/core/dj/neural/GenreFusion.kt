package io.github.lnrdo.mytidal.core.dj.neural

import io.github.lnrdo.mytidal.core.dj.MusicGenre
import kotlin.math.min

/** What is known of the genre of a song: the two most likely ones and how sure it is, from 0 to 1. [genre] is null when nothing is clear enough. */
class GenreReading(val first: MusicGenre, val second: MusicGenre?, val confidence: Double, val sure: Boolean, val fromListener: Boolean = false) {
    val genre: MusicGenre? get() = first.takeIf { sure }
}

/**
 * Brings together all that speaks of the genre of a song. The listener is always right. Otherwise the network's hearing counts most, then what was learned from the
 * listener's corrections, then the genre that a catalogue gives, which is that of the album and not of the song, and a little the tempo and the groove.
 */
object GenreFusion {
    private const val NETWORK = 1.0
    private const val LEARNED = 1.1
    private const val CATALOGUE = 0.45
    private const val RHYTHM = 0.12
    /** The best genre must have this part of all that was said, and lead the second by this much. */
    private const val LEAST = 0.30
    private const val LEAD = 0.06

    /** @param heard the scores of the network @param strong the score at which the network is fully heard: a network that is unsure of everything counts less. */
    fun decide(listener: MusicGenre?, heard: Map<MusicGenre, Float>?, strong: Float, learned: Map<MusicGenre, Double>?, catalogue: MusicGenre?, rhythm: MusicGenre?): GenreReading? {
        if (listener != null) return GenreReading(listener, null, 1.0, sure = true, fromListener = true)
        val total = DoubleArray(MusicGenre.entries.size)
        var weight = 0.0
        val sum = heard?.values?.sum() ?: 0f
        if (heard != null && sum > 0f) {
            val w = NETWORK * min(1.0, heard.values.max().toDouble() / strong)
            weight += w
            // Squared, so that what stands out counts and the long tail of small scores does not.
            val squares = heard.values.sumOf { (it / sum).toDouble().let { p -> p * p } }
            for ((g, s) in heard) total[g.ordinal] += w * (s / sum).toDouble().let { it * it } / squares
        }
        if (learned != null) { weight += LEARNED; for ((g, p) in learned) total[g.ordinal] += LEARNED * p }
        if (catalogue != null) {
            weight += CATALOGUE
            total[catalogue.ordinal] += CATALOGUE * .7
            // An album called pop may hold a song of a neighbouring style: part of its word goes to its family.
            val family = MusicGenre.entries.filter { it.family == catalogue.family }
            for (g in family) total[g.ordinal] += CATALOGUE * .3 / family.size
        }
        if (rhythm != null) { weight += RHYTHM; total[rhythm.ordinal] += RHYTHM }
        if (weight <= 0.0) return null
        val order = total.indices.sortedByDescending { total[it] }
        val top = total[order[0]] / weight; val next = total[order[1]] / weight
        if (top <= 0.0) return null
        // The rhythm alone is a guess: it is said, but never as something sure.
        val known = heard != null || learned != null || catalogue != null
        return GenreReading(MusicGenre.entries[order[0]], MusicGenre.entries[order[1]].takeIf { next > .02 }, (top * min(1.0, weight / .45)).coerceIn(0.0, 1.0), known && top >= LEAST && top - next >= LEAD)
    }
}
