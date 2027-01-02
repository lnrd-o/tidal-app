package io.github.lnrdo.mytidal

import android.app.Application
import io.github.lnrdo.mytidal.core.Placeholders
import io.github.lnrdo.mytidal.core.TidalClient
import io.github.lnrdo.mytidal.data.AppSettings
import io.github.lnrdo.mytidal.data.LibraryStore
import io.github.lnrdo.mytidal.data.OfflineExporter
import io.github.lnrdo.mytidal.data.SecureSessionStore
import io.github.lnrdo.mytidal.ui.withRecommendation
import okhttp3.OkHttpClient
import io.github.lnrdo.mytidal.playback.AudioSources
import java.util.concurrent.TimeUnit

@androidx.media3.common.util.UnstableApi
class OpenTuneApp : Application() {
    val sessions by lazy { SecureSessionStore(this) }
    val settings by lazy { AppSettings(this) }
    val library by lazy { LibraryStore(this) }
    /** The beats of the songs, with the corrections of the listener. */
    val beats by lazy { io.github.lnrdo.mytidal.core.dj.BeatLibrary(library, kotlinx.coroutines.Dispatchers.IO) }
    val updates by lazy {
        // A development build can be pointed at another address, to try an update from a server on the computer (adb shell run-as: files "debug" preference updateAddress).
        val other = if (BuildConfig.DEBUG) getSharedPreferences("debug", MODE_PRIVATE).getString("updateAddress", null) else null
        if (other != null) io.github.lnrdo.mytidal.data.UpdateChecker(http, other) else io.github.lnrdo.mytidal.data.UpdateChecker(http)
    }
    val installer by lazy { io.github.lnrdo.mytidal.data.AppUpdater(this) }
    val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            if (settings.state.value.offline) throw java.io.IOException("Offline mode is enabled")
            chain.proceed(chain.request())
        }.build() }
    val tidal by lazy { TidalClient(sessions::identity, sessions, http, locale = ::tidalLocale) }
    val scrobbler by lazy { io.github.lnrdo.mytidal.data.Scrobbler(this) }
    val exporter by lazy { OfflineExporter(this) }
    val downloadFiles by lazy { io.github.lnrdo.mytidal.data.DownloadFiles(this) }
    val sources by lazy { AudioSources(this) }
    val stems by lazy { io.github.lnrdo.mytidal.stems.StemManager(this) }
    val stemModels by lazy { io.github.lnrdo.mytidal.stems.StemDownloader(this) }
    val genreModel by lazy { io.github.lnrdo.mytidal.playback.dj.neural.GenreDownloader(this) }
    val aiEngine by lazy { io.github.lnrdo.mytidal.data.AiRecommendationEngine(this, library, tidal) }

    /** Counts the times that the device regained a network, so that screens can request again what failed while it was away. */
    val networkEpoch = kotlinx.coroutines.flow.MutableStateFlow(0)

    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(LocaleFix.wrap(base)) }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        io.github.lnrdo.mytidal.perf.ThermalGovernor.init(this)
        Thread({ runCatching { installer.cleanup() } }, "update-cleanup").start()
        // Now and then, on an unmetered network, the app looks for a new version and fetches it, so that it is ready when the listener opens the app.
        runCatching {
            androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork("update-check", androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                androidx.work.PeriodicWorkRequestBuilder<io.github.lnrdo.mytidal.data.UpdateWorker>(12, java.util.concurrent.TimeUnit.HOURS).setConstraints(
                    androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()).build())
        }
        applyPlaceholders()
        // The first time that the app runs on a device, D'JAI is set to what the device can do: the hardware is read off the main thread.
        Thread({
            runCatching {
                val profile = io.github.lnrdo.mytidal.ui.HardwareInfo.profile(this)
                if (settings.state.value.djProfile != profile.fingerprint) settings.update { it.withRecommendation(profile) }
            }
        }, "device-profile").apply { priority = Thread.MIN_PRIORITY; start() }
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) { networkEpoch.value += 1 }
            })
        }
    }

    /** When the system runs short of memory the stem networks, which take a lot of it, are freed if no song is using them. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) io.github.lnrdo.mytidal.stems.StemNetworks.closeIfIdle(0)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPlaceholders()
    }

    /** The core module cannot read resources, so the app hands it the translated stand-in texts. */
    private fun applyPlaceholders() {
        Placeholders.untitled = getString(R.string.placeholder_untitled)
        Placeholders.unknownArtist = getString(R.string.placeholder_unknown_artist)
    }
}

/** The language and region for TIDAL page text, in the form that TIDAL expects. */
internal fun tidalLocale(locale: java.util.Locale = java.util.Locale.getDefault()): String =
    locale.language.ifBlank { "en" } + "_" + locale.country.ifBlank { "US" }
