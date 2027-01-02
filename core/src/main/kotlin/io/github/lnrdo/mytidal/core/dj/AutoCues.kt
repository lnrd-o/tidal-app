package io.github.lnrdo.mytidal.core.dj

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** The places that a DJ marks in a song, in the order of the slots from A to H. */
enum class Spot {
    /** The first bar. */
    INTRO,
    /** Sixteen bars before the drop. */
    DROP_LEAD,
    /** Where the voice comes in. */
    VOICE,
    CHORUS,
    BREAK,
    LAST_CHORUS,
    /** The end of the last loud part: a song can be left from here, whatever follows. */
    MIX_OUT,
    OUTRO,
    /** The drop itself. It has no slot of its own, as its lead is what a DJ marks, but a mix can land on it. */
    DROP,
}

/** A spot of a song, in milliseconds from its start. */
data class SpotMark(val spot: Spot, val atMs: Long)

/** A spot as a frame of a ring, with what it costs a mix to use it. */
class MixSpot(val spot: Spot, val frame: Double, val cost: Double = 0.0)

/** What is known of a song when its cues are set. */
class SongMap(val cues: List<Cue>, val durationMs: Long, val bpm: Double?, val beatsPerBar: Int = 4, val voices: VocalMap? = null, val voiceMs: Long? = voices?.firstMs, val energy: Double? = null,
    /** The real beats, when the whole song was heard: the bars are then read and not reckoned. */
    private val beats: SongBeats? = null) {
    private fun first(kind: CueKind) = cues.firstOrNull { it.kind == kind }?.atMs
    val beatMs: Double = 60_000.0 / (bpm?.takeIf { it in 40.0..260.0 } ?: 120.0)
    private val barMs = beatMs * beatsPerBar
    val intro: Long = first(CueKind.INTRO) ?: first(CueKind.START) ?: 0L
    /** Where the sound ends. */
    val end: Long = cues.lastOrNull { it.kind == CueKind.END }?.atMs?.takeIf { it > durationMs / 2 } ?: durationMs
    val drop: Long? = first(CueKind.DROP)
    val chorus: Long? = first(CueKind.CHORUS)
    val outro: Long? = cues.lastOrNull { it.kind == CueKind.OUTRO }?.atMs
    private val phases = SongPhases.build(cues, durationMs)

    /** The bar that begins nearest to [ms]. Without a tempo the moment stays as it is. */
    fun bar(ms: Long): Long = beats?.oneNear(ms.toDouble(), barMs)?.roundToLong() ?: if (bpm == null) ms else (intro + ((ms - intro) / barMs).roundToLong() * barMs).roundToLong().coerceAtLeast(0L)
    /** The bar that [ms] is in. */
    fun barOf(ms: Long): Long = beats?.oneBefore(ms.toDouble())?.takeIf { ms - it < barMs * 1.5 }?.roundToLong() ?: if (bpm == null) ms else (intro + floor((ms - intro) / barMs + .05) * barMs).roundToLong().coerceAtLeast(0L)
    fun bars(n: Int): Long = (n * barMs).roundToLong()

    /** The end of the last chorus, drop or peak, once its last words are sung. A song that is loud to its end is left while there is just room for the longest mix. */
    val mixOut: Long? = run {
        val last = phases.lastOrNull { it.level == PhaseLevel.ENERGETIC }
        val latest = end - (LAST_BEATS * beatMs).toLong() - 2_000L
        val at = if (last != null && last.endMs < end - bars(4)) {
            val sung = voices?.spans?.firstOrNull { last.endMs in it.first + 1 until it.last }?.last
            bar(if (sung != null && sung - last.endMs < bars(4)) sung else last.endMs)
        } else if (outro == null && bpm != null) barOf(latest) else null
        at?.takeIf { it > durationMs / 2 }
    }

    private companion object { const val LAST_BEATS = 80 }
}

/** How two songs are joined: where the one is left and where the other is entered. Null where nothing is known that says it. */
class Pairing(val exits: List<Pair<SpotMark, Double>>, val entry: SpotMark)

/**
 * Sets the cues of a song as a DJ does when preparing it, and picks for each pair of songs the two that fit. The cues are worked out from the parts of the song
 * every time, so they follow a better reading of it, and they never take a place of the listener's own.
 */
object AutoCues {
    private const val MIX_BEATS = 48

    /** The cues of [song], each in the slot of its spot. Two spots at the same moment keep the first, and an outro right after the last chorus keeps the outro. */
    fun of(song: SongMap): List<SpotMark> {
        val last = song.cues.lastOrNull { it.kind == CueKind.CHORUS }?.atMs
        val wanted = listOf(
            SpotMark(Spot.INTRO, song.intro), song.drop?.let { SpotMark(Spot.DROP_LEAD, max(song.intro, it - song.bars(16))) }.takeIf { song.bpm != null }, song.voiceMs?.let { SpotMark(Spot.VOICE, max(song.intro, song.barOf(it))) },
            song.chorus?.let { SpotMark(Spot.CHORUS, it) }, song.cues.firstOrNull { it.kind == CueKind.BREAK || it.kind == CueKind.BRIDGE }?.let { SpotMark(Spot.BREAK, it.atMs) },
            last?.let { SpotMark(Spot.LAST_CHORUS, it) }, song.mixOut?.takeIf { song.outro == null || abs(song.outro - it) > song.bars(2) }?.let { SpotMark(Spot.MIX_OUT, it) }, song.outro?.let { SpotMark(Spot.OUTRO, it) })
        val out = ArrayList<SpotMark>()
        for (mark in wanted) if (mark != null && out.none { abs(it.atMs - mark.atMs) < 500 }) out.add(mark)
        return out
    }

