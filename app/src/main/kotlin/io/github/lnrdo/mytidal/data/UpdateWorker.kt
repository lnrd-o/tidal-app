package io.github.lnrdo.mytidal.data

import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.lnrdo.mytidal.BuildConfig
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.R

/**
 * Looks for a new version now and then, on an unmetered network, and fetches it in the background when the listener allows it, so that the update is ready when the
 * listener opens the app. It tells once for each version.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OpenTuneApp
        val settings = app.settings.state.value
        if (!settings.checkUpdates || settings.offline) return Result.success()
        val notice = app.updates.newer(BuildConfig.VERSION_NAME) ?: return Result.success()
        val ready = settings.downloadUpdates && notice.apkUrl != null && (app.installer.isDownloaded(notice) || app.installer.download(notice) != null)
        val told = applicationContext.getSharedPreferences("updates", Context.MODE_PRIVATE)
        if (told.getString("told", null) != notice.version) {
            told.edit().putString("told", notice.version).apply()
            val open = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName) ?: return Result.success()
            app.installer.notify(if (ready) R.string.update_notice_title else R.string.update_title_version, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), notice.version)
        }
        return Result.success()
    }
}
