package io.github.lnrdo.mytidal.playback.dj.neural

import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.data.ModelFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Downloads and deletes the genre network that the listener can add. It runs in the app and not in the page, so leaving the page does not stop it. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class GenreDownloader(private val app: OpenTuneApp) {
    sealed interface State {
        data object Missing : State
        data object Installed : State
        /** [part] of 1 is there. */
        data class Downloading(val part: Float) : State
        data object Failed : State
    }

    private val entry: JSONObject by lazy { JSONObject(app.assets.open("stems_models.json").use { it.readBytes().decodeToString() }).let { list -> list.getJSONObject("genre").put("url", list.getString("base") + list.getJSONObject("genre").getString("asset")) } }
    private val mutable = MutableStateFlow(found())
    val state: StateFlow<State> = mutable.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    val size: Long get() = entry.getLong("size")

    private fun found(): State = if (DiscogsModel.installed(app)) State.Installed else State.Missing

    fun start() {
        if (job?.isActive == true) return
        mutable.value = State.Downloading(0f)
        job = scope.launch {
            try {
                ModelFetcher.fetch(app.http, entry.getString("url"), DiscogsModel.file(app), size, entry.getString("sha256")) { done -> ensureActive(); mutable.value = State.Downloading(done.toFloat() / size) }
                mutable.value = found()
            } catch (error: CancellationException) { mutable.value = found(); throw error }
            catch (error: Exception) { android.util.Log.w("OpenTuneGenreModel", "the download failed: ${error.message}"); mutable.value = State.Failed }
        }
    }

    fun cancel() { job?.cancel(); mutable.value = found() }

    fun delete() {
        scope.launch { DiscogsModel.close(); DiscogsModel.file(app).delete(); mutable.value = found() }
    }
}
