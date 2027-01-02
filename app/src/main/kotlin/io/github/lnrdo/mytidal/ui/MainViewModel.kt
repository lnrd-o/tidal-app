package io.github.lnrdo.mytidal.ui

import io.github.lnrdo.mytidal.textRes
import io.github.lnrdo.mytidal.problemText
import io.github.lnrdo.mytidal.R
import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.dj.Pins
import io.github.lnrdo.mytidal.core.*
import io.github.lnrdo.mytidal.data.DownloadRequests
import io.github.lnrdo.mytidal.data.DownloadWorker
import io.github.lnrdo.mytidal.data.MigrateDownloadsWorker
import io.github.lnrdo.mytidal.data.Settings
import io.github.lnrdo.mytidal.playback.PlaybackCommands
import io.github.lnrdo.mytidal.playback.PlaybackService
import kotlinx.coroutines.CancellationException
import io.github.lnrdo.mytidal.playback.dj.DjMix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class PlaybackState(
    val queue: List<Track> = emptyList(), val index: Int = 0,
    val playing: Boolean = false, val buffering: Boolean = false,
    val duration: Long = 0,
    val shuffle: Boolean = false, val repeat: Int = Player.REPEAT_MODE_OFF,
    val quality: String = "", val error: String? = null,
    val nextIndex: Int = -1, val source: String = "",
) { val track: Track? get() = queue.getOrNull(index) }

enum class LyricsStatus { Idle, Loading, Ready, None, Offline, Error }
data class CreditsUi(val title: String, val loading: Boolean = true, val credits: List<Credit> = emptyList(), val error: String? = null)

data class AppState(
    val signedIn: Boolean = false,
    val settings: Settings = Settings(),
    val local: List<Track> = emptyList(), val favorites: List<Track> = emptyList(), val recent: List<Track> = emptyList(),
    val localPlaylists: List<LocalPlaylist> = emptyList(),
    val albums: List<Release> = emptyList(), val playlists: List<Release> = emptyList(),
    val search: SearchResult = SearchResult(), val searchQuery: String = "", val searching: Boolean = false,
    val searchError: String? = null,
    val syncing: Boolean = false, val error: String? = null, val message: String? = null,
    val signingIn: Boolean = false,
    val pkceLogin: PkceLogin? = null,
    val detail: Release? = null, val detailTracks: List<Track> = emptyList(), val detailAlbums: List<Release> = emptyList(), val detailLoading: Boolean = false,
    val downloads: List<WorkInfo> = emptyList(), val playback: PlaybackState = PlaybackState(),
    val downloadTracks: Map<String, Track> = emptyMap(),
    val lyrics: Lyrics? = null, val lyricsStatus: LyricsStatus = LyricsStatus.Idle, val lyricsTrackId: String = "",
    val routes: List<PageRoute> = emptyList(), val artists: List<Release> = emptyList(),
    val credits: CreditsUi? = null, val recentSearches: List<String> = emptyList(), val video: Release? = null,
    val sleepEndsAt: Long = 0, val sleepAtTrackEnd: Boolean = false,
    /** Playlist folder listings by folder id. The top level is stored as "root". */
    val folders: Map<String, List<Release>> = emptyMap(),
    val hasMoreFavorites: Boolean = false,
    /** A release that is newer than the installed version, shown in a dialog until it is dismissed. */
    val update: io.github.lnrdo.mytidal.core.ReleaseNotice? = null,
    /** What the "Undo" button of the message does, when the message has one. */
    val undo: (() -> Unit)? = null,
)

