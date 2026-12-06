package io.github.lnrdo.mytidal.data

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import io.github.lnrdo.mytidal.BuildConfig
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.ReleaseNotice
import io.github.lnrdo.mytidal.core.UpdateCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Updates the app from within: it downloads the APK of a release (resuming a download that was cut), checks that it is whole (size and SHA-256), that it is this app,
 * later than the one installed and signed by the same key, and hands it to Android's package installer. Android always asks the listener to allow installs from this app
 * once, and asks to confirm each update, except where it lets the app that installed the current version update it without asking.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AppUpdater(private val app: OpenTuneApp) {
    sealed interface State {
        data object Idle : State
        data class Downloading(val done: Long, val total: Long) : State
        data object Ready : State
        data object NeedsPermission : State
        data object Installing : State
        data class Failed(@StringRes val reason: Int, val detail: String? = null) : State
    }

    private val mutable = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutable.asStateFlow()
    private val lock = Mutex()
    private val folder get() = File(app.cacheDir, "updates").apply { mkdirs() }

    fun fileOf(notice: ReleaseNotice) = File(folder, "MyTidal-${notice.version}.apk")

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(1 shl 16); while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Whether [file] is whole, as the release says: its size and, when the release gives it, its SHA-256. */
    private fun whole(file: File, notice: ReleaseNotice) = file.isFile && (notice.apkSize <= 0 || file.length() == notice.apkSize) && (notice.sha256 == null || sha256(file) == notice.sha256)

    /** Whether the APK of [notice] is already here and whole. */
    suspend fun isDownloaded(notice: ReleaseNotice): Boolean = withContext(Dispatchers.IO) { whole(fileOf(notice), notice) }

    fun reset() { if (mutable.value !is State.Downloading && mutable.value !is State.Installing) mutable.value = State.Idle }

    /** Downloads the APK of [notice], or finds it here. Returns the file, or null with the state set to the problem. */
    suspend fun download(notice: ReleaseNotice): File? = lock.withLock {
        val url = notice.apkUrl ?: run { mutable.value = State.Failed(R.string.update_no_apk); return null }
        val target = fileOf(notice)
        withContext(Dispatchers.IO) {
            if (whole(target, notice)) { mutable.value = State.Ready; return@withContext target }
            folder.listFiles()?.filter { !it.name.startsWith(target.name) }?.forEach { it.delete() }
            val part = File(folder, target.name + ".part")
            var finished = false
            try {
                for (attempt in 0..1) {
                    val have = part.length()
                    val request = Request.Builder().url(url).header("User-Agent", "OpenTune").apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                    val retry = app.http.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                        // A range that the server cannot give: start again from the beginning.
                        if (response.code == 416) { part.delete(); return@use true }
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val resumed = response.code == 206 && have > 0
                        val start = if (resumed) have else 0L
                        val total = notice.apkSize.takeIf { it > 0 } ?: (start + response.body.contentLength().coerceAtLeast(0))
                        var done = start
                        var shown = 0L
                        FileOutputStream(part, resumed).use { out ->
                            response.body.byteStream().use { input ->
                                val buffer = ByteArray(1 shl 16)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    out.write(buffer, 0, read); done += read
                                    val now = System.nanoTime()
                                    if (now - shown > 200_000_000L) { shown = now; mutable.value = State.Downloading(done, total) }
                                }
                            }
                        }
                        false
                    }
                    if (!retry) break
                }
                if (!whole(part, notice)) { part.delete(); mutable.value = State.Failed(R.string.update_bad_file); return@withContext null }
                if (!part.renameTo(target)) throw IOException("rename")
                finished = true
                mutable.value = State.Ready
                target
            } catch (error: CancellationException) { throw error }
            catch (error: IOException) { mutable.value = State.Failed(R.string.update_failed_download, error.message); null }
            finally { if (!finished && mutable.value is State.Downloading) mutable.value = State.Idle }
        }
    }

    private fun longVersion(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()

    /** What is wrong with [file] as an update of this app, or null when it is one: this app, a later version and the same key. */
    private fun problem(file: File): Int? {
        val packages = app.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = packages.getPackageArchiveInfo(file.path, flags) ?: return R.string.update_bad_file
        if (archive.packageName != app.packageName) return R.string.update_bad_file
        val installed = packages.getPackageInfo(app.packageName, flags)
        if (longVersion(archive) <= longVersion(installed)) return R.string.update_not_newer
        val offered = signers(archive); val current = signers(installed)
        // When Android cannot read one of the keys, its installer is the judge.
        if (offered.isNotEmpty() && current.isNotEmpty() && offered != current) return R.string.update_other_key
        return null
    }

    /** Downloads the update (or finds it here) and installs it. */
    suspend fun update(notice: ReleaseNotice) {
        if (mutable.value is State.Downloading || mutable.value is State.Installing) return
        val file = download(notice) ?: return
        install(file)
    }

    /** Hands the APK to the package installer. Without the permission to install from this app, the state asks for it. */
    suspend fun install(file: File) = withContext(Dispatchers.IO) {
        problem(file)?.let { mutable.value = State.Failed(it); file.delete(); return@withContext }
        if (!app.packageManager.canRequestPackageInstalls()) { mutable.value = State.NeedsPermission; return@withContext }
        mutable.value = State.Installing
        try {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                // Where Android lets the app that installed the current version update it without asking, it does not ask.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                file.inputStream().use { input -> session.openWrite("update", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) } }
                val result = PendingIntent.getBroadcast(app, id, Intent(app, UpdateInstallReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(result.intentSender)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            mutable.value = State.Failed(R.string.update_install_failed, error.message)
        }
    }

    /** What the package installer says about the install: where it needs the listener, Android's own screen opens (or a notice, when the app is not in front). */
    @Suppress("DEPRECATION")
    fun onInstallStatus(intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (inFront()) runCatching { app.startActivity(confirm) } else notify(R.string.update_pending_title, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> mutable.value = State.Idle
            else -> mutable.value = State.Failed(R.string.update_install_failed, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status")
        }
    }

    private fun inFront(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** A notice of the updates: the title with the version, and a tap that opens [open]. */
    fun notify(@StringRes title: Int, open: Intent, version: String = "") {
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(app, 7, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTICE, NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_car_spectrum).setContentTitle(app.getString(title, version))
            .setContentText(app.getString(R.string.update_notice_text)).setContentIntent(tap).setAutoCancel(true).build())
    }

    /** Removes the downloads of versions that are no longer later than this one, at the start of the app. */
    fun cleanup() {
        folder.listFiles()?.forEach { file ->
            val version = Regex("""MyTidal-(\d+\.\d+\.\d+)\.apk""").find(file.name)?.groupValues?.get(1)
            if (version == null || !UpdateCheck.isNewer(BuildConfig.VERSION_NAME, version)) file.delete()
        }
    }

    companion object {
        const val ACTION = "io.github.lnrdo.mytidal.UPDATE_INSTALLED"
        const val CHANNEL = "updates"
        const val NOTICE = 4100
    }
}
