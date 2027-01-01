package io.github.lnrdo.mytidal

import io.github.lnrdo.mytidal.ui.AppDesign
import io.github.lnrdo.mytidal.ui.LyricStyle
import io.github.lnrdo.mytidal.ui.SpectrumStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class StylesTest {
    @Test fun everyStyleHasANameAndADescriptionOfItsOwn() {
        fun check(count: Int, ids: List<String>, names: List<Int>, hints: List<Int>) {
            assertEquals(count, ids.toSet().size); assertEquals(count, names.toSet().size); assertEquals(count, hints.toSet().size)
        }
        check(6, AppDesign.entries.map { it.id }, AppDesign.entries.map { it.nameRes }, AppDesign.entries.map { it.hintRes })
        check(12, LyricStyle.entries.map { it.id }, LyricStyle.entries.map { it.nameRes }, LyricStyle.entries.map { it.hintRes })
        check(17, SpectrumStyle.entries.map { it.id }, SpectrumStyle.entries.map { it.nameRes }, SpectrumStyle.entries.map { it.hintRes })
    }

    @Test fun theStylesOfOlderSettingsStand() {
        for (id in listOf("classic", "mist", "typewriter", "karaoke", "words", "glow", "focus")) assertEquals(id, LyricStyle.of(id).id)
        for (id in listOf("blocks", "peakhold", "bars", "wave", "scope", "flower", "dots")) assertEquals(id, SpectrumStyle.of(id).id)
        assertEquals(LyricStyle.Classic, LyricStyle.of("missing")); assertEquals(SpectrumStyle.Blocks, SpectrumStyle.of("missing"))
    }

    @Test fun aTapGoesThroughEverySpectrum() {
        val seen = generateSequence(SpectrumStyle.Blocks) { it.next() }.take(SpectrumStyle.entries.size).toSet()
        assertEquals(SpectrumStyle.entries.toSet(), seen)
    }
}
