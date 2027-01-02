package io.github.lnrdo.mytidal.core.dj

/** How much is going on in a phase of a song: the loud parts that people sing along to or dance to, the parts that build, and the soft ones. */
enum class PhaseLevel { ENERGETIC, RISING, SOFT }

/** One phase of a song, from [startMs] to [endMs], named by the cue that opens it. */
class Phase(val kind: CueKind, val startMs: Long, val endMs: Long) {
    val level: PhaseLevel get() = SongPhases.levelOf(kind)
    val durationMs: Long get() = endMs - startMs
}

/** Turns the cue points of a song into consecutive phases that cover it, for drawing and for saying what part is playing. */
object SongPhases {
    /** The chorus, the drop and the peak are the energetic parts; a build rises; the rest are soft: verses, bridges, breaks, the intro and the outro. */
    fun levelOf(kind: CueKind): PhaseLevel = when (kind) {
        CueKind.CHORUS, CueKind.DROP, CueKind.PEAK -> PhaseLevel.ENERGETIC
        CueKind.BUILD -> PhaseLevel.RISING
        else -> PhaseLevel.SOFT
    }

    /** When two cues open a phase at the same moment, the one that says most wins: a drop that is also a chorus is shown as the drop. */
    private val PRIORITY = listOf(CueKind.DROP, CueKind.CHORUS, CueKind.BRIDGE, CueKind.VERSE, CueKind.BREAK, CueKind.BUILD, CueKind.OUTRO, CueKind.INTRO)

    /**
     * The phases of a song of [durationMs] from its [cues]. The first phase starts at 0 (a song with no cue at its start begins with a soft intro), and each
     * phase lasts until the next one opens. The peak is a moment inside a chorus or a drop, and opens none. Cues that mark the edges of the sound ([CueKind.START], [CueKind.END]) are not phases. A song with no cue that
     * opens a phase has none.
     */
    fun build(cues: List<Cue>, durationMs: Long): List<Phase> {
        if (durationMs <= 0) return emptyList()
        val opening = cues.filter { it.kind != CueKind.START && it.kind != CueKind.END && it.kind != CueKind.PEAK && it.atMs in 0 until durationMs }
        if (opening.isEmpty()) return emptyList()
        // One phase for each moment, named by the cue of highest priority there. Cues within a second of each other are the same moment.
        val moments = ArrayList<Pair<Long, CueKind>>()
        for (cue in opening.sortedBy { it.atMs }) {
            val last = moments.lastOrNull()
            if (last != null && cue.atMs - last.first < 1_000L) {
                if (PRIORITY.indexOf(cue.kind) < PRIORITY.indexOf(last.second)) moments[moments.size - 1] = last.first to cue.kind
            } else moments.add(cue.atMs to cue.kind)
        }
        val out = ArrayList<Phase>()
        // What begins within the first second begins with the song.
        if (moments.first().first < 1_000L) moments[0] = 0L to moments[0].second else out.add(Phase(CueKind.INTRO, 0L, moments.first().first))
        for ((i, m) in moments.withIndex()) {
            val end = moments.getOrNull(i + 1)?.first ?: durationMs
            // A part that goes on is one part: a chorus that is sung twice in a row is not followed by a chorus.
            val last = out.lastOrNull()
            if (last != null && last.kind == m.second) out[out.size - 1] = Phase(last.kind, last.startMs, end) else out.add(Phase(m.second, m.first, end))
        }
        return out
    }

    /** The part that comes after [nowMs]: its kind and when it opens, or null. */
    fun next(cues: List<Cue>, nowMs: Long): Cue? = build(cues, (cues.maxOfOrNull { it.atMs } ?: 0L) + 1).firstOrNull { it.startMs > nowMs }?.let { Cue(it.kind, it.startMs) }

    /** The phase that holds [positionMs], or null. */
    fun at(phases: List<Phase>, positionMs: Long): Phase? = phases.lastOrNull { positionMs >= it.startMs && positionMs < it.endMs }
}
