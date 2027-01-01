package io.github.lnrdo.mytidal.ui

import androidx.annotation.StringRes
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.VisualShow
import io.github.lnrdo.mytidal.core.VisualShow.Need
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The ways to draw the sound. [id] is what the settings keep. [axis] says whether the frequency axis under the picture means something for it. All of them use the one accent colour. */
enum class SpectrumStyle(val id: String, @StringRes val nameRes: Int, @StringRes val hintRes: Int, val axis: Boolean = false, val need: Need = Need.NOTHING) {
    Blocks("blocks", R.string.spectrum_blocks, R.string.spectrum_blocks_text, axis = true),
    PeakHold("peakhold", R.string.spectrum_peakhold, R.string.spectrum_peakhold_text, axis = true),
    Bars("bars", R.string.spectrum_bars, R.string.spectrum_bars_text, axis = true),
    Wave("wave", R.string.spectrum_wave, R.string.spectrum_wave_text, axis = true),
    Scope("scope", R.string.spectrum_scope, R.string.spectrum_scope_text),
    Flower("flower", R.string.spectrum_flower, R.string.spectrum_flower_text),
    Dots("dots", R.string.spectrum_dots, R.string.spectrum_dots_text, axis = true),
    Ring("ring", R.string.spectrum_ring, R.string.spectrum_ring_text),
    Mountains("mountains", R.string.spectrum_mountains, R.string.spectrum_mountains_text, need = Need.HISTORY),
    Particles("particles", R.string.spectrum_particles, R.string.spectrum_particles_text, need = Need.SPARKS),
    Ribbon("ribbon", R.string.spectrum_ribbon, R.string.spectrum_ribbon_text),
    Tunnel("tunnel", R.string.spectrum_tunnel, R.string.spectrum_tunnel_text, need = Need.TUNNEL),
    Waterfall("waterfall", R.string.spectrum_waterfall, R.string.spectrum_waterfall_text, axis = true, need = Need.HISTORY),
    Needles("needles", R.string.spectrum_needles, R.string.spectrum_needles_text, need = Need.NEEDLES),
    Mirror("mirror", R.string.spectrum_mirror, R.string.spectrum_mirror_text),
    Constellation("constellation", R.string.spectrum_constellation, R.string.spectrum_constellation_text),
    Liquid("liquid", R.string.spectrum_liquid, R.string.spectrum_liquid_text);

    /** Drawn as the grid of blocks of the analyzer, not as a picture of its own. */
    val blocky: Boolean get() = this == Blocks || this == PeakHold

    /** The style that follows this one, going round at the end. */
    fun next() = entries[(ordinal + 1) % entries.size]

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: Blocks }
}

private const val WAVE_SIZE = 512

/** What the styles draw from: the columns of the spectrum ([shown] and [peaks] belong to the analyzer) and the wave of the sound. [step] moves the time on at each frame. */
class VisualData(val columns: Int, val shown: FloatArray, val peaks: FloatArray) {
    val wave = FloatArray(WAVE_SIZE)
    /** Kept from frame to frame, so that drawing makes no new paths. */
    val paths = Array(3) { Path() }
    val show = VisualShow(columns)
    /** Room to work in, for the styles that place things. */
    val scratchX = FloatArray(32); val scratchY = FloatArray(32); val scratchR = FloatArray(32)
    var time = 0f
    var bass = 0f

    fun step(dt: Float, need: Need = Need.NOTHING) {
        time += dt
        val to = max(1, (columns * .12f).toInt())
        var sum = 0f
        for (i in 0 until to) sum += shown[i]
        bass = sum / to
        show.step(shown, bass, dt, need)
    }
}

/** Draws [data] in [style], in [color]. With [grounded] the styles that stand on a line stand on the bottom edge; the round ones stay in the middle. */
fun DrawScope.drawVisual(style: SpectrumStyle, data: VisualData, color: Color, grounded: Boolean = false) {
    when (style) {
        SpectrumStyle.Blocks, SpectrumStyle.PeakHold -> Unit
        SpectrumStyle.Bars -> bars(data, color, grounded)
        SpectrumStyle.Wave -> singleWave(data, color, grounded)
        SpectrumStyle.Scope -> scope(data, color)
        SpectrumStyle.Flower -> flower(data, color)
        SpectrumStyle.Dots -> dots(data, color, grounded)
        SpectrumStyle.Ring -> ring(data, color)
        SpectrumStyle.Mountains -> mountains(data, color)
        SpectrumStyle.Particles -> particles(data, color)
        SpectrumStyle.Ribbon -> ribbon(data, color)
        SpectrumStyle.Tunnel -> tunnel(data, color)
        SpectrumStyle.Waterfall -> waterfall(data, color)
        SpectrumStyle.Needles -> needles(data, color)
        SpectrumStyle.Mirror -> mirror(data, color)
        SpectrumStyle.Constellation -> constellation(data, color)
        SpectrumStyle.Liquid -> liquid(data, color)
    }
}

