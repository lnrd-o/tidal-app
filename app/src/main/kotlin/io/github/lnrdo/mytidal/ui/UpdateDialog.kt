package io.github.lnrdo.mytidal.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.ReleaseNotice
import io.github.lnrdo.mytidal.data.AppUpdater

/**
 * The new version: its news, and one button that downloads it, checks it and installs it. When the release has no APK of its own, the button opens the page of the
 * release; when Android has not yet allowed installs from this app, it opens the screen where that is allowed and goes on when the listener returns.
 */
@Composable
fun UpdateDialog(found: ReleaseNotice, updater: AppUpdater, onNow: () -> Unit, onLater: () -> Unit) {
    val context = LocalContext.current
    val progress by updater.state.collectAsStateWithLifecycle()
    LaunchedEffect(found.version) { updater.reset() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (progress is AppUpdater.State.NeedsPermission && context.packageManager.canRequestPackageInstalls()) onNow() }
    val news = found.notes.substringBefore("### About this APK").lines().filter { it.isNotBlank() && !it.startsWith("#") }.joinToString("\n") { it.removePrefix("- ") }.take(600)
    AlertDialog(onDismissRequest = onLater, title = { Text(stringResource(R.string.update_title)) },
        text = {
            Column {
                Text(stringResource(R.string.update_text, found.version))
                if (news.isNotBlank()) Text(news, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (val now = progress) {
                    is AppUpdater.State.Downloading -> {
                        val share = if (now.total > 0) (now.done.toFloat() / now.total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { share }, Modifier.padding(top = 16.dp))
                        Text(stringResource(R.string.update_downloading, (share * 100).toInt()), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
                    }
                    AppUpdater.State.NeedsPermission -> Text(stringResource(R.string.update_allow_text), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium)
                    AppUpdater.State.Installing -> Text(stringResource(R.string.update_installing), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium)
                    is AppUpdater.State.Failed -> Text(stringResource(now.reason, now.detail.orEmpty()), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when {
                found.apkUrl == null -> TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(found.url))) }; onLater() }) { Text(stringResource(R.string.update_download)) }
                progress is AppUpdater.State.NeedsPermission -> TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
                }) { Text(stringResource(R.string.update_open_settings)) }
                progress is AppUpdater.State.Downloading || progress is AppUpdater.State.Installing -> TextButton(onClick = {}, enabled = false) { Text(stringResource(R.string.update_now)) }
                progress is AppUpdater.State.Failed -> TextButton(onClick = onNow) { Text(stringResource(R.string.update_retry)) }
                else -> TextButton(onClick = onNow) { Text(stringResource(R.string.update_now)) }
            }
        },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) } })
}
