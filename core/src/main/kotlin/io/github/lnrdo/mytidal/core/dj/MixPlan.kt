package io.github.lnrdo.mytidal.core.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class MixKind {
    /** The beats of both tracks are matched, the kicks coincide, and the swap lands on a phrase boundary. */
    BEAT,
    /** No usable beat grid, or tracks too far apart in energy: a blend of a few seconds with the same EQ hand-over. */
    SOFT,
    /** A plain equal-power crossfade of a few seconds, for normal playback: no EQ, no filter, nothing analysed. */
    CROSSFADE
}

/**
 * One transition. Positions are frames of the rings of the two decks, which keep the rate of their track.
 * [lengthOut] is counted in frames of the output. [speedIncoming] is the tempo factor applied to the incoming track at the start.
 * The mix has two parts: [blendBeats] beats in which the incoming track grows under the outgoing one, then the swap at [swap]
 * (the fraction of the length at which the bass changes hands), then [tailBeats] beats in which the outgoing track leaves.
 */
data class MixPlan(
    val outgoing: Int,
    val incoming: Int,
    val startOutgoing: Double,
    val startIncoming: Double,
    val lengthOut: Int,
    val speedIncoming: Double,
    val kind: MixKind,
    val blendBeats: Int,
    val tailBeats: Int,
    val swap: Double,
    /** A loop roll on the outgoing deck just before the swap, or null. */
    val roll: RollPlan? = null,
    /** True when the incoming track enters so that its drop falls on the swap. */
    val dropEntry: Boolean = false,
    /** An echo that washes the outgoing track out, for a soft transition, or null. */
    val echo: EchoPlan? = null,
    /** The way of mixing, and its steps. Without steps the mix is the plain one. See [MixScript]. */
    val recipe: Recipe = if (kind == MixKind.BEAT) Recipe.BASS_SWAP else Recipe.BLEND,
    val steps: List<MixStep> = emptyList(),
    /** Where the one song is left and the other is entered, when D'JAI chose it. */
    val exit: Spot? = null, val entry: Spot? = null,
    /** True when the incoming song keeps its pitch while its tempo is moved. See [KeyLock]. */
    val keyLock: Boolean = false,
    /** The gain of the incoming song while the other is heard, so that it is as loud as that. It goes back to one while the other leaves. */
    val trim: Double = 1.0,
    /** True when both songs sing and have no stems: the middle of the one that comes in, where a voice is, then waits for the change, and that of the other goes at once. */
    val apart: Boolean = false,
) {
    val beats: Int get() = blendBeats + tailBeats

    /** Whether the mix may begin on a phone that can keep the pitch, or cannot ([locked]): a tempo that is moved far is only right with the pitch kept. */
    fun startsWith(locked: Boolean) = locked || !keyLock || abs(speedIncoming - 1.0) <= MixPlanner.MAX_TEMPO_CHANGE + 1e-9

    /** How long the incoming song takes to go back to its own tempo once the other is gone, in frames of the output: 16 beats for a small change, up to 64 for the largest. */
    val releaseFrames: Int get() = MixSync.releaseFrames(speedIncoming, lengthOut.toDouble() / beats.coerceAtLeast(1))
}

/** How a song is brought to the tempo of another and let go again. */
object MixSync {
    private const val LEAST_BEATS = 16
    private const val MOST_BEATS = 64

    fun releaseBeats(speed: Double): Double = if (speed == 1.0) 0.0 else LEAST_BEATS + (MOST_BEATS - LEAST_BEATS) * min(1.0, abs(speed - 1.0) / MixPlanner.MAX_TEMPO_LOCKED)
    fun releaseFrames(speed: Double, beatFrames: Double): Int = (releaseBeats(speed) * beatFrames).roundToInt()

    /**
     * How many seconds of the incoming song must be ready beyond the usual, so that it does not run dry: its player decodes at the speed of the clock while it is heard
     * faster, during a mix of [mixSeconds] and on the way back.
     */
    fun extraSeconds(speed: Double, mixSeconds: Double, beatSeconds: Double): Double = if (speed <= 1.0) 0.0 else (speed - 1.0) * (mixSeconds + releaseBeats(speed) * beatSeconds / 2)
}