@OptIn(FlowPreview::class)
@UnstableApi
class MainViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as OpenTuneApp

    /** Asks D'JAI to prepare [track]: its tempo, key, energy and cue points, without playing it. The result comes as a message. */
    fun analyzeForDjai(track: Track) {
        // The mixes list a song only when the library holds it.
        viewModelScope.launch(Dispatchers.IO) { runCatching { app.library.saveAll(listOf(track)) } }
        if (track.isFile && track.localUri == null) return
        if (!app.settings.state.value.djai) { notify(app.getString(R.string.djai_analyze_needs_djai)); return }
        viewModelScope.launch {
            // A song whose cue points are kept was read to the end already: it is not read again.
            if (cuesOf(track.id).isNotEmpty() && (!app.settings.state.value.djNeural || runCatching { app.beats.get(track.id) }.getOrNull()?.let { it.version >= io.github.lnrdo.mytidal.core.dj.SongBeats.VERSION } == true)) { notify(app.getString(R.string.djai_already, track.title)); return@launch }
            DjMix.preprocess.tryEmit(io.github.lnrdo.mytidal.playback.dj.PreprocessRequest(track.id, track.title, app.sources.unresolved(track), track.durationMs))
            notify(app.getString(R.string.djai_analyzing, track.title))
        }
    }

    private fun announce(result: io.github.lnrdo.mytidal.playback.dj.PreprocessResult) {
        if (!result.ok) { notify(app.getString(R.string.djai_analyze_failed, result.title)); return }
        notify(app.getString(R.string.djai_analyzed, result.title, result.bpm?.let { "%.0f".format(it) } ?: "?", result.key ?: "?", result.cues.size))
    }

    /** Asks D'JAI to forget what it kept about songs: their tempo, key, energy and cue points. */
    fun forgetDjai() { DjMix.forgetRequests.tryEmit(Unit) }

    /** The cue points that D'JAI found in the song with [id]. */
    suspend fun cuesOf(id: String): List<io.github.lnrdo.mytidal.core.dj.Cue> = withContext(Dispatchers.IO) {
        runCatching {
            app.library.cues(id).mapNotNull { (kind, at) ->
                runCatching { io.github.lnrdo.mytidal.core.dj.CueKind.valueOf(kind) }.getOrNull()?.let { io.github.lnrdo.mytidal.core.dj.Cue(it, at) }
            }
        }.getOrDefault(emptyList())
    }

    /** The listener's own cues of a song. They are kept on the nearest beat when the song plays and its beats are known. */
    suspend fun hotCuesOf(id: String): List<io.github.lnrdo.mytidal.core.dj.HotCue> = withContext(Dispatchers.IO) { runCatching { app.library.hotCues(id) }.getOrDefault(emptyList()) }
    fun keepHotCue(id: String, cue: io.github.lnrdo.mytidal.core.dj.HotCue, snap: Boolean) {
        val at = if (snap) DjMix.songGrid.value?.takeIf { it.song == id }?.snap(cue.atMs) ?: cue.atMs else cue.atMs
        viewModelScope.launch(Dispatchers.IO) { runCatching { app.library.saveHotCue(id, cue.copy(atMs = at)) } }
    }
    fun dropHotCue(id: String, slot: Int) { viewModelScope.launch(Dispatchers.IO) { runCatching { app.library.deleteHotCue(id, slot) } } }
    fun deck(action: io.github.lnrdo.mytidal.playback.dj.DeckAction) { DjMix.actions.tryEmit(action) }

    /** The bytes held by the cache of listened songs. */
    suspend fun cacheBytes(): Long = withContext(Dispatchers.IO) { app.sources.cacheBytes() }

    /** Empties the cache of listened songs, and what D'JAI learned about them. */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        app.sources.clearStreamingCache()
        runCatching { java.io.File(app.filesDir, io.github.lnrdo.mytidal.playback.dj.DJAI_PROFILE_FILE).delete() }
    }
    private val ui = MutableStateFlow(AppState(signedIn = app.tidal.signedIn, settings = app.settings.state.value,
        pkceLogin = app.sessions.pendingPkce(),
        recentSearches = application.getSharedPreferences("search", Application.MODE_PRIVATE).getString("recent", null)
            ?.let { runCatching { org.json.JSONArray(it).let { array -> (0 until array.length()).map(array::getString) } }.getOrNull() }.orEmpty()))
    val state = ui.asStateFlow()
    private val clock = MutableStateFlow(0L)
    private val bufferClock = MutableStateFlow(0L)
    /** The playback position in milliseconds. It changes twice a second and has its own flow, so that only the views which show it redraw. */
    val position = clock.asStateFlow()

    /** How far into the song the player has loaded, in milliseconds. */
    val buffered = bufferClock.asStateFlow()
    private val query = MutableStateFlow("")
    private val searchRetry = MutableStateFlow(0L)
    private val preferences = application.getSharedPreferences("playback", Application.MODE_PRIVATE)
    private var controller: MediaController? = null
    private val controllerFuture = MediaController.Builder(application,
        SessionToken(application, ComponentName(application, PlaybackService::class.java)))
        .setListener(object : MediaController.Listener {
            override fun onExtrasChanged(controller: MediaController, extras: android.os.Bundle) { updateSleepTimer(extras) }
        }).buildAsync()
    private var loginJob: Job? = null
    private var detailJob: Job? = null
    private var syncJob: Job? = null
    private var lyricsJob: Job? = null
    private val searchPreferences = application.getSharedPreferences("search", Application.MODE_PRIVATE)
    private val missingLyrics = mutableSetOf<String>()
    private var cloudFavorites = emptyList<Track>()
    private var favoritesOffset = 0
    private val favoriteSyncLock = Mutex()
    private var collectionReady = false
    private var updateChecked = false
    private var networkCallbackRegistered = false
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { viewModelScope.launch { if (collectionReady) sync() } }
    }

    init {
        viewModelScope.launch { DjMix.preprocessResults.collect { announce(it) } }
        controllerFuture.addListener({
            try {
                val player = controllerFuture.get()
                controller = player
                player.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) decodedTracks.clear()
                        updatePlayback()
                        // Saving encodes the whole queue, so it waits for the events that change it. The loop below also saves every ten seconds.
                        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) persistQueue()
                        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) continueWithSimilarMusic(player)
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        val cause = generateSequence<Throwable>(error) { it.cause }.last()
                        val unreadable = ui.value.playback.track?.isFile == true && generateSequence<Throwable>(error) { it.cause }.any { it is java.io.FileNotFoundException || it is SecurityException }
                        ui.update { it.copy(playback = it.playback.copy(error = when {
                            unreadable -> app.getString(R.string.error_file_unreadable)
                            cause is ServiceException || cause is ProtectedStreamException -> app.problemText(cause)
                            else -> app.getString(R.string.error_playback_stopped)
                        })) }
                    }
                })
                restoreQueue()
                updatePlayback()
                updateSleepTimer(player.sessionExtras)
            } catch (_: Exception) { notify(app.getString(R.string.notify_service_failed)) }
        }, ContextCompat.getMainExecutor(application))
        viewModelScope.launch {
            while (true) {
                delay(500)
                controller?.let { player ->
                    clock.value = io.github.lnrdo.mytidal.playback.dj.SongClock.nowMs(player.currentMediaItem?.mediaId, player.currentPosition)
                    bufferClock.value = player.bufferedPosition.coerceAtLeast(0)
                    // The whole screen reads this state, so it is written only when the quality or the length changed.
                    val current = ui.value.playback
                    val quality = current.track?.let { track -> app.sources.quality(track.id) ?: track.quality }.orEmpty()
                    val duration = player.duration.takeIf { d -> d > 0 } ?: current.track?.durationMs ?: 0
                    if (quality != current.quality || duration != current.duration) ui.update { it.copy(playback = it.playback.copy(quality = quality, duration = duration)) }
                }
            }
        }
        viewModelScope.launch { while (true) { delay(10_000); persistQueue() } }
        // A scan stores a file after a file. The lists refresh once the changes pause, not after each one.
        viewModelScope.launch { app.library.changes.collectLatest { delay(200); refreshLocal() } }
        // A download whose file the listener removed is a stream again. Downloads that an earlier version kept as segments move into the download folder.
        viewModelScope.launch(Dispatchers.IO) {
            app.library.localTracks().filter { it.isDownload && it.localUri?.startsWith("opentune-offline:") == false }
                .filter { !app.downloadFiles.readable(Uri.parse(it.localUri.orEmpty())) }.forEach { app.library.removeLocal(it.id) }
            if (app.downloadFiles.canWrite() && app.library.localTracks().any { it.localUri?.startsWith("opentune-offline:") == true }) {
                WorkManager.getInstance(application).enqueueUniqueWork("migrate-downloads", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<MigrateDownloadsWorker>().build())
            }
        }
        viewModelScope.launch { app.settings.state.collect { settings ->
            val wasOffline = ui.value.settings.offline
            ui.update { it.copy(settings = settings) }
            if (!wasOffline && settings.offline) app.http.dispatcher.cancelAll()
            if (wasOffline && !settings.offline && collectionReady) sync()
            // The check waits for the first screen to be answered, so a dialog never covers it.
            if (!updateChecked && settings.checkUpdates && !settings.offline && (settings.welcomeDone || ui.value.signedIn)) {
                updateChecked = true
                viewModelScope.launch { app.updates.newer(io.github.lnrdo.mytidal.BuildConfig.VERSION_NAME)?.let { found -> ui.update { it.copy(update = found) } } }
            }
        } }
        viewModelScope.launch {
            WorkManager.getInstance(application).getWorkInfosByTagFlow("audio-download").collect { jobs ->
                val tracks = withContext(Dispatchers.IO) { jobs.mapNotNull { work ->
                    work.tags.firstOrNull { it.startsWith("track:") }?.removePrefix("track:")?.let { app.library.get(it) }
                }.associateBy(Track::id) }
                ui.update { it.copy(downloads = jobs, downloadTracks = tracks) }
            }
        }
        viewModelScope.launch {
            combine(query.debounce(350).distinctUntilChanged(), app.settings.state.map { it.offline }.distinctUntilChanged(),
                ui.map { it.signedIn }.distinctUntilChanged(), searchRetry) { text, offline, signedIn, _ -> Triple(text, offline, signedIn) }
                .collectLatest { (text, offline, signedIn) ->
                ui.update { it.copy(searchQuery = text, searchError = null) }
                if (text.isBlank() || !signedIn || offline) {
                    ui.update { it.copy(search = SearchResult(), searching = false) }
                } else {
                    ui.update { it.copy(searching = true) }
                    try { val result = app.tidal.search(text); ui.update { it.copy(search = result, searching = false) } }
                    catch (error: Exception) { if (error is CancellationException) throw error; ui.update { it.copy(searching = false, searchError = userMessage(error)) } }
                }
            }
        }
        try { connectivity.registerDefaultNetworkCallback(networkCallback); networkCallbackRegistered = true }
        catch (_: SecurityException) { /* Local playback also works with network access disabled. */ }
        viewModelScope.launch {
            hydrateCollection()
            collectionReady = true
            sync()
        }
    }

    private suspend fun hydrateCollection() {
        val account = app.tidal.accountId
        if (account.isBlank()) return
        val cached = withContext(Dispatchers.IO) {
            Triple(app.library.cache(account, "favorites"), app.library.cache(account, "albums"), app.library.cache(account, "playlists"))
        }
        val cachedRoot = withContext(Dispatchers.IO) { app.library.cache(account, "folder:${TidalClient.ROOT_FOLDER}") }
        cachedRoot?.let { value -> runCatching { JsonCodec.decodeReleases(value) }.getOrNull() }?.let { list -> ui.update { it.copy(folders = it.folders + (TidalClient.ROOT_FOLDER to list)) } }
        val cachedArtists = withContext(Dispatchers.IO) { app.library.cache(account, "artists") }
        cachedArtists?.let { value -> runCatching { JsonCodec.decodeReleases(value) }.getOrNull() }?.let { list -> ui.update { it.copy(artists = list) } }
        if (account != app.tidal.accountId) return
        cloudFavorites = cached.first?.let { runCatching { JsonCodec.decodeTracks(it) }.getOrNull() }.orEmpty()
        ui.update { it.copy(albums = cached.second?.let { value -> runCatching { JsonCodec.decodeReleases(value) }.getOrNull() }.orEmpty(),
            playlists = cached.third?.let { value -> runCatching { JsonCodec.decodeReleases(value) }.getOrNull() }.orEmpty()) }
        refreshLocal()
    }

    private suspend fun refreshLocal() {
        val local = withContext(Dispatchers.IO) { app.library.localTracks() }
        val favorites = withContext(Dispatchers.IO) { app.library.favorites() }
        val recent = withContext(Dispatchers.IO) { app.library.recent() }
        val playlists = withContext(Dispatchers.IO) { app.library.playlists() }
        val pending = withContext(Dispatchers.IO) { app.library.pendingFavorites(app.tidal.accountId) }
        val localById = local.associateBy(Track::id)
        ui.update { it.copy(local = local, favorites = (favorites + cloudFavorites).filter { track -> pending[track.id] != false }.distinctBy(Track::id)
            .map { track -> localById[track.id] ?: track }, recent = recent, localPlaylists = playlists) }
    }

    fun search(text: String) { query.value = text; ui.update { it.copy(searchQuery = text) } }
    fun retrySearch() { searchRetry.update { it + 1 } }
    fun messageShown() { ui.update { it.copy(message = null, undo = null) } }
    fun notify(message: String) { ui.update { it.copy(message = message, undo = null) } }
    /** A message with an Undo button. */
    fun notify(message: String, undo: () -> Unit) { ui.update { it.copy(message = message, undo = undo) } }

    fun beginBrowserLogin(): PkceLogin {
        loginJob?.cancel()
        val login = app.tidal.beginPkce()
        app.sessions.savePkce(login)
        ui.update { it.copy(pkceLogin = login, signingIn = false, error = null) }
        return login
    }

    fun completeBrowserLogin(callback: String) {
        if (loginJob?.isActive == true) return
        val pending = app.sessions.pendingPkce() ?: run {
            val message = app.getString(R.string.login_expired)
            ui.update { it.copy(error = message) }
            notify(message)
            return
        }
        loginJob = viewModelScope.launch {
            ui.update { it.copy(signingIn = true, error = null) }
            try {
                app.tidal.completePkce(pending, callback)
                app.sessions.clearPkce()
                ui.update { it.copy(pkceLogin = null, signedIn = true, signingIn = false, error = null) }
                notify(app.getString(R.string.settings_connected)); sync()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ui.update { it.copy(signingIn = false, error = userMessage(error)) }
                notify(userMessage(error))
            }
        }
    }

    fun dismissUpdate() { ui.update { it.copy(update = null) } }

    /** Downloads the new version, checks it and hands it to Android to install, all from within the app. */
    fun installUpdate(notice: io.github.lnrdo.mytidal.core.ReleaseNotice) { viewModelScope.launch { app.installer.update(notice) } }

    fun cancelLogin() { loginJob?.cancel(); app.sessions.clearPkce(); ui.update { it.copy(signingIn = false, pkceLogin = null, error = null) } }
    fun signOut() {
        val account = app.tidal.accountId
        val saved = ui.value.local.filter { track -> cloudFavorites.any { it.id == track.id } }
        cancelLogin(); syncJob?.cancel(); detailJob?.cancel(); app.tidal.signOut(); cloudFavorites = emptyList()
        // The offline switch belongs to the account, so it cannot stay on once the account is gone.
        app.settings.update { it.copy(offline = false) }
        ui.update { it.copy(signedIn = false, syncing = false, hasMoreFavorites = false, albums = emptyList(), playlists = emptyList(), artists = emptyList(),
            search = SearchResult(), searchError = null, detail = null, routes = emptyList()) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { saved.forEach { app.library.setFavorite(it, true) }; app.library.clearCache(account) }
            refreshLocal()
        }
    }

    fun sync() {
        if (!app.tidal.signedIn || ui.value.settings.offline || ui.value.syncing) return
        syncJob = viewModelScope.launch {
            ui.update { it.copy(syncing = true, error = null) }
            try {
                val account = app.tidal.accountId
                favoriteSyncLock.withLock {
                    drainFavorites(account)
                    cloudFavorites = app.tidal.allFavorites(); favoritesOffset = cloudFavorites.size
                    android.util.Log.i("OpenTune", "liked songs: ${cloudFavorites.size} read, TIDAL reports ${app.tidal.lastFavoritesTotal}")
                    withContext(Dispatchers.IO) { app.library.cache(account, "favorites", JsonCodec.encodeTracks(cloudFavorites)) }
                }
                ui.update { it.copy(hasMoreFavorites = false) }
                refreshLocal()
                val albums = app.tidal.allFavoriteAlbums()
                withContext(Dispatchers.IO) { app.library.cache(account, "albums", JsonCodec.encodeReleases(albums)) }
                ui.update { it.copy(albums = albums) }
                val playlists = app.tidal.allPlaylists()
                withContext(Dispatchers.IO) { app.library.cache(account, "playlists", JsonCodec.encodeReleases(playlists)) }
                ui.update { it.copy(playlists = playlists) }
                loadFolder().join()
                val artists = app.tidal.followedArtists()
                withContext(Dispatchers.IO) { app.library.cache(account, "artists", JsonCodec.encodeReleases(artists)) }
                ui.update { it.copy(artists = artists) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                android.util.Log.w("OpenTune", "sync failed", error)
                ui.update { it.copy(error = userMessage(error)) }
            } finally { ui.update { it.copy(syncing = false) } }
        }
    }

    fun moreFavorites() = viewModelScope.launch {
        try {
            val page = app.tidal.favoritesPage(favoritesOffset); val next = page.items
            cloudFavorites = (cloudFavorites + next).distinctBy(Track::id); favoritesOffset += next.size
            ui.update { it.copy(hasMoreFavorites = next.isNotEmpty() && (page.total?.let { favoritesOffset < it } ?: true)) }; refreshLocal()
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    /** Opens an album, artist, mix or playlist, or starts a music video. */
    fun open(release: Release) {
        when (release.type) {
            ReleaseType.ARTIST -> pushRoute(PageRoute.artist(release.id, release.title))
            ReleaseType.MIX -> pushRoute(PageRoute.mix(release.id, release.title))
            ReleaseType.VIDEO -> ui.update { it.copy(video = release) }
            ReleaseType.ALBUM -> if (app.tidal.signedIn && !ui.value.settings.offline) pushRoute(PageRoute.album(release.id, release.title)) else openDetail(release)
            ReleaseType.PLAYLIST -> openDetail(release)
            ReleaseType.FOLDER -> Unit
        }
    }
    fun openPage(route: PageRoute) = pushRoute(route)
    fun closeVideo() { ui.update { it.copy(video = null) } }
    private fun pushRoute(route: PageRoute) = ui.update { state ->
        if (state.routes.lastOrNull()?.key == route.key) state else state.copy(routes = state.routes + route, error = null)
    }

    private fun openDetail(release: Release) {
        detailJob?.cancel()
        ui.update { it.copy(detail = release, detailLoading = true, detailTracks = emptyList(), detailAlbums = emptyList(), error = null) }
        detailJob = viewModelScope.launch {
            try {
                val account = app.tidal.accountId
                val tracks = when {
                    release.isDevicePlaylist -> withContext(Dispatchers.IO) { app.library.playlistTracks(release.id) }
                    ui.value.settings.offline -> withContext(Dispatchers.IO) {
                        val cached = app.library.cache(account, "release:${release.type}:${release.id}")?.let { runCatching { JsonCodec.decodeTracks(it) }.getOrNull() }
                        val saved = app.library.localTracks()
                        val byId = saved.associateBy(Track::id)
                        cached?.mapNotNull { byId[it.id] } ?: saved.filter { release.type == ReleaseType.ALBUM && it.albumId == release.id }
                    }
                    else -> app.tidal.allTracks(release).also { tracks ->
                        withContext(Dispatchers.IO) { app.library.cache(account, "release:${release.type}:${release.id}", JsonCodec.encodeTracks(tracks)) }
                    }
                }
                ui.update { it.copy(detailTracks = tracks, detailLoading = false) }
                if (release.type == ReleaseType.ARTIST && !ui.value.settings.offline) {
                    val albums = app.tidal.artistAlbums(release.id); ui.update { it.copy(detailAlbums = albums) }
                }
            } catch (error: Exception) { if (error is CancellationException) throw error; ui.update { it.copy(detailLoading = false, error = userMessage(error)) } }
        }
    }
    fun closeDetail() {
        if (ui.value.routes.isNotEmpty()) { ui.update { it.copy(routes = it.routes.dropLast(1)) }; return }
        detailJob?.cancel(); ui.update { it.copy(detail = null, detailTracks = emptyList(), error = null) }
    }
    fun closeAll() { detailJob?.cancel(); ui.update { it.copy(routes = emptyList(), detail = null, detailTracks = emptyList(), error = null) } }

    /**
     * Plays [tracks] from [index]. While shuffle is on, the tracks after the first one play in random order.
     * [shuffle] turns shuffle on or off first. Without it, shuffle stays as it is.
     */
    fun play(tracks: List<Track>, index: Int = 0, source: String = "", shuffle: Boolean? = null) {
        if (tracks.isEmpty()) return
        preferences.edit().putString("source", source).apply()
        ui.update { it.copy(playback = it.playback.copy(source = source)) }
        val player = controller ?: run { notify(app.getString(R.string.notify_service_starting)); return }
        ui.update { it.copy(playback = it.playback.copy(error = null)) }
        if (shuffle != null && player.shuffleModeEnabled != shuffle) player.shuffleModeEnabled = shuffle
        val shuffled = shuffle ?: player.shuffleModeEnabled
        val start = index.coerceIn(tracks.indices)
        // With shuffle on, the chosen track plays first and every other track is still to come, so that all of them take part.
        val queue = if (shuffled) listOf(tracks[start]) + tracks.filterIndexed { position, _ -> position != start } else tracks
        val items = queue.map(app.sources::unresolved).toMutableList()
        DjMix.pins.value = emptyList()
        // The service shuffles the queue as it takes it in.
        if (shuffled) items[0] = items[0].buildUpon().setRequestMetadata(MediaItem.RequestMetadata.Builder()
            .setExtras(android.os.Bundle().apply { putBoolean(PlaybackCommands.ARG_SHUFFLE_QUEUE, true) }).build()).build()
        player.setMediaItems(items, if (shuffled) 0 else start, 0)
        player.prepare(); player.play()
    }
    /**
     * Plays one song from the results of a search: only that song. With Autoplay on, songs that resemble it (TIDAL's radio of the song, which follows its artist
     * and genre) are added after it; with Autoplay off nothing is queued. The rest of the results never go into the queue.
     */
    fun playSearchResult(track: Track, source: String) {
        play(listOf(track), 0, source, shuffle = false)
        val state = ui.value
        if (!state.settings.autoplay || !state.signedIn || state.settings.offline || track.isFile) return
        viewModelScope.launch {
            val similar = try { RepeatPolicy.dropRecent(app.tidal.trackRadio(track.id).filterNot { it.id == track.id }, Track::id, recentlyPlayed()).take(SIMILAR_AFTER_SEARCH) }
            catch (error: Exception) { if (error is CancellationException) throw error; return@launch }
            val player = controller ?: return@launch
            // Only while that song is still the one that plays: another choice in the meantime has a queue of its own.
            if (similar.isEmpty() || player.mediaItemCount != 1 || player.currentMediaItem?.mediaId != track.id) return@launch
            player.addMediaItems(similar.map(app.sources::unresolved))
        }
    }

    fun togglePlay() {
        controller?.let { player ->
            // A player that wants to play but is buffering is playing for this button, as for the system: pressing it pauses.
            val wantsToPlay = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE
            if (player.isPlaying || wantsToPlay) player.pause()
            else {
                if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                if (player.playerError != null || player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }
    private fun updateSleepTimer(extras: android.os.Bundle) {
        ui.update { it.copy(sleepEndsAt = extras.getLong(PlaybackCommands.EXTRA_ENDS_AT, 0), sleepAtTrackEnd = extras.getBoolean(PlaybackCommands.EXTRA_AT_TRACK_END, false)) }
    }

    /** Pauses playback after [minutes], or at the end of the current track. Zero minutes without the flag turns the timer off. */
    fun setSleepTimer(minutes: Int, endOfTrack: Boolean = false) {
        controller?.sendCustomCommand(PlaybackCommands.SleepTimer, android.os.Bundle().apply {
            putInt(PlaybackCommands.ARG_MINUTES, minutes); putBoolean(PlaybackCommands.ARG_END_OF_TRACK, endOfTrack)
        })
    }

    /** The listener says that the beat at [ms] is the first of its bar. */
    fun markOne(trackId: String, ms: Double) = viewModelScope.launch { app.beats.mark(trackId, ms) }
    /** Takes back every mark of the listener in a song. */
    fun clearOnes(trackId: String) = viewModelScope.launch { app.beats.clearMarks(trackId) }

    fun seek(position: Long) { controller?.seekTo(position.coerceAtLeast(0)) }
    fun next() {
        controller?.let { player ->
            ui.value.playback.track?.let { currentTrack ->
                app.aiEngine.recordSkip(currentTrack, player.currentPosition)
            }
            player.seekToNextMediaItem()
        }
    }
    fun previous() { controller?.let { if (io.github.lnrdo.mytidal.playback.dj.SongClock.nowMs(it.currentMediaItem?.mediaId, it.currentPosition) > 3000) it.seekTo(0) else it.seekToPreviousMediaItem() } }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun toggleRepeat() { controller?.let { it.repeatMode = (it.repeatMode + 1) % 3 } }
    fun queue(track: Track, next: Boolean = false) {
        val player = controller ?: return
        if (player.mediaItemCount == 0) { play(listOf(track)); return }
        // A song is queued once: it is not added again, whatever the way it was asked for (a swipe, the menu, a double swipe).
        val current = player.currentMediaItemIndex
        if (player.currentMediaItem?.mediaId == track.id) { notify(app.getString(R.string.notify_already_playing)); return }
        val queued = (current + 1 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == track.id }
        if (queued != null) {
            if (!next) { notify(app.getString(R.string.notify_already_queued)); return }
            // Play next on a song that is queued already moves it to the next place, behind the ones that were put there before it.
            val to = current + 1 + placeForPin(player, track.id)
            if (track.id !in DjMix.pins.value) DjMix.pins.value = Pins.add(DjMix.pins.value, track.id)
            // Taking it out from further up would make the others move up.
            if (queued != to) player.moveMediaItem(queued, if (queued < to) to - 1 else to)
            notify(app.getString(if (to == current + 1) R.string.notify_plays_next else R.string.notify_plays_after))
            return
        }
        val index = if (next) current + 1 + placeForPin(player, track.id) else player.mediaItemCount
        player.addMediaItem(index, app.sources.unresolved(track))
        if (next) DjMix.pins.value = Pins.add(DjMix.pins.value, track.id)
        // Undo takes the song out again, if it is still where it was put.
        notify(app.getString(if (!next) R.string.notify_added_queue else if (index == current + 1) R.string.notify_plays_next else R.string.notify_plays_after)) {
            DjMix.unpin(track.id)
            controller?.let { p -> if (index < p.mediaItemCount && p.getMediaItemAt(index).mediaId == track.id) p.removeMediaItem(index) }
        }
    }
    private fun placeForPin(player: Player, id: String): Int = Pins.place(DjMix.pins.value, (player.currentMediaItemIndex + 1 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }, id)
    fun removeQueue(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) DjMix.unpin(it.getMediaItemAt(index).mediaId); it.removeMediaItem(index) } }
    fun moveQueue(from: Int, to: Int) {
        controller?.let {
            if (to !in 0 until it.mediaItemCount || from !in 0 until it.mediaItemCount) return
            val id = it.getMediaItemAt(from).mediaId
            it.moveMediaItem(from, to)
            // A song that is dragged right behind the one that plays is put next by hand; one that is dragged away from there is not any more.
            DjMix.pins.value = if (to == it.currentMediaItemIndex + 1) Pins.first(DjMix.pins.value, id) else Pins.without(DjMix.pins.value, id)
        }
    }
    fun jumpTo(index: Int) { controller?.let { it.seekToDefaultPosition(index); it.play() } }
    fun clearQueue() { controller?.clearMediaItems() }
    /** Stops playback and empties the queue, which hides the mini player. */
    fun stopPlayback() { controller?.let { it.stop(); it.clearMediaItems() } }

    fun favorite(track: Track) = viewModelScope.launch {
        val previous = ui.value.favorites.any { it.id == track.id }
        val account = app.tidal.accountId
        try { withContext(Dispatchers.IO) {
            app.library.setFavorite(track, !previous)
            if (!track.isFile) app.library.queueFavorite(account, track.id, !previous)
        } } catch (error: Exception) {
            if (error is CancellationException) throw error
            notify(app.getString(R.string.notify_track_not_saved)); return@launch
        }
        cloudFavorites = if (previous) cloudFavorites.filterNot { it.id == track.id } else cloudFavorites
        app.aiEngine.recordSignal(track, !previous)
        refreshLocal()
        // The download of saved tracks starts with the save. A track that was saved earlier, or in another app, is not downloaded.
        if (!previous && !track.isFile && ui.value.settings.downloadSaved && DownloadRequests.hasRoom(app)) download(track, quiet = true)
        if (!track.isFile && app.tidal.signedIn && !ui.value.settings.offline) {
            try { favoriteSyncLock.withLock { drainFavorites(account) } }
            catch (error: Exception) { if (error is CancellationException) throw error; notify(app.getString(R.string.notify_saved_local_failed, userMessage(error))) }
        }
    }

    private suspend fun drainFavorites(account: String) {
        while (account.isNotBlank() && account == app.tidal.accountId && !ui.value.settings.offline) {
            val changes = withContext(Dispatchers.IO) { app.library.pendingFavorites(account) }
            if (changes.isEmpty()) return
            for ((id, favorite) in changes) {
                if (account != app.tidal.accountId || ui.value.settings.offline) return
                app.tidal.setFavorite(id, favorite)
                val track = withContext(Dispatchers.IO) { app.library.favoriteSynced(account, id, favorite); app.library.get(id) }
                if (account != app.tidal.accountId) return
                cloudFavorites = if (favorite && track != null) (listOf(track) + cloudFavorites).distinctBy(Track::id) else cloudFavorites.filterNot { it.id == id }
            }
            withContext(Dispatchers.IO) { app.library.cache(account, "favorites", JsonCodec.encodeTracks(cloudFavorites)) }
            refreshLocal()
        }
    }

    /** Answers the first-launch screen. The listener either signed in or chose to use local music only. */
    fun finishWelcome() { settings { it.copy(welcomeDone = true, setupPending = it.setupPending || !it.welcomeDone) } }

    /** The permissions page was answered. */
    fun finishSetup() { settings { it.copy(setupPending = false) } }

    /** The songs in the cache of listened songs, with what is known of each, and what the cache holds of them in all. */
    suspend fun cachedSongs(): List<Pair<io.github.lnrdo.mytidal.playback.AudioSources.CachedSong, Track?>> = withContext(Dispatchers.IO) {
        app.sources.cachedSongs().map { it to app.library.get(it.id) }
    }
    fun removeCachedSong(id: String) = viewModelScope.launch(Dispatchers.IO) { app.sources.removeCachedSong(id) }

    fun download(track: Track, quiet: Boolean = false) = viewModelScope.launch {
        if (track.onDevice || withContext(Dispatchers.IO) { app.library.get(track.id)?.onDevice == true }) { if (!quiet) notify(app.getString(R.string.notify_already_local)); return@launch }
        if (!app.tidal.signedIn) { if (!quiet) notify(app.getString(R.string.notify_download_sign_in)); return@launch }
        if (ui.value.settings.offline) { if (!quiet) notify(app.getString(R.string.notify_download_offline)); return@launch }
        withContext(Dispatchers.IO) { app.library.save(track) }
        DownloadRequests.enqueue(app, track, ui.value.settings.downloadOnWifi)
        if (!quiet) notify(app.getString(if (ui.value.settings.downloadOnWifi && !app.sources.wifi()) R.string.notify_download_queued_wifi else R.string.notify_download_queued))
    }
    fun cancelDownload(work: WorkInfo) { WorkManager.getInstance(app).cancelWorkById(work.id) }
    fun clearDownloadHistory() { WorkManager.getInstance(app).pruneWork() }

    fun removeLocal(track: Track) = viewModelScope.launch {
        try {
            controller?.let { player ->
                if (track.isFile) {
                    (player.mediaItemCount - 1 downTo 0).filter { player.getMediaItemAt(it).mediaId == track.id }.forEach(player::removeMediaItem)
                } else if (player.currentMediaItem?.mediaId == track.id) player.stop()
            }
            withContext(Dispatchers.IO) {
                WorkManager.getInstance(app).cancelUniqueWork("download:${track.id}").result.get()
                if (track.localUri?.startsWith("opentune-offline:") == true) app.sources.removeOffline(track.id)
                // The file of a download lies in the download folder. A file that Android does not let the app remove stays, and the track leaves the library.
                else if (track.isDownload && track.localUri != null) app.downloadFiles.delete(Uri.parse(track.localUri))
                app.library.removeLocal(track.id)
                if (track.isFile && track.localUri?.startsWith("content:") == true) runCatching {
                    app.contentResolver.releasePersistableUriPermission(Uri.parse(track.localUri), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            ui.value.detail?.takeIf { it.isDevicePlaylist }?.let(::open)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            notify(app.getString(R.string.notify_remove_failed))
        }
    }

    fun createPlaylist(title: String, initialTrack: Track? = null) = viewModelScope.launch(Dispatchers.IO) {
        try {
            if (title.isNotBlank()) {
                val playlist = app.library.createPlaylist(title)
                initialTrack?.let { app.library.addToPlaylist(playlist.id, it) }
                notify(app.getString(R.string.notify_playlist_created))
            }
        } catch (_: Exception) { notify(app.getString(R.string.notify_playlist_not_saved)) }
    }
    fun addToPlaylist(playlist: LocalPlaylist, track: Track) = viewModelScope.launch(Dispatchers.IO) {
        app.library.addToPlaylist(playlist.id, track); notify(app.getString(R.string.notify_added_to, playlist.title))
    }
    fun deletePlaylist(id: String) = viewModelScope.launch(Dispatchers.IO) { app.library.deletePlaylist(id); closeDetail() }

    fun settings(transform: (Settings) -> Settings) { app.settings.update(transform) }

    /** Loads lyrics for the current track. Results, including "no lyrics", are cached on the device. */
    fun loadLyrics() {
        val track = ui.value.playback.track ?: return
        val current = ui.value
        if (current.lyricsTrackId == track.id && current.lyricsStatus in setOf(LyricsStatus.Ready, LyricsStatus.None, LyricsStatus.Loading)) return
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            ui.update { it.copy(lyrics = null, lyricsStatus = LyricsStatus.Loading, lyricsTrackId = track.id) }
            if (track.isFile || track.onDevice && !track.id.all(Char::isDigit)) {
                ui.update { it.copy(lyricsStatus = LyricsStatus.None) }; return@launch
            }
            val cached = withContext(Dispatchers.IO) { app.library.cache("shared", "lyrics:${track.id}") }
            if (cached != null && cached.isNotEmpty()) {
                runCatching { LyricsCodec.decode(cached) }.getOrNull()?.let { lyrics ->
                    ui.update { it.copy(lyrics = lyrics, lyricsStatus = LyricsStatus.Ready) }; return@launch
                }
            }
            val knownMissing = track.id in missingLyrics ||
                (cached == "" && withContext(Dispatchers.IO) { app.library.cacheAge("shared", "lyrics:${track.id}") } < MISSING_LYRICS_MS)
            if (knownMissing) { ui.update { it.copy(lyricsStatus = LyricsStatus.None) }; return@launch }
            if (ui.value.settings.offline || !app.tidal.signedIn) {
                ui.update { it.copy(lyricsStatus = LyricsStatus.Offline) }; return@launch
            }
            try {
                val lyrics = app.tidal.lyrics(track.id)
                withContext(Dispatchers.IO) { app.library.cache("shared", "lyrics:${track.id}", lyrics?.let(LyricsCodec::encode).orEmpty()); app.library.pruneCache("lyrics:", 500) }
                if (lyrics == null) missingLyrics += track.id
                ui.update { it.copy(lyrics = lyrics, lyricsStatus = if (lyrics == null) LyricsStatus.None else LyricsStatus.Ready) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ui.update { it.copy(lyricsStatus = LyricsStatus.Error) }
            }
        }
    }

    /** Plays the best matches for a spoken request such as "play Nujabes". */
    fun playFromSearch(query: String) = viewModelScope.launch {
        val text = query.trim()
        if (text.isEmpty()) return@launch
        val local = withContext(Dispatchers.IO) { (app.library.localTracks() + app.library.favorites() + app.library.recent()).filter {
            it.title.contains(text, true) || it.artist.contains(text, true) || it.album.contains(text, true)
        } }
        val remote = if (app.tidal.signedIn && !ui.value.settings.offline) runCatching { app.tidal.search(text).tracks }.getOrDefault(emptyList()) else emptyList()
        val tracks = (local + remote).distinctBy(Track::id).take(30)
        if (tracks.isEmpty()) notify(app.getString(R.string.notify_nothing_found, text)) else play(tracks, 0, app.getString(R.string.nav_search))
    }

    fun scrobbleToken(): String = app.sessions.scrobbleToken().orEmpty()

    fun saveScrobbling(enabled: Boolean, server: String, token: String) {
        try { app.sessions.setScrobbleToken(token) } catch (_: Exception) { notify(app.getString(R.string.notify_token_not_saved)); return }
        settings { it.copy(scrobble = enabled, scrobbleServer = server.trim().ifBlank { "https://api.listenbrainz.org" }) }
        if (enabled) viewModelScope.launch { runCatching { app.scrobbler.flush() } }
    }

    suspend fun checkScrobbling(server: String, token: String): String = try {
        app.scrobbler.check(server, token.trim())?.let { name -> if (name.isBlank()) app.getString(R.string.scrobble_token_valid) else app.getString(R.string.scrobble_token_ok, name) } ?: app.getString(R.string.error_scrobble_token_rejected)
    } catch (error: ServiceException) { app.problemText(error) }
    catch (_: java.io.IOException) { app.getString(R.string.scrobble_unreachable) }

    suspend fun listeningStats(days: Int): ListeningStats = withContext(Dispatchers.IO) {
        val since = if (days <= 0) 0L else System.currentTimeMillis() - days * 86_400_000L
        val (plays, listened) = app.library.listeningTotals(since)
        val tracks = app.library.topTracks(since, 500)
        val artists = tracks.groupBy { it.track.artist }.map { (name, entries) -> name to entries.sumOf { it.plays } }.sortedByDescending { it.second }
        ListeningStats(plays, listened / 3_600_000, listened / 60_000 % 60, tracks.take(25), artists)
    }

    /**
     * The year as TIDAL's own listening history tells it: the "My Most Listened" mixes of each month of the year and, when TIDAL made it, of the whole year. An account
     * with no history yet gets the songs that it saved in the year instead.
     */
    private suspend fun tidalRewind(year: Int): io.github.lnrdo.mytidal.core.Rewind {
        val mixes = app.tidal.historyMixes()
        val monthly = mixes.filter { it.month?.year == year }.groupBy { it.month!!.monthValue }.mapValues { (_, list) -> list.maxBy { it.updated } }
        val yearly = mixes.filter { it.year == year }.maxByOrNull { it.updated }
        if (monthly.isEmpty() && yearly == null) return io.github.lnrdo.mytidal.core.RewindBuilder.fromSaves(year, app.tidal.savedTracksWithDates().map { it.track to it.savedAt })
        val songs = monthly.mapValues { (_, mix) -> app.tidal.mixTracks(mix.id) }
        return io.github.lnrdo.mytidal.core.RewindBuilder.fromHistory(year, songs, yearly?.let { app.tidal.mixTracks(it.id) })
    }

    /**
     * The year in review of [year]: from what this app recorded as played, or from the TIDAL account (the songs saved in the year, because TIDAL does not tell apps what
     * was played). Null when the account cannot be read.
     */
    suspend fun rewind(source: io.github.lnrdo.mytidal.core.RewindSource, year: Int): io.github.lnrdo.mytidal.core.Rewind? = withContext(Dispatchers.IO) {
        when (source) {
            io.github.lnrdo.mytidal.core.RewindSource.MYTIDAL -> {
                val zone = java.time.ZoneId.systemDefault()
                val from = java.time.LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
                val to = java.time.LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
                io.github.lnrdo.mytidal.core.RewindBuilder.fromPlays(year, app.library.playsIn(from, to).map { io.github.lnrdo.mytidal.core.RewindPlay(it.track, it.playedAt, it.listenedMs) }, zone)
            }
            io.github.lnrdo.mytidal.core.RewindSource.TIDAL ->
                if (!app.tidal.signedIn || ui.value.settings.offline) null
                else runCatching { tidalRewind(year) }.getOrNull()
        }
    }

    /** A track that the avoid-repeats window excludes, with the time of its last play. */
    data class ExcludedTrack(val track: Track, val playedAt: Long)

    /** The tracks that the window of [hours] hours excludes now, the latest play first. */
    suspend fun excludedTracks(hours: Int): List<ExcludedTrack> = withContext(Dispatchers.IO) {
        if (hours <= 0) emptyList()
        else app.library.excludedSince(System.currentTimeMillis() - hours * 3_600_000L).mapNotNull { (id, at) -> app.library.get(id)?.let { ExcludedTrack(it, at) } }
    }

    /** Lets an excluded track play again at once. */
    fun allowAgain(track: Track) = viewModelScope.launch(Dispatchers.IO) { app.library.allowAgain(track.id) }

    fun clearListeningHistory() = viewModelScope.launch(Dispatchers.IO) { app.library.clearHistory(); notify(app.getString(R.string.notify_history_cleared)) }

    fun exportBackup(destination: Uri) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val text = io.github.lnrdo.mytidal.data.BackupManager(app).toJson().toString(2)
            app.contentResolver.openOutputStream(destination, "wt")!!.use { it.write(text.toByteArray()) }
            notify(app.getString(R.string.notify_backup_saved))
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(app.getString(R.string.notify_backup_failed)) }
    }

    fun importBackup(source: Uri) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val text = app.contentResolver.openInputStream(source)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            val summary = io.github.lnrdo.mytidal.data.BackupManager(app).restore(JSONObject(text))
            refreshLocal()
            notify(app.getString(R.string.notify_restored, app.resources.getQuantityString(R.plurals.playlist_count, summary.playlists, summary.playlists), app.resources.getQuantityString(R.plurals.stats_listens, summary.plays, summary.plays)))
        } catch (error: IllegalArgumentException) { notify(app.getString(((error as? io.github.lnrdo.mytidal.data.BackupException)?.problem ?: Problem.BACKUP_INVALID).textRes())) }
        catch (error: Exception) { if (error is CancellationException) throw error; notify(app.getString(R.string.notify_backup_unreadable)) }
    }

    fun retryLyrics() { ui.update { it.copy(lyricsStatus = LyricsStatus.Idle, lyricsTrackId = "") }; loadLyrics() }

    fun showCredits(kind: String, id: String, title: String) {
        ui.update { it.copy(credits = CreditsUi(title)) }
        viewModelScope.launch {
            try {
                val credits = app.tidal.credits(kind, id)
                ui.update { state -> state.credits?.let { state.copy(credits = it.copy(loading = false, credits = credits)) } ?: state }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ui.update { state -> state.credits?.let { state.copy(credits = it.copy(loading = false, error = userMessage(error))) } ?: state }
            }
        }
    }
    fun dismissCredits() { ui.update { it.copy(credits = null) } }

    /** The release date and the credits of a song, for the story cards that tell them. A song without an account or a connection has none. */
    suspend fun storyDetails(track: Track): StoryDetails = withContext(Dispatchers.IO) {
        if (!app.tidal.signedIn || ui.value.settings.offline) return@withContext StoryDetails()
        val credits = runCatching { app.tidal.credits("track", track.id) }.getOrDefault(emptyList())
        val date = track.albumId.takeIf { it.isNotBlank() }?.let { runCatching { app.tidal.albumReleaseDate(it) }.getOrNull() }
        // The quality tags say the best that TIDAL has for the song, which a track from an old cache may lack.
        val tags = if (track.tags.isEmpty() && !track.isFile) runCatching { app.tidal.trackTags(track.id) }.getOrDefault(emptyList()) else emptyList()
        StoryDetails(date, credits, tags)
    }

    /** When the queue ends, keeps playing music that resembles the last track, as TIDAL's own apps do. */
    private fun continueWithSimilarMusic(player: Player) {
        val state = ui.value
        val last = state.playback.queue.lastOrNull() ?: return
        if (!state.settings.autoplay || !state.signedIn || state.settings.offline || last.isFile) return
        viewModelScope.launch {
            val known = state.playback.queue.map(Track::id).toSet()
            val similar = try { RepeatPolicy.dropRecent(app.tidal.trackRadio(last.id).filterNot { it.id in known }, Track::id, recentlyPlayed()) }
            catch (error: Exception) { if (error is CancellationException) throw error; return@launch }
            if (similar.isEmpty()) return@launch
            val first = player.mediaItemCount
            player.addMediaItems(similar.map(app.sources::unresolved))
            player.seekTo(first, 0)
            player.play()
        }
    }

    /** The ids of the tracks that played within the window of the avoid repeats setting. Empty when the setting is off. */
    /** The auto mixes that can be built from the songs that D'JAI has analysed and that this device knows. */
    suspend fun buildMixes(): List<MixCard> = withContext(Dispatchers.Default) {
        val points = DjMix.known.value.mapNotNull { (id, info) ->
            if (info.bpm == null && info.key == null && info.energy == null) null else io.github.lnrdo.mytidal.core.dj.SongPoint(id, info.bpm, info.key, info.energy, info.genre)
        }
        val tracks = HashMap<String, Track>()
        withContext(Dispatchers.IO) { for (point in points) app.library.get(point.id)?.let { tracks[point.id] = it } }
        // Only songs that the library holds can be shown and played, so the mixes are built from those.
        io.github.lnrdo.mytidal.core.dj.AutoMixes.build(points.filter { it.id in tracks }).map { mix -> MixCard(mix.kind, mix.ids.mapNotNull(tracks::get)) }
            .filter { it.tracks.size >= io.github.lnrdo.mytidal.core.dj.AutoMixes.MIN_SONGS }
    }

    private suspend fun recentlyPlayed(): Set<String> {
        val hours = ui.value.settings.avoidRepeatHours
        return if (hours <= 0) emptySet() else withContext(Dispatchers.IO) { app.library.playedSince(System.currentTimeMillis() - hours * 3_600_000L) }
    }

    fun playTrackRadio(track: Track) = accountAction {
        val radio = RepeatPolicy.dropRecent(app.tidal.trackRadio(track.id).filterNot { it.id == track.id }, Track::id, recentlyPlayed())
        if (radio.isEmpty()) notify(app.getString(R.string.notify_no_radio_track)) else play(listOf(track) + radio)
    }
    fun playArtistRadio(artistId: String) = accountAction {
        val radio = RepeatPolicy.dropRecent(app.tidal.artistRadio(artistId), Track::id, recentlyPlayed())
        if (radio.isEmpty()) notify(app.getString(R.string.notify_no_radio_artist)) else play(radio)
    }
    fun playArtistTopTracks(artistId: String, shuffle: Boolean = false) = accountAction {
        val tracks = app.tidal.artistTopTracks(artistId)
        if (tracks.isEmpty()) notify(app.getString(R.string.notify_artist_empty)) else playTracks(tracks, shuffle)
    }
    fun playMix(mixId: String, shuffle: Boolean = false) = accountAction {
        val tracks = app.tidal.mixTracks(mixId)
        if (tracks.isEmpty()) notify(app.getString(R.string.notify_mix_empty)) else playTracks(tracks, shuffle)
    }
    /** Plays [tracks] from the first one, or shuffled from a random one. Playing in order leaves shuffle as it is. */
    fun playTracks(tracks: List<Track>, shuffle: Boolean, source: String = "") {
        if (tracks.isEmpty()) return
        play(tracks, if (shuffle) tracks.indices.random() else 0, source, if (shuffle) true else null)
    }

    /** Generates an AI-curated Smart Flow stream based on taste profile and social interaction signals. */
    fun startAiFlow() = viewModelScope.launch {
        notify(app.getString(R.string.ai_flow_generating))
        val tracks = app.aiEngine.generateSmartFlow(35)
        if (tracks.isNotEmpty()) {
            play(tracks, 0, app.getString(R.string.ai_flow_title))
        } else {
            notify(app.getString(R.string.ai_flow_empty))
        }
    }

    /** Loads the playlists and folders inside a folder. The last result stays on screen until a new one arrives. */
    fun loadFolder(id: String = TidalClient.ROOT_FOLDER) = viewModelScope.launch {
        val account = app.tidal.accountId
        if (account.isBlank()) return@launch
        if (ui.value.folders[id] == null) {
            withContext(Dispatchers.IO) { app.library.cache(account, "folder:$id") }?.let { runCatching { JsonCodec.decodeReleases(it) }.getOrNull() }
                ?.let { list -> ui.update { it.copy(folders = it.folders + (id to list)) } }
        }
        if (!ui.value.signedIn || ui.value.settings.offline) return@launch
        try {
            val list = app.tidal.playlistFolder(id)
            withContext(Dispatchers.IO) { app.library.cache(account, "folder:$id", JsonCodec.encodeReleases(list)) }
            ui.update { it.copy(folders = it.folders + (id to list)) }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (ui.value.folders[id] == null) notify(userMessage(error))
        }
    }

    private suspend fun refreshFolders() { ui.value.folders.keys.plus(TidalClient.ROOT_FOLDER).forEach { loadFolder(it).join() } }

    fun createFolder(name: String) = accountAction {
        if (name.isBlank()) return@accountAction
        app.tidal.createFolder(name); refreshFolders(); notify(app.getString(R.string.notify_folder_created))
    }

    fun renameFolder(folder: Release, name: String) = accountAction {
        if (name.isBlank()) return@accountAction
        app.tidal.renameFolder(folder.id, name); refreshFolders()
    }

    /** Deletes a folder after moving its playlists to the top level, because TIDAL hides the playlists of a deleted folder. */
    fun deleteFolder(folder: Release) = accountAction {
        val inside = app.tidal.playlistFolder(folder.id)
        if (inside.any { it.type == ReleaseType.FOLDER }) { notify(app.getString(R.string.notify_folder_nested)); return@accountAction }
        inside.forEach { app.tidal.moveToFolder(it.id, TidalClient.ROOT_FOLDER) }
        app.tidal.removeFolder(folder.id)
        ui.update { it.copy(folders = it.folders - folder.id) }
        refreshFolders(); notify(app.getString(R.string.notify_folder_deleted))
    }

    fun moveToFolder(playlist: Release, folderId: String) = accountAction {
        app.tidal.moveToFolder(playlist.id, folderId); refreshFolders()
    }

    fun toggleFollow(artist: Release) = accountAction {
        val following = ui.value.artists.any { it.id == artist.id }
        app.tidal.setArtistFollowed(artist.id, !following)
        val next = if (following) ui.value.artists.filterNot { it.id == artist.id } else listOf(artist) + ui.value.artists
        ui.update { it.copy(artists = next) }
        withContext(Dispatchers.IO) { app.library.cache(app.tidal.accountId, "artists", JsonCodec.encodeReleases(next)) }
    }

    fun rememberSearch(text: String) {
        val value = text.trim()
        if (value.length < 2) return
        val next = (listOf(value) + ui.value.recentSearches.filterNot { it.equals(value, ignoreCase = true) }).take(10)
        ui.update { it.copy(recentSearches = next) }
        searchPreferences.edit().putString("recent", org.json.JSONArray(next).toString()).apply()
    }
    fun clearSearches() { ui.update { it.copy(recentSearches = emptyList()) }; searchPreferences.edit().remove("recent").apply() }

    /** Saves the queue as a playlist on the account or on the device. A queue with a local file can only go to the device. */
    fun saveQueueAsPlaylist(title: String, home: PlaylistHome = PlaylistHome.Device) = viewModelScope.launch(Dispatchers.IO) {
        val queue = ui.value.playback.queue
        if (title.isBlank() || queue.isEmpty()) return@launch
        try {
            val onAccount = home == PlaylistHome.Account && app.tidal.signedIn && !ui.value.settings.offline && queue.none(Track::isFile)
            val name = if (onAccount) {
                val playlist = app.tidal.createPlaylist(title.trim())
                ui.update { it.copy(playlists = it.playlists + playlist) }
                queue.map(Track::id).distinct().chunked(50).forEach { app.tidal.addToPlaylist(playlist.id, it) }
                playlist.title
            } else {
                val playlist = app.library.createPlaylist(title)
                queue.forEach { app.library.addToPlaylist(playlist.id, it) }
                playlist.title
            }
            notify(app.resources.getQuantityString(R.plurals.notify_queue_saved, queue.size, queue.size, name))
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(app.getString(R.string.notify_playlist_not_saved)) }
    }

    /** Tracks that were decoded from the queue, by the id of the item. Decoding JSON for every item on every player event is wasteful. */
    private val decodedTracks = HashMap<String, Track>()

    private fun updatePlayback() {
        val player = controller ?: return
        val queue = (0 until player.mediaItemCount).mapNotNull { index ->
            val item = player.getMediaItemAt(index)
            decodedTracks[item.mediaId] ?: item.mediaMetadata.extras?.getString("track")?.let {
                runCatching { JsonCodec.decodeTrack(JSONObject(it)) }.getOrNull()
            }?.also { decodedTracks[item.mediaId] = it }
        }
        if (decodedTracks.size > 400) decodedTracks.keys.retainAll(queue.map(Track::id).toSet())
        val quality = player.currentMediaItem?.localConfiguration?.tag as? String ?: queue.getOrNull(player.currentMediaItemIndex)?.quality.orEmpty()
        val next = ui.value.playback.copy(queue = queue, index = player.currentMediaItemIndex.coerceAtLeast(0),
            playing = player.isPlaying, buffering = player.playbackState == Player.STATE_BUFFERING,
            shuffle = player.shuffleModeEnabled, repeat = player.repeatMode, quality = quality, nextIndex = player.nextMediaItemIndex,
            error = if (player.playerError == null) null else ui.value.playback.error)
        if (next != ui.value.playback) ui.update { it.copy(playback = next) }
    }

    private fun persistQueue() {
        val player = controller ?: return
        preferences.edit().putString("pins", DjMix.pins.value.joinToString("\n")).putString("queue", JsonCodec.encodeTracks(ui.value.playback.queue))
            .putInt("index", player.currentMediaItemIndex.coerceAtLeast(0)).putLong("position", io.github.lnrdo.mytidal.playback.dj.SongClock.nowMs(player.currentMediaItem?.mediaId, player.currentPosition))
            .putBoolean("shuffle", player.shuffleModeEnabled).putInt("repeat", player.repeatMode).apply()
    }
    private fun restoreQueue() {
        if ((controller?.mediaItemCount ?: 0) > 0) return
        val saved = preferences.getString("queue", null) ?: return
        val tracks = runCatching { JsonCodec.decodeTracks(saved) }.getOrDefault(emptyList())
        if (tracks.isEmpty()) return
        val index = preferences.getInt("index", 0).coerceIn(tracks.indices)
        val position = preferences.getLong("position", 0)
        val shuffle = preferences.getBoolean("shuffle", false)
        val repeat = preferences.getInt("repeat", Player.REPEAT_MODE_OFF)
        controller?.let {
            // The saved queue is in the order it was shuffled to, so shuffle is set before the tracks and does not shuffle them again.
            it.shuffleModeEnabled = shuffle
            it.setMediaItems(tracks.map(app.sources::unresolved), index, position)
            it.repeatMode = repeat
            DjMix.pins.value = Pins.within(preferences.getString("pins", "").orEmpty().split('\n').filter(String::isNotEmpty), tracks.map { t -> t.id })
            ui.update { state -> state.copy(playback = state.playback.copy(source = preferences.getString("source", "").orEmpty())) }
        }
    }

    fun canEdit(release: Release): Boolean = release.type == ReleaseType.PLAYLIST &&
        (release.isDevicePlaylist || (app.tidal.signedIn && release.ownerId.isNotBlank() && release.ownerId == app.tidal.accountId))

    /** Searches TIDAL for tracks, for the sheet that adds songs to a playlist. A failed search finds nothing. */
    suspend fun searchTracks(text: String): List<Track> = try { app.tidal.search(text).tracks }
        catch (error: Exception) { if (error is CancellationException) throw error; emptyList() }

    private val playlistLock = kotlinx.coroutines.sync.Mutex()

    /** Adds a track to a playlist of the account or to a playlist made on the device. A page of the playlist that is open shows the new track. */
    fun addToPlaylist(playlist: Release, track: Track, quiet: Boolean = false) = viewModelScope.launch {
        if (!canEdit(playlist)) return@launch
        try {
            playlistLock.withLock {
                if (playlist.isDevicePlaylist) withContext(Dispatchers.IO) { app.library.addToPlaylist(playlist.id, track) }
                else {
                    if (!app.tidal.signedIn || ui.value.settings.offline) { notify(app.getString(R.string.notify_account_change)); return@withLock }
                    app.tidal.addToPlaylist(playlist.id, track.id)
                }
            }
            if (ui.value.detail?.id == playlist.id) openDetail(playlist)
            if (!quiet) notify(app.getString(R.string.notify_added_to, playlist.title))
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    /** Creates a playlist on the account or on the device and puts [initialTrack] in it. */
    fun createPlaylist(title: String, home: PlaylistHome, initialTrack: Track? = null) {
        if (home == PlaylistHome.Account && app.tidal.signedIn && initialTrack?.isFile != true) createCloudPlaylist(title, initialTrack) else createPlaylist(title, initialTrack)
    }

    fun createCloudPlaylist(title: String, initialTrack: Track? = null) = accountAction {
        val playlist = app.tidal.createPlaylist(title.trim())
        ui.update { it.copy(playlists = it.playlists + playlist) }
        initialTrack?.let { app.tidal.addToPlaylist(playlist.id, it.id) }
        notify(app.getString(R.string.notify_tidal_playlist_created))
    }

    fun addToCloudPlaylist(playlist: Release, track: Track) = accountAction {
        app.tidal.addToPlaylist(playlist.id, track.id)
        notify(app.getString(R.string.notify_added_to, playlist.title))
    }

    fun renamePlaylist(release: Release, title: String) = viewModelScope.launch {
        if (!canEdit(release) || title.isBlank()) return@launch
        try {
            if (release.isDevicePlaylist) withContext(Dispatchers.IO) { app.library.renamePlaylist(release.id, title) }
            else app.tidal.renamePlaylist(release.id, title.trim())
            val renamed = release.copy(title = title.trim())
            ui.update { it.copy(detail = renamed, playlists = it.playlists.map { playlist -> if (playlist.id == release.id) renamed else playlist }) }
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    fun removeFromPlaylist(release: Release, track: Track, index: Int) = viewModelScope.launch {
        if (!canEdit(release)) return@launch
        try {
            if (release.isDevicePlaylist) withContext(Dispatchers.IO) { app.library.removeFromPlaylist(release.id, track.id) }
            else app.tidal.removeFromPlaylist(release.id, index, track.id)
            open(release)
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    fun moveInPlaylist(release: Release, position: Int, delta: Int) = viewModelScope.launch {
        val tracks = ui.value.detailTracks
        val target = position + delta
        if (!canEdit(release) || position !in tracks.indices || target !in tracks.indices) return@launch
        try {
            if (release.isDevicePlaylist) withContext(Dispatchers.IO) { app.library.moveInPlaylist(release.id, position, target) }
            else app.tidal.moveInPlaylist(release.id, position, target, tracks[position].id)
            openDetail(release)
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    fun deletePlaylist(release: Release) = viewModelScope.launch {
        if (!canEdit(release)) return@launch
        try {
            if (release.isDevicePlaylist) withContext(Dispatchers.IO) { app.library.deletePlaylist(release.id) }
            else app.tidal.deletePlaylist(release.id)
            ui.update { it.copy(playlists = it.playlists.filterNot { playlist -> playlist.id == release.id }) }
            closeDetail()
        } catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }

    fun favoriteAlbum(release: Release) = accountAction {
        val saved = ui.value.albums.any { it.id == release.id }
        app.tidal.setAlbumFavorite(release.id, !saved)
        ui.update { it.copy(albums = if (saved) it.albums.filterNot { album -> album.id == release.id } else listOf(release) + it.albums) }
    }

    fun favoritePlaylist(release: Release) = accountAction {
        val saved = ui.value.playlists.any { it.id == release.id }
        app.tidal.setPlaylistFavorite(release.id, !saved)
        ui.update { it.copy(playlists = if (saved) it.playlists.filterNot { playlist -> playlist.id == release.id } else listOf(release) + it.playlists) }
    }

    private fun accountAction(action: suspend () -> Unit) = viewModelScope.launch {
        if (!app.tidal.signedIn || ui.value.settings.offline) { notify(app.getString(R.string.notify_account_change)); return@launch }
        try { action() }
        catch (error: Exception) { if (error is CancellationException) throw error; notify(userMessage(error)) }
    }
    private fun userMessage(error: Exception): String = app.problemText(error)
    private companion object {
        const val MISSING_LYRICS_MS = 7 * 24 * 3600_000L
        /** The songs that follow a song chosen in a search, when Autoplay is on. */
        const val SIMILAR_AFTER_SEARCH = 25
    }

    override fun onCleared() {
        if (networkCallbackRegistered) runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        persistQueue(); MediaController.releaseFuture(controllerFuture); super.onCleared()
    }
}
