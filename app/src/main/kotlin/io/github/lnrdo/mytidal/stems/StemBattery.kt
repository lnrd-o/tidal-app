package io.github.lnrdo.mytidal.stems

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** Separating a song asks much of the phone, so it waits while the battery is low and the phone is not charging. */
object StemBattery {
    /** The charge in percent, or -1 when the phone does not tell. */
    fun level(context: Context): Int {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return -1
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val now = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        return if (scale <= 0 || now < 0) -1 else now * 100 / scale
    }

    fun charging(context: Context): Boolean {
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    /** Whether separating must wait: the charge is at [minPercent] or less and the phone is not charging. Zero turns the guard off. */
    fun low(context: Context, minPercent: Int): Boolean {
        if (minPercent <= 0) return false
        val level = level(context)
        return level in 0..minPercent && !charging(context)
    }
}