/**
 * A loop roll: over the two beats that end at [endFrame] (frames of the outgoing ring), the outgoing track repeats its first half beat twice, then its
 * next quarter beat twice, then the eighth beat after that four times, while its own time keeps running underneath. At [endFrame] it is back where
 * it should be. [beatFrames] is the length of a beat in frames of the outgoing ring.
 */
class RollPlan(val endFrame: Double, val beatFrames: Double) {
    val startFrame: Double get() = endFrame - 2 * beatFrames
}

/**
 * The gain of each band of the two tracks over the transition, as a function of its progress from 0 to 1.
 * The incoming track enters with its low band cut and its mids and highs rising. At [swap] comes the bass swap:
 * the outgoing bass is cut and the incoming bass opens within a few milliseconds. The outgoing mids and highs then leave.
 */
object MixCurves {
    private const val SWAP_WIDTH = 0.0015

    /** Equal-power gains for a plain crossfade: the same gain on every band of a track. */
    fun crossfade(u: Double, g: DoubleArray) {
        val p = u.coerceIn(0.0, 1.0)
        val out = cos(PI / 2 * p); val inn = sin(PI / 2 * p)
        g[0] = out; g[1] = out; g[2] = out; g[3] = inn; g[4] = inn; g[5] = inn
    }

    /** How far the one song has given way to the other at the swap, for the middle and the top. */
    private const val MEET = 0.56

    /**
     * Fills [g] with six gains: outgoing low, mid, high, then incoming low, mid, high. The middle and the top go over with the same power all through and without a corner
     * anywhere, so that the mix is never louder or softer than the songs. The bass goes over in [swapWidth], and is the new one's alone when the swap comes, on the one.
     */
    fun gains(u: Double, swap: Double, g: DoubleArray, swapWidth: Double = SWAP_WIDTH) {
        val s = swap.coerceIn(0.2, 0.8)
        val progress = u.coerceIn(0.0, 1.0)
        val low = smooth((progress - s) / swapWidth + 1.0)
        val fall = ((progress - s) / (1 - s)).coerceIn(0.0, 1.0)
        val middle = PI / 2 * if (progress < s) MEET * smooth(progress / s) else MEET + (1 - MEET) * smooth(fall)
        val top = PI / 2 * if (progress < s) MEET * smooth((progress / s - 0.15) / 0.85) else MEET + (1 - MEET) * smooth(fall / 0.7)
        // Two basses are partly alike, as their kicks are on each other: between the same power and the same sum.
        g[0] = if (low >= 1.0) 0.0 else Math.pow(1.0 - low, 0.75)
        g[1] = cos(middle)
        g[2] = cos(top)
        g[3] = if (low <= 0.0) 0.0 else Math.pow(low, 0.75)
        g[4] = sin(middle)
        g[5] = sin(top)
    }

    private const val LOW_START_HZ = 250.0
    private const val LOW_END_HZ = 18_000.0
    private const val HIGH_START_HZ = 30.0
    private const val HIGH_END_HZ = 3_500.0

    /** How far the incoming low-pass has opened, from 0 (closed at its start) to 1 (open). It opens over the blend, slowly at first. */
    fun lowpassOpen(u: Double, swap: Double): Double {
        val s = swap.coerceIn(0.2, 0.8)
        return if (u >= s) 1.0 else Math.pow((u / s).coerceIn(0.0, 1.0), 1.6)
    }

    /** The cutoff of the low-pass on the incoming track, in hertz. */
    fun lowpassHz(u: Double, swap: Double): Double = LOW_START_HZ * Math.pow(LOW_END_HZ / LOW_START_HZ, lowpassOpen(u, swap))

