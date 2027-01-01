package io.github.lnrdo.mytidal.stems

import android.net.Uri
import io.github.lnrdo.mytidal.OpenTuneApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Fetches the stem models from the release that carries them (the list, with the size and SHA-256 of each file, is in assets/stems_models.json). A file that was cut
 * is resumed, and a file that is not whole or is not the one that the list names is never kept. It runs in the app, not in the sheet, so closing the sheet does not
 * stop it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class StemDownloader(private val app: OpenTuneApp) {
    class Entry(val path: String, val asset: String, val size: Long, val sha256: String)

    sealed interface State {
        data object Idle : State
        data class Downloading(val model: StemModel, val done: Long, val total: Long) : State
        data class Failed(val model: StemModel, val detail: String) : State
    }

    private val mutable = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutable.asStateFlow()
    private val count = MutableStateFlow(0)

    /** Goes up each time a model has been fetched, so that what depends on the files installed looks again. */
    val finished: StateFlow<Int> = count.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val list: JSONObject by lazy { JSONObject(app.assets.open("stems_models.json").use { it.readBytes().decodeToString() }) }

    /** The files of [model] in the release. Both is the two networks that it asks for. */
    fun entries(model: StemModel): List<Entry> = when (model) {
        StemModel.BOTH -> entries(StemModel.SPLEETER) + entries(StemModel.OPEN_UNMIX)
        else -> list.getJSONObject("models").optJSONArray(model.id)?.let { array ->
            (0 until array.length()).map { array.getJSONObject(it) }.map { Entry(it.getString("path"), it.getString("asset"), it.getLong("size"), it.getString("sha256")) }
        }.orEmpty()
    }

    /** The bytes that [model] takes on the device, as the release says. */
    fun size(model: StemModel): Long = entries(model).sumOf { it.size }

    /** The bytes of [model] that are not on the device yet. */
    fun missing(model: StemModel): Long = entries(model).filter { File(File(app.filesDir, "stems"), it.path).length() != it.size }.sumOf { it.size }

    /** Installs the file at [uri] as [model]. The file takes its place only when it is whole. */
    suspend fun import(model: StemModel, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val target = model.path(app).also { it.parentFile?.mkdirs() }
        val part = File(target.path + ".import")
        runCatching {
            (app.contentResolver.openInputStream(uri) ?: throw IOException("no file")).use { input -> part.outputStream().use { input.copyTo(it) } }
            if (part.length() < 1_000_000 || !part.renameTo(target)) throw IOException("not a model")
        }.onFailure { part.delete() }.onSuccess { count.value += 1 }.isSuccess
    }

    /** Deletes the files of [model]. The stems that it made stay. */
    suspend fun delete(model: StemModel) = withContext(Dispatchers.IO) {
        model.path(app).delete()
        if (model == StemModel.SCNET) StemModel.partsFolder(app).deleteRecursively()
        entries(model).forEach { entry -> File(File(app.filesDir, "stems"), entry.path).let { it.delete(); File(it.path + ".part").delete() } }
        count.value += 1
    }

    fun start(model: StemModel) {
        if (job?.isActive == true) return
        job = scope.launch {
            val files = entries(model)
            if (files.isEmpty()) { mutable.value = State.Failed(model, "no files"); return@launch }
            val total = files.sumOf { it.size }
            var before = 0L
            try {
                for (entry in files) {
                    fetch(model, entry, before, total)
                    before += entry.size
                }
                count.value += 1
                mutable.value = State.Idle
            } catch (error: CancellationException) { mutable.value = State.Idle; throw error }
            catch (error: Exception) { mutable.value = State.Failed(model, error.message ?: error.javaClass.simpleName) }
        }
    }

    fun cancel() { job?.cancel(); mutable.value = State.Idle }

    fun reset() { if (mutable.value is State.Failed) mutable.value = State.Idle }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(1 shl 16); while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun fetch(model: StemModel, entry: Entry, before: Long, total: Long) {
        val target = File(File(app.filesDir, "stems"), entry.path).also { it.parentFile?.mkdirs() }
        if (target.isFile && target.length() == entry.size) return
        val part = File(target.path + ".part")
        for (attempt in 0..1) {
            val have = part.length()
            val request = Request.Builder().url(list.getString("base") + entry.asset).header("User-Agent", "OpenTune").apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            val again = app.http.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(30, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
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
                            if (now - shown > 200_000_000L) { shown = now; mutable.value = State.Downloading(model, before + done, total) }
                        }
                    }
                }
                false
            }
            if (!again) break
        }
        if (part.length() != entry.size || sha256(part) != entry.sha256) { part.delete(); throw IOException("the file is not whole") }
        if (!part.renameTo(target)) throw IOException("rename")
    }
}
