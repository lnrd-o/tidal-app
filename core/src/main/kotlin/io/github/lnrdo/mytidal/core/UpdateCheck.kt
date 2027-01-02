package io.github.lnrdo.mytidal.core

import org.json.JSONArray

/**
 * A published release of the app: its version without the leading "v", the address of its page and, when it carries one, the APK that the app can download itself:
 * its address, its size in bytes and its SHA-256 (both optional), and the release notes.
 */
data class ReleaseNotice(
    val version: String, val url: String, val apkUrl: String? = null, val apkSize: Long = 0, val sha256: String? = null, val notes: String = "",
)

/** Finds out whether a newer release exists, from the list of releases that GitHub returns. */
object UpdateCheck {
    /** The newest release in [json] that is neither a draft nor a prerelease, or null when the list holds none. */
    fun newest(json: String): ReleaseNotice? {
        val releases = runCatching { JSONArray(json) }.getOrNull() ?: return null
        return (0 until releases.length()).map(releases::getJSONObject)
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") && it.optString("tag_name").isNotBlank() && it.optString("html_url").isNotBlank() }
            .map { notice(it) }
            .filter { parts(it.version) != null }
            .maxWithOrNull { a, b -> compare(parts(a.version)!!, parts(b.version)!!) }
    }

    private val hash = Regex("""(?i)sha-?256\W{0,6}([0-9a-f]{64})""")

    /** The release with its APK: the first asset that ends in .apk, with the SHA-256 that GitHub gives it ("digest") or that the notes carry. */
    private fun notice(release: org.json.JSONObject): ReleaseNotice {
        val notes = release.optString("body").takeIf { it != "null" }.orEmpty()
        val assets = release.optJSONArray("assets")
        val asset = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", true) && it.optString("browser_download_url").startsWith("http") }
        val digest = asset?.optString("digest")?.removePrefix("sha256:")?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        return ReleaseNotice(release.getString("tag_name").removePrefix("v"), release.getString("html_url"), asset?.optString("browser_download_url"), asset?.optLong("size") ?: 0L,
            digest ?: hash.find(notes)?.groupValues?.get(1)?.lowercase(), notes)
    }

    /** Whether [candidate] is a later version than [current]. A version that cannot be read is never later. */
    fun isNewer(current: String, candidate: String): Boolean {
        val a = parts(current) ?: return false
        val b = parts(candidate) ?: return false
        return compare(b, a) > 0
    }

    /** The numbers of a version. A test version such as 0.7.1-rc1 has none, so it is never offered. */
    private fun parts(version: String): List<Int>? =
        version.removePrefix("v").takeIf { '-' !in it && '+' !in it }?.split('.')?.map { it.toIntOrNull() ?: return null }?.takeIf { it.isNotEmpty() }

    private fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val difference = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (difference != 0) return difference
        }
        return 0
    }
}
