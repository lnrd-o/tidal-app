package io.github.lnrdo.mytidal.data

import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.core.AudioQuality
import io.github.lnrdo.mytidal.core.JsonCodec
import io.github.lnrdo.mytidal.core.Problem
import io.github.lnrdo.mytidal.core.dj.BeatMark
import org.json.JSONArray
import org.json.JSONObject

/** A backup file that cannot be restored. [problem] tells the app which sentence to show. */
class BackupException(val problem: Problem, message: String) : IllegalArgumentException(message)

/**
 * Saves and restores what lives only on the device: settings, device playlists and listening history.
 * TIDAL data stays in the account, and account tokens, downloads and imported files are never included.
 */
@UnstableApi
class BackupManager(private val app: OpenTuneApp) {
    data class Summary(val playlists: Int, val plays: Int)

    fun toJson(): JSONObject {
        val settings = app.settings.state.value
        return JSONObject().apply {
            put("format", "opentune-backup"); put("version", 1); put("createdAt", System.currentTimeMillis())
            put("settings", JSONObject().apply {
                put("quality", settings.quality.name); put("mobileQuality", settings.mobileQuality.name); put("downloadOnWifi", settings.downloadOnWifi)
                put("normalization", settings.normalization); put("bitPerfect", settings.bitPerfect)
                put("downloadSaved", settings.downloadSaved); put("downloadPlayed", settings.downloadPlayed); put("scrobble", settings.scrobble); put("scrobbleServer", settings.scrobbleServer)
            })
            put("playlists", JSONArray().apply {
                app.library.playlists().forEach { playlist ->
                    // Imported files cannot be restored on another install, so only TIDAL tracks are kept.
                    val tracks = app.library.playlistTracks(playlist.id).filterNot { it.isFile }
                    put(JSONObject().put("title", playlist.title).put("tracks", JSONArray(tracks.map(JsonCodec::encodeTrack))))
                }
            })
            put("hotCues", JSONObject().apply {
                app.library.allHotCues().forEach { (id, cues) ->
                    if (!id.startsWith("local:")) put(id, JSONArray(cues.map { JSONObject().put("slot", it.slot).put("atMs", it.atMs).put("name", it.name).put("mark", it.mark) }))
                }
            })
            put("beatMarks", BeatMarkBackup.encode(app.library.allMarks()))
            put("plays", JSONArray().apply {
                app.library.exportPlays().filterNot { it.track.isFile }.forEach {
                    put(JSONObject().put("track", JsonCodec.encodeTrack(it.track)).put("playedAt", it.playedAt).put("listenedMs", it.listenedMs))
                }
            })
        }
    }

    /** Merges a backup into this install. Existing playlists with the same name receive only the tracks they lack. */
    fun restore(json: JSONObject): Summary {
        if (json.optString("format") != "opentune-backup") throw BackupException(Problem.BACKUP_INVALID, "This file is not an OpenTune backup.")
        if (json.optInt("version") !in 1..1) throw BackupException(Problem.BACKUP_TOO_NEW, "This backup comes from a newer version of OpenTune.")
        json.optJSONObject("settings")?.let { values ->
            app.settings.update { current ->
                fun quality(name: String, fallback: AudioQuality) = runCatching { AudioQuality.valueOf(values.getString(name)) }.getOrDefault(fallback)
                current.copy(
                    quality = quality("quality", current.quality), mobileQuality = quality("mobileQuality", current.mobileQuality),
                    downloadOnWifi = values.optBoolean("downloadOnWifi", current.downloadOnWifi),
                    normalization = values.optString("normalization", current.normalization),
                    bitPerfect = values.optBoolean("bitPerfect", current.bitPerfect), downloadSaved = values.optBoolean("downloadSaved", values.optBoolean("keepFavoritesOffline", current.downloadSaved)),
                    downloadPlayed = values.optBoolean("downloadPlayed", current.downloadPlayed),
                    scrobble = values.optBoolean("scrobble", current.scrobble), scrobbleServer = values.optString("scrobbleServer", current.scrobbleServer),
                )
            }
        }
        var playlists = 0
        json.optJSONArray("playlists")?.let { array ->
            for (index in 0 until array.length()) {
                val entry = array.getJSONObject(index)
                val title = entry.getString("title")
                val existing = app.library.playlists().firstOrNull { it.title == title }
                val playlist = existing ?: app.library.createPlaylist(title)
                val present = existing?.trackIds.orEmpty().toSet()
                val tracks = entry.optJSONArray("tracks")
                if (tracks != null) for (position in 0 until tracks.length()) {
                    val track = JsonCodec.decodeTrack(tracks.getJSONObject(position))
                    if (track.id !in present) app.library.addToPlaylist(playlist.id, track)
                }
                playlists++
            }
        }
        // A cue that is here already stays: the backup only fills the empty slots.
        json.optJSONObject("hotCues")?.let { songs ->
            for (id in songs.keys()) {
                val cues = songs.optJSONArray(id) ?: continue
                for (i in 0 until cues.length()) cues.optJSONObject(i)?.let { c ->
                    val slot = c.optInt("slot", -1)
                    if (slot in 0 until io.github.lnrdo.mytidal.core.dj.HotCues.SLOTS && c.optLong("atMs", -1) >= 0)
                        app.library.saveHotCue(id, io.github.lnrdo.mytidal.core.dj.HotCue(slot, c.getLong("atMs"), c.optString("name").take(24), c.optInt("mark", slot)), replace = false)
                }
            }
        }
        // For each place of a song the later mark stays, and the beats that are known are counted from it at once.
        for ((id, marks) in BeatMarkBackup.decode(json.optJSONObject("beatMarks"))) kotlinx.coroutines.runBlocking { app.beats.restoreMarks(id, marks) }
        val plays = json.optJSONArray("plays")?.let { array ->
            app.library.importPlays((0 until array.length()).map { position ->
                array.getJSONObject(position).let { LibraryStore.PlayEntry(JsonCodec.decodeTrack(it.getJSONObject("track")), it.getLong("playedAt"), it.getLong("listenedMs")) }
            })
        } ?: 0
        return Summary(playlists, plays)
    }
}

/** The places where the listener said "this is the one", as they are written in a backup. Files of the device cannot be restored, so theirs are left out. */
object BeatMarkBackup {
    fun encode(all: Map<String, List<BeatMark>>): JSONObject = JSONObject().apply {
        for ((id, marks) in all) if (!id.startsWith("local:")) put(id, JSONArray(marks.map {
            JSONObject().put("beat1Ms", it.atMs).put("source", BeatMark.SOURCE).put("annotation", it.annotation).put("markedAt", it.markedAt)
        }))
    }

    fun decode(json: JSONObject?): Map<String, List<BeatMark>> = buildMap {
        for (id in json?.keys() ?: return@buildMap) {
            val list = json.optJSONArray(id) ?: continue
            put(id, (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optLong("beat1Ms", -1) >= 0 }.map { BeatMark(it.getLong("beat1Ms"), it.optLong("markedAt"), it.optInt("annotation", 1)) })
        }
    }
}
