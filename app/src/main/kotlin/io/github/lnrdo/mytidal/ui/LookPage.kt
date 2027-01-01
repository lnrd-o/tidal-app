package io.github.lnrdo.mytidal.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R

/** The look of the app: its design, light or dark, the top edge of the player, and the styles of the lyrics and of the spectrum. Each choice acts at once. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun LookPage(state: AppState, vm: MainViewModel, onMore: () -> Unit = {}) {
    val settings = state.settings
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SectionTitle(stringResource(R.string.look_section_design)) }
        item { DesignPicker(AppDesign.of(settings.design)) { design -> vm.settings { it.copy(design = design.id) } } }
        item { Picks(listOf("system" to R.string.look_mode_system, "light" to R.string.look_mode_light, "dark" to R.string.look_mode_dark), settings.appearance) { id -> vm.settings { it.copy(appearance = id) } } }
        item { SwitchRow(OpenTuneIcons.Contrast, stringResource(R.string.look_cover_edge), settings.coverEdge, { value -> vm.settings { it.copy(coverEdge = value) } }, stringResource(R.string.look_cover_edge_text)) }
        item { SwitchRow(OpenTuneIcons.Tune, stringResource(R.string.settings_adapt_color), settings.adaptColor, { value -> vm.settings { it.copy(adaptColor = value) } }, stringResource(R.string.settings_adapt_color_text)) }
        item { SectionTitle(stringResource(R.string.look_section_lyrics)) }
        item { Picks(LyricStyle.entries.map { it.id to it.nameRes }, settings.lyricStyle, LyricStyle.of(settings.lyricStyle).hintRes) { id -> vm.settings { it.copy(lyricStyle = id) } } }
        item { SectionTitle(stringResource(R.string.look_section_spectrum)) }
        item { Picks(SpectrumStyle.entries.map { it.id to it.nameRes }, settings.spectrumStyle, SpectrumStyle.of(settings.spectrumStyle).hintRes) { id -> vm.settings { it.copy(spectrumStyle = id) } } }
        item { Text(stringResource(R.string.look_spectrum_tap), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { SettingRow(OpenTuneIcons.MoreHoriz, stringResource(R.string.look_more), stringResource(R.string.look_more_text), onMore, trailing = { Icon(OpenTuneIcons.ChevronRight, null) }) }
    }
}

/** The designs, each as a small drawing of its player. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesignPicker(selected: AppDesign, onSelect: (AppDesign) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp), maxItemsInEachRow = 3) {
            for (design in AppDesign.entries) {
                val on = design == selected
                val ink = MaterialTheme.colorScheme.onSurface
                val frame = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                Column(Modifier.weight(1f).widthIn(max = 120.dp).selectable(on, role = Role.RadioButton) { onSelect(design) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(.62f)) { drawDesign(design, ink, frame, if (on) 2.dp.toPx() else 1.dp.toPx()) }
                    Text(stringResource(design.nameRes), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                        color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Text(stringResource(selected.hintRes), Modifier.padding(top = 12.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun DrawScope.drawDesign(design: AppDesign, ink: Color, frame: Color, edge: Float) {
    val w = size.width; val h = size.height
    val corner = CornerRadius(if (design.round) w * .13f else 0f)
    fun block(x: Float, y: Float, width: Float, height: Float, alpha: Float, radius: Float = 0f) =
        drawRoundRect(ink.copy(alpha = alpha), Offset(w * x, h * y), Size(w * width, h * height), CornerRadius(w * radius))
    drawRoundRect(ink.copy(alpha = .05f), size = size, cornerRadius = corner)
    clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), corner)) }) {
        when (design) {
            AppDesign.Square -> {
                block(0f, 0f, 1f, .6f, .28f)
                block(.1f, .66f, .5f, .035f, .8f); block(.1f, .72f, .3f, .025f, .4f); block(.1f, .79f, .8f, .008f, .5f)
                block(.41f, .84f, .18f, .11f, .9f)
            }
            AppDesign.Rounded -> {
                drawRect(Brush.verticalGradient(0f to ink.copy(alpha = .32f), .6f to ink.copy(alpha = .26f), 1f to Color.Transparent, endY = h * .68f), size = Size(w, h * .68f))
                block(.1f, .64f, .5f, .035f, .8f, .02f); block(.1f, .7f, .3f, .025f, .4f, .02f); block(.1f, .775f, .8f, .018f, .5f, .02f)
                drawCircle(ink.copy(alpha = .9f), w * .09f, Offset(w * .5f, h * .89f))
            }
        }
    }
    drawRoundRect(frame, Offset(edge / 2, edge / 2), Size(w - edge, h - edge), corner, style = Stroke(edge))
}

/** One choice of several, as chips, with what the chosen one does under them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Picks(options: List<Pair<String, Int>>, selected: String, hint: Int? = null, onSelect: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((id, name) in options) FilterChip(selected == id, { onSelect(id) }, { Text(stringResource(name)) }) }
        if (hint != null) Text(stringResource(hint), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What is set once and seldom changed: the image effects, the rate of the animations and the screen of the car. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun LookMorePage(state: AppState, vm: MainViewModel, onEffects: () -> Unit) {
    val settings = state.settings
    val most = screenMaxFps()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SettingRow(OpenTuneIcons.Contrast, stringResource(R.string.fx_title), stringResource(R.string.fx_summary), onEffects, trailing = { Icon(OpenTuneIcons.ChevronRight, null) }) }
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
