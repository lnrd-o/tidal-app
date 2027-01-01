package io.github.lnrdo.mytidal.core.stems

/** A fade of one stem between two places of a song, in milliseconds: in, from silence to its level, or out. */
class StemRamp(val stem: Int, val fromMs: Double, val toMs: Double, val fadeIn: Boolean)

/** What a transition of D'JAI does with the stems of [song]. It is multiplied with the mix of the listener, and when it is over all stems are as they were. */
class StemRide(val song: String, val ramps: List<StemRamp>) {
    private val first = ramps.minOf { it.fromMs }
    private val last = ramps.maxOf { it.toMs }
    private val comesIn = ramps.all { it.fadeIn }

    /** Whether the stems are needed at [ms]: on the song that leaves from a little before its first fade, and on the one that comes in until its last one has ended. */
    fun active(ms: Double) = if (comesIn) ms <= last + 200 else ms >= first - LEAD_MS

    fun level(stem: Int, ms: Double): Float {
        var level = 1.0
        for (r in ramps) if (r.stem == stem) {
            val p = if (r.toMs <= r.fromMs) (if (ms >= r.fromMs) 1.0 else 0.0) else ((ms - r.fromMs) / (r.toMs - r.fromMs)).coerceIn(0.0, 1.0)
            val x = p * p * (3 - 2 * p)
            level *= if (r.fadeIn) x else 1 - x
        }
        return level.toFloat()
    }

    private companion object { const val LEAD_MS = 3_000.0 }
}
