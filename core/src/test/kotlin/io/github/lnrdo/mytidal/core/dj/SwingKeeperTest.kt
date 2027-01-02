package io.github.lnrdo.mytidal.core.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwingKeeperTest {
    private fun of(vararg readings: Double) = SwingKeeper().also { k -> readings.forEach(k::add) }.value

    @Test fun aGrooveMustHoldToBeKnown() {
        assertNull("two are not enough", of(.5, .5))
        assertEquals(.5, of(.5, .51, .49)!!, .011)
        assertEquals("one reading of a voice does not count", .5, of(.5, .68, .51, .49, .5)!!, .011)
        assertNull("readings that jump about say nothing", of(.5, .65, .57, .69, .48))
        assertEquals("a real shuffle", .65, of(.65, .66, .64, .65)!!, .011)
    }
}
