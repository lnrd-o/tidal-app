package io.github.lnrdo.mytidal.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.github.lnrdo.mytidal.core.VisualShow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val TURN = 2f * PI.toFloat()

/** Bars around a circle that beats with the bass. The lowest notes are at the foot and both halves mirror each other. */
internal fun DrawScope.ring(d: VisualData, color: Color) {
    val c = Offset(size.width / 2f, size.height / 2f); val side = min(size.width, size.height) / 2f
    val inner = side * (.44f + .06f * d.bass); val room = side * .46f
    val bars = d.columns * 2
    val thick = (TURN * inner / bars * .55f).coerceAtLeast(2f)
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .10f + .30f * d.bass), color.copy(alpha = 0f)), c, inner), inner, c)
    drawCircle(color.copy(alpha = .8f), inner - thick, c, style = Stroke(1.5.dp.toPx()))
    for (i in 0 until bars) {
        val column = if (i < d.columns) i else bars - 1 - i
        val angle = TURN * (i + .5f) / bars + PI.toFloat() / 2f
        val reach = inner + thick + d.shown[column] * room
        val x = cos(angle); val y = sin(angle)
        drawLine(color.copy(alpha = .55f + .45f * d.shown[column]), Offset(c.x + x * inner, c.y + y * inner), Offset(c.x + x * reach, c.y + y * reach), thick, StrokeCap.Round)
        val peak = inner + thick + d.peaks[column] * room + thick
        drawCircle(color.copy(alpha = .6f), thick * .38f, Offset(c.x + x * peak, c.y + y * peak))
    }
}

/** The spectrums of the last moments, one behind the other, as a range of mountains. */
internal fun DrawScope.mountains(d: VisualData, color: Color) {
    val layers = 16
    val back = size.height * .30f; val front = size.height * .97f
    // Each range hides what is behind it by taking it away, not by painting over it, so that it stands on any ground.
    drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint())
    for (layer in layers - 1 downTo 0) {
        // Each range moves back a little at every frame, not a whole step at once.
        val depth = ((layer + d.show.glide) / layers).coerceAtMost(1f)
        val near = 1f - depth
        val row = d.show.row(layer)
        val base = back + (front - back) * near.pow(1.35f)
        val wide = size.width * (.52f + .48f * near); val left = (size.width - wide) / 2f
        val tall = size.height * (.16f + .26f * near)
        val n = d.columns
        // The low notes stand in the middle, so the highest peak is there.
        val line = smoothPath(d.paths[0], n * 2, { left + it * wide / (n * 2 - 1) }, { base - row[if (it < n) n - 1 - it else it - n] * tall })
        val fill = d.paths[1].apply { reset(); addPath(line); lineTo(left + wide, base); lineTo(left, base); close() }
        drawPath(fill, Color.Black, blendMode = androidx.compose.ui.graphics.BlendMode.Clear)
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = .30f * near), color.copy(alpha = 0f)), base - tall, base))
        drawPath(line, color.copy(alpha = (.12f + .88f * near * near) * if (layer == layers - 1) 1f - d.show.glide else 1f), style = Stroke((.8f + 1.6f * near).dp.toPx(), join = StrokeJoin.Round))
    }
    drawContext.canvas.restore()
}

/** Sparks that leap at each beat over a low glow. */
internal fun DrawScope.particles(d: VisualData, color: Color) {
    val show = d.show
    val floor = size.height * .8f
    // A light on the floor, flat and without an edge.
    withTransform({ scale(1f, .24f, Offset(size.width / 2f, floor)) }) {
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .15f + .5f * d.bass), color.copy(alpha = 0f)), Offset(size.width / 2f, floor), size.width * .5f), size.width * .5f, Offset(size.width / 2f, floor))
    }
    val n = d.columns
    for (i in 0 until n) {
        val x = (i + .5f) * size.width / n
        drawCircle(color.copy(alpha = .35f + .6f * d.shown[i]), (1.5f + 2.5f * d.shown[i]).dp.toPx(), Offset(x, floor - d.shown[i] * size.height * .16f))
    }
    for (i in 0 until VisualShow.SPARKS) {
        val life = show.sparkLife[i]
        if (life <= 0f) continue
        val at = Offset(show.sparkX[i] * size.width, show.sparkY[i] * size.height)
        val r = (1.2f + 4f * show.sparkSize[i]).dp.toPx() * (.4f + .6f * life)
        drawCircle(color.copy(alpha = life * .22f), r * 2.6f, at)
        drawCircle(lerp(color, Color.White, .5f * life).copy(alpha = life), r, at)
    }
}

