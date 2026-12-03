package io.github.lnrdo.mytidal.playback

import io.github.lnrdo.mytidal.R
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.JsonCodec
import io.github.lnrdo.mytidal.core.Release
import io.github.lnrdo.mytidal.core.ReleaseType
import io.github.lnrdo.mytidal.core.Track

/**
 * The library that cars and Bluetooth devices can browse: recent plays, saved tracks, playlists, albums, artists, downloads and the songs with stems.
 * Lists come from the device cache first, so browsing works without a connection. A car draws only what this tree describes (folders, songs, titles, covers,
 * groups and small marks), so everything that it shows is here.
 */
@UnstableApi
class BrowseTree(private val app: OpenTuneApp) {
    fun root(): MediaItem = folder(ROOT, app.getString(R.string.app_name))

    fun isFolder(id: String) = id == ROOT || id in TOP || id in LIBRARY_PARTS || id.startsWith("album:") || id.startsWith("playlist:") || id.startsWith("lp:") || id.startsWith("artist:")

    /** Entries that stand for a whole list of songs, which the queue takes in place of the entry itself. */
    fun isSpecial(id: String) = id == FLOW || id.startsWith(SHUFFLE)

    /** Whether [id] is a song that can be queued: not a folder and not a whole-list entry. */
    fun isTrackId(id: String) = !isFolder(id) && !isSpecial(id)

    fun item(id: String): MediaItem? = when {
        id == ROOT -> root()
        id in TOP || id in LIBRARY_PARTS -> tab(id)
        id == FLOW -> flowItem()
        id.startsWith(SHUFFLE) -> shuffleItem(id.removePrefix(SHUFFLE))
        id.startsWith("album:") || id.startsWith("playlist:") || id.startsWith("lp:") || id.startsWith("artist:") -> folder(id, id.substringAfter(':'))
        else -> app.library.get(id)?.let(app.sources::unresolved)
    }

    suspend fun children(parentId: String): List<MediaItem> = when {
        // A car shows the first four folders of the root as tabs, so the root has four, each with its icon.
        parentId == ROOT -> TOP.map(::tab)
        parentId == LIBRARY -> LIBRARY_PARTS.map(::tab)
        // The first entry plays songs picked for the listener, one after another, from the first screen of the tab.
        parentId == RECENT -> listOf(flowItem()) + tracks(app.library.recent())
        parentId == FAVORITES -> withShuffle(parentId, tracks((app.library.favorites() + cached("favorites")).distinctBy(Track::id)))
        parentId == DOWNLOADS -> withShuffle(parentId, tracks(app.library.localTracks()))
        parentId == STEMS -> withShuffle(parentId, tracks(app.stems.store.list().mapNotNull { it.track }))
        parentId == ALBUMS -> releases("albums", "album")
        parentId == ARTISTS -> releases("artists", "artist")
        parentId == PLAYLISTS -> app.library.playlists().map {
            folder("lp:${it.id}", it.title, app.resources.getQuantityString(R.plurals.track_count, it.trackIds.size, it.trackIds.size), group = app.getString(R.string.car_group_local))
        } + releases("playlists", "playlist", app.getString(R.string.car_group_tidal))
        parentId.startsWith("album:") -> {
            val id = parentId.removePrefix("album:")
            withShuffle(parentId, tracks(if (online()) runCatching { app.tidal.allTracks(Release(id, "", "", type = ReleaseType.ALBUM)) }.getOrDefault(emptyList())
                else app.library.localTracks().filter { it.albumId == id }))
        }
        parentId.startsWith("playlist:") -> withShuffle(parentId, tracks(if (online()) runCatching { app.tidal.allTracks(Release(parentId.removePrefix("playlist:"), "", "", type = ReleaseType.PLAYLIST)) }.getOrDefault(emptyList()) else emptyList()))
        parentId.startsWith("lp:") -> withShuffle(parentId, tracks(app.library.playlistTracks(parentId.removePrefix("lp:"))))
        parentId.startsWith("artist:") -> withShuffle(parentId, tracks(if (online()) runCatching { app.tidal.artistTopTracks(parentId.removePrefix("artist:")) }.getOrDefault(emptyList()) else emptyList()))
        else -> emptyList()
    }

    /** The songs behind a whole-list entry: the songs of the list in random order, or songs that the app picks for the listener. */
    suspend fun expand(id: String): List<MediaItem> = when {
        id == FLOW -> tracks(runCatching { app.aiEngine.generateSmartFlow(FLOW_SONGS) }.getOrDefault(emptyList()))
        id.startsWith(SHUFFLE) -> children(id.removePrefix(SHUFFLE)).filter { isTrackId(it.mediaId) }.shuffled()
        else -> emptyList()
    }

    /** The results of a search, in groups that a car shows under their titles: songs, then albums, artists and playlists. */
    suspend fun search(query: String): List<MediaItem> {
        val local = (app.library.localTracks() + app.library.favorites() + app.library.recent()).filter {
            it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
        }
        val found = if (online()) runCatching { app.tidal.search(query) }.getOrNull() else null
        val songs = tracks((local + found?.tracks.orEmpty()).distinctBy(Track::id).take(MAX_SEARCH_RESULTS)).map { grouped(it, app.getString(R.string.label_tracks)) }
        fun folders(list: List<Release>, prefix: String, group: Int) = list.take(MAX_SEARCH_FOLDERS).map {
            folder("$prefix:${it.id}", it.title, it.artist.ifBlank { null }, it.artwork, group = app.getString(group))
        }
        return songs + folders(found?.albums.orEmpty(), "album", R.string.label_albums) + folders(found?.artists.orEmpty(), "artist", R.string.label_artists) +
            folders(found?.playlists.orEmpty(), "playlist", R.string.label_playlists)
    }

