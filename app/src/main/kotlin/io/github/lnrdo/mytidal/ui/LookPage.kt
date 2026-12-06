package io.github.lnrdo.mytidal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R

/** The look of the app: the design of the player, the way that the lyrics are shown, and the style of the spectrum. Each choice acts at once. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun LookPage(state: AppState, vm: MainViewModel, onEffects: () -> Unit = {}) {
    val settings = state.settings
    val most = screenMaxFps()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SectionTitle(stringResource(R.string.look_section_mode)) }
        for ((id, name, hint) in listOf(Triple("system", R.string.look_mode_system, R.string.look_mode_system_text), Triple("light", R.string.look_mode_light, R.string.look_mode_light_text),
            Triple("dark", R.string.look_mode_dark, R.string.look_mode_dark_text))) item(key = "mode-$id") {
            ChoiceRow(stringResource(name), stringResource(hint), settings.appearance == id) { vm.settings { it.copy(appearance = id) } }
        }
        item { SectionTitle(stringResource(R.string.fx_title)) }
        item { SettingRow(OpenTuneIcons.Contrast, stringResource(R.string.fx_title), stringResource(R.string.fx_summary), onEffects, trailing = { androidx.compose.material3.Icon(OpenTuneIcons.ChevronRight, null) }) }
        item { SectionTitle(stringResource(R.string.look_section_player)) }
        item { SwitchRow(OpenTuneIcons.AutoAwesome, stringResource(R.string.look_rounded), settings.rounded, { value -> vm.settings { it.copy(rounded = value) } }, stringResource(R.string.look_rounded_text)) }
        // Only the rounded player runs its cover to the edges.
        if (settings.rounded) item { SwitchRow(OpenTuneIcons.Contrast, stringResource(R.string.look_cover_edge), settings.coverEdge, { value -> vm.settings { it.copy(coverEdge = value) } }, stringResource(R.string.look_cover_edge_text)) }
        item { SectionTitle(stringResource(R.string.look_section_lyrics)) }
        for (style in LyricStyle.entries) item(key = "lyric-${style.id}") {
            ChoiceRow(stringResource(style.nameRes), stringResource(style.hintRes), settings.lyricStyle == style.id) { vm.settings { it.copy(lyricStyle = style.id) } }
        }
        item { SectionTitle(stringResource(R.string.look_section_spectrum)) }
        item { Text(stringResource(R.string.look_spectrum_tap), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        for (style in SpectrumStyle.entries) item(key = "spectrum-${style.id}") {
            ChoiceRow(stringResource(style.nameRes), stringResource(style.hintRes), settings.spectrumStyle == style.id) { vm.settings { it.copy(spectrumStyle = style.id) } }
        }
        item { SectionTitle(stringResource(R.string.look_section_fps)) }
        // The screen's own highest rate first, then the lower ones that save battery.
        item(key = "fps-max") {
            ChoiceRow(stringResource(R.string.look_fps_max, most), stringResource(R.string.look_fps_max_text), settings.animationFps <= 0 || settings.animationFps >= most) { vm.settings { it.copy(animationFps = 0) } }
        }
        for (fps in listOf(120, 90, 60, 30).filter { it < most }) item(key = "fps-$fps") {
            ChoiceRow(stringResource(R.string.look_fps, fps), stringResource(R.string.look_fps_text), settings.animationFps == fps) { vm.settings { it.copy(animationFps = fps) } }
        }
        item { SectionTitle(stringResource(R.string.look_section_car)) }
        item(key = "car-background") {
            var refresh by remember { mutableIntStateOf(0) }
            val context = LocalContext.current
            val background = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
            val free = remember(refresh) { Permissions.unrestricted(context) }
            SettingRow(OpenTuneIcons.Device, stringResource(R.string.setup_background), stringResource(R.string.setup_background_text), trailing = {
                if (free) Text(stringResource(R.string.setup_allowed), color = MaterialTheme.colorScheme.primary)
                else TextButton(onClick = { background.launch(Permissions.unrestrictedRequest(context)) }) { Text(stringResource(R.string.setup_allow)) }
            })
        }
        for ((mode, names) in listOf(2 to (R.string.look_car_both to R.string.look_car_both_text), 1 to (R.string.look_car_lyrics to R.string.look_car_lyrics_text), 0 to (R.string.look_car_cover to R.string.look_car_cover_text))) item(key = "car-$mode") {
            ChoiceRow(stringResource(names.first), stringResource(names.second), settings.carDisplay == mode) { vm.settings { it.copy(carDisplay = mode) } }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, hint: String, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onSelect)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
