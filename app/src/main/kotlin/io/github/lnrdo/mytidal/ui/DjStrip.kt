package io.github.lnrdo.mytidal.ui

import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.dj.MixKind
import io.github.lnrdo.mytidal.core.dj.MixPlanner
import io.github.lnrdo.mytidal.core.formatDuration
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.DjPhase
import io.github.lnrdo.mytidal.playback.dj.DjUi
import kotlin.math.abs

/** The small window of D'JAI: what it is doing with the two songs, the picture of the transition ([MixWindow]), and after it what the last mix was. */
@Composable
fun DjStrip(modifier: Modifier = Modifier) {
    val ui by DjMix.ui.collectAsStateWithLifecycle()
    if (ui.phase == DjPhase.OFF) return
    // The colour tells how good the mix is: white when it is not a really good one, cyan when it is good, gold when it is almost perfect.
    val tint by animateColorAsState(matchColor(ui.match ?: ui.changedMatch, MaterialTheme.colorScheme.onSurface, ui.gold), tween(300), label = "djai-tint")
    Column(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(tint.copy(alpha = .08f)).border(1.dp, tint.copy(alpha = .45f), MaterialTheme.shapes.medium).padding(12.dp).testTag("djai-strip")) {
        DjHeader(ui, tint)
        if (ui.phase != DjPhase.WAITING) {
            Spacer(Modifier.height(10.dp))
            if (ui.steps.isNotEmpty()) MixWindow(ui, tint)
        } else ui.last?.let { last ->
            val words = listOfNotNull(last.from, last.to).joinToString(" → ")
            Text(stringResource(R.string.mix_last, recipeName(last.recipe), words) + (last.match?.let { " · %.0f%%".format(it * 100) } ?: ""), Modifier.padding(top = 8.dp), fontFamily = AppFonts.body, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DjHeader(ui: DjUi, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.djai_name), Modifier.clip(MaterialTheme.shapes.extraSmall).background(tint).padding(horizontal = 6.dp, vertical = 2.dp),
            fontFamily = AppFonts.body, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.surface)
        Spacer(Modifier.width(10.dp))
        Text(when (ui.phase) {
            DjPhase.WAITING -> if (ui.album) stringResource(R.string.djai_album)
                else if (ui.scoutTotal > 0 && ui.scouted < ui.scoutTotal) stringResource(R.string.djai_scouting, ui.scouted, ui.scoutTotal) else stringResource(R.string.djai_waiting)
            DjPhase.READING -> stringResource(R.string.djai_reading, ui.nextTitle.orEmpty())
            DjPhase.PLANNED -> stringResource(R.string.djai_planned, formatDuration(ui.startsInMs))
            DjPhase.MIXING -> stringResource(R.string.djai_mixing)
            DjPhase.OFF -> ""
        }, Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ui.kind?.let { Text(stringResource(if (it == MixKind.BEAT) R.string.djai_beat else R.string.djai_soft), fontFamily = AppFonts.body, fontSize = 11.sp, color = tint.copy(alpha = .8f)) }
    }
    val tempo = listOfNotNull(ui.bpmOut?.let { stringResource(R.string.djai_bpm, "%.1f".format(it)) }, ui.bpmIn?.let { stringResource(R.string.djai_bpm, "%.1f".format(it)) })
    val keys = listOfNotNull(ui.keyOut, ui.keyIn)
    val energy = listOfNotNull(ui.energyOut, ui.energyIn).map { "%.0f".format(it) }
    if (tempo.isNotEmpty() || keys.isNotEmpty() || energy.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (tempo.isNotEmpty()) {
            // Each tempo blinks at its own beats per minute, so that two songs that do not agree can be seen to disagree.
            val bpms = listOfNotNull(ui.bpmOut, ui.bpmIn)
            Row(verticalAlignment = Alignment.CenterVertically) {
                tempo.forEachIndexed { index, text ->
                    if (index > 0) Text("  →  ", fontFamily = AppFonts.mono, fontSize = 11.sp, color = tint.copy(alpha = .8f))
                    // The song that plays blinks on its own beats. The song that comes in does so once the mix plays it, and keeps the tempo on the clock before.
                    val incoming = index == 1 || ui.bpmOut == null
                    val live: () -> Double? = if (incoming) { { if (DjMix.mixer.mixing) DjMix.beatPhase(DjMix.gridIn) else null } }
                        else { { DjMix.beatPhase(DjMix.gridOut) } }
                    Text(text, Modifier.beatPulse(bpms.getOrNull(index), phase = live), fontFamily = AppFonts.mono, fontSize = 11.sp, color = tint.copy(alpha = .8f))
                }
            }
        }
        if (keys.isNotEmpty()) Text(keys.joinToString("  →  ") { keyWithNote(it) }, fontFamily = AppFonts.mono, fontSize = 11.sp, color = tint.copy(alpha = .8f))
        if (ui.keyOut != null && ui.keyIn != null) {
            Text(stringResource(if (ui.keyScore >= .8) R.string.djai_keys_match else if (ui.keyScore >= .5) R.string.djai_keys_near else R.string.djai_keys_clash),
                fontFamily = AppFonts.body, fontSize = 11.sp, color = tint.copy(alpha = .8f))
        }
        if (energy.isNotEmpty()) {
            Text(stringResource(R.string.djai_energy, energy.joinToString(" → ")), fontFamily = AppFonts.mono, fontSize = 11.sp, color = tint.copy(alpha = .8f))
        }
        if (ui.kind == MixKind.BEAT && abs(ui.speed - 1.0) > .0005) {
            Text(stringResource(R.string.djai_speed, "%+.1f".format((ui.speed - 1.0) * 100)), fontFamily = AppFonts.mono, fontSize = 11.sp, color = tint.copy(alpha = .8f))
        }
    }
    ui.changed?.let { title ->
        Text(stringResource(R.string.djai_changed, title, "%.0f".format((ui.changedMatch ?: 0.0) * 100)), Modifier.padding(top = 6.dp), fontFamily = AppFonts.body, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (ui.pinned) Text(stringResource(R.string.djai_pinned), Modifier.padding(top = 6.dp), fontFamily = AppFonts.body, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tint)
    if (ui.effects.isNotEmpty()) Text(stringResource(R.string.djai_effects, ui.effects), Modifier.padding(top = 4.dp), fontFamily = AppFonts.body, fontSize = 11.sp, letterSpacing = 1.2.sp, color = tint.copy(alpha = .8f))
    // The window under this says what the match is made of once the mix is planned.
    if (ui.steps.isEmpty()) ui.match?.let { match ->
        Text(stringResource(R.string.djai_match, "%.0f".format(match * 100)), Modifier.padding(top = 4.dp), fontFamily = AppFonts.body, fontSize = 11.sp, color = tint.copy(alpha = .8f))
    }
}

/** Plain below 70 percent, cyan from 70 percent, and gold for a mix that is planned, reaches 90 percent and has all that gold asks for. Without a match yet it is plain. Over light ground, where [ink] is dark, the colours are deep ones. */
fun matchColor(match: Double?, ink: Color = Color.White, gold: Boolean = false): Color {
    val dark = ink.luminance() > .5f
    return when {
        match == null -> ink
        gold -> if (dark) Color(0xFFE3B341) else Color(0xFF7A5810)
        match >= MixPlanner.MIN_MATCH -> if (dark) Color(0xFF22D3EE) else Color(0xFF0B6B80)
        else -> ink
    }
}
