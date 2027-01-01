package io.github.lnrdo.mytidal.perf

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Watches how close the phone is to thermal throttling, so that the app can slow down before the system does: the stem separation paces itself between
 * chunks, and the interface drops its blur and some animation frames. It reads Android's thermal status (10 and later) and thermal headroom (11 and
 * later); where neither says anything, it does nothing.
 */
object ThermalGovernor {
    enum class Level { COOL, WARM, HOT }

    private var power: PowerManager? = null
    private var status = PowerManager.THERMAL_STATUS_NONE
    private var headroom = Float.NaN
    private var readAt = 0L

    /** Whether a separation runs now: the interface then spares the GPU too, whatever the temperature. */
    var separating by mutableStateOf(false)

    /** The level, for the interface: it is read again when [update] is called (the separation calls it between chunks, the screens now and then). */
    var level by mutableStateOf(Level.COOL)
        private set

    fun init(context: Context) {
        val manager = context.getSystemService(PowerManager::class.java) ?: return
        power = manager
        // Some systems refuse the listener: the app then starts without it, and still reads the headroom.
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            status = manager.currentThermalStatus
            manager.addThermalStatusListener(context.mainExecutor) { s -> status = s; Log.i("OpenTuneThermal", "thermal status $s"); update(force = true) }
        }
        update(force = true)
    }

    /** How much of the way to throttling the phone is, from 0 (cool) to 1 (throttling severely), or NaN when it does not say. */
    fun headroom(): Float {
        val manager = power ?: return Float.NaN
        if (Build.VERSION.SDK_INT >= 30) {
            val now = SystemClock.elapsedRealtime()
            // The system gives a new value at most about once a second.
            if (now - readAt >= 1000) { readAt = now; val value = manager.getThermalHeadroom(5); if (!value.isNaN()) headroom = value }
        }
        return headroom
    }

    fun update(force: Boolean = false) {
        if (force) readAt = 0
        val h = headroom()
        level = when {
            status >= PowerManager.THERMAL_STATUS_MODERATE || h >= .95f -> Level.HOT
            status >= PowerManager.THERMAL_STATUS_LIGHT || h >= .8f -> Level.WARM
            else -> Level.COOL
        }
    }

    /**
     * How long to rest after a piece of work that took [workMs], so that the phone stays below throttling: nothing while there is room, and more the closer
     * it is, up to as long as the work itself.
     */
    fun restMs(workMs: Long): Long {
        update()
        val h = headroom()
        val share = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE -> 1f
            status >= PowerManager.THERMAL_STATUS_MODERATE -> .6f
            h.isNaN() -> if (status >= PowerManager.THERMAL_STATUS_LIGHT) .25f else 0f
            else -> ((h - .8f) * 3f).coerceIn(0f, 1f)
        }
        return (workMs * share).toLong()
    }

    /** Animations draw one frame of this many: every frame when cool, fewer when warm, hot or while separating. */
    val frameStride: Int get() = when {
        level == Level.HOT -> 4
        level == Level.WARM || separating -> 2
        else -> 1
    }

    /** Whether panels may blur what is behind them: not when hot or while separating. */
    val blurAllowed: Boolean get() = level != Level.HOT && !separating
}
