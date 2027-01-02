package io.github.lnrdo.mytidal.core.dj

import org.junit.Assert.assertEquals
import org.junit.Test

class BarTrackTest {
    /** Sixteen bars of four, then a bar of one beat. With [extra] that beat was heard once too often and the music goes on in place; without it the song really has it. */
    private fun track(extra: Boolean): BarTrack {
        val times = ArrayList<Double>(); val places = ArrayList<Int>()
        for (i in 0 until 64) { times.add(i * 500.0); places.add(i % 4) }
        times.add(if (extra) 31_750.0 else 32_000.0); places.add(0)
        for (i in 0 until 64) { times.add((if (extra) 32_000.0 else 32_500.0) + i * 500); places.add(i % 4) }
        return BarTrack(SongBeats.of(times.toDoubleArray(), places.toIntArray(), DoubleArray(times.size) { .9 }, 4, 0), mapOf(65 to ""))
    }

    @Test fun aChangeThatMakesUpForAnExtraBeatDoesNotMoveTheOne() {
        assertEquals(0.0, track(true).moved(65, 500.0)!!, .15)
        assertEquals(1.0, track(false).moved(65, 500.0)!!, .15)
    }
}
