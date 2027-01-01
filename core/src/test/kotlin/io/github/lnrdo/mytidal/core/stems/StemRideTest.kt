package io.github.lnrdo.mytidal.core.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StemRideTest {
    @Test fun theVoiceLeavesAndTheRestStays() {
        val ride = StemRide("a", listOf(StemRamp(0, 10_000.0, 12_000.0, false)))
        assertEquals(1f, ride.level(0, 9_000.0), 0f); assertEquals(.5f, ride.level(0, 11_000.0), .001f); assertEquals(0f, ride.level(0, 20_000.0), 0f); assertEquals(1f, ride.level(1, 20_000.0), 0f)
        assertFalse(ride.active(5_000.0)); assertTrue(ride.active(8_000.0)); assertTrue(ride.active(60_000.0))
    }

    @Test fun theSongThatComesInIsWholeWhenTheRideIsOver() {
        val ride = StemRide("b", listOf(StemRamp(0, 10_000.0, 11_000.0, true), StemRamp(2, 10_500.0, 11_500.0, true)))
        assertEquals(0f, ride.level(0, 3_000.0), 0f); assertTrue(ride.active(3_000.0))
        for (stem in 0..3) assertEquals(1f, ride.level(stem, 11_600.0), 0f)
        assertFalse(ride.active(12_000.0))
    }
}