    /** How far the outgoing high-pass has closed, from 0 (off at the swap) to 1 (a thin sizzle at the end). It speeds up toward the end. */
    fun highpassClosed(u: Double, swap: Double): Double {
        val s = swap.coerceIn(0.2, 0.8)
        return if (u <= s) 0.0 else Math.pow(((u - s) / (1 - s)).coerceIn(0.0, 1.0), 1.4)
    }

    /** The cutoff of the high-pass on the outgoing track, in hertz. */
    fun highpassHz(u: Double, swap: Double): Double = highpassAt(highpassClosed(u, swap))

    /** The cutoffs of the two filters for how far they have moved. */
    fun highpassAt(closed: Double) = HIGH_START_HZ * Math.pow(HIGH_END_HZ / HIGH_START_HZ, closed)
    fun lowpassAt(open: Double) = LOW_START_HZ * Math.pow(LOW_END_HZ / LOW_START_HZ, open)

    fun smooth(x: Double): Double { val t = x.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
}

/**
 * What is known about a track for the decision to mix: its tempo grid, where its first phrase begins, its key and its energy.
 * For the outgoing track the energy is that of its end, for the incoming track that of its start.
 */
class TrackSummary(
    val beat: BeatAnalysis?, val camelot: String?, val energy: Double? = null, val origin: Double? = null,
    /** The cue points that are known, as frames of the ring of the deck that plays the track. */
    val cues: List<CueMark> = emptyList(),
    /** Where the off-beat eighth falls in the beat (0.5 straight, up to 0.67 swung), or null when it is not known. See [Swing]. */
    val swing: Double? = null,
    /** The genre of the song, or null when it is not known. See [MusicGenre]. */
    val genre: MusicGenre? = null,
    /** How sure the genre is, from 0 to 1: a doubtful one counts less. */
    val genreSure: Double = 1.0,
) {
    /** The same song without its groove, for when the listener turned the matching of grooves off. */
    fun withoutSwing() = if (swing == null) this else TrackSummary(beat, camelot, energy, origin, cues, null, genre, genreSure)

    /** The same song with another beat grid, for a mix at half or double time. */
    fun withBeat(grid: BeatAnalysis?) = TrackSummary(grid, camelot, energy, origin, cues, swing, genre, genreSure)

    /** The same song in another key. */
    fun withKey(camelot: String?) = if (camelot == this.camelot) this else TrackSummary(beat, camelot, energy, origin, cues, swing, genre, genreSure)

    /** The same song with other cues. */
    fun withCues(cues: List<CueMark>) = TrackSummary(beat, camelot, energy, origin, cues, swing, genre, genreSure)

    /** The same song with its family of style. */
    fun withGenre(genre: MusicGenre?, sure: Double = 1.0) = TrackSummary(beat, camelot, energy, origin, cues, swing, genre, sure)
}

class MixDecision(
    val kind: MixKind,
    val speedIncoming: Double,
    val keyScore: Double,
    val bpmOutgoing: Double?,
    val bpmIncoming: Double?,
    val energyOutgoing: Double? = null,
    val energyIncoming: Double? = null,
    val energyScore: Double = 0.5,
    val tempoScore: Double = 0.2,
    /** The number of beats before the swap that the incoming track is blended in: 32 when the tracks agree well, else 16. */
    val blendBeats: Int = 16,
    /** How alike the grooves of the two tracks are, from 0 to 1, or null when one of them is not known. */
    val grooveScore: Double? = null,
    /** How naturally the families of style of the two songs follow each other, from 0 to 1, or null when one is not known. */
    val genreScore: Double? = null,
    /**
     * How the grid of the incoming song is read for a beat mix: 1 as it is, 2 at half time (two of its beats on one of the outgoing song), 0.5 at double
     * time. A song at 170 meets one at 85 this way, beat on beat.
     */
    val gridFactor: Double = 1.0,
    /** How much the styles may count, from 0 to 1: as sure as the less sure of the two. */
    val genreSure: Double = 1.0,
    /** Whether the tempos, the keys and the energies of both songs are known. What is not known is left out of the match and not guessed. */
    val tempoKnown: Boolean = true, val keyKnown: Boolean = true, val energyKnown: Boolean = true,
) {
    /** How much of what counts is known, from 0 to 1. */
    val known: Double get() = (if (tempoKnown) .4 else 0.0) + (if (keyKnown) .3 else 0.0) + (if (energyKnown) .3 else 0.0)

    /**
     * How well the two tracks go together, from 0 to 1: tempo 40 percent, key 30 percent, energy 30 percent. When the grooves of both are known they
     * count for 15 percent, and the rest is shared as 35, 25 and 25. When the families of style of both are known they count for 12 percent of the whole.
     */
    val match: Double get() {
        val t = if (tempoKnown) (if (grooveScore == null) .4 else .35) else 0.0
        val k = if (keyKnown) (if (grooveScore == null) .3 else .25) else 0.0
        val e = if (energyKnown) (if (grooveScore == null) .3 else .25) else 0.0
        val g = if (grooveScore == null) 0.0 else .15
        val sum = t + k + e + g
        val sound = if (sum <= 0) UNKNOWN_MATCH else (t * tempoScore + k * keyScore + e * energyScore + g * (grooveScore ?: 0.0)) / sum
        return if (genreScore == null) sound else (0.12 * genreSure).let { w -> (1 - w) * sound + w * genreScore }
    }

    private companion object { const val UNKNOWN_MATCH = .5 }
}

/**
 * A track further down the queue that could be played next, with what is known about it. [verified] is false when it is only known from a catalogue
 * (a tempo and a key, and no energy or groove): its match is a guess, so it counts for less.
 */
class Candidate(val index: Int, val summary: TrackSummary, val rate: Int, val verified: Boolean = true)

object MixPlanner {
    /** A pair of tracks that matches less than this is not mixed if a better one is waiting in the queue. */
    const val MIN_MATCH = 0.70
    /** A match of at least this is almost perfect: tempo, key and energy all agree. */
    const val PERFECT_MATCH = 0.90
    /** A next song with an arc score below this prolongs a plateau, and one with a score at or above [BREAK_SCORE] breaks it. */
    const val PLATEAU_SCORE = 0.4
    /** What a match is lowered by when it is only a guess from a catalogue. */
    const val GUESS_PENALTY = 0.10
    const val BREAK_SCORE = 0.65
    /** What a song of which nothing is known loses in the ranking, and what the song that it leads to adds. */
    const val UNKNOWN_PENALTY = 0.15
    const val ONWARD_WEIGHT = 0.10
    /**
     * Two grooves further apart than this (in beats) are not locked on the beat, and those apart by more than [GROOVE_LONG] get the short blend. Only a full shuffle against
     * straight eighths, a sixth of a beat, is kept apart: at less the kicks still meet, and songs whose kicks could meet sound worse when they do not.
     */
    const val GROOVE_CLASH = 0.15
    const val GROOVE_LONG = 0.10
    const val MIN_CONFIDENCE = 0.3f
    /** How far a song is moved from its tempo when its pitch moves with it, and how far when it keeps its pitch. */
    const val MAX_TEMPO_CHANGE = 0.06
    const val MAX_TEMPO_LOCKED = 0.08
    /** Two tracks further apart than this on the energy scale of 1 to 10 are not matched on the beat. */
    const val MAX_ENERGY_GAP = 4.5
    /** Within this gap the long, 32-beat blend feels natural. */
    const val LONG_BLEND_GAP = 3.5
    /** A mix at half or double time needs grids at least this sure, and its tempo counts for this share of a mix at the same tempo. */
    const val OCTAVE_CONFIDENCE = 0.45f
    const val OCTAVE_SCORE = 0.85
    /** Families of style that follow each other at least this naturally may get the long blend. */
    const val LONG_GENRE = 0.6

