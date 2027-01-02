package io.github.lnrdo.mytidal.playback.dj

/**
 * Where the song that is heard is. The players decode ahead of the mixer, and the mixer may play a song faster, slower, in a loop or with its pitch kept: so neither the
 * position of a player nor the time that has passed says what is heard. Everything that shows or uses the place in the song (the clock, the words, the cues, the
 * countdown, the dots and the mixes) asks here, and nothing counts on its own.
 */
object SongClock {
    /** The place in [song] that the deck [slot] plays now, in milliseconds, or null when the mixer does not play it. */
    fun heardMs(slot: Int, song: String?): Double? = if (!DjMix.routing || song == null) null else DjMix.msOf(slot, song, DjMix.mixer.position(slot))

    /** The same for the song of the session, with [player], the position of its player, when the players are heard themselves. */
    fun nowMs(song: String?, player: Long): Long = (heardMs(DjMix.sessionSlot, song)?.toLong() ?: player).coerceAtLeast(0)

    /** How fast the song of the session goes, where 1 is its own tempo. */
    val speed: Double get() = if (DjMix.routing) DjMix.mixer.speed(DjMix.sessionSlot) else 1.0
}
