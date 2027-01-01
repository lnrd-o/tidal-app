package io.github.lnrdo.mytidal

import io.github.lnrdo.mytidal.stems.StemBattery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StemBatteryTest {
    @Test fun waitsAtOrBelowTheLimitOnlyWithoutACable() {
        assertTrue(StemBattery.mustWait(30, 100, plugged = 0, minPercent = 30))
        assertTrue(StemBattery.mustWait(5, 100, plugged = 0, minPercent = 30))
        assertFalse(StemBattery.mustWait(31, 100, plugged = 0, minPercent = 30))
        for (source in listOf(1, 2, 4, 8)) assertFalse(StemBattery.mustWait(5, 100, plugged = source, minPercent = 30))
    }

    @Test fun neverWaitsWhenTurnedOffOrWhenTheChargeIsUnknown() {
        assertFalse(StemBattery.mustWait(1, 100, plugged = 0, minPercent = 0))
        assertFalse(StemBattery.mustWait(-1, 100, plugged = 0, minPercent = 30))
        assertFalse(StemBattery.mustWait(5, -1, plugged = 0, minPercent = 30))
    }

    @Test fun readsTheScaleOfTheDevice() {
        assertTrue(StemBattery.mustWait(60, 200, plugged = 0, minPercent = 30))
        assertFalse(StemBattery.mustWait(80, 200, plugged = 0, minPercent = 30))
    }
}