/** Waves of the low, the middle and the high notes that cross each other. */
internal fun DrawScope.ribbon(d: VisualData, color: Color) {
    val n = d.columns; val mid = size.height / 2f; val points = 48
    for (band in 0 until 3) {
        var sum = 0f
        val from = n * band / 3; val to = max(from + 1, n * (band + 1) / 3)
        for (i in from until to) sum += d.shown[i]
        val level = sum / (to - from)
        val waves = 1.1f + band * .75f; val speed = (1.1f + band * .55f) * if (band % 2 == 0) 1f else -1f
        fun y(i: Int, side: Float): Float {
            val u = i / (points - 1f)
            // The ribbon is held at both ends.
            val hold = sin(u * PI.toFloat())
            return mid + hold * size.height * ((.05f + .36f * level) * sin(u * waves * TURN + d.time * speed + band * 2.1f) + side * (.012f + .05f * level) * sin(u * 5f + d.time * 1.7f + band))
        }
        val top = smoothPath(d.paths[0], points, { it * size.width / (points - 1) }, { y(it, 1f) })
        val body = d.paths[1].apply { reset(); addPath(top); for (i in points - 1 downTo 0) lineTo(i * size.width / (points - 1), y(i, -1f) + 3.dp.toPx()); close() }
        val ink = lerp(color, Color.White, band * .22f)
        drawPath(body, Brush.horizontalGradient(listOf(ink.copy(alpha = .05f), ink.copy(alpha = .55f), ink.copy(alpha = .05f))))
        drawPath(top, Brush.horizontalGradient(listOf(ink.copy(alpha = .1f), ink, ink.copy(alpha = .1f))), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Rings that come toward the eye, faster with the bass, each bent by the spectrum. */
internal fun DrawScope.tunnel(d: VisualData, color: Color) {
    val c = Offset(size.width / 2f, size.height / 2f); val far = hypot(size.width, size.height) * .55f
    for (z in d.show.rings) {
        val near = z * z * z
        val r = far * (.03f + near)
        val path = d.paths[0].apply { reset() }
        val turn = d.time * .12f + z * 1.4f
        val steps = 48
        for (s in 0..steps) {
            val at = s % steps
            val column = (abs(at - steps / 2) * (d.columns - 1)) / (steps / 2)
            val bend = r * (1f + .22f * d.shown[column])
            val a = TURN * at / steps + turn
            val x = c.x + cos(a) * bend; val y = c.y + sin(a) * bend
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        // Rings are born out of the dark and leave softly past the edge.
        val alpha = (z * 2.2f).coerceAtMost(1f) * (1f - ((z - .86f) / .14f).coerceIn(0f, 1f))
        drawPath(path, color.copy(alpha = alpha * (.35f + .65f * d.bass)), style = Stroke((.6f + 5f * near + 3f * near * d.bass).dp.toPx(), join = StrokeJoin.Round))
    }
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .25f + .55f * d.bass), color.copy(alpha = 0f)), c, far * .16f), far * .16f, c)
}

/** The spectrum runs down the screen as time goes by: the newest at the top, bright where it was loud. */
internal fun DrawScope.waterfall(d: VisualData, color: Color) {
    val rows = VisualShow.ROWS; val n = d.columns
    val w = size.width / n; val h = size.height / (rows - 1)
    for (age in 0 until rows) {
        val row = d.show.row(age)
        val y = if (age == 0) 0f else (age - 1 + d.show.glide) * h
        val tall = if (age == 0) h * d.show.glide else h
        val fade = 1f - age / rows.toFloat() * .75f
        for (i in 0 until n) {
            val level = row[i]
            if (level < .05f) continue
            drawRect((if (level > .6f) lerp(color, Color.White, (level - .6f) * 1.4f) else color).copy(alpha = (level * level * 1.3f).coerceAtMost(1f) * fade), Offset(i * w, y), Size(w + .5f, tall + .5f))
        }
    }
}

