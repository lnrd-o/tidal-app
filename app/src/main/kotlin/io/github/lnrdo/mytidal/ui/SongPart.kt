package io.github.lnrdo.mytidal.ui

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.dj.Countdown
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.CueKind
import io.github.lnrdo.mytidal.core.dj.HotCues
import io.github.lnrdo.mytidal.core.dj.SongBeats
import io.github.lnrdo.mytidal.core.dj.SongPhases
import io.github.lnrdo.mytidal.playback.dj.DjMix
import io.github.lnrdo.mytidal.playback.dj.SongGrid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

/** The beats of the song on the screen: the ones of the whole song when they are known, or else the live grid of D'JAI. */
internal class Pulse(val beats: SongBeats?, private val grid: SongGrid?) {
    val perBar: Int get() = beats?.perBar ?: grid?.beatsPerBar ?: 4
    val bpm: Double? get() = beats?.bpm ?: grid?.let { 60_000 / it.periodMs }
    /** Whether the place in the bar can be shown as a fact. */
    val sure: Boolean get() = beats?.let { it.corrected || it.confidence >= SongBeats.SURE } ?: (grid?.anchorInBar != null && grid.confidence >= SongBeats.SURE)

    /** The place in the bar at [ms], from 0, or -1 when no beat was heard yet. */
    fun inBar(ms: Double): Int = beats?.let { b -> b.beatAt(ms).let { if (it < 0) -1 else b.inBar(it) } } ?: grid?.inBar(ms) ?: -1

    /** How long it is from [ms] to the next beat, in milliseconds. */
    fun untilNext(ms: Double): Long {
        val next = beats?.let { b -> (b.beatAt(ms) + 1).let { if (it < b.size) b.timeMs(it) else ms + 1_000 } } ?: grid?.let { it.before(ms) + it.periodMs } ?: (ms + 1_000)
        return (next - ms).toLong().coerceIn(15L, 2_000L)
    }
}

@UnstableApi
@Composable
internal fun rememberPulse(vm: MainViewModel, trackId: String): Pulse? {
    val changes by vm.app.beats.changes.collectAsStateWithLifecycle()
    val beats by produceState<SongBeats?>(null, trackId, changes) { value = vm.app.beats.get(trackId) }
    val grid by DjMix.songGrid.collectAsStateWithLifecycle()
    val live = grid?.takeIf { it.song == trackId }
    // The live grid is published often; with the beats of the whole song at hand it is not looked at.
    return remember(beats, if (beats == null) live else null) { if (beats == null && live == null) null else Pulse(beats, live) }
}

/** Where the song is at this very moment: the position comes twice a second, and the clock fills the time between. */
internal class SongNow(private val position: StateFlow<Long>) {
    private var seen = position.value; private var at = SystemClock.elapsedRealtime()
    var playing = false
    fun tell(ms: Long) { seen = ms; at = SystemClock.elapsedRealtime() }
    fun ms(): Double = if (playing) seen + (SystemClock.elapsedRealtime() - at).coerceAtMost(1_500L).toDouble() else position.value.toDouble()
}

/** The beat of the bar that sounds, from 0, or -1. It wakes up once for each beat, and only while the song plays and the screen is in view. */
@Composable
private fun rememberBeat(pulse: Pulse?, playing: Boolean, now: SongNow, position: StateFlow<Long>): IntState {
    val beat = remember { mutableIntStateOf(-1) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(pulse, playing, now) {
        now.playing = playing
        if (pulse == null) { beat.intValue = -1; return@LaunchedEffect }
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            position.collectLatest { ms ->
                now.tell(ms)
                do { beat.intValue = pulse.inBar(now.ms()); if (playing) delay(pulse.untilNext(now.ms())) } while (playing)
            }
        }
    }
    return beat
}

@Composable
internal fun countdownWords(left: Countdown): String =
    if (left.bars > 0) pluralStringResource(R.plurals.part_bars, left.bars, stringResource(phaseName(left.kind)), left.bars)
    else pluralStringResource(R.plurals.part_beats, left.beats, stringResource(phaseName(left.kind)), left.beats)

private data class Part(val kind: CueKind, val left: Countdown?)

/** How far the next part of the song is: counted on the real beats, or by the tempo when only that is known. */
internal fun partsLeft(cues: List<Cue>, ms: Long, pulse: Pulse?, bpm: Double?): Countdown? =
    pulse?.beats?.let { HotCues.countdown(cues, ms, it) } ?: HotCues.countdown(cues, ms, pulse?.bpm ?: bpm, pulse?.perBar ?: 4)

/**
 * The part of the song that plays, what comes next and when, and the beats of the bar as dots: "Chorus · Bridge in 5 bars". It takes no room for a song whose
 * parts are not known.
 */
