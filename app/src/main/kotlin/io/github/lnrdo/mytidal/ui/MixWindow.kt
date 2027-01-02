package io.github.lnrdo.mytidal.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.dj.MixMove
import io.github.lnrdo.mytidal.core.dj.MixScript
import io.github.lnrdo.mytidal.core.dj.MixStep
import io.github.lnrdo.mytidal.core.dj.Lack
import io.github.lnrdo.mytidal.core.dj.Recipe
import io.github.lnrdo.mytidal.core.dj.Spot
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.DjPhase
import io.github.lnrdo.mytidal.playback.dj.DjUi
import kotlin.math.ceil

@Composable
fun recipeName(recipe: Recipe): String = stringResource(when (recipe) {
    Recipe.BASS_SWAP -> R.string.recipe_bass; Recipe.FILTER_OUT -> R.string.recipe_filter; Recipe.LOWPASS_IN -> R.string.recipe_lowpass; Recipe.LOOP_INTRO -> R.string.recipe_loop
    Recipe.TENSION -> R.string.recipe_tension; Recipe.ECHO_OUT -> R.string.recipe_echo; Recipe.STEMS -> R.string.recipe_stems; Recipe.BLEND -> R.string.recipe_blend; Recipe.LOOP_OUTRO -> R.string.recipe_hold
})

/** What a mix is short of gold for. */
private fun lackWords(lack: Lack): Int = when (lack) {
    Lack.BEATS -> R.string.lack_beats; Lack.BAR -> R.string.lack_bar; Lack.VOICES -> R.string.lack_voices; Lack.TEMPO -> R.string.lack_tempo; Lack.KEY -> R.string.lack_key; Lack.ENERGY -> R.string.lack_energy
    Lack.GROOVE -> R.string.lack_groove; Lack.STYLE -> R.string.lack_style; Lack.PHRASE -> R.string.lack_phrase; Lack.UNKNOWN -> R.string.lack_unknown
}

/** What a step does, in words. */
@Composable
fun stepWords(step: MixStep): String = when (step.move) {
    MixMove.BLEND -> stringResource(R.string.step_blend)
    MixMove.LOWPASS -> stringResource(R.string.step_lowpass)
    MixMove.HIGHPASS -> stringResource(R.string.step_highpass)
    MixMove.LOOP -> stringResource(if (step.incoming) R.string.step_loop_in else R.string.step_loop_out, if (step.loopBeats < 1) "½" else step.loopBeats.toInt().toString())
    MixMove.BASS_SWAP -> stringResource(R.string.step_bass)
    MixMove.ECHO -> stringResource(R.string.step_echo)
    MixMove.CUT -> stringResource(R.string.step_cut)
    MixMove.LEAVE -> stringResource(R.string.step_leave)
    MixMove.STEM -> stringResource(if (step.stem == 0) (if (step.incoming) R.string.step_voice_in else R.string.step_voice_out) else if (step.incoming) R.string.step_bass_in else R.string.step_bass_out)
}

@Composable
private fun exitWords(spot: Spot): String? = when (spot) {
    Spot.OUTRO -> R.string.exit_outro; Spot.MIX_OUT -> R.string.exit_mix_out; Spot.BREAK -> R.string.exit_break; else -> null
}?.let { stringResource(it) }

@Composable
private fun entryWords(spot: Spot): String? = when (spot) {
    Spot.INTRO -> R.string.entry_intro; Spot.DROP -> R.string.entry_drop; Spot.CHORUS -> R.string.entry_chorus; Spot.VOICE -> R.string.entry_voice; else -> null
}?.let { stringResource(it) }

/**
 * What D'JAI does along a transition: the way of mixing and what it does now in words, both songs with their volume, bass, filters, loops and cues, where the bass
 * changes hands, and what comes next. It is drawn from the same steps that the mixer runs.
 */
