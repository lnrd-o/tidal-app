package io.github.lnrdo.mytidal.core.dj

import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** The audio thread may not ask for memory while it plays: the collector would stop it. Only the preparation of a mix, before it starts, is left out. */
class AudioThreadTest {
    private val rate = 48_000
    private val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    private val me = Thread.currentThread().threadId()

    /**
     * The bytes that [pass] asks for. The virtual machine itself takes a few hundred bytes now and then, once, when it links or compiles something; what the code asks for is
     * there in every pass. So the pass is made again when it was not clean, and one of four must be. The tests run without escape analysis (see the build file), or the
     * compiler of this machine could hide objects that the phone would make.
     */
    private inline fun clean(part: String, blocks: Int, pass: () -> Unit) {
        val seen = ArrayList<Long>()
        for (turn in 0 until 4) {
            val before = bean.getThreadAllocatedBytes(me)
            pass()
            val bytes = bean.getThreadAllocatedBytes(me) - before
            if (bytes == 0L) return
            seen.add(bytes)
        }
        fail("$part: bytes in each block, pass by pass: ${seen.map { it.toDouble() / blocks }}")
    }

    @Test fun theMeterSeesASmallObject() {
        var kept: Any? = null
        val failed = runCatching { clean("one object for each block", 1_000) { for (i in 0 until 1_000) kept = DoubleArray(1) } }.exceptionOrNull()
        assertEquals(true, failed is AssertionError && kept != null)
    }

    private fun ring(seconds: Int, hz: Double): PcmRing { val n = seconds * rate; return PcmRing(n + 2 * PcmRing.MARGIN, rate).also { r -> r.write(FloatArray(n * 2) { (.3 * sin(2 * PI * hz * (it / 2) / rate)).toFloat() }, n) } }

    private val a = ring(100, 110.0); private val b = ring(100, 164.0)

    private fun steps(r: Recipe): List<MixStep> = when (r) {
        Recipe.FILTER_OUT -> MixScript.standard(32, 16, false) + MixStep(MixMove.HIGHPASS, false, 0.0, 48.0)
        Recipe.LOWPASS_IN -> MixScript.standard(32, 16, false) + MixStep(MixMove.LOWPASS, true, 0.0, 32.0)
        Recipe.LOOP_INTRO -> MixScript.standard(32, 16) + MixStep(MixMove.LOOP, true, 0.0, 32.0, 4.0)
        Recipe.TENSION -> MixScript.standard(32, 16) + listOf(MixStep(MixMove.LOOP, false, 0.0, 16.0, 4.0), MixStep(MixMove.LOOP, false, 16.0, 24.0, 2.0, 0.0), MixStep(MixMove.LOOP, false, 24.0, 32.0, 1.0, 0.0))
        Recipe.LOOP_OUTRO -> MixScript.standard(32, 16) + MixStep(MixMove.LOOP, false, 16.0, 48.0, 8.0)
        Recipe.ECHO_OUT -> MixScript.standard(32, 16) + MixStep(MixMove.ECHO, false, 8.0, 20.0)
        Recipe.STEMS -> MixScript.standard(32, 16) + MixStep(MixMove.STEM, false, 8.0, 16.0, stem = 0)
        else -> MixScript.standard(32, 16)
    }

    private fun started(recipe: Recipe, speed: Double, lock: Boolean, roll: Boolean = false): Pair<DjMixer, FloatArray> {
        val mixer = DjMixer(rate); val out = FloatArray(960)
        mixer.setSource(0, { a }); mixer.setSource(1, { b }); mixer.setPrimary(0); mixer.setElZar(true, .4f, .4f, .2f)
        mixer.setPlan(MixPlan(0, 1, 4_800.0, 4_800.0, 24 * rate, speed, if (recipe == Recipe.BLEND) MixKind.SOFT else MixKind.BEAT, 32, 16, 2 / 3.0, if (roll) RollPlan(4_800.0 + 16 * rate, rate / 2.0) else null,
            echo = if (recipe == Recipe.ECHO_OUT) EchoPlan(18_000) else null, recipe = recipe, steps = steps(recipe), keyLock = lock))
        // Up to just after the start: the commands and the script are made there.
        repeat(12) { mixer.render(out, 480) }
        return mixer to out
    }

    /** A mix that has begun, for each pass a new one: making it is the preparation, and is not counted. */
    private fun whole(part: String, recipe: Recipe, lock: Boolean, roll: Boolean = false, blocks: Int = 5_100, at: At = NOTHING) {
        val seen = ArrayList<Double>()
        for (turn in 0 until 4) {
            val (mixer, out) = started(recipe, 1.05, lock, roll)
            val before = bean.getThreadAllocatedBytes(me)
            for (i in 0 until blocks) { at.at(mixer, i); mixer.render(out, 480) }
            val bytes = bean.getThreadAllocatedBytes(me) - before
            assertEquals(1, mixer.primary)
            if (bytes == 0L) { assertEquals("the ramp ended", 1.0, mixer.speed(1), 0.0); return }
            seen.add(bytes.toDouble() / blocks)
        }
        fail("$part: bytes in each block, pass by pass: $seen")
    }

    @Test fun everyWayOfMixingFromItsStartToTheEndOfTheRamp() {
        for (recipe in Recipe.entries) for (lock in listOf(true, false)) whole("$recipe, pitch kept $lock", recipe, lock)
    }

    @Test fun theRoll() = whole("the roll", Recipe.BASS_SWAP, true, roll = true)

    @Test fun aPhoneThatCannotKeepUpInTheMiddleOfAMix() = whole("the change to a record", Recipe.BASS_SWAP, true, at = At { m, i -> if (i == 900) m.keyLock = false })

    @Test fun theKeyLockAlone() {
        val lock = KeyLock(); val out = FloatArray(128); lock.start(4_800.0); var pos = 4_800.0
        clean("KeyLock", 15_000) { for (i in 0 until 15_000) { lock.fetch(a, pos, 1.06, 1.0, 64, out, 0.0, 0.0, 0.0); pos += 64 * 1.06 } }
        assertEquals(true, lock.joins > 100)
    }

    @Test fun theScriptAlone() {
        val gains = DoubleArray(6)
        for (recipe in Recipe.entries) {
            val script = MixScript(48.0, 2 / 3.0, steps(recipe)); var sum = 0.0
            clean("MixScript of $recipe", 2_000) { for (i in 0 until 2_000) { val u = i / 2_000.0; script.gains(u, gains); sum += script.highpassHz(u) + script.lowpassHz(u) + gains[0]; if (script.loop(true, u * 48) != null || script.loop(false, u * 48) != null) sum++ } }
            assertEquals(true, sum > 0)
        }
    }

    /** What happens to the mixer before a block. A plain function type would make a number object of each block. */
    private fun interface At { fun at(mixer: DjMixer, block: Int) }
    private companion object { val NOTHING = At { _, _ -> } }
}