/** Two meters with a needle, the left one for the low half of the sound and the right one for the high half. */
internal fun DrawScope.needles(d: VisualData, color: Color) {
    val stacked = size.height > size.width * 1.1f
    val room = if (stacked) Size(size.width, size.height / 2f) else Size(size.width / 2f, size.height)
    for (side in 0..1) {
        val level = if (side == 0) d.show.lowNeedle else d.show.highNeedle
        val origin = if (stacked) Offset(0f, side * room.height) else Offset(side * room.width, 0f)
        val r = min(room.width * .46f, room.height * .72f)
        val pivot = Offset(origin.x + room.width / 2f, origin.y + (room.height + r) / 2f)
        fun at(u: Float, length: Float): Offset { val a = PI.toFloat() * (1.22f + .56f * u); return Offset(pivot.x + cos(a) * length, pivot.y + sin(a) * length) }
        for (i in 0..20) {
            val u = i / 20f; val long = i % 5 == 0
            val ink = if (u > .78f) NeedleRed else color
            drawLine(ink.copy(alpha = if (u <= level) 1f else .35f), at(u, r), at(u, r * if (long) .88f else .93f), (if (long) 2.5f else 1.5f).dp.toPx(), StrokeCap.Round)
        }
        drawArc(color.copy(alpha = .3f), 180f * 1.22f, 180f * .56f, false, Offset(pivot.x - r * 1.04f, pivot.y - r * 1.04f), Size(r * 2.08f, r * 2.08f), style = Stroke(1.dp.toPx()))
        drawLine(color.copy(alpha = .25f), pivot, at(level, r * .96f), 8.dp.toPx(), StrokeCap.Round)
        drawLine(if (level > .78f) NeedleRed else color, pivot, at(level, r * .96f), 2.5.dp.toPx(), StrokeCap.Round)
        drawCircle(color, 6.dp.toPx(), pivot)
    }
}

private val NeedleRed = Color(0xFFE5484D)

/** Bars from the middle out to both sides and both ways, the low notes at the centre. */
internal fun DrawScope.mirror(d: VisualData, color: Color) {
    val n = d.columns; val pitch = size.width / (n * 2); val bar = pitch * .62f; val mid = size.height / 2f
    for (i in 0 until n) {
        val h = max(bar, d.shown[i] * size.height * .92f)
        val ink = color.copy(alpha = 1f - .55f * i / n)
        for (x in floatArrayOf(size.width / 2f + i * pitch + (pitch - bar) / 2f, size.width / 2f - (i + 1) * pitch + (pitch - bar) / 2f))
            drawRoundRect(ink, Offset(x, mid - h / 2f), Size(bar, h), CornerRadius(bar / 2f))
    }
}

/** Stars that drift, joined to their neighbours when the sound of their band is strong. */
internal fun DrawScope.constellation(d: VisualData, color: Color) {
    val stars = 30; val reach = min(size.width, size.height) * .30f
    val xs = d.scratchX; val ys = d.scratchY
    for (i in 0 until stars) {
        // Each star has its own place (the golden ratio spreads them evenly) and a slow orbit around it.
        val u = (i * .61803f) % 1f; val v = (i + .5f) / stars
        val level = d.shown[i * (d.columns - 1) / (stars - 1)]
        val orbit = reach * (.10f + .16f * level)
        xs[i] = size.width * (.08f + .84f * u) + cos(d.time * (.22f + .05f * (i % 5)) + i) * orbit
        ys[i] = size.height * (.08f + .84f * v) + sin(d.time * (.19f + .06f * (i % 4)) + i * 2f) * orbit
    }
    for (a in 0 until stars) for (b in a + 1 until stars) {
        val far = hypot(xs[a] - xs[b], ys[a] - ys[b])
        if (far >= reach) continue
        val energy = (d.shown[a * (d.columns - 1) / (stars - 1)] + d.shown[b * (d.columns - 1) / (stars - 1)]) / 2f
        drawLine(color.copy(alpha = ((1f - far / reach) * (.12f + 1.1f * energy)).coerceAtMost(.9f)), Offset(xs[a], ys[a]), Offset(xs[b], ys[b]), (.6f + 1.6f * energy).dp.toPx())
    }
    for (i in 0 until stars) {
        val level = d.shown[i * (d.columns - 1) / (stars - 1)]
        drawCircle(color.copy(alpha = .12f + .2f * level), (5f + 14f * level).dp.toPx(), Offset(xs[i], ys[i]))
        drawCircle(lerp(color, Color.White, level * .6f), (1.6f + 3.4f * level).dp.toPx(), Offset(xs[i], ys[i]))
    }
}

