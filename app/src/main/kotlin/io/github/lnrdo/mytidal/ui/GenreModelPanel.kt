package io.github.lnrdo.mytidal.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.OpenTuneApp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.data.Settings
import io.github.lnrdo.mytidal.playback.dj.neural.DiscogsModel
import io.github.lnrdo.mytidal.playback.dj.neural.GenreDownloader
import io.github.lnrdo.mytidal.playback.dj.neural.GenreNetwork
import io.github.lnrdo.mytidal.playback.dj.neural.GenreStore

/** The network that hears the genre: the small one of the app, or the one of 400 styles that the listener downloads, each with how often it was right about the songs that the listener corrected. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun GenreModelPanel(settings: Settings, change: ((Settings) -> Settings) -> Unit) {
    val context = LocalContext.current
    val downloads = (context.applicationContext as OpenTuneApp).genreModel
    val state by downloads.state.collectAsStateWithLifecycle()
    val stats by GenreStore.stats.collectAsStateWithLifecycle()
    val last by DiscogsModel.lastMs.collectAsStateWithLifecycle()
    val links = LocalUriHandler.current
    val installed = state == GenreDownloader.State.Installed
    val size = Formatter.formatShortFileSize(context, downloads.size)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(stringResource(R.string.genre_model_title), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyMedium)
        for ((id, name, hint) in listOf(Triple("auto", R.string.genre_model_auto, R.string.genre_model_auto_text), Triple("discogs", R.string.genre_model_discogs, R.string.genre_model_discogs_text), Triple("yamnet", R.string.genre_model_yamnet, R.string.genre_model_yamnet_text))) {
            val can = id != "discogs" || installed
            val right = GenreNetwork.entries.firstOrNull { it.id == id }?.let { stats.right[it] }
            Row(Modifier.fillMaxWidth().selectable(settings.djGenreNetwork == id, enabled = can, role = Role.RadioButton) { change { it.copy(djGenreNetwork = id) } }.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(settings.djGenreNetwork == id, null, Modifier.padding(8.dp), enabled = can)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(stringResource(name), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (right != null) Text(stringResource(R.string.genre_model_right, right.first, right.second), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                if (id == "discogs") when (val now = state) {
                    GenreDownloader.State.Installed -> TextButton(onClick = { change { if (it.djGenreNetwork == "discogs") it.copy(djGenreNetwork = "auto") else it }; downloads.delete() }) { Text(stringResource(R.string.genre_model_delete)) }
                    is GenreDownloader.State.Downloading -> TextButton(onClick = downloads::cancel) { Text(stringResource(R.string.genre_model_cancel, (now.part * 100).toInt())) }
                    else -> TextButton(onClick = downloads::start) { Text(stringResource(R.string.genre_model_download, size)) }
                }
            }
            if (id == "discogs") {
                (state as? GenreDownloader.State.Downloading)?.let { LinearProgressIndicator({ it.part }, Modifier.fillMaxWidth().padding(start = 68.dp, end = 24.dp)) }
                if (state == GenreDownloader.State.Failed) Text(stringResource(R.string.genre_model_failed), Modifier.padding(start = 68.dp, end = 24.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        val learned = stats.learned
        Text(when {
            learned == null -> stringResource(R.string.genre_learned_few, stats.corrections)
            stats.ready -> stringResource(R.string.genre_learned_used, (learned * 100).toInt(), ((stats.alone ?: 0.0) * 100).toInt())
            else -> stringResource(R.string.genre_learned_unused, (learned * 100).toInt(), ((stats.alone ?: 0.0) * 100).toInt())
        } + (last?.let { " " + stringResource(R.string.genre_model_speed, it / 1000f) } ?: ""), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.genre_model_licence), Modifier.clickable(role = Role.Button) { runCatching { links.openUri("https://creativecommons.org/licenses/by-nc-sa/4.0/") } }.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}