    /** Replaces a bare request from a controller by the full queue item. */
    fun resolve(item: MediaItem): MediaItem {
        if (item.localConfiguration != null) return item
        return app.library.get(item.mediaId)?.let(app.sources::unresolved) ?: item
    }

    private fun topTitle(id: String): String = app.getString(when (id) {
        RECENT -> R.string.home_recently_played
        FAVORITES -> R.string.library_saved_tracks
        ALBUMS -> R.string.label_albums
        ARTISTS -> R.string.label_artists
        PLAYLISTS -> R.string.label_playlists
        LIBRARY -> R.string.car_tab_library
        STEMS -> R.string.car_stems
        else -> R.string.nav_device
    })

    /** A folder of the root or of the library, with its icon, and the way that its content is shown: albums, artists and playlists as a grid, songs as a list. */
    private fun tab(id: String): MediaItem {
        val icon = when (id) {
            RECENT -> R.drawable.ic_tab_recent
            FAVORITES -> R.drawable.ic_tab_saved
            PLAYLISTS -> R.drawable.ic_tab_playlists
            else -> R.drawable.ic_tab_library
        }
        val grid = id == ALBUMS || id == ARTISTS || id == PLAYLISTS || id == LIBRARY
        return folder(id, topTitle(id), artwork = "android.resource://${app.packageName}/$icon", grid = grid)
    }

    private fun online() = app.tidal.signedIn && !app.settings.state.value.offline

    private fun cached(kind: String): List<Track> = app.library.cache(app.tidal.accountId, kind)?.let { runCatching { JsonCodec.decodeTracks(it) }.getOrNull() }.orEmpty()

    private fun releases(kind: String, prefix: String, group: String? = null): List<MediaItem> =
        app.library.cache(app.tidal.accountId, kind)?.let { runCatching { JsonCodec.decodeReleases(it) }.getOrNull() }.orEmpty().map {
            folder("$prefix:${it.id}", it.title, it.artist.ifBlank { null }, it.artwork, group = group)
        }

    private fun tracks(list: List<Track>): List<MediaItem> {
        val capped = list.take(MAX_TRACKS)
        app.library.saveAll(capped)
        return capped.map(app.sources::unresolved)
    }

    /** The songs with an entry before them that plays them all in random order. A list of one song needs none. */
    private fun withShuffle(parentId: String, songs: List<MediaItem>): List<MediaItem> = if (songs.size > 1) listOf(shuffleItem(parentId)) + songs else songs

    private fun shuffleItem(parentId: String) = MediaItem.Builder().setMediaId(SHUFFLE + parentId).setMediaMetadata(
        MediaMetadata.Builder().setTitle(app.getString(R.string.car_shuffle)).setArtworkUri(Uri.parse("android.resource://${app.packageName}/${R.drawable.ic_car_shuffle}"))
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()

    private fun flowItem() = MediaItem.Builder().setMediaId(FLOW).setMediaMetadata(
        MediaMetadata.Builder().setTitle(app.getString(R.string.car_flow)).setSubtitle(app.getString(R.string.car_flow_text))
            .setArtworkUri(Uri.parse("android.resource://${app.packageName}/${R.drawable.ic_car_spectrum}"))
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()

    /** [item] under the title [group], for a car that sorts a list into groups. */
    private fun grouped(item: MediaItem, group: String): MediaItem {
        val extras = android.os.Bundle(item.mediaMetadata.extras ?: android.os.Bundle()).apply { putString(GROUP_TITLE, group) }
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    private fun folder(id: String, title: String, subtitle: String? = null, artwork: String? = null, grid: Boolean = false, group: String? = null) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtworkUri(artwork?.let(Uri::parse)).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).setExtras(contentStyle(grid).apply { if (group != null) putString(GROUP_TITLE, group) }).build()).build()

    companion object {
        /** The hints that a car reads to show folders and songs as a grid or as a list, and to sort a list into groups. */
        private const val STYLE_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val STYLE_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val GROUP_TITLE = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
        private const val STYLE_LIST = 1
        private const val STYLE_GRID = 2

        fun contentStyle(grid: Boolean) = android.os.Bundle().apply {
            putInt(STYLE_BROWSABLE, if (grid) STYLE_GRID else STYLE_LIST)
            putInt(STYLE_PLAYABLE, STYLE_LIST)
        }

        /** The extras of the root: the car may search, albums and playlists are a grid, and songs a list. */
        fun rootExtras() = contentStyle(true).apply { putBoolean("android.media.browse.SEARCH_SUPPORTED", true) }

        const val ROOT = "root"
        const val RECENT = "recent"
        const val FAVORITES = "favorites"
        const val ALBUMS = "albums"
        const val ARTISTS = "artists"
        const val PLAYLISTS = "playlists"
        const val DOWNLOADS = "downloads"
        const val STEMS = "stems"
        const val LIBRARY = "library"
        /** The entry that plays songs picked for the listener, and the start of the entries that shuffle a folder (followed by the folder's id). */
        const val FLOW = "flow"
        const val SHUFFLE = "shuffle:"
        private val TOP = listOf(RECENT, FAVORITES, PLAYLISTS, LIBRARY)
        private val LIBRARY_PARTS = listOf(ALBUMS, ARTISTS, DOWNLOADS, STEMS)
        private const val MAX_TRACKS = 300
        private const val MAX_SEARCH_RESULTS = 30
        private const val MAX_SEARCH_FOLDERS = 8
        private const val FLOW_SONGS = 35
    }
}
