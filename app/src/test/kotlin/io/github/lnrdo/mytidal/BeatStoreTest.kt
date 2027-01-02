package io.github.lnrdo.mytidal

import androidx.test.core.app.ApplicationProvider
import io.github.lnrdo.mytidal.core.dj.BeatLibrary
import io.github.lnrdo.mytidal.core.dj.BeatMark
import io.github.lnrdo.mytidal.core.dj.HotCue
import io.github.lnrdo.mytidal.core.dj.SongBeats
import io.github.lnrdo.mytidal.data.BeatMarkBackup
import io.github.lnrdo.mytidal.data.LibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The beats and the marks in the real database. */
@RunWith(RobolectricTestRunner::class)
class BeatStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun beats(shift: Int = 0, n: Int = 400) = SongBeats.of(DoubleArray(n) { 300 + it * 500.0 }, IntArray(n) { Math.floorMod(it - shift, 4) }, DoubleArray(n) { .6 }, 4, shift)

    @Test fun aDatabaseOfVersionTenKeepsWhatItHasAndGetsTheTables() {
        LibraryStore(context, "old.db").use { old ->
            old.saveHotCue("7", HotCue(1, 42_000, "drop"))
            old.writableDatabase.run { execSQL("DROP TABLE song_beats"); execSQL("DROP TABLE beat_marks"); version = 10 }
        }
        LibraryStore(context, "old.db").use { store ->
            assertEquals(listOf(HotCue(1, 42_000, "drop")), store.hotCues("7")); assertEquals(11, store.readableDatabase.version)
            store.saveBeats("7", beats(), 1); store.setMarks("7", listOf(BeatMark(20_300, 5)))
            assertEquals(400, store.beats("7")!!.size); assertEquals(listOf(BeatMark(20_300, 5)), store.marks("7"))
            store.readableDatabase.rawQuery("SELECT source, locked FROM beat_marks", null).use { it.moveToFirst(); assertEquals("MANUAL", it.getString(0)); assertEquals(1, it.getInt(1)) }
        }
    }

    @Test fun theMarksGoThroughABackupAndAreAppliedAgain() = runBlocking {
        val json = LibraryStore(context, "a.db").use { store ->
            val library = BeatLibrary(store, Dispatchers.IO)
            library.record("7", beats(shift = 1), library.begin()); library.mark("7", 20_300.0); library.mark("local:x", 5_000.0)
            JSONObject(BeatMarkBackup.encode(store.allMarks()).toString())
        }
        assertEquals("files of the device are not restored elsewhere", setOf("7"), json.keys().asSequence().toSet())
        LibraryStore(context, "b.db").use { store ->
            val library = BeatLibrary(store, Dispatchers.IO)
            library.record("7", beats(shift = 1), library.begin())
            for ((id, marks) in BeatMarkBackup.decode(json)) library.restoreMarks(id, marks)
            assertEquals("the one is moved at once", 0, library.peek("7")!!.inBar(40)); assertTrue(library.peek("7")!!.corrected)
            assertEquals("and again when the beats are found again", 0, library.record("7", beats(shift = 3), library.begin())!!.inBar(40))
            // A later mark that is here already is not replaced by an older backup.
            store.setMarks("7", listOf(BeatMark(20_800, Long.MAX_VALUE)))
            for ((id, marks) in BeatMarkBackup.decode(json)) library.restoreMarks(id, marks)
            assertEquals(listOf(BeatMark(20_800, Long.MAX_VALUE)), store.marks("7"))
        }
        assertTrue(BeatMarkBackup.decode(null).isEmpty())
    }

    @Test fun aLargeLibraryIsCleanedAndNoMarkIsLost() {
        LibraryStore(context, "big.db").use { store ->
            val small = beats(n = 64)
            store.writableDatabase.beginTransaction()
            for (k in 0 until 3_000) { store.saveBeats("s$k", small, k.toLong()); if (k % 10 == 0) store.setMarks("s$k", listOf(BeatMark(2_300, 1))) }
            store.writableDatabase.setTransactionSuccessful(); store.writableDatabase.endTransaction()
            assertEquals(1_999, store.pruneBeats(1_000, Long.MAX_VALUE, setOf("s0")))
            assertNotNull(store.beats("s0")); assertNotNull(store.beats("s2999")); assertNull(store.beats("s1500"))
            val bytes = small.encode().size
            store.pruneBeats(Int.MAX_VALUE, 100L * bytes, emptySet())
            assertNotNull(store.beats("s2999")); assertNull(store.beats("s2800"))
            assertEquals(300, store.allMarks().size)
        }
    }
}
