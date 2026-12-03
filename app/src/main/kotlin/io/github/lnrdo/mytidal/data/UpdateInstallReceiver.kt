package io.github.lnrdo.mytidal.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.lnrdo.mytidal.OpenTuneApp

/** Receives what Android's package installer says about the update that the app handed to it. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as? OpenTuneApp)?.installer?.onInstallStatus(intent)
    }
}
