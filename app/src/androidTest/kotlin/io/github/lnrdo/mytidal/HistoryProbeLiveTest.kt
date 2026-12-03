package io.github.lnrdo.mytidal

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Opt-in: asks TIDAL, with the account of the phone, for the pages that may hold the listening history (the "My Most Listened" mixes of the year and of each month),
 * and writes what comes back to the files folder of the app (history-probe), so that the answer can be read before code is written against it.
 *
 *     adb shell am instrument -w -e class io.github.lnrdo.mytidal.HistoryProbeLiveTest -e liveAccount true io.github.lnrdo.mytidal.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class HistoryProbeLiveTest {
    @get:Rule val account = LiveAccount.rule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as OpenTuneApp

    /** Every object of [value] that has a "mixType", wherever it is in the page. */
    private fun mixes(value: Any?, into: MutableList<JSONObject>) {
        when (value) {
            is JSONObject -> { if (value.has("mixType") || value.optString("type").endsWith("_MIX")) { if (!value.has("mixType")) value.put("mixType", value.optString("type")); into += value }; value.keys().forEach { mixes(value.opt(it), into) } }
            is JSONArray -> for (i in 0 until value.length()) mixes(value.opt(i), into)
        }
    }

    @Test fun dumpsThePagesThatMayHoldTheListeningHistory() = runBlocking {
        val folder = File(app.filesDir, "history-probe").apply { deleteRecursively(); mkdirs() }
        val summary = StringBuilder()
        val seen = LinkedHashMap<String, JSONObject>()
        for (path in listOf("pages/my_collection_my_mixes", "pages/mymixes", "pages/home", "pages/for_you")) {
            val name = path.substringAfter('/')
            runCatching { app.tidal.pageJson(path) }
                .onSuccess { page ->
                    File(folder, "$name.json").writeText(page.toString(1))
                    val found = ArrayList<JSONObject>(); mixes(page, found)
                    summary.appendLine("$path: ${found.size} mixes with a type")
                    found.forEach { mix -> summary.appendLine("  ${mix.optString("mixType")}  id=${mix.optString("id")}  title=${mix.optJSONObject("titleTextInfo")?.optString("text") ?: mix.optString("title")}"); seen.putIfAbsent(mix.optString("id"), mix) }
                }
                .onFailure { File(folder, "$name.error.txt").writeText(it.toString()); summary.appendLine("$path: $it") }
        }
        // The pages hold only the first mixes of each list: the full lists come from the data path of each module, and more pages may hold the history.
        val dataPaths = LinkedHashSet<String>()
        fun collect(value: Any?) {
            when (value) {
                is JSONObject -> {
                    if (value.optString("type").contains("MIX")) value.optJSONObject("pagedList")?.optString("dataApiPath")?.takeIf { it.isNotBlank() }?.let(dataPaths::add)
                    value.keys().forEach { collect(value.opt(it)) }
                }
                is JSONArray -> for (i in 0 until value.length()) collect(value.opt(i))
            }
        }
        for (name in listOf("my_collection_my_mixes", "for_you")) File(folder, "$name.json").takeIf { it.isFile }?.let { collect(JSONObject(it.readText())) }
        for (path in dataPaths) runCatching { app.tidal.moduleItems(path, 0, 100) }
            .onSuccess { data ->
                File(folder, "data-" + path.substringAfterLast('/').take(12) + ".json").writeText(data.toString(1))
                val found = ArrayList<JSONObject>(); mixes(data, found)
                summary.appendLine("$path: ${found.size} mixes, types " + found.map { it.optString("mixType") }.groupingBy { it }.eachCount())
                found.forEach { seen.putIfAbsent(it.optString("id"), it) }
            }
            .onFailure { summary.appendLine("$path: $it") }
        val candidates = listOf("my_collection_history", "history", "my_history", "my_collection_my_history", "my_collection_mixes", "my_collection_history_mixes", "history_mixes", "my_collection",
            "my_collection_recent_activity", "my_collection_recently_played", "my_most_listened", "most_listened", "rewind", "recap", "explore", "mymusic", "my_music", "mixes", "my_mixes",
            "for_you_mixes", "your_history", "my_collection_your_history", "history_mix", "listening_history", "my_activity")
        for (name in candidates) runCatching { app.tidal.pageJson("pages/$name") }
            .onSuccess { page ->
                File(folder, "cand-$name.json").writeText(page.toString(1))
                val found = ArrayList<JSONObject>(); mixes(page, found)
                val titles = page.optJSONArray("rows")?.let { rows -> (0 until rows.length()).flatMap { r -> rows.getJSONObject(r).optJSONArray("modules")?.let { m -> (0 until m.length()).map { m.getJSONObject(it).optString("type") + ":" + m.getJSONObject(it).optString("title") } }.orEmpty() } }.orEmpty()
                summary.appendLine("pages/$name: OK, ${found.size} typed mixes, modules $titles")
                found.forEach { seen.putIfAbsent(it.optString("id"), it) }
            }
            .onFailure { summary.appendLine("pages/$name: ${it.message}") }
        // Other versions of the API, asked directly with the token of the session: the status and the start of each answer.
        val session = app.sessions.read()
        if (session != null) {
            val country = session.country; val user = session.userId
            val urls = listOf(
                "https://api.tidal.com/v2/home/feed/STATIC?countryCode=$country&locale=en_US&deviceType=BROWSER&platform=WEB&limit=50",
                "https://api.tidal.com/v2/my-collection/mixes?countryCode=$country&limit=50", "https://api.tidal.com/v2/my-collection/mixes/minimal?countryCode=$country&limit=50",
                "https://api.tidal.com/v2/favorites/mixes?countryCode=$country&limit=50", "https://api.tidal.com/v2/history/mixes?countryCode=$country",
                "https://api.tidal.com/v1/users/$user/mixes?countryCode=$country&limit=50", "https://api.tidal.com/v1/users/$user/history?countryCode=$country&limit=50",
                "https://api.tidal.com/v1/users/$user/mixes/history?countryCode=$country", "https://api.tidal.com/v1/pages/my_collection_my_mixes?countryCode=$country&locale=en_US&deviceType=BROWSER",
                "https://api.tidal.com/v2/rewind?countryCode=$country", "https://api.tidal.com/v2/user-recap?countryCode=$country",
            )
            for ((i, url) in urls.withIndex()) runCatching {
                app.http.newCall(okhttp3.Request.Builder().url(url).header("Authorization", "Bearer ${session.accessToken}").build()).execute().use { response ->
                    val body = response.body.string()
                    if (response.isSuccessful) File(folder, "raw-$i.json").writeText(body)
                    summary.appendLine("${url.substringBefore('?').removePrefix("https://api.tidal.com/")}: HTTP ${response.code} ${body.take(160).replace("\n", " ")}")
                    if (response.isSuccessful) { val found = ArrayList<JSONObject>(); runCatching { mixes(JSONObject(body), found) }; found.forEach { seen.putIfAbsent(it.optString("id"), it) }; summary.appendLine("   typed mixes: " + found.map { it.optString("mixType") }.groupingBy { it }.eachCount()) }
                }
            }.onFailure { summary.appendLine("$url: $it") }
        }
        // Playlists of the account whose names speak of a history, and the home feed of the newer API with other parameters.
        runCatching { app.tidal.allPlaylists() }.onSuccess { list ->
            summary.appendLine("playlists of the account: ${list.size}; with history in the name: " + list.filter { Regex("listen|history|rewind|recap|most", RegexOption.IGNORE_CASE).containsMatchIn(it.title) }.joinToString { it.title })
        }
        if (session != null) {
            val country = session.country
            for (extra in listOf("&deviceType=PHONE&platform=ANDROID", "&deviceType=BROWSER&platform=WEB&locale=en_US", "&deviceType=PHONE&locale=en_US", "&deviceType=PHONE&platform=ANDROID&locale=en_US&limit=30")) runCatching {
                val url = "https://api.tidal.com/v2/home/feed/STATIC?countryCode=$country$extra"
                app.http.newCall(okhttp3.Request.Builder().url(url).header("Authorization", "Bearer ${session.accessToken}").header("x-tidal-client-version", "2025.7.16").build()).execute().use { response ->
                    val body = response.body.string()
                    summary.appendLine("home feed $extra: HTTP ${response.code} ${body.take(200).replace("\n", " ")}")
                    if (response.isSuccessful) { File(folder, "feed-${extra.hashCode()}.json").writeText(body); val found = ArrayList<JSONObject>(); runCatching { mixes(JSONObject(body), found) }; summary.appendLine("   typed mixes: " + found.map { it.optString("mixType") }.groupingBy { it }.eachCount()) }
                }
            }
        }
        // The home feed comes in pages, each with the cursor of the next: every module id, to see whether a history is among them.
        if (session != null) runCatching {
            var cursor: String? = null
            for (page in 0 until 12) {
                val url = "https://api.tidal.com/v2/home/feed/STATIC?countryCode=${session.country}&deviceType=BROWSER&platform=WEB&locale=en_US" + (cursor?.let { "&cursor=$it" } ?: "")
                val body = app.http.newCall(okhttp3.Request.Builder().url(url).header("Authorization", "Bearer ${session.accessToken}").header("x-tidal-client-version", "2025.7.16").build()).execute().use { response -> if (response.isSuccessful) response.body.string() else { summary.appendLine("feed page $page: HTTP ${response.code}"); null } } ?: break
                File(folder, "feedpage-$page.json").writeText(body)
                val json = JSONObject(body)
                val items = json.optJSONArray("items")
                summary.appendLine("feed page $page: " + (0 until (items?.length() ?: 0)).joinToString { i -> items!!.getJSONObject(i).let { it.optString("moduleId") + "(" + it.optString("title") + ")" } })
                cursor = json.optJSONObject("page")?.optString("cursor")?.takeIf { it.isNotBlank() && it != "null" } ?: break
            }
        }.onFailure { summary.appendLine("feed pages: $it") }
        // The whole list of the listening history: the view-all of the module, page by page.
        if (session != null) runCatching {
            var cursor: String? = null
            for (page in 0 until 6) {
                val url = "https://api.tidal.com/v2/home/pages/HISTORY_MIXES/view-all?countryCode=${session.country}&deviceType=BROWSER&platform=WEB&locale=en_US" + (cursor?.let { "&cursor=$it" } ?: "")
                val body = app.http.newCall(okhttp3.Request.Builder().url(url).header("Authorization", "Bearer ${session.accessToken}").header("x-tidal-client-version", "2025.7.16").build()).execute().use { response ->
                    if (response.isSuccessful) response.body.string() else { summary.appendLine("view-all page $page: HTTP ${response.code} ${response.body.string().take(160)}"); null }
                } ?: break
                File(folder, "viewall-$page.json").writeText(body)
                val json = JSONObject(body)
                val found = ArrayList<JSONObject>(); mixes(json, found)
                summary.appendLine("view-all page $page: ${found.size} mixes " + found.map { it.optString("mixType") }.groupingBy { it }.eachCount())
                found.forEach { seen.putIfAbsent(it.optString("id"), it) }
                cursor = json.optJSONObject("page")?.optString("cursor")?.takeIf { it.isNotBlank() && it != "null" } ?: break
            }
        }.onFailure { summary.appendLine("view-all: $it") }
        // The first songs of each history mix, to see what a month holds and in what order.
        for ((id, mix) in seen) {
            if (!mix.optString("mixType").startsWith("HISTORY")) continue
            runCatching { app.tidal.mixTracks(id) }
                .onSuccess { tracks -> summary.appendLine("items of $id (${mix.optString("mixType")}, updated ${java.time.Instant.ofEpochMilli(mix.optJSONObject("data")?.optLong("updated") ?: mix.optLong("updated"))}): ${tracks.size} songs, first: " + tracks.take(10).joinToString(" | ") { it.artist + " - " + it.title }) }
                .onFailure { summary.appendLine("items of $id: $it") }
        }
        File(folder, "summary.txt").writeText(summary.toString())
    }
}
