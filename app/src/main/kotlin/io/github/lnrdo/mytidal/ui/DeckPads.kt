package io.github.lnrdo.mytidal.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.HotCue
import io.github.lnrdo.mytidal.core.dj.HotCues
import io.github.lnrdo.mytidal.core.formatDuration
import io.github.lnrdo.mytidal.playback.dj.DeckAction
import io.github.lnrdo.mytidal.playback.dj.DjMix

/** The eight colours of the cues. Each pad also says its letter, so that no one has to tell the colours apart. */
private val Marks = listOf(Color(0xFF22A06B), Color(0xFF2E7DD7), Color(0xFFC2410C), Color(0xFFB4338A), Color(0xFF7C5CD6), Color(0xFF0E8F9C), Color(0xFF9A7400), Color(0xFFD13F4A))

@Composable
private fun Label(text: String) = Text(text.uppercase(), fontFamily = AppFonts.body, fontSize = 11.sp, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))

/**
 * The eight cues of the song, from A to H. A touch goes to the cue, or sets an empty one where the song is now. A long touch changes or deletes it. The ones that
 * D'JAI sets by itself are tinted, and full once the listener keeps them. The one that the coming mix leaves from has a thicker edge.
 */
@OptIn(ExperimentalFoundationApi::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun CuePad(vm: MainViewModel, trackId: String, cues: List<Cue>, duration: Long, voiceMs: Long?, modifier: Modifier = Modifier) {
    val revision by (androidx.compose.ui.platform.LocalContext.current.applicationContext as io.github.lnrdo.mytidal.OpenTuneApp).library.cueChanges.collectAsStateWithLifecycle()
    var own by remember(trackId) { mutableStateOf(emptyList<HotCue>()) }
    LaunchedEffect(trackId, revision) { own = vm.hotCuesOf(trackId) }
    val grid by DjMix.songGrid.collectAsStateWithLifecycle()
    val known by DjMix.known.collectAsStateWithLifecycle()
    val position = LocalPlaybackPosition.current.collectAsStateWithLifecycle()
    val ui = DjMix.ui.collectAsStateWithLifecycle()
    val bpm = grid?.takeIf { it.song == trackId }?.let { 60_000 / it.periodMs } ?: known[trackId]?.bpm
    val proposed = remember(own, cues, voiceMs, duration, bpm) { if (cues.isEmpty()) emptyList() else HotCues.suggest(own, io.github.lnrdo.mytidal.core.dj.SongMap(cues, duration, bpm, grid?.takeIf { it.song == trackId }?.beatsPerBar ?: 4, voiceMs = voiceMs)) }
    val leaving by remember(trackId) { androidx.compose.runtime.derivedStateOf { ui.value.takeIf { it.idOut == trackId }?.exit?.ordinal } }
    var editing by remember(trackId) { mutableStateOf<HotCue?>(null) }
    Column(modifier.fillMaxWidth().testTag("cue-pad"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.cue_title))
        if (proposed.isNotEmpty()) Text(stringResource(R.string.cue_auto), fontFamily = AppFonts.body, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
        for (row in 0..1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (slot in row * 4 until row * 4 + 4) {
                val mine = own.firstOrNull { it.slot == slot }
                val cue = mine ?: proposed.firstOrNull { it.slot == slot }
                val colour = Marks[(cue?.mark ?: slot).coerceIn(0, 7)]
                val letter = 'A' + slot
                val time = cue?.let { formatDuration(it.atMs) }
                val name = mine?.name?.ifBlank { null } ?: if (cue != null && mine == null) stringResource(ProposedNames[slot]) else null
                val says = when {
                    mine != null -> stringResource(R.string.cue_says, letter.toString(), name.orEmpty(), time!!)
                    cue != null -> stringResource(R.string.cue_says_proposed, letter.toString(), name.orEmpty(), time!!)
                    else -> stringResource(R.string.cue_says_empty, letter.toString())
                }
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(if (mine != null) colour else if (cue != null) colour.copy(alpha = .2f) else Color.Transparent)
                    .border(if (mine == null && cue != null && slot == leaving) 2.5.dp else 1.dp, if (cue != null) colour else MaterialTheme.colorScheme.onSurface.copy(alpha = .2f), MaterialTheme.shapes.small)
                    .combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.cue_edit), onLongClick = { editing = cue ?: HotCue(slot, position.value) },
                        onClick = { if (cue != null) vm.deck(DeckAction.Cue(cue.atMs)) else vm.keepHotCue(trackId, HotCue(slot, position.value), snap = true) })
                    .semantics(mergeDescendants = true) { contentDescription = says }.heightIn(min = 54.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
                    val ink = if (mine != null) Color.White else MaterialTheme.colorScheme.onSurface.copy(alpha = if (cue != null) .9f else .5f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(letter.toString(), Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink)
                        Text(time ?: "+", fontFamily = AppFonts.mono, fontSize = 11.sp, color = ink)
                    }
                    Text(name ?: if (cue == null) stringResource(R.string.cue_set) else "", fontFamily = AppFonts.body, fontSize = 11.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    editing?.let { cue ->
        val mine = own.any { it.slot == cue.slot }
        val startName = cue.name.ifBlank { if (mine) "" else stringResource(ProposedNames[cue.slot]) }
        var name by remember(cue) { mutableStateOf(startName) }
        var mark by remember(cue) { mutableIntStateOf(cue.mark.coerceIn(0, 7)) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(stringResource(R.string.cue_edit_title, cue.letter.toString(), formatDuration(cue.atMs))) }, text = {
            Column {
                OutlinedTextField(name, { name = it.take(24) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.cue_name)) }, singleLine = true)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    for ((i, c) in Marks.withIndex()) {
                        val says = stringResource(R.string.cue_colour, i + 1)
                        Box(Modifier.size(32.dp).clip(CircleShape).background(c).border(if (i == mark) 3.dp else 0.dp, if (i == mark) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                            .clickable(role = Role.RadioButton) { mark = i }.semantics { contentDescription = says; selected = i == mark })
                    }
                }
                TextButton({ vm.keepHotCue(trackId, cue.copy(atMs = position.value, name = name.trim(), mark = mark), snap = true); editing = null }, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.cue_move)) }
                if (mine) TextButton({ vm.dropHotCue(trackId, cue.slot); editing = null }) { Text(stringResource(R.string.cue_delete), color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton({ vm.keepHotCue(trackId, cue.copy(name = name.trim(), mark = mark), snap = false); editing = null }) { Text(stringResource(R.string.cue_keep)) } },
            dismissButton = { TextButton({ editing = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
}

private val ProposedNames = intArrayOf(R.string.phase_intro, R.string.cue_before_drop, R.string.cue_voice, R.string.phase_chorus, R.string.phase_break, R.string.cue_last_chorus, R.string.cue_mix_out, R.string.phase_outro)

/** Loops and jumps by the beat. They need the beats of the song, so they wait until those are known. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun LoopPad(vm: MainViewModel, trackId: String, modifier: Modifier = Modifier) {
    val grid by DjMix.songGrid.collectAsStateWithLifecycle()
    val loop by DjMix.loop.collectAsStateWithLifecycle()
    val ready = grid?.song == trackId
    Column(modifier.fillMaxWidth().testTag("loop-pad"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.loop_title))
        if (!ready) Text(stringResource(R.string.loop_waiting), fontFamily = AppFonts.body, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
        Column(Modifier.alpha(if (ready) 1f else .4f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val now = loop
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (beats in listOf(4.0, 8.0, 16.0)) Pad(beatWords(beats), stringResource(R.string.loop_says, beatWords(beats)), now?.roll == false && now.beats == beats, ready, Modifier.weight(1f)) { vm.deck(DeckAction.Loop(beats)) }
                Pad("½×", stringResource(R.string.loop_half), false, ready && now?.roll == false && now.beats > .25, Modifier.weight(1f)) { now?.let { vm.deck(DeckAction.Loop(it.beats / 2)) } }
                Pad("2×", stringResource(R.string.loop_double), false, ready && now?.roll == false && now.beats < 16, Modifier.weight(1f)) { now?.let { vm.deck(DeckAction.Loop(it.beats * 2)) } }
            }
            if (now != null && !now.roll) Pad(stringResource(R.string.loop_release, beatWords(now.beats)), stringResource(R.string.loop_release, beatWords(now.beats)), true, true, Modifier.fillMaxWidth()) { vm.deck(DeckAction.Release) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (beats in listOf(.25, .5, 1.0, 2.0)) RollPad(beats, now?.roll == true && now.beats == beats, ready, Modifier.weight(1f), { vm.deck(DeckAction.Roll(beats)) }) { vm.deck(DeckAction.Release) }
            }
            Text(stringResource(R.string.loop_roll_text), fontFamily = AppFonts.body, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (n in listOf(-32, -16, -4, 4, 16, 32)) Pad(if (n > 0) "+$n" else "−${-n}", stringResource(if (n > 0) R.string.jump_forward else R.string.jump_back, kotlin.math.abs(n)), false, ready, Modifier.weight(1f)) { vm.deck(DeckAction.Beats(n)) }
            }
        }
    }
}

private fun beatWords(beats: Double) = when (beats) { .25 -> "¼"; .5 -> "½"; else -> beats.toInt().toString() }

@Composable
private fun Pad(text: String, says: String, on: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(MaterialTheme.shapes.small).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
        .clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = says; selected = on }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Text(text, Modifier.alpha(if (enabled) 1f else .45f), fontFamily = AppFonts.mono, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    }
}

/** A roll lasts as long as the finger is on it. With a screen reader a tap starts it, and another one ends it. */
@Composable
private fun RollPad(beats: Double, on: Boolean, enabled: Boolean, modifier: Modifier, onDown: () -> Unit, onUp: () -> Unit) {
    val says = stringResource(R.string.loop_roll_says, beatWords(beats))
    val down = androidx.compose.runtime.rememberUpdatedState(onDown); val up = androidx.compose.runtime.rememberUpdatedState(onUp); val rolling = androidx.compose.runtime.rememberUpdatedState(on)
    // A sheet that is closed under the finger lets the roll go too.
    DisposableEffect(Unit) { onDispose { if (rolling.value) up.value() } }
    Box(modifier.clip(MaterialTheme.shapes.small).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .35f), MaterialTheme.shapes.small)
        .then(if (enabled) Modifier.pointerInput(beats) { awaitEachGesture { awaitFirstDown().consume(); down.value(); try { waitForUpOrCancellation() } finally { up.value() } } } else Modifier)
        .semantics { contentDescription = says; role = Role.Button; selected = on; if (enabled) onClick { if (rolling.value) up.value() else down.value(); true } }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Text("↻ " + beatWords(beats), Modifier.alpha(if (enabled) 1f else .45f), fontFamily = AppFonts.mono, fontSize = 14.sp, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    }
}
