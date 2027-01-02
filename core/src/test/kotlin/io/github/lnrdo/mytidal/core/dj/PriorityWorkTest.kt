package io.github.lnrdo.mytidal.core.dj

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PriorityWorkTest {
    private val work = PriorityWork<String> { it }

    @Test fun theMostUrgentGoesFirst() = runTest {
        work.add("far", Urgency.AHEAD); work.add("farther", Urgency.AHEAD); work.add("now", Urgency.CURRENT); work.add("next", Urgency.NEXT); work.add("mine", Urgency.MANUAL)
        assertEquals(listOf("mine", "next", "now", "far", "farther"), List(5) { work.take().also(work::done).item })
    }

    @Test fun aSongThatTheListenerAddsTakesThePlaceAtOnceAndNothingIsLost() = runTest {
        work.add("a", Urgency.AHEAD); work.add("b", Urgency.AHEAD)
        val a = work.take(); assertFalse(work.shouldYield(a))
        work.add("mine", Urgency.MANUAL); assertTrue(work.shouldYield(a))
        work.putBack(a)
        assertEquals(listOf("mine", "a", "b"), List(3) { work.take().also(work::done).item }); assertEquals(0, work.size)
    }

    @Test fun onlyTheLeastUrgentOfSeveralMakesRoom() = runTest {
        work.workers = 2
        work.add("next", Urgency.NEXT); work.add("far", Urgency.AHEAD)
        val next = work.take(); val far = work.take()
        work.add("mine", Urgency.MANUAL)
        assertTrue(work.shouldYield(far)); assertFalse(work.shouldYield(next))
    }

    @Test fun whileOneIsFreeNobodyStops() = runTest {
        work.workers = 2; work.add("far", Urgency.AHEAD); val far = work.take()
        work.add("mine", Urgency.MANUAL); assertFalse(work.shouldYield(far))
    }

    @Test fun aSongAskedForAgainIsDoneOnceAndSooner() = runTest {
        work.add("a", Urgency.AHEAD); work.add("b", Urgency.AHEAD); work.add("b", Urgency.MANUAL)
        val b = work.take(); assertEquals("b", b.item); work.add("b", Urgency.MANUAL); work.add("c", Urgency.MANUAL); assertFalse(work.shouldYield(b)); work.done(b)
        assertEquals("c", work.take().item); assertEquals(1, work.size)
        work.dropAhead(emptySet()); assertEquals(0, work.size)
    }

    @Test fun whoWaitsIsWokenUp() = runTest {
        val first = async { work.take().item }
        yield(); work.add("a", Urgency.AHEAD); assertEquals("a", first.await())
    }
}
