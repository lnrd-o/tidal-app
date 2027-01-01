package io.github.lnrdo.mytidal.core.dj

import kotlin.math.ceil

/** A place in a song that the listener keeps, in one of eight slots from A to H. [mark] is the colour and the shape that it is shown with. */
data class HotCue(val slot: Int, val atMs: Long, val name: String = "", val mark: Int = slot) {
    val letter: Char get() = 'A' + slot
}

/** What is left until the next part of a song: whole bars, and the beats over them. */
data class Countdown(val kind: CueKind, val bars: Int, val beats: Int)

object HotCues {
    const val SLOTS = 8

    /**
     * What D'JAI proposes for the first four slots: A the intro, B sixteen bars before the drop, C where the voice comes in, D the outro. Only for the slots
     * that the listener [own]s nothing in, and never at a place that one of theirs is at.
     */
    fun suggest(own: List<HotCue>, cues: List<Cue>, voiceMs: Long?, bpm: Double?, beatsPerBar: Int = 4): List<HotCue> {
        fun at(kind: CueKind) = cues.firstOrNull { it.kind == kind }?.atMs
        val drop = at(CueKind.DROP)
        val places = listOf(at(CueKind.INTRO) ?: at(CueKind.START), if (drop != null && bpm != null) (drop - (16 * beatsPerBar * 60_000.0 / bpm).toLong()).coerceAtLeast(0L) else null,
            voiceMs, cues.lastOrNull { it.kind == CueKind.OUTRO }?.atMs)
        return places.mapIndexedNotNull { slot, ms -> ms?.takeIf { own.none { o -> o.slot == slot || kotlin.math.abs(o.atMs - ms) < 500 } }?.let { HotCue(slot, it) } }
    }

    /** The listener's cue that a mix enters a song at: the first one in its first 45 percent. */
    fun entry(own: List<HotCue>, durationMs: Long): HotCue? = own.filter { durationMs <= 0 || it.atMs < durationMs * 45 / 100 }.minByOrNull { it.atMs }

    /** The listener's cue that a mix leaves a song from: the first one in its last 45 percent that is still ahead of [nowMs]. */
    fun exit(own: List<HotCue>, durationMs: Long, nowMs: Long): HotCue? = own.filter { durationMs > 0 && it.atMs > durationMs * 55 / 100 && it.atMs > nowMs }.minByOrNull { it.atMs }

    /** How long it is from [nowMs] to the next part of the song, by its tempo, or null when nothing comes or the tempo is not known. */
    fun countdown(cues: List<Cue>, nowMs: Long, bpm: Double?, beatsPerBar: Int = 4): Countdown? {
        if (bpm == null || bpm <= 0) return null
        val next = cues.filter { it.kind != CueKind.START && it.kind != CueKind.END && it.atMs > nowMs }.minByOrNull { it.atMs } ?: return null
        val beats = ceil((next.atMs - nowMs) * bpm / 60_000.0 - 1e-6).toInt()
        return Countdown(next.kind, beats / beatsPerBar, beats % beatsPerBar)
    }
}
