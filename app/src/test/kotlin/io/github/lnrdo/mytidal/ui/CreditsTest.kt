package io.github.lnrdo.mytidal.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CreditsTest {
    private val folder = File("src/main/assets/licenses")
    private val entries = licenceEntries(File(folder, "THIRD_PARTY_NOTICES.txt").readText(), "MyTidal")

    @Test fun everyRowOfTheNoticesIsShown() {
        val rows = File(folder, "THIRD_PARTY_NOTICES.txt").readLines().count { it.startsWith("| ") } - 2
        assertEquals(rows + 1, entries.size)
    }

    @Test fun everyModelHasItsLicenceAndItsUse() {
        for (name in ModelUses.keys) assertTrue(name, entries.any { it.name == name })
        val mit = File(folder, "MIT.txt").readText()
        for (entry in entries.filter { it.page == SettingsPage.Mit }) assertTrue(entry.name, entry.name in mit)
    }

    @Test fun everyStudyHasItsNote() {
        val notes = File("../docs/papers").listFiles { f -> f.extension == "md" }!!.map { it.readText() }
        for (study in Studies) { assertTrue(study.title, study.url.startsWith("https://")); assertTrue(study.title, notes.any { study.title in it && study.url in it }) }
    }
}