    /** Where [song] can be left from now on. Most of a song is played: nothing is left before three quarters of it, or with more than [MOST_LEFT_MS] to go. */
    fun exits(song: SongMap, nowMs: Long): List<SpotMark> = listOfNotNull(song.outro?.let { SpotMark(Spot.OUTRO, it) }, song.mixOut?.let { SpotMark(Spot.MIX_OUT, it) },
        song.cues.lastOrNull { it.kind == CueKind.BREAK }?.let { SpotMark(Spot.BREAK, it.atMs) })
        .filter { it.atMs > nowMs && it.atMs >= song.end * 3 / 4 && song.end - it.atMs <= MOST_LEFT_MS }.distinctBy { it.atMs }

    /** Where [song] can be entered: from its start, or so that its drop or its first chorus comes just as it takes over. */
    fun entries(song: SongMap): List<SpotMark> = listOfNotNull(SpotMark(Spot.INTRO, song.intro), song.drop?.let { SpotMark(Spot.DROP, it) }, song.chorus?.takeIf { song.drop == null || it < song.drop - song.bars(4) }?.let { SpotMark(Spot.CHORUS, it) })
        .filter { it.spot == Spot.INTRO || it.atMs <= FAR_MS && it.atMs >= 16 * song.beatMs }

    /**
     * The exits of [out] and the entry of [into] that go together best. A loud end goes on into a drop or a chorus, a quiet outro is laid under an intro, an outro that
     * is too short for a mix gives way to the end of the last chorus, a long intro is skipped, and voices are not laid on each other. [beat] says that the songs are mixed on
     * the beat, and [dance] that both are dance music. [seed] keeps the same pair always alike, and two pairs a little different.
     */
    fun pair(out: SongMap, into: SongMap, nowMs: Long, beat: Boolean = true, dance: Boolean = false, seed: Int = 0): Pairing {
        val exits = exits(out, nowMs); val entries = entries(into)
        val random = java.util.SplittableRandom(seed.toLong()); val whims = DoubleArray(Spot.entries.size) { random.nextDouble() * .2 }
        val loud = (out.energy ?: 5.0) >= LOUD && (into.energy ?: 5.0) >= LOUD
        val length = (MIX_BEATS * out.beatMs).toLong(); val lead = (32 * into.beatMs).toLong()
        fun exitCost(x: SpotMark) = when (x.spot) {
            Spot.OUTRO -> if (out.end - x.atMs < length) 1.5 else 0.0
            Spot.MIX_OUT -> .35
            else -> 1.3
        } + (out.end - x.atMs - length).coerceAtLeast(0) / 60_000.0 * .8
        fun cost(x: SpotMark?, e: SpotMark): Double {
            val hot = e.spot != Spot.INTRO
            var c = when (e.spot) { Spot.DROP -> if (dance) -.5 else .1; Spot.CHORUS -> .5; else -> (into.drop ?: into.chorus ?: into.voiceMs)?.let { ((it - into.intro) / into.beatMs - 64).coerceIn(0.0, 128.0) / 64 * .5 } ?: 0.0 } +
                (if (hot) (e.atMs - lead).coerceAtLeast(0) / 60_000.0 * .9 + (if (beat) 0.0 else .6) else 0.0) + whims[e.spot.ordinal]
            if (x == null) return c
            c += whims[x.spot.ordinal]
            if (x.spot == Spot.MIX_OUT) c += if (hot && loud) -.9 else if (!hot) .2 else 0.0
            if (x.spot == Spot.OUTRO && !hot) c -= .3
            return c + min(3.0, .3 * overlap(out.voices, x.atMs, into.voices, if (hot) e.atMs - lead else e.atMs, length))
        }
        val entry = entries.minByOrNull { e -> if (exits.isEmpty()) cost(null, e) else exits.minOf { exitCost(it) + cost(it, e) } }!!
        val costs = exits.map { it to exitCost(it) + cost(it, entry) }
        val least = costs.minOfOrNull { it.second } ?: 0.0
        return Pairing(costs.map { it.first to it.second - least }.sortedBy { it.second }, entry)
    }

    /** For how many seconds both songs sing when the one goes on from [a] and the other from [b], for [length] milliseconds. */
    private fun overlap(one: VocalMap?, a: Long, two: VocalMap?, b: Long, length: Long): Double {
        if (one == null || two == null) return 0.0
        var seconds = 0.0; var t = 0L
        while (t < length) { if (one.singing((a + t).toDouble()) && two.singing((b + t).toDouble())) seconds += .5; t += 500 }
        return seconds
    }

    private const val LOUD = 6.0
    const val MOST_LEFT_MS = 100_000L
    /** A drop or a chorus later than this is not jumped to: too much of the song would be lost. */
    const val FAR_MS = 90_000L
}
