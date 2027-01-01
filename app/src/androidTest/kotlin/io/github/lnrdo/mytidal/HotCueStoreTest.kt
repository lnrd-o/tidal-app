package io.github.lnrdo.mytidal

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lnrdo.mytidal.core.dj.HotCue
import io.github.lnrdo.mytidal.data.LibraryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HotCueStoreTest {
    @Test fun theCuesOfTheListenerOutliveAnAnalysis() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "hot-cues-test.db"; context.deleteDatabase(name)
        val store = LibraryStore(context, name)
        try {
            store.saveHotCue("1", HotCue(1, 32_000, "Drop", 4)); store.saveHotCue("1", HotCue(0, 500))
            store.saveCues("1", listOf("DROP" to 64_000L)); store.saveCues("1", emptyList()); store.clearCues()
            assertEquals(listOf(HotCue(0, 500), HotCue(1, 32_000, "Drop", 4)), store.hotCues("1"))
            // A backup fills only the empty slots.
            store.saveHotCue("1", HotCue(1, 99_000), replace = false); store.saveHotCue("1", HotCue(2, 70_000), replace = false)
            assertEquals(listOf(500L, 32_000L, 70_000L), store.allHotCues().getValue("1").map { it.atMs })
            store.deleteHotCue("1", 0)
            assertTrue(store.hotCues("1").none { it.slot == 0 })
        } finally { store.close(); context.deleteDatabase(name) }
    }
}
