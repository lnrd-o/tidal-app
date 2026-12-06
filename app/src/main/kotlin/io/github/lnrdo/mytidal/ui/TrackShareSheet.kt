package io.github.lnrdo.mytidal.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.Track

/** The page of a song on TIDAL, which opens in the app or on the web. A song that is a file of the device has none. */
fun trackLink(track: Track): String? = if (track.isFile || track.id.isBlank() || !track.id.all(Char::isDigit)) null else "https://tidal.com/browse/track/${track.id}" // i18n-ignore

/**
 * What to share a song as: its link (copied), its link with another app, or a story, which opens the choice of the design to share.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackShareSheet(track: Track, quality: String, loadDetails: suspend (Track) -> StoryDetails, onClose: () -> Unit) {
    val context = LocalContext.current
    var story by remember { mutableStateOf(false) }
    val link = trackLink(track)
    val copied = stringResource(R.string.share_toast_link_copied)
    val chooser = stringResource(R.string.share_title)
    if (story) { StoryShareSheet(track, quality, loadDetails, onClose); return }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.share_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = AppFonts.title(28, 32))
            if (link != null) {
                SettingRow(OpenTuneIcons.ContentCopy, stringResource(R.string.share_link), stringResource(R.string.share_link_text), {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(track.title, link))
                    Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    onClose()
                })
                SettingRow(OpenTuneIcons.Share, stringResource(R.string.share_app), stringResource(R.string.share_app_text), {
                    val text = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" · ") + "\n" + link
                    runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), chooser)) }
                    onClose()
                })
            }
            SettingRow(OpenTuneIcons.AutoAwesome, stringResource(R.string.share_story), stringResource(R.string.share_story_text), { story = true })
        }
    }
}
