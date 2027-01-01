package io.github.lnrdo.mytidal.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.formatDuration
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.DjPhase
import io.github.lnrdo.mytidal.playback.dj.neural.Accelerator
import io.github.lnrdo.mytidal.playback.dj.neural.BeatModel

/**
 * D'JAI in a sheet of its own, opened from its button on the player, so that the player stays clean: the switch, what D'JAI is doing now with the picture of
 * the transition, where the rhythm model runs, and its question about the tempo of the song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun DjaiSheet(on: Boolean, neural: Boolean, trackId: String?, cues: List<io.github.lnrdo.mytidal.core.dj.Cue>, duration: Long, onSwitch: (Boolean) -> Unit, vm: MainViewModel? = null, voiceMs: Long? = null, onClose: () -> Unit) {
    val ui by DjMix.ui.collectAsStateWithLifecycle()
    val model by BeatModel.state.collectAsStateWithLifecycle()
    ModalBottomSheet(shape = SheetShape, dragHandle = { SheetHandle() }, onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).animateContentSize().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DjaiMark(46.dp, Modifier.padding(end = 14.dp), live = on, tint = MaterialTheme.colorScheme.onSurface)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.djai_name), style = AppFonts.title(34, 38), color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(if (on) R.string.djsheet_on else R.string.djsheet_off), Modifier.padding(top = 2.dp), fontFamily = AppFonts.body, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
                }
                Switch(on, onSwitch)
            }
            Spacer(Modifier.height(16.dp))
            if (!on) {
                Text(stringResource(R.string.settings_djai_text), fontFamily = AppFonts.body, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
                if (vm != null && trackId != null) CuePad(vm, trackId, cues, duration, voiceMs, Modifier.padding(top = 18.dp))
                return@Column
            }
            // Facts in one line: how good the coming mix is, and where the rhythm model runs.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val match = ui.match
                Fact(stringResource(R.string.djsheet_match), if (match != null) "%.0f%%".format(match * 100) else "—", matchColor(match, MaterialTheme.colorScheme.onSurface))
                Spacer(Modifier.width(20.dp))
                Fact(stringResource(R.string.djsheet_next), if (ui.phase == DjPhase.PLANNED) formatDuration(ui.startsInMs) else if (ui.phase == DjPhase.MIXING) stringResource(R.string.djai_mixing) else "—", MaterialTheme.colorScheme.onSurface)
                val where = model.loaded
                if (neural && where != null) {
                    Spacer(Modifier.width(20.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Fact(stringResource(R.string.djsheet_model), where.name, MaterialTheme.colorScheme.onSurface)
                        run {
                            Spacer(Modifier.width(6.dp))
                            androidx.compose.foundation.layout.Box(Modifier.size(8.dp).background(when (where) { Accelerator.NPU -> Color(0xFFD6B56A); Accelerator.GPU -> Color(0xFF3B82F6); else -> MaterialTheme.colorScheme.onSurface }))
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            // The style of the song that plays and of the one that comes, and the part of the song that plays now.
            var picking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val outId = ui.idOut ?: trackId
                Fact(stringResource(R.string.djsheet_style), genreWords(ui.genreOut, outId), MaterialTheme.colorScheme.onSurface,
                    Modifier.clickable(enabled = outId != null) { picking = outId })
                if (ui.genreIn != null || ui.nextTitle != null) {
                    Spacer(Modifier.width(10.dp))
                    Text("→", fontFamily = AppFonts.mono, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f))
                    Spacer(Modifier.width(10.dp))
                    Fact(stringResource(R.string.djsheet_next_style), genreWords(ui.genreIn, ui.idIn), MaterialTheme.colorScheme.onSurface,
                        Modifier.clickable(enabled = ui.idIn != null) { picking = ui.idIn })
                }
            }
            picking?.let { id -> GenrePicker(id, if (id == ui.idIn) ui.genreIn else ui.genreOut) { picking = null } }
            val position by LocalPlaybackPosition.current.collectAsStateWithLifecycle()
            val phases = androidx.compose.runtime.remember(cues, duration) { io.github.lnrdo.mytidal.core.dj.SongPhases.build(cues, duration) }
            if (phases.isNotEmpty()) {
                val now = io.github.lnrdo.mytidal.core.dj.SongPhases.at(phases, position)
                Spacer(Modifier.height(14.dp))
                val grid by DjMix.songGrid.collectAsStateWithLifecycle()
                val known by DjMix.known.collectAsStateWithLifecycle()
                val beats = grid?.takeIf { it.song == trackId }
                val left = io.github.lnrdo.mytidal.core.dj.HotCues.countdown(cues, position, beats?.let { 60_000 / it.periodMs } ?: known[trackId]?.bpm, beats?.beatsPerBar ?: 4)
                Row {
                    Fact(stringResource(R.string.djsheet_part), now?.let { stringResource(phaseName(it.kind)) } ?: "—", MaterialTheme.colorScheme.onSurface)
                    if (left != null) {
                        Spacer(Modifier.width(20.dp))
                        Fact(stringResource(R.string.countdown_next_part), stringResource(if (left.bars > 0) R.string.countdown_bars else R.string.countdown_beats, stringResource(phaseName(left.kind)), if (left.bars > 0) left.bars else left.beats), MaterialTheme.colorScheme.onSurface)
                    }
                }
                SongTrack(cues, duration, if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f, 0f, MaterialTheme.colorScheme.onSurface, goldInk(), round = true, Modifier.fillMaxWidth().padding(top = 8.dp).height(14.dp))
            }
            Spacer(Modifier.height(16.dp))
            DjStrip()
            if (vm != null && trackId != null) {
                CuePad(vm, trackId, cues, duration, voiceMs, Modifier.padding(top = 18.dp))
                LoopPad(vm, trackId, Modifier.padding(top = 18.dp))
            }
            if (neural && trackId != null) RhythmConfirmCard(trackId, Modifier.padding(top = 12.dp))
        }
    }
}

@Composable
private fun Fact(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label.uppercase(), fontFamily = AppFonts.body, fontSize = 11.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .45f))
        Text(value, fontFamily = AppFonts.mono, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}

/** The genre of a song in words: what is known, or the likeliest one with a question mark when nothing is clear. */
@Composable
private fun genreWords(genre: io.github.lnrdo.mytidal.core.dj.MusicGenre?, id: String?): String {
    if (genre != null) return stringResource(genreName(genre))
    val reading = id?.let { io.github.lnrdo.mytidal.playback.dj.neural.GenreStore.reading(it) } ?: return stringResource(R.string.djsheet_unknown)
    return stringResource(R.string.genre_maybe, stringResource(genreName(reading.first)))
}