@UnstableApi
@Composable
internal fun PartLine(vm: MainViewModel, trackId: String, cues: List<Cue>, duration: Long, playing: Boolean, ink: Color, accent: Color, modifier: Modifier = Modifier, size: TextUnit = 12.sp) {
    val phases = remember(cues, duration) { SongPhases.build(cues, duration) }
    if (phases.isEmpty()) return
    val flow = LocalPlaybackPosition.current
    val position = flow.collectAsStateWithLifecycle()
    val pulse = rememberPulse(vm, trackId)
    val known by DjMix.known.collectAsStateWithLifecycle()
    val bpm = known[trackId]?.bpm
    val part: State<Part?> = remember(phases, pulse, bpm) { derivedStateOf { SongPhases.at(phases, position.value)?.let { Part(it.kind, partsLeft(cues, position.value, pulse, bpm)) } } }
    val now = remember(flow) { SongNow(flow) }
    val beat = rememberBeat(pulse, playing, now, flow)
    val shown = part.value
    val name = shown?.let { stringResource(phaseName(it.kind)) }.orEmpty()
    val next = shown?.left?.let { countdownWords(it) }
    val says = if (next != null) stringResource(R.string.part_says, name, next) else name
    Row(modifier.fillMaxWidth().heightIn(min = 18.dp).testTag("song-part").clearAndSetSemantics { contentDescription = says }, verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontFamily = AppFonts.body, fontSize = size, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
        Text(if (next != null) "  ·  $next" else "", Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = size, color = ink.copy(alpha = .7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (pulse?.sure == true) {
            val count = pulse.perBar
            Canvas(Modifier.padding(start = 10.dp).width((count * 11 - 4).dp).height(8.dp)) {
                for (i in 0 until count) {
                    val on = beat.intValue == i
                    drawCircle(if (on) accent else ink.copy(alpha = .28f), (if (on && i == 0) 4f else if (on) 3.5f else 2.75f) * density, Offset((3.5f + i * 11f) * density, center.y))
                }
            }
        }
    }
}

/**
 * The count of the bar as it sounds, how sure D'JAI is of it, and the button that corrects it. What the listener says here is kept apart from what the app works
 * out, and always wins.
 */
@UnstableApi
@Composable
internal fun BarCard(vm: MainViewModel, trackId: String, playing: Boolean, modifier: Modifier = Modifier) {
    val pulse = rememberPulse(vm, trackId)
    val flow = LocalPlaybackPosition.current
    val now = remember(flow) { SongNow(flow) }
    val beat = rememberBeat(pulse, playing, now, flow)
    val ink = MaterialTheme.colorScheme.onSurface
    // The finger comes down on the beat; the click is only known when it leaves.
    val touched = remember { doubleArrayOf(-1.0) }
    val beats = pulse?.beats
    val words = when {
        beats == null -> stringResource(R.string.bar_listening)
        beats.corrected -> stringResource(R.string.bar_yours)
        pulse.sure -> stringResource(R.string.bar_sure, (beats.confidence * 100).toInt())
        else -> stringResource(R.string.bar_unsure, (beats.confidence * 100).toInt())
    }
    Column(modifier.fillMaxWidth().testTag("bar-card")) {
        Text(stringResource(R.string.bar_title).uppercase(), fontFamily = AppFonts.body, fontSize = 11.sp, letterSpacing = 1.4.sp, color = ink.copy(alpha = .6f))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (i in 0 until (pulse?.perBar ?: 4)) Count(i, beat, if (i == 0) goldInk() else ink, ink)
            }
            OutlinedButton({ vm.markOne(trackId, touched[0].takeIf { it >= 0 } ?: now.ms()); touched[0] = -1.0 }, Modifier.heightIn(min = 48.dp).pointerInput(now) {
                awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); touched[0] = now.ms() }
            }, border = BorderStroke(1.dp, ink.copy(alpha = .3f)), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) {
                Text(stringResource(R.string.bar_mark), fontFamily = AppFonts.body, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(words, Modifier.weight(1f), fontFamily = AppFonts.body, fontSize = 12.sp, lineHeight = 17.sp, color = ink.copy(alpha = .7f))
            if (beats?.corrected == true) { Spacer(Modifier.size(8.dp)); TextButton({ vm.clearOnes(trackId) }) { Text(stringResource(R.string.bar_clear), fontFamily = AppFonts.body, fontSize = 13.sp, color = ink) } }
        }
    }
}

/** One number of the count. It reads the beat by itself, so that only the numbers are composed again on a beat. */
@Composable
private fun Count(i: Int, beat: IntState, lit: Color, ink: Color) {
    val on by remember(i, beat) { derivedStateOf { beat.intValue == i } }
    Text("${i + 1}", fontFamily = AppFonts.mono, fontSize = 26.sp, fontWeight = FontWeight.Medium, color = if (on) lit else ink.copy(alpha = .3f))
}
