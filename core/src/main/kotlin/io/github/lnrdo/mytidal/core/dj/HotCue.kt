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

    /** The cues that D'JAI sets ([AutoCues]), in the slots that the listener [own]s nothing in, and never at a place that one of theirs is at. */
    fun suggest(own: List<HotCue>, song: SongMap): List<HotCue> = AutoCues.of(song).filter { mark -> own.none { it.slot == mark.spot.ordinal || kotlin.math.abs(it.atMs - mark.atMs) < 500 } }.map { HotCue(it.spot.ordinal, it.atMs) }

    /** The listener's cue that a mix enters a song at: the first one in its first 45 percent. */
    fun entry(own: List<HotCue>, durationMs: Long): HotCue? = own.filter { durationMs <= 0 || it.atMs < durationMs * 45 / 100 }.minByOrNull { it.atMs }

    /** The listener's cue that a mix leaves a song from: the first one in its last 45 percent that is still ahead of [nowMs]. */
    fun exit(own: List<HotCue>, durationMs: Long, nowMs: Long): HotCue? = own.filter { durationMs > 0 && it.atMs > durationMs * 55 / 100 && it.atMs > nowMs }.minByOrNull { it.atMs }

    /** How long it is from [nowMs] to the next part of the song, by its tempo, or null when nothing comes or the tempo is not known. */
    fun countdown(cues: List<Cue>, nowMs: Long, bpm: Double?, beatsPerBar: Int = 4): Countdown? {
        if (bpm == null || bpm <= 0) return null
        val next = cues.filter { it.kind != CueKind.START && it.kind != CueKind.END && it.atMs > nowMs }.minByOrNull { it.atMs } ?: return null
        val beats = ceil((next.atMs - nowMs) * bpm / 60_000.0 - 1e-6).toInt()
        return count(next.kind, beats, beatsPerBar)
    }

    /** The same, counted on the real beats of the song, so that it stays right when the song speeds up or slows down. */
    fun countdown(cues: List<Cue>, nowMs: Long, song: SongBeats): Countdown? {
        val next = cues.filter { it.kind != CueKind.START && it.kind != CueKind.END && it.atMs > nowMs }.minByOrNull { it.atMs } ?: return null
        val beats = song.nearest(next.atMs.toDouble()) - song.beatAt(nowMs.toDouble())
        return if (song.size == 0) null else count(next.kind, beats.coerceAtLeast(1), song.perBar)
    }

    /** A bar that has begun still counts, as a person counts them; the last one is told in beats. */
    private fun count(kind: CueKind, beats: Int, perBar: Int): Countdown = if (beats > perBar) Countdown(kind, (beats + perBar - 1) / perBar, 0) else Countdown(kind, 0, beats)
}
