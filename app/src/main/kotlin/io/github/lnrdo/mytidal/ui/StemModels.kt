@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package io.github.lnrdo.mytidal.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.stems.StemDownloader
import io.github.lnrdo.mytidal.stems.StemModel
import io.github.lnrdo.mytidal.stems.StemProgress
import kotlinx.coroutines.launch

internal fun modelText(m: StemModel) = when (m) {
    StemModel.SPLEETER -> R.string.stems_spleeter_text; StemModel.OPEN_UNMIX -> R.string.stems_umx_text
    StemModel.BOTH -> R.string.stems_both_text; StemModel.SCNET -> R.string.stems_scnet_text
}

/** Every model of the stems, the best first, with what can be done with each on this device: use it, download it, or why it does not run here. */
@Composable
fun StemModelList(state: AppState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloader = vm.app.stemModels
    val download by downloader.state.collectAsStateWithLifecycle()
    val fetched by downloader.finished.collectAsStateWithLifecycle()
    val jobs by vm.app.stems.state.collectAsStateWithLifecycle()
    val working = jobs.values.any { it.phase != StemProgress.Phase.DONE && it.phase != StemProgress.Phase.FAILED }
    val fetching = download as? StemDownloader.State.Downloading
    val best = remember(fetched) { StemModel.recommended(context) }
    val inUse = remember(fetched, state.settings.stemsModel) { StemModel.chosen(context, state.settings.stemsModel) }
    var importing by remember { mutableStateOf<StemModel?>(null) }
    var removing by remember { mutableStateOf<StemModel?>(null) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = importing
        if (uri != null && target != null) scope.launch { failed = !downloader.import(target, uri) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (m in listOf(StemModel.SCNET, StemModel.BOTH, StemModel.SPLEETER, StemModel.OPEN_UNMIX)) {
            val fits = m.fits(context)
            val installed = remember(fetched) { m.installed(context) }
            val busy = fetching?.model == m
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(modelName(m), style = MaterialTheme.typography.bodyLarge)
                        val status = when {
                            !fits -> stringResource(R.string.stems_model_unfit)
                            installed && m == inUse -> stringResource(R.string.stems_model_in_use)
                            installed -> stringResource(R.string.stems_model_ready)
                            else -> formatSize(downloader.missing(m))
                        }
                        Text(listOfNotNull(status, if (m == best) stringResource(R.string.stems_model_best) else null).joinToString(" · "), style = MaterialTheme.typography.labelMedium,
                            color = if (installed && m == inUse) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    when {
                        busy -> TextButton({ downloader.cancel() }) { Text(stringResource(R.string.action_cancel)) }
                        !fits -> Unit
                        !installed -> OutlinedButton({ downloader.reset(); downloader.start(m) }, enabled = fetching == null) { Text(stringResource(R.string.stems_model_get)) }
                        m != inUse -> Button({ vm.settings { it.copy(stemsModel = m.id) } }) { Text(stringResource(R.string.stems_model_use)) }
                    }
                    // Both is the two other models: each of them is deleted in its own row.
                    if (installed && m != StemModel.BOTH) IconButton({ removing = m }, enabled = !working && fetching == null) { Icon(OpenTuneIcons.RemoveCircleOutline, stringResource(R.string.stems_model_delete, modelName(m))) }
                }
                if (busy) {
                    val part = fetching.done.toFloat() / fetching.total.coerceAtLeast(1)
                    LinearProgressIndicator(progress = { part }, Modifier.fillMaxWidth())
                    Text(stringResource(R.string.stems_downloading, (part * 100).toInt()), style = MaterialTheme.typography.labelMedium)
                }
                (download as? StemDownloader.State.Failed)?.takeIf { it.model == m }?.let {
                    Text(stringResource(R.string.stems_download_failed, it.detail), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
                Text(stringResource(modelText(m)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        var files by remember { mutableStateOf(false) }
        TextButton({ files = !files }) { Text(stringResource(R.string.stems_choose_file)) }
        if (files) for (m in StemModel.entries.filter { it != StemModel.BOTH && it.fits(context) }) OutlinedButton({ importing = m; picker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.stems_install, modelName(m))) }
        if (failed) Text(stringResource(R.string.stems_import_failed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
    }
    removing?.let { m ->
        AlertDialog({ removing = null }, title = { Text(stringResource(R.string.stems_model_delete, modelName(m))) }, text = { Text(stringResource(R.string.stems_model_delete_text)) },
            confirmButton = { TextButton({ removing = null; scope.launch { downloader.delete(m) } }) { Text(stringResource(R.string.stems_model_delete_yes)) } },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
}
