package io.github.lnrdo.mytidal.stems

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Separating a song asks much of the phone, so it waits while the battery is low and the phone is not plugged in. */
object StemBattery {
    /**
     * Whether separating must wait, from what the system says of the battery. Being plugged in is what counts, not charging: a phone that protects its
     * battery stops charging at 80% and is still fed by the cable. A charge that is not known (a device without a battery) never waits. [minPercent] of zero
     * turns the guard off.
     */
    fun mustWait(level: Int, scale: Int, plugged: Int, minPercent: Int): Boolean =
        minPercent > 0 && plugged == 0 && scale > 0 && level >= 0 && level * 100 / scale <= minPercent

    private fun mustWait(battery: Intent?, minPercent: Int): Boolean = battery != null && mustWait(
        battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1), battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0), minPercent)

    private val changes = IntentFilter(Intent.ACTION_BATTERY_CHANGED)

    fun low(context: Context, minPercent: Int): Boolean = minPercent > 0 && mustWait(context.registerReceiver(null, changes), minPercent)

    /** [low], kept up to date while it is on the screen, so that plugging the phone in shows at once. */
    @Composable
    fun rememberLow(minPercent: Int): Boolean {
        val context = LocalContext.current
        var battery by remember { mutableStateOf<Intent?>(null) }
        DisposableEffect(context) {
            val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { battery = intent } }
            battery = ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose { context.unregisterReceiver(receiver) }
        }
        return mustWait(battery, minPercent)
    }
}