    /**
     * Picks the track to play next. The track at [nextIndex] stays when it matches [outgoing] by at least [MIN_MATCH]. When it does not,
     * the candidate with the best match takes its place, even if no candidate reaches [MIN_MATCH], as long as it is clearly better.
     * Returns null when there is nothing to choose from.
     */
    fun choose(outgoing: TrackSummary, rateOutgoing: Int, candidates: List<Candidate>, nextIndex: Int, arc: EnergyArc? = null, minMatch: Double = MIN_MATCH, beatFirst: Boolean = true, rising: Boolean = false, maxTempo: Double = MAX_TEMPO_CHANGE, onward: Boolean = false): Candidate? {
        // A guess counts for less than a measure, so that a song that is only guessed to go well cannot hold the place of one that is known to.
        val scored = candidates.map { c ->
            val d = decide(outgoing, c.summary, rateOutgoing, c.rate, rising, maxTempo)
            val match = d.match - (if (c.verified) 0.0 else GUESS_PENALTY) - UNKNOWN_PENALTY * (1 - d.known)
            // A song that goes well but leaves nothing to go on with is a dead end: what could follow it counts a little.
            val then = if (!onward || candidates.size < 2) 0.0 else ONWARD_WEIGHT * candidates.maxOf { o -> if (o === c) 0.0 else decide(c.summary, o.summary, c.rate, o.rate, false, maxTempo).let { it.match + rankBonus(it.kind, beatFirst) } }
            Scored(c, match, match + rankBonus(d.kind, beatFirst) + then, rankBonus(d.kind, beatFirst) >= BEAT_BONUS)
        }
        // A next track that has not been listened to yet is not replaced: nothing is known that says it is a bad match.
        val next = scored.firstOrNull { it.candidate.index == nextIndex } ?: return null
        // A next song that is only a guess gives way to one that was listened to and goes at least as well, whatever the guess says.
        if (!next.candidate.verified) {
            val known = scored.filter { it.candidate.verified && it.candidate.index != nextIndex && it.match >= minMatch && it.rank > next.rank }.maxByOrNull { it.rank }
            if (known != null) return known.candidate
        }
        if (next.match >= minMatch) {
            // Beat mixes come first: a next song that would only blend softly gives way to one that mixes on the beat and goes well.
            if (beatFirst && !next.beat) {
                val beat = scored.filter { it.candidate.index != nextIndex && it.candidate.verified && it.match >= minMatch && it.beat }.maxByOrNull { it.rank }
                if (beat != null) return beat.candidate
            }
            // A next track that goes well but would prolong a plateau of loud or quiet songs gives way to another that goes well and breaks it.
            if (arc != null && arc.score(next.candidate.summary.energy) < PLATEAU_SCORE) {
                val better = scored.filter { it.candidate.index != nextIndex && it.match >= minMatch && arc.score(it.candidate.summary.energy) >= BREAK_SCORE && (!beatFirst || it.beat || !next.beat) }
                    .maxByOrNull { 0.6 * it.rank + 0.4 * arc.score(it.candidate.summary.energy) }
                if (better != null) return better.candidate
            }
            return next.candidate
        }
        val best = scored.maxByOrNull { it.rank } ?: return null
        return if (best.rank <= next.rank + 0.02) next.candidate else best.candidate
    }