private fun DrawScope.bars(d: VisualData, color: Color, grounded: Boolean) {
    val n = d.columns; val pitch = size.width / n; val base = size.height * (if (grounded) 1f else .78f); val room = base * (if (grounded) .8f else .96f)
    // One shade for all the bars, made once a frame.
    val shade = Brush.verticalGradient(listOf(color, color.copy(alpha = .35f)), base - room, base)
    for (i in 0 until n) {
        val x = i * pitch + pitch * .15f; val bar = pitch * .7f
        val h = (d.shown[i] * room).coerceAtLeast(2f)
        drawRoundRect(shade, Offset(x, base - h), Size(bar, h), CornerRadius(bar / 2))
        // The reflection under the line, where there is room under it.
        if (!grounded) drawRoundRect(Brush.verticalGradient(listOf(color.copy(alpha = .22f), color.copy(alpha = 0f)), base, base + h * .5f), Offset(x, base), Size(bar, h * .5f), CornerRadius(bar / 2))
        val peak = d.peaks[i] * room
        drawRoundRect(color.copy(alpha = .7f), Offset(x, base - peak - bar), Size(bar, bar * .8f), CornerRadius(bar / 2))
    }
}

/** A smooth line through [count] points, made of quadratic curves between their middles. */
internal fun smoothPath(path: Path, count: Int, x: (Int) -> Float, y: (Int) -> Float): Path {
    path.reset()
    path.moveTo(x(0), y(0))
    for (i in 1 until count) path.quadraticTo(x(i - 1), y(i - 1), (x(i - 1) + x(i)) / 2f, (y(i - 1) + y(i)) / 2f)
    path.lineTo(x(count - 1), y(count - 1))
    return path
}