@Composable
fun MixWindow(ui: DjUi, tint: Color) {
    val script = remember(ui.steps, ui.beats, ui.swap) { MixScript(ui.beats.coerceAtLeast(1).toDouble(), ui.swap, ui.steps) }
    val mixing = ui.phase == DjPhase.MIXING
    var progress by remember { mutableFloatStateOf(0f) }
    // Only a mix that runs moves, and only the picture reads it on every frame.
    LaunchedEffect(mixing, ui.running) { if (mixing) { progress = DjMix.mixer.progress; while (ui.running) withFrameNanos { progress = DjMix.mixer.progress } } else progress = 0f }
    val beat by remember(script) { derivedStateOf { (progress * script.beats).toInt() } }
    val now = ui.step?.takeIf { mixing }
    val coming = ui.steps.filter { it.move != MixMove.BLEND && it !== now && it.from > (if (mixing) beat.toDouble() else -1.0) }.distinctBy { it.from to it.move }.take(3)
    Column(Modifier.fillMaxWidth()) {
        ui.recipe?.let { Text(recipeName(it), fontFamily = AppFonts.body, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tint) }
        Text(now?.let { stepWords(it) } ?: stringResource(if (mixing) R.string.step_blend else R.string.mix_ready), Modifier.padding(top = 2.dp), fontFamily = AppFonts.body, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .85f), maxLines = 2)
        // The cues that D'JAI chose for this pair, and why the change is where it is.
        val spots = listOfNotNull(ui.exit?.let { exitWords(it) }, ui.entry?.let { entryWords(it) })
        if (spots.isNotEmpty()) Text(spots.joinToString(". ") + ".", Modifier.padding(top = 2.dp), fontFamily = AppFonts.body, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .75f))
        // Why something repeats: a loop is only made when the mix needs it.
        when (ui.recipe) {
            Recipe.LOOP_OUTRO -> R.string.loop_why_outro
            Recipe.LOOP_INTRO -> if (ui.entry == Spot.VOICE) R.string.loop_why_voice else R.string.loop_why_intro
            Recipe.TENSION -> R.string.loop_why_tension
            else -> null
        }?.let { Text(stringResource(it), Modifier.padding(top = 2.dp), fontFamily = AppFonts.body, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .75f)) }
        val says = stringResource(R.string.mix_picture, ui.beats / 4)
        val ink = MaterialTheme.colorScheme.onSurface
        val paths = remember { List(4) { Path() } }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Column(Modifier.height(116.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                for (lane in listOf(R.string.djai_lane_out, R.string.djai_lane_in)) Text(stringResource(lane), fontFamily = AppFonts.mono, fontSize = 11.sp, color = ink.copy(alpha = .65f))
            }
            Canvas(Modifier.weight(1f).height(116.dp).testTag("djai-lanes").clearAndSetSemantics { contentDescription = says }) { drawMix(ui, script, tint, ink, paths, if (mixing) progress else -1f) }
        }
        for (step in coming) {
            val bars = ceil((step.from - if (mixing) beat.toDouble() else 0.0) / 4).toInt()
            Row(Modifier.padding(top = 4.dp)) {
                Text(if (bars <= 0) stringResource(R.string.step_at_start) else stringResource(R.string.step_in_bars, bars), fontFamily = AppFonts.mono, fontSize = 11.sp, color = ink.copy(alpha = .6f))
                Text("  " + stepWords(step), fontFamily = AppFonts.body, fontSize = 12.sp, color = ink.copy(alpha = .8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        ui.match?.let { match ->
            val words = if (ui.gold) stringResource(R.string.match_gold, "%.0f".format(match * 100)) else ui.lack?.let { stringResource(R.string.match_short, "%.0f".format(match * 100), stringResource(lackWords(it))) }
            if (words != null) Text(words, Modifier.padding(top = 8.dp), fontFamily = AppFonts.body, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (ui.gold) tint else ink.copy(alpha = .85f))
        }
        if (!mixing) {
            @Composable fun part(name: Int, score: Double?) = score?.let { stringResource(name) + " " + "%.0f%%".format(it * 100) }
            val why = listOfNotNull(part(R.string.why_tempo, ui.tempoScore), part(R.string.why_key, ui.keyScore.takeIf { ui.keyIn != null }), part(R.string.why_energy, ui.energyScore), part(R.string.why_style, ui.genreScore))
            if (why.isNotEmpty()) Text(stringResource(R.string.why_title, why.joinToString(" · ")), Modifier.padding(top = 8.dp), fontFamily = AppFonts.body, fontSize = 12.sp, color = ink.copy(alpha = .7f))
        }
    }
}

private fun DrawScope.drawMix(ui: DjUi, script: MixScript, tint: Color, ink: Color, paths: List<Path>, progress: Float) {
    val gap = 10.dp.toPx(); val lane = (size.height - gap) / 2; val w = size.width
    val bass = 7.dp.toPx(); val room = lane - bass - 3.dp.toPx()
    fun x(beat: Double) = (beat / script.beats * w).toFloat()
    // The bars, and every fourth one a little clearer.
    var b = 0
    while (b <= script.beats) { drawRect(ink.copy(alpha = if (b % 16 == 0) .22f else .09f), Offset(x(b.toDouble()), 0f), Size(1.dp.toPx(), size.height)); b += 4 }
    val g = DoubleArray(6)
    val points = 96
    for (p in paths) p.rewind()
    for (song in 0..1) {
        val top = song * (lane + gap); val floor = top + room
        val fill = paths[song]; val filter = paths[2 + song]
        fill.moveTo(0f, floor)
        for (i in 0..points) {
            val u = i / points.toDouble(); val px = (u * w).toFloat(); val at = u * script.beats
            script.gains(u, g)
            val voice = script.stem(song == 1, 0, at)
            val level = (g[song * 3 + 1] * (.7 + .3 * voice)).toFloat().coerceIn(0f, 1f)
            fill.lineTo(px, floor - level * room)
            // The high-pass climbs from below and the low-pass hangs from above: the line is the edge of what is let through.
            val fy = if (song == 0) floor - script.highpassClosed(u).toFloat() * room * .9f else top + (1f - script.lowpassOpen(u).toFloat()) * room * .9f
            if (i == 0) filter.moveTo(px, fy) else filter.lineTo(px, fy)
            // The bass has a bar of its own, as it changes hands at once.
            drawRect(tint.copy(alpha = .1f + .85f * g[song * 3].toFloat() * (if (song == 0) script.stem(false, 2, at) else script.stem(true, 2, at)).toFloat()), Offset(px, top + lane - bass), Size(w / points + 1f, bass))
        }
        fill.lineTo(w, floor); fill.close()
        drawPath(fill, tint.copy(alpha = .32f))
        if (ui.steps.any { it.move == if (song == 0) MixMove.HIGHPASS else MixMove.LOWPASS }) drawPath(filter, ink.copy(alpha = .8f), style = Stroke(1.5.dp.toPx()))
        for (s in ui.steps) if (s.incoming == (song == 1)) when (s.move) {
            // Each turn of a loop is a box of its own, so a loop that gets shorter is seen to.
            MixMove.LOOP -> { var at = s.from; while (at < s.to - 1e-6) { drawRect(ink.copy(alpha = .75f), Offset(x(at) + 1f, top + 2.dp.toPx()), Size((x(at + s.loopBeats) - x(at) - 2f).coerceAtLeast(1f), room - 4.dp.toPx()), style = Stroke(1.dp.toPx())); at += s.loopBeats } }
            MixMove.ECHO -> for (i in 0..5) drawCircle(ink.copy(alpha = .8f - i * .12f), (4 - i * .5f).dp.toPx(), Offset(x(s.to) + i * 11.dp.toPx(), top + room / 2))
            MixMove.STEM -> if (s.stem == 0) drawLine(ink, Offset(x(s.from), if (song == 0) top + room * .15f else top + room * .85f), Offset(x(s.to), if (song == 0) top + room * .85f else top + room * .15f), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            else -> Unit
        }
        for (cue in if (song == 0) ui.cuesOut else ui.cuesIn) { val cx = x(cue.beat); drawRect(ink.copy(alpha = .9f), Offset(cx, top), Size(1.5.dp.toPx(), room)); drawCircle(ink.copy(alpha = .9f), 3.dp.toPx(), Offset(cx + .75.dp.toPx(), top + 3.dp.toPx())) }
    }
    drawRect(ink, Offset(x(script.cut ?: (script.swap * script.beats)) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    if (progress >= 0f) { drawRect(ink.copy(alpha = .12f), Offset.Zero, Size(progress * w, size.height)); drawRect(tint, Offset(progress * w - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height)) }
}