/** Drops that grow with their part of the sound, and flow into each other when they meet. */
internal fun DrawScope.liquid(d: VisualData, color: Color) {
    val drops = 8; val side = min(size.width, size.height)
    val xs = d.scratchX; val ys = d.scratchY; val rs = d.scratchR
    for (i in 0 until drops) {
        val level = if (i == 0) d.bass else d.shown[i * (d.columns - 1) / drops]
        rs[i] = side * if (i == 0) .15f + .09f * level else .045f + .085f * level
        val a = d.time * (.35f + .05f * i) * (if (i % 2 == 0) 1f else -1f) + i * TURN / (drops - 1)
        val away = if (i == 0) 0f else side * (.20f + .11f * sin(d.time * .6f + i * 1.9f))
        xs[i] = size.width / 2f + cos(a) * away * (size.width / side).coerceAtMost(1.5f); ys[i] = size.height / 2f + sin(a) * away * (size.height / side).coerceAtMost(1.5f)
    }
    for (a in 0 until drops) for (b in a + 1 until drops) neck(d, color, xs[a], ys[a], rs[a], xs[b], ys[b], rs[b])
    for (i in 0 until drops) {
        val at = Offset(xs[i], ys[i])
        drawCircle(color, rs[i], at)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .38f), Color.White.copy(alpha = 0f)), Offset(at.x - rs[i] * .35f, at.y - rs[i] * .35f), rs[i] * .5f), rs[i] * .5f, Offset(at.x - rs[i] * .35f, at.y - rs[i] * .35f))
    }
}

/** The neck between two drops that are near: the curve that the surface of a liquid makes between them. */
private fun DrawScope.neck(d: VisualData, color: Color, x1: Float, y1: Float, r1: Float, x2: Float, y2: Float, r2: Float) {
    val far = hypot(x2 - x1, y2 - y1)
    if (far > (r1 + r2) * 1.55f || far <= abs(r1 - r2) || far == 0f) return
    val half = PI.toFloat() / 2f; val pi = PI.toFloat()
    val u1 = if (far < r1 + r2) acos(((r1 * r1 + far * far - r2 * r2) / (2 * r1 * far)).coerceIn(-1f, 1f)) else 0f
    val u2 = if (far < r1 + r2) acos(((r2 * r2 + far * far - r1 * r1) / (2 * r2 * far)).coerceIn(-1f, 1f)) else 0f
    val between = atan2(y2 - y1, x2 - x1); val spread = acos(((r1 - r2) / far).coerceIn(-1f, 1f))
    val v = .5f
    val a1 = between + u1 + (spread - u1) * v; val b1 = between - u1 - (spread - u1) * v
    val a2 = between + pi - u2 - (pi - u2 - spread) * v; val b2 = between - pi + u2 + (pi - u2 - spread) * v
    fun px(x: Float, a: Float, r: Float) = x + cos(a) * r
    fun py(y: Float, a: Float, r: Float) = y + sin(a) * r
    val gap = hypot(px(x1, a1, r1) - px(x2, a2, r2), py(y1, a1, r1) - py(y2, a2, r2))
    val pull = min(v * 2.4f, gap / (r1 + r2)) * min(1f, far * 2f / (r1 + r2))
    val h1 = r1 * pull; val h2 = r2 * pull
    val path = d.paths[0].apply {
        reset()
        moveTo(px(x1, a1, r1), py(y1, a1, r1))
        cubicTo(px(px(x1, a1, r1), a1 - half, h1), py(py(y1, a1, r1), a1 - half, h1), px(px(x2, a2, r2), a2 + half, h2), py(py(y2, a2, r2), a2 + half, h2), px(x2, a2, r2), py(y2, a2, r2))
        lineTo(px(x2, b2, r2), py(y2, b2, r2))
        cubicTo(px(px(x2, b2, r2), b2 - half, h2), py(py(y2, b2, r2), b2 - half, h2), px(px(x1, b1, r1), b1 + half, h1), py(py(y1, b1, r1), b1 + half, h1), px(x1, b1, r1), py(y1, b1, r1))
        close()
    }
    drawPath(path, color)
}
