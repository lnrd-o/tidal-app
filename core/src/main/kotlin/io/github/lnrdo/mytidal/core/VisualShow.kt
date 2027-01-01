package io.github.lnrdo.mytidal.core

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * What the pictures of the spectrum remember between one drawing and the next: the spectrums heard a moment ago, sparks, the rings of a tunnel and the
 * needles of two meters. Every list has a fixed size and is used again, so a picture that runs for hours takes no more memory than at its start.
 */
class VisualShow(val columns: Int) {
    /** What a picture needs. Only that is kept up to date. */
    enum class Need { NOTHING, HISTORY, SPARKS, TUNNEL, NEEDLES }

    private val rows = Array(ROWS) { FloatArray(columns) }
    private var head = 0
    private var wait = 0f

    /** How far the newest spectrum is on its way to the next row, from 0 to 1: the picture glides with it instead of jumping a row at a time. */
    val glide get() = (wait / ROW_SECONDS).coerceIn(0f, 1f)

    val sparkX = FloatArray(SPARKS); val sparkY = FloatArray(SPARKS); val sparkLife = FloatArray(SPARKS); val sparkSize = FloatArray(SPARKS)
    private val speedX = FloatArray(SPARKS); private val speedY = FloatArray(SPARKS)
    private var nextSpark = 0
    private var seed = 7L

    /** How near each ring is: 0 far away, 1 at the eye. */
    val rings = FloatArray(RINGS) { it / RINGS.toFloat() }

    var lowNeedle = 0f
        private set
    var highNeedle = 0f
        private set
    private var lowSpeed = 0f
    private var highSpeed = 0f

    /** How many beats were heard, and how long ago the last one was, in seconds. */
    var beats = 0
        private set
    var sinceBeat = 10f
        private set
    private var average = -1f

    private fun random(): Float { seed = seed * 6364136223846793005L + 1442695040888963407L; return ((seed ushr 40) and 0xFFFFFF) / 16_777_216f }

    /** The spectrum heard [age] rows ago; 0 is the newest. */
    fun row(age: Int): FloatArray = rows[Math.floorMod(head - age, ROWS)]

    fun step(shown: FloatArray, bass: Float, dt: Float, need: Need) {
        // A beat: the bass jumps well over what it has been of late.
        sinceBeat += dt
        if (average < 0f) average = bass
        val jump = bass > average * 1.22f + .04f && sinceBeat > .2f
        average += (bass - average) * min(1f, dt * 3.5f)
        if (jump) { beats++; sinceBeat = 0f }
        when (need) {
            Need.NOTHING -> Unit
            Need.HISTORY -> {
                wait += dt
                if (wait >= ROW_SECONDS) { wait = (wait - ROW_SECONDS).coerceAtMost(ROW_SECONDS); head = (head + 1) % ROWS }
                System.arraycopy(shown, 0, rows[head], 0, columns)
            }
            Need.SPARKS -> sparks(shown, bass, dt, jump)
            Need.TUNNEL -> for (i in rings.indices) { rings[i] += dt * (.10f + .55f * bass); if (rings[i] >= 1f) rings[i] -= 1f }
            Need.NEEDLES -> {
                val half = columns / 2
                var low = 0f; var high = 0f
                for (i in 0 until columns) if (i < half) low += shown[i] else high += shown[i]
                low = (low / max(1, half) * 1.15f).coerceAtMost(1f); high = (high / max(1, columns - half) * 1.5f).coerceAtMost(1f)
                // In short steps, so that the needles move alike at any rate of drawing.
                val steps = max(1, kotlin.math.ceil(dt * 120f).toInt()); val part = dt / steps
                repeat(steps) {
                    lowSpeed = swing(lowNeedle, lowSpeed, low, part); lowNeedle = (lowNeedle + lowSpeed * part).coerceIn(0f, 1f)
                    highSpeed = swing(highNeedle, highSpeed, high, part); highNeedle = (highNeedle + highSpeed * part).coerceIn(0f, 1f)
                }
            }
        }
    }

    /** A needle has weight: it is pulled to where it should be and swings a little past it. */
    private fun swing(at: Float, speed: Float, to: Float, dt: Float): Float = (speed + (to - at) * 130f * dt) * max(0f, 1f - 15f * dt)

    private fun sparks(shown: FloatArray, bass: Float, dt: Float, beat: Boolean) {
        for (i in 0 until SPARKS) if (sparkLife[i] > 0f) {
            sparkLife[i] = max(0f, sparkLife[i] - dt * .75f)
            speedY[i] += .55f * dt; speedX[i] *= 1f - .6f * dt
            sparkX[i] += speedX[i] * dt; sparkY[i] += speedY[i] * dt
        }
        val loud = shown.max()
        var count = if (beat) 26 else if (loud > .3f && random() < dt * 40f * loud) 1 else 0
        while (count-- > 0) {
            val i = nextSpark; nextSpark = (nextSpark + 1) % SPARKS
            val angle = (-.5f + (random() - .5f) * if (beat) 1.5f else .6f) * Math.PI.toFloat()
            val push = (.35f + random() * .75f) * (.45f + bass)
            sparkX[i] = .5f + (random() - .5f) * if (beat) .25f else .9f; sparkY[i] = .78f
            speedX[i] = cos(angle) * push; speedY[i] = sin(angle) * push
            sparkLife[i] = .55f + random() * .45f; sparkSize[i] = .35f + random() * .65f
        }
    }

    /** True when a picture with this [need] would not change any more without sound. */
    fun atRest(need: Need) = when (need) {
        Need.SPARKS -> sparkLife.all { it <= 0f }
        Need.HISTORY -> rows.all { row -> row.all { it <= 0f } }
        Need.NEEDLES -> lowNeedle < .003f && highNeedle < .003f
        else -> true
    }

    companion object {
        const val ROWS = 30
        const val ROW_SECONDS = .055f
        const val SPARKS = 150
        const val RINGS = 12
    }
}
