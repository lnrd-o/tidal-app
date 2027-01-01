package io.github.lnrdo.mytidal.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.dj.Cue
import io.github.lnrdo.mytidal.core.dj.CueKind
import io.github.lnrdo.mytidal.core.dj.PhaseLevel
import io.github.lnrdo.mytidal.core.dj.SongPhases

/** The name of a phase of a song. */
@StringRes
fun phaseName(kind: CueKind): Int = when (kind) {
    CueKind.CHORUS -> R.string.phase_chorus
    CueKind.VERSE -> R.string.phase_verse
    CueKind.BRIDGE -> R.string.phase_bridge
    CueKind.DROP -> R.string.phase_drop
    CueKind.BUILD -> R.string.phase_build
    CueKind.BREAK -> R.string.phase_break
    CueKind.PEAK -> R.string.phase_peak
    CueKind.OUTRO -> R.string.phase_outro
    else -> R.string.phase_intro
}

/**
 * The song as one track, cut into its parts: the energetic ones (chorus, drop, peak) are tall and carry a little of the accent, the ones that build are in
 * between, and the soft ones are low. What was played is full, what is loaded a shade clearer than the rest. A song whose parts are not known is one piece.
 * [swell] makes the track a little taller, for a finger that is on it.
 */
@Composable
fun SongTrack(cues: List<Cue>, duration: Long, played: Float, loaded: Float, ink: Color, accent: Color, round: Boolean, modifier: Modifier = Modifier, swell: () -> Float = { 0f }) {
    val phases = remember(cues, duration) { SongPhases.build(cues, duration) }
    Canvas(modifier) {
        val gap = 2.dp.toPx(); val unit = (if (round) 1f else .7f) * (1f + .25f * swell())
        fun piece(from: Float, to: Float, tall: Float, strong: Boolean) {
            val x0 = from * size.width; val x1 = (to * size.width - if (to < 1f) gap else 0f).coerceAtLeast(x0 + 1f)
            val h = tall * unit * density; val top = (size.height - h) / 2f
            val corner = CornerRadius(if (round) minOf(h, x1 - x0) / 2f else 0f)
            fun lay(color: Color, until: Float) { if (until > x0) clipRect(x0, 0f, until.coerceAtMost(x1), size.height) { drawRoundRect(color, Offset(x0, top), Size(x1 - x0, h), corner) } }
            lay(if (strong) lerp(ink, accent, .7f).copy(alpha = .42f) else ink.copy(alpha = .2f), x1)
            lay(ink.copy(alpha = .16f), loaded * size.width)
            lay(accent, played * size.width)
        }
        if (phases.isEmpty() || duration <= 0) piece(0f, 1f, 6f, false)
        else for (p in phases) piece(p.startMs.toFloat() / duration, p.endMs.toFloat() / duration, when (p.level) { PhaseLevel.ENERGETIC -> 10f; PhaseLevel.RISING -> 7f; PhaseLevel.SOFT -> 5f }, p.level == PhaseLevel.ENERGETIC)
    }
}