private fun DrawScope.singleWave(d: VisualData, color: Color, grounded: Boolean) {
    val n = d.columns; val base = if (grounded) size.height - 2.dp.toPx() else size.height * .8f
    val line = smoothPath(d.paths[0], n, { it * size.width / (n - 1) }, { base - d.shown[it] * base * .95f })
    val fill = d.paths[1].apply { reset(); addPath(line); lineTo(size.width, base); lineTo(0f, base); close() }
    drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = .45f), color.copy(alpha = 0f)), 0f, base))
    drawPath(line, color.copy(alpha = .25f), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(line, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.scope(d: VisualData, color: Color) {
    // The trace starts at a rising crossing of zero, so that the picture stands still.
    var start = 0
    for (i in 1 until WAVE_SIZE / 2) if (d.wave[i - 1] < 0f && d.wave[i] >= 0f) { start = i; break }
    var peak = .05f
    for (i in 0 until WAVE_SIZE) peak = max(peak, abs(d.wave[i]))
    val count = WAVE_SIZE - start - 1
    val path = smoothPath(d.paths[0], count, { it * size.width / (count - 1) }, { size.height / 2f - d.wave[start + it] / peak * size.height * .42f })
    drawPath(path, color.copy(alpha = .22f), style = Stroke(12.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(color.copy(alpha = .12f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.dp.toPx())
}

private fun DrawScope.flower(d: VisualData, color: Color) {
    val c = Offset(size.width / 2f, size.height / 2f); val side = min(size.width, size.height) * .45f
    for (layer in 0 until 2) {
        val path = d.paths[layer]
        path.reset()
        val steps = 180
        var lastX = 0f; var lastY = 0f
        for (s in 0..steps) {
            val a = 2f * PI.toFloat() * s / steps
            // The spectrum goes round four times, back and forth, so that the flower is even.
            val at = abs(s * 4f / steps % 2f - 1f) * (d.columns - 1)
            // A wide average over the columns: the petals swell and have no thorns.
            var sum = 0f; var weight = 0f
            for (k in -3..4) { val i = at.toInt() + k; val w = 1f - abs(i - at) / 4f; if (w > 0f) { sum += d.shown[if (i < 0) -i else if (i >= d.columns) 2 * (d.columns - 1) - i else i] * w; weight += w } }
            val e = sum / weight
            val petal = .72f + .28f * abs(cos(a * (6f + layer * 2f)))
            val r = side * (.42f + e * .9f).coerceAtMost(1f) * petal * (1f - layer * .35f) * (1f + d.bass * .12f)
            val ang = a + d.time * (.25f - layer * .5f)
            val x = c.x + cos(ang) * r; val y = c.y + sin(ang) * r
            // Curves between the middles of the points: the petals have no corners.
            if (s == 0) path.moveTo(x, y) else path.quadraticTo(lastX, lastY, (lastX + x) / 2f, (lastY + y) / 2f)
            lastX = x; lastY = y
        }
        path.lineTo(lastX, lastY)
        path.close()
        drawPath(path, Brush.radialGradient(listOf(color.copy(alpha = .38f), color.copy(alpha = .06f)), c, side))
        drawPath(path, color.copy(alpha = if (layer == 0) .95f else .6f), style = Stroke(1.5f.dp.toPx(), join = StrokeJoin.Round))
    }
}

private fun DrawScope.dots(d: VisualData, color: Color, grounded: Boolean) {
    val n = d.columns; val pitch = size.width / n; val r = pitch * .32f; val mid = if (grounded) size.height - r else size.height * .45f; val steps = 18
    val stepH = mid * .95f / steps
    for (i in 0 until n) {
        val lit = (d.shown[i] * steps).toInt()
        val x = i * pitch + pitch / 2f
        for (s in 0 until lit) {
            val fade = 1f - s / steps.toFloat() * .55f
            drawCircle(color.copy(alpha = fade), r, Offset(x, mid - s * stepH))
            if (!grounded) drawCircle(color.copy(alpha = fade * .35f), r, Offset(x, mid + s * stepH))
        }
        drawCircle(color.copy(alpha = .15f), r * .6f, Offset(x, mid))
    }
}

/** The red of the block that holds the highest level of each column. */
private val PeakRed = Color(0xFFE5484D)

/** The grid of blocks of the analyzer. [held] is the highest level of each column in the last seconds, for the style that keeps it in red. */
internal fun DrawScope.drawBlocks(shown: FloatArray, peaks: FloatArray, held: FloatArray?, rows: Int, color: Color) {
    val columns = shown.size
    val pitch = size.width / columns
    val gap = (pitch * .16f).coerceAtLeast(1f)
    val cell = pitch - gap
    val rowPitch = size.height / rows
    val dim = color.copy(alpha = .07f)
    for (column in 0 until columns) {
        val lit = (shown[column] * rows).roundToInt()
        val peak = (peaks[column] * rows).roundToInt().coerceAtMost(rows) - 1
        val top = if (held != null) (held[column] * rows).roundToInt().coerceAtMost(rows) - 1 else -1
        val x = column * pitch + gap / 2
        for (row in 0 until rows) {
            val y = size.height - (row + 1) * rowPitch + gap / 2
            // The foot of a column is a shade darker than its head.
            drawRect(when { row == top && top >= lit -> PeakRed; row < lit -> color.copy(alpha = .62f + .38f * (row + 1) / rows); row == peak && peak >= lit -> color.copy(alpha = .55f); else -> dim }, Offset(x, y), Size(cell, rowPitch - gap))
        }
    }
}

/** A made-up song drawn in [style], to show what it does. Only the one that is [playing] moves; the others are a picture of a moment of it. */
@Composable
fun SpectrumPreview(style: SpectrumStyle, playing: Boolean, color: Color, modifier: Modifier = Modifier) {
    val columns = 20
    val data = remember(style) { VisualData(columns, FloatArray(columns), FloatArray(columns)).also { song -> repeat(70) { song.pretend(1f / 30, style.need) } } }
    var frame by remember { mutableIntStateOf(0) }
    val still = LocalStill.current
    LaunchedEffect(playing, still, style) {
        var last = 0L
        while (playing && !still) {
            // Thirty pictures a second are enough for a small one.
            delay(20)
            withFrameNanos { now -> data.pretend(if (last == 0L) .016f else ((now - last) / 1e9f).coerceAtMost(.1f), style.need); last = now; frame++ }
        }
    }
    Canvas(modifier.clipToBounds()) { frame; if (style.blocky) drawBlocks(data.shown, data.peaks, if (style == SpectrumStyle.PeakHold) data.peaks else null, 12, color) else drawVisual(style, data, color) }
}

/** The next moment of the made-up song: two kicks a second, and melodies that come and go. */
private fun VisualData.pretend(dt: Float, need: Need) {
    val t = time + dt
    val kick = (1f - (t * 2f) % 1f).let { it * it * it }
    for (i in 0 until columns) {
        val u = i / (columns - 1f)
        val tune = .5f + .5f * sin(t * (1.3f + u * 3.1f) + i * 1.7f) * sin(t * .9f + i * .6f)
        val level = (kick * (1f - u * 3.2f).coerceAtLeast(0f) * .75f + tune * (.62f - .34f * u) + .06f).coerceIn(0f, 1f)
        shown[i] = if (level > shown[i]) level else max(level, shown[i] - dt * 1.4f)
        peaks[i] = max(shown[i], peaks[i] - dt * .35f)
    }
    for (i in wave.indices) wave[i] = .6f * sin(i * .05f + t * 5f) * (.5f + .5f * kick) + .25f * sin(i * .13f + t * 9f)
    step(dt, need)
}
