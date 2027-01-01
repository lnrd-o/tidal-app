package io.github.lnrdo.mytidal.stems

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** Separating a song asks much of the phone, so it waits while the battery is low and the phone is not charging. */
object StemBattery {
    /** Whether separating must wait: the charge is at [minPercent] or less and the phone is not charging. Zero turns the guard off. */
    fun low(context: Context, minPercent: Int): Boolean {
        if (minPercent <= 0) return false
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val now = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        if (scale <= 0 || now < 0) return false
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return now * 100 / scale <= minPercent && !charging
    }
}
