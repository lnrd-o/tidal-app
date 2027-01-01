package io.github.lnrdo.mytidal.core

import io.github.lnrdo.mytidal.core.VisualShow.Need
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualShowTest {
    private val dt = 1f / 60

    @Test fun theHistoryKeepsTheNewestFirst() {
        val show = VisualShow(4)
        for (i in 1..400) show.step(FloatArray(4) { i.toFloat() }, 0f, dt, Need.HISTORY)
        assertEquals(400f, show.row(0)[0], 0f)
        for (age in 1 until VisualShow.ROWS) assertTrue(show.row(age)[0] < show.row(age - 1)[0])
        assertTrue(show.glide in 0f..1f)
    }

    @Test fun aKickIsABeatAndASteadyBassIsNot() {
        val show = VisualShow(8); val flat = FloatArray(8) { .5f }
        repeat(600) { show.step(flat, .5f, dt, Need.NOTHING) }
        val steady = show.beats
        assertTrue(steady <= 1)
        // Two kicks a second for ten seconds.
        for (i in 0 until 600) show.step(flat, if (i % 30 < 5) .9f else .2f, dt, Need.NOTHING)
        assertTrue("${show.beats - steady} beats", show.beats - steady in 18..21)
    }

    @Test fun sparksFlyAndDieAndNeedlesComeToRest() {
        val show = VisualShow(8)
        for (i in 0 until 300) show.step(FloatArray(8) { .7f }, if (i % 30 < 4) 1f else .1f, dt, Need.SPARKS)
        assertTrue(show.sparkLife.any { it > 0f })
        repeat(300) { show.step(FloatArray(8), 0f, dt, Need.SPARKS) }
        assertTrue(show.sparkLife.all { it == 0f }); assertTrue(show.sparkX.all { it.isFinite() } && show.sparkY.all { it.isFinite() })
        // At any rate of drawing, also the slowest, a needle settles near its level and does not shake.
        for (rate in listOf(10, 30, 60, 144)) {
            val needles = VisualShow(8)
            repeat(rate * 4) { needles.step(FloatArray(8) { .5f }, 0f, 1f / rate, Need.NEEDLES) }
            assertEquals("at $rate", .575f, needles.lowNeedle, .03f)
        }
    }

    @Test fun theRingsNeverLeaveTheTunnel() {
        val show = VisualShow(8)
        repeat(2_000) { show.step(FloatArray(8), (it % 10) / 10f, .1f, Need.TUNNEL); assertTrue(show.rings.all { r -> r >= 0f && r < 1f }) }
    }
}