    private class Scored(val candidate: Candidate, val match: Double, val rank: Double, val beat: Boolean)

    /** What a mix on the beat adds to the ranking of a song over one that blends softly, when beat mixes come first. */
    const val BEAT_BONUS = 0.25
    fun rankBonus(kind: MixKind, beatFirst: Boolean) = if (beatFirst && kind == MixKind.BEAT) BEAT_BONUS else 0.0

    /** Decides how to mix: matching the beats when both tracks have a clear grid, their tempos are within 6 percent and their energies are close. [rising] says that the set climbs. */
    fun decide(outgoing: TrackSummary, incoming: TrackSummary, rateOutgoing: Int, rateIncoming: Int, rising: Boolean = false, maxTempo: Double = MAX_TEMPO_CHANGE): MixDecision {
        val a = outgoing.beat; val b = incoming.beat
        val eo = outgoing.energy; val ei = incoming.energy
        val up = rising && eo != null && ei != null && ei >= eo
        val key = Camelot.compatibility(outgoing.camelot, incoming.camelot, up)
        val keyKnown = outgoing.camelot != null && incoming.camelot != null
        val sure = min(outgoing.genreSure, incoming.genreSure).coerceIn(0.0, 1.0)
        val gap = if (eo != null && ei != null) abs(eo - ei) else null
        val energyScore = if (gap == null) 0.5 else (1.0 - gap / 6.0).coerceIn(0.0, 1.0)
        // A straight groove and a swung one clash even at the same tempo.
        val swingGap = if (outgoing.swing != null && incoming.swing != null) abs(outgoing.swing - incoming.swing) else null
        val groove = Swing.score(outgoing.swing, incoming.swing)
        val genre = MusicGenre.affinity(outgoing.genre, incoming.genre)
        if (a != null && b != null && a.confidence >= MIN_CONFIDENCE && b.confidence >= MIN_CONFIDENCE && a.beatsPerBar == b.beatsPerBar) {
            // The incoming track plays this much faster to bring its beats onto the grid of the outgoing one.
            val plain = (b.periodSamples / rateIncoming) / (a.periodSamples / rateOutgoing)
            // A song at twice or half the tempo of the other is mixed beat on beat too, read at half or double time: drum and bass over hip-hop, or 64 into 128.
            // It must be a clear grid on both sides, as a wrong octave is worse than no beat mix at all.
            val factor = when {
                abs(plain - 1.0) <= maxTempo -> 1.0
                // The incoming beats are half as long: it is the faster song, read at half time.
                a.confidence >= OCTAVE_CONFIDENCE && b.confidence >= OCTAVE_CONFIDENCE && abs(plain * 2 - 1.0) <= maxTempo -> 2.0
                // The incoming beats are twice as long: the slower song, read at double time.
                a.confidence >= OCTAVE_CONFIDENCE && b.confidence >= OCTAVE_CONFIDENCE && abs(plain / 2 - 1.0) <= maxTempo -> 0.5
                else -> 1.0
            }
            // At half time the incoming beat is two of its own: it plays at the speed that puts two of its beats on one of the outgoing song.
            val speed = plain * factor
            // A mix at half or double time is a little less natural than one at the same tempo.
            val tempoScore = MixJudge.tempo(speed, maxTempo) * (if (factor == 1.0) 1.0 else OCTAVE_SCORE)
            if (abs(speed - 1.0) <= maxTempo && (gap == null || gap <= MAX_ENERGY_GAP) && (swingGap == null || swingGap <= GROOVE_CLASH)) {
                // Two worlds of style layered for a long time sound muddy: a jump between families gets the short blend.
                val long = (gap == null || gap <= LONG_BLEND_GAP) && (swingGap == null || swingGap <= GROOVE_LONG) && factor == 1.0 && (genre == null || genre >= LONG_GENRE)
                return MixDecision(MixKind.BEAT, speed, MixJudge.key(outgoing.camelot, incoming.camelot, up, speed, maxTempo > MAX_TEMPO_CHANGE), a.bpm, b.bpm, eo, ei, energyScore, tempoScore, if (long) 32 else 16, groove, genre, factor, sure, true, keyKnown, gap != null)
            }
        }
        // No match on the beat. A song at a nearer tempo is still a better neighbour than a far one, so the score is not flat.
        var soft = 0.2
        if (a != null && b != null && a.confidence >= MIN_CONFIDENCE && b.confidence >= MIN_CONFIDENCE) {
            val speed = (b.periodSamples / rateIncoming) / (a.periodSamples / rateOutgoing)
            val nearest = minOf(abs(speed - 1.0), abs(speed / 2 - 1.0), abs(speed * 2 - 1.0))
            soft = 0.2 + 0.3 * (1.0 - nearest / 0.25).coerceIn(0.0, 1.0)
        }
        return MixDecision(MixKind.SOFT, 1.0, key, a?.bpm, b?.bpm, eo, ei, energyScore, soft, 16, groove, genre, genreSure = sure, tempoKnown = a != null && b != null, keyKnown = keyKnown, energyKnown = gap != null)
    }
}

/** Places a transition on the grids of the two tracks. */
object MixScheduler {
    const val LEAD_SECONDS = 2.5
    const val TAIL_SECONDS = 1.5
    const val SOFT_SECONDS = 10.0
    const val PHRASE_BEATS = 32
    const val TAIL_BEATS = 16
    /** An incoming drop is only used when its entry has been decoded this many seconds before the mix reads it. */
    const val DROP_MARGIN_SECONDS = 3.0

