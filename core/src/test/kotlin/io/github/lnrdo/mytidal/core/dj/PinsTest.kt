package io.github.lnrdo.mytidal.core.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The songs that the listener puts next keep their order, whatever happens to the queue around them. */
class PinsTest {
    @Test fun severalSongsPlayInTheOrderInWhichTheyWerePut() {
        var pins = emptyList<String>(); var ahead = listOf("a", "b", "c")
        for (id in listOf("x", "y", "c")) { val at = Pins.place(pins, ahead, id); pins = Pins.add(pins, id); ahead = (ahead - id).toMutableList().also { it.add(at, id) } }
        assertEquals(listOf("x", "y", "c", "a", "b"), ahead); assertEquals(listOf("x", "y", "c"), pins); assertNull(Pins.misplaced(pins, ahead))
    }

    @Test fun aShuffledQueueGetsThemBackInOrder() {
        val pins = listOf("x", "y"); var ahead = listOf("b", "y", "a", "x")
        // One is put right at a time: the first now, and the next once the first has played.
        assertEquals("x", Pins.misplaced(pins, ahead)); ahead = listOf("x") + (ahead - "x"); assertNull(Pins.misplaced(pins, ahead))
        val left = Pins.without(pins, "x"); assertEquals("y", Pins.misplaced(left, ahead - "x"))
    }

    @Test fun whatLeftTheQueueIsNotWaitedFor() {
        assertEquals(listOf("y"), Pins.within(listOf("x", "y"), setOf("a", "y"))); assertNull(Pins.misplaced(listOf("x"), listOf("a", "b"))); assertNull(Pins.misplaced(listOf("x"), emptyList()))
        assertEquals(listOf("x"), Pins.without(listOf("x"), null)); assertEquals(emptyList<String>(), Pins.without(listOf("x"), "x"))
    }

    @Test fun aSongThatIsDraggedToTheFrontIsTheFirst() {
        assertEquals(listOf("y", "x"), Pins.first(listOf("x", "y"), "y")); assertEquals(listOf("z", "x"), Pins.first(listOf("x"), "z"))
        assertEquals("one that is put again goes to the end", listOf("y", "x"), Pins.add(listOf("x", "y"), "x"))
    }
}
