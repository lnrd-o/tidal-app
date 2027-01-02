package io.github.lnrdo.mytidal.playback.dj

import android.content.Context
import io.github.lnrdo.mytidal.data.LibraryStore
import io.github.lnrdo.mytidal.playback.dj.neural.GenreStore
import io.github.lnrdo.mytidal.playback.dj.neural.RhythmStore
import java.io.File

/**
 * What D'JAI worked out about songs is thrown away once when it was worked out wrong: see [io.github.lnrdo.mytidal.playback.Decoders]. The songs are heard again
 * when they come near. What the listener said stays: the marks of the one, the hot cues, the tempos and the genres.
 */
object KeptReadings {
    private const val PREFERENCES = "djai_readings"
    private const val GENERATION = "generation"
    /** Goes up when the readings of before are not to be trusted. */
    const val CURRENT = 5

    /** Call it before the stores and the engine read their files. Returns whether anything was thrown away. */
    fun refresh(context: Context, library: LibraryStore, profiles: File, wrong: () -> Boolean): Boolean {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val generation = preferences.getInt(GENERATION, 1)
        if (generation >= CURRENT) return false
        val drop = generation < 2 && wrong()
        if (drop) {
            profiles.delete()
            GenreStore.dropHeard(context)
            RhythmStore.init(context); RhythmStore.dropHeard()
            android.util.Log.i("OpenTune", "D'JAI hears the songs again: what it kept came from a decoder that gives noise")
        }
        // Up to the second generation the verses, the choruses and the intros were often in the wrong place: they are read again from the beats and the words.
        library.dropReadings()
        preferences.edit().putInt(GENERATION, CURRENT).apply()
        return drop
    }
}