    /**
     * [posOutgoing] is where the output reads the outgoing ring now, [endOutgoing] is the estimated frame at which the outgoing track ends,
     * and [firstIncoming] is the oldest frame of the incoming ring that can still be read.
     *
     * The swap is placed on a phrase boundary of the outgoing track, 32 beats after the previous one, counted from the first drum hit
     * ([TrackSummary.origin]). The incoming track enters at its own first drum hit [blendBeats] before the swap, so that its first phrase
     * begins with the blend and the swap falls 16 or 32 beats into it. When no phrase origin is known, any downbeat is a boundary.
     *
     * Cue points refine this. When the outgoing track has an OUTRO cue ahead, the blend starts there and not at the first moment that fits.
     * When the incoming track has a DROP cue that it can be entered before, it enters at the drop minus the blend, so that its drop falls on the swap.
     * With [roll] the plan also rolls the outgoing track over the two beats before the swap.
     * Returns null when the transition does not fit before the outgoing track ends.
     */
    fun schedule(
        outgoing: Int, incoming: Int, decision: MixDecision, a: TrackSummary, b: TrackSummary, rateOutgoing: Int, rateIncoming: Int, outRate: Int,
        posOutgoing: Double, endOutgoing: Double, firstIncoming: Double,
        roll: Boolean = false, writtenIncoming: Double = Double.POSITIVE_INFINITY, echo: Boolean = false,
    ): MixPlan? {
        val earliest = posOutgoing + LEAD_SECONDS * rateOutgoing
        // A song that falls silent before its file ends is mixed out before the silence, not into it.
        val soundEnd = a.cues.firstOrNull { it.kind == CueKind.END && it.frame > earliest }?.frame
        val latestEnd = min(endOutgoing, soundEnd ?: endOutgoing) - TAIL_SECONDS * rateOutgoing
        val gridA = a.beat; val gridB = b.beat
        if (decision.kind == MixKind.BEAT && gridA != null && gridB != null) {
            val period = gridA.periodSamples
            val beatOut = period * outRate / rateOutgoing
            // A bar of three beats takes three quarters of the beats of a bar of four: the blocks are counted in bars.
            val perBar = gridA.beatsPerBar
            val tail = TAIL_BEATS * perBar / 4
            val blends = (if (decision.blendBeats >= 32) listOf(32, 16) else listOf(16)).map { it * perBar / 4 }
            val outro = a.cues.firstOrNull { it.kind == CueKind.OUTRO && it.frame >= posOutgoing }
            val dropIn = b.cues.firstOrNull { it.kind == CueKind.DROP }
            // The outro is tried first, and the first moment that fits comes after it.
            for (anchored in if (outro != null) listOf(true, false) else listOf(false)) for (blend in blends) {
                val total = blend + tail
                val lengthOut = (total * beatOut).roundToInt()
                val from = if (anchored) max(earliest, outro!!.frame - period) else earliest
                // The first boundary that leaves room for the blend before it and the tail after it.
                val swapFrame = nextBoundary(gridA, a.origin, from + blend * period)
                val start = swapFrame - blend * period
                val end = start + lengthOut.toDouble() * rateOutgoing / outRate
                if (start < earliest || end > latestEnd) continue
                // The incoming track enters where its drop falls on the swap, when that is a frame that it will have decoded by then.
                var enter = b.origin ?: gridB.nextDownbeat(firstIncoming)
                var dropEntry = false
                if (dropIn != null) {
                    val candidate = dropIn.frame - blend * gridB.periodSamples
                    val decodedByStart = writtenIncoming + (start - posOutgoing) * rateIncoming / rateOutgoing
                    if (candidate >= firstIncoming && candidate + DROP_MARGIN_SECONDS * rateIncoming <= decodedByStart) { enter = candidate; dropEntry = true }
                }
                if (enter < firstIncoming) continue
                val rolled = if (roll && blend >= 16 * perBar / 4) RollPlan(swapFrame, period) else null
                return MixPlan(outgoing, incoming, start, enter, lengthOut, decision.speedIncoming, MixKind.BEAT, blend, tail, blend.toDouble() / total, rolled, dropEntry)
            }
            return null
        }
        val lengthOut = (SOFT_SECONDS * outRate).toInt()
        val span = lengthOut.toDouble() * rateOutgoing / outRate
        // The echo repeats at three quarters of a beat of the outgoing song when its tempo is known, else at three eighths of a second.
        val delay = if (gridA != null) (0.75 * gridA.periodSamples * outRate / rateOutgoing).toInt().coerceIn(outRate / 8, outRate * 3 / 2) else outRate * 3 / 8
        // The incoming song starts where its sound starts, not in the silence before it.
        val sound = b.cues.firstOrNull { it.kind == CueKind.START }?.frame?.takeIf { it > firstIncoming } ?: firstIncoming
        // Even without a beat mix, a DJ changes songs on a phrase: the middle of the blend falls on a phrase boundary of the outgoing song (the first after its
        // outro, or the last that fits), and the incoming song's first downbeat lands right there, so that the change is felt on the one.
        if (gridA != null) {
            val half = span / 2
            val outro = a.cues.firstOrNull { it.kind == CueKind.OUTRO && it.frame >= posOutgoing }
            var boundary: Double? = null
            if (outro != null) nextBoundary(gridA, a.origin, outro.frame).takeIf { it - half >= earliest && it + half <= latestEnd }?.let { boundary = it }
            if (boundary == null) {
                // The last boundary that leaves room for the second half of the blend.
                val period = gridA.periodSamples
                val block = if (a.origin == null) gridA.beatsPerBar * period else PHRASE_BEATS / 4 * gridA.beatsPerBar * period
                var at = nextBoundary(gridA, a.origin, latestEnd - half - block)
                if (at + half > latestEnd) at -= block
                if (at - half >= earliest) boundary = at
            }
            boundary?.let { swapFrame ->
                val start = swapFrame - half
                val lead = half * rateIncoming / rateOutgoing
                // The incoming song is started so that its first phrase meets the boundary; when its intro is too short for that, the first downbeat that
                // leaves room does. Without a grid it starts with its sound.
                val downbeat = b.origin?.takeIf { it - lead >= sound } ?: gridB?.nextDownbeat(sound + lead)
                val enter = if (downbeat != null) downbeat - lead else sound
                return MixPlan(outgoing, incoming, start, enter, lengthOut, 1.0, MixKind.SOFT, 8, 8, 0.5, echo = if (echo) EchoPlan(delay) else null)
            }
        }
        val start = latestEnd - span
        if (start < earliest) return null
        return MixPlan(outgoing, incoming, start, sound, lengthOut, 1.0, MixKind.SOFT, 8, 8, 0.5, echo = if (echo) EchoPlan(delay) else null)
    }

    /** The first phrase boundary (or downbeat, without a known origin) at or after [sample]. */
    fun nextBoundary(grid: BeatAnalysis, origin: Double?, sample: Double): Double {
        if (origin == null) return grid.nextDownbeat(sample)
        val period = grid.periodSamples
        val block = PHRASE_BEATS / 4 * grid.beatsPerBar * period
        val k = ceil((sample - origin) / block - 1e-9)
        return origin + k * block
    }
}
