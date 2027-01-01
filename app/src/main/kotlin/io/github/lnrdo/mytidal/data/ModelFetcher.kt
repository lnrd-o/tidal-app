package io.github.lnrdo.mytidal.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** Fetches one file of a model. A file that was cut is resumed, and one that is not whole, or is not the one that was asked for, is never kept. */
object ModelFetcher {
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(1 shl 16); while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Runs until the file is at [target]. [progress] is told how many bytes of it there are; when it throws, the fetching stops and what there is can be resumed. */
    fun fetch(http: OkHttpClient, url: String, target: File, size: Long, sha256: String, progress: (Long) -> Unit) {
        target.parentFile?.mkdirs()
        if (target.isFile && target.length() == size) return
        val part = File(target.path + ".part")
        for (attempt in 0..1) {
            val have = part.length()
            val request = Request.Builder().url(url).header("User-Agent", "OpenTune").apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            val again = http.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                if (response.code == 416) { part.delete(); return@use true }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val resumed = response.code == 206 && have > 0
                var done = if (resumed) have else 0L
                var shown = 0L
                FileOutputStream(part, resumed).use { out ->
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read); done += read
                            val now = System.nanoTime()
                            if (now - shown > 200_000_000L) { shown = now; progress(done) }
                        }
                    }
                }
                false
            }
            if (!again) break
        }
        if (part.length() != size || sha256(part) != sha256) { part.delete(); throw IOException("the file is not whole") }
        if (!part.renameTo(target)) throw IOException("rename")
    }
}
