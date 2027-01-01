package io.github.lnrdo.mytidal.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lnrdo.mytidal.R
import io.github.lnrdo.mytidal.core.BassMeter
import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.core.LyricTiming
import io.github.lnrdo.mytidal.core.PosterRows
import io.github.lnrdo.mytidal.core.WordTime
import io.github.lnrdo.mytidal.playback.AudioSpectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** The ways to show the lyrics. [id] is what the settings keep. [stage] ones show one phrase on the whole panel, and [bass] ones move with the low end of the sound. */
enum class LyricStyle(val id: String, @StringRes val nameRes: Int, @StringRes val hintRes: Int, val stage: Boolean = false, val bass: Boolean = false) {
    Classic("classic", R.string.lyric_classic, R.string.lyric_classic_text),
    Mist("mist", R.string.lyric_mist, R.string.lyric_mist_text),
    Typewriter("typewriter", R.string.lyric_typewriter, R.string.lyric_typewriter_text),
    Karaoke("karaoke", R.string.lyric_karaoke, R.string.lyric_karaoke_text),
    Words("words", R.string.lyric_words, R.string.lyric_words_text),
    Glow("glow", R.string.lyric_glow, R.string.lyric_glow_text, bass = true),
    Focus("focus", R.string.lyric_focus, R.string.lyric_focus_text, stage = true),
    Poster("poster", R.string.lyric_poster, R.string.lyric_poster_text, stage = true),
    Wave("wave", R.string.lyric_wave, R.string.lyric_wave_text, bass = true),
    Drop("drop", R.string.lyric_drop, R.string.lyric_drop_text),
    Echo("echo", R.string.lyric_echo, R.string.lyric_echo_text, bass = true),
    Cylinder("cylinder", R.string.lyric_cylinder, R.string.lyric_cylinder_text);

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: Classic }
}

/** What the lyrics move to: where the song is, and how strong its bass is now. Both are read only while drawing. */
@Stable
class LyricClock(val position: State<Long>, val bass: State<Float>)

/** The playback position, moved on at every frame between the updates of the player, so that a line can be written or lit smoothly. */
@Composable
fun rememberSmoothPosition(): State<Long> {
    val raw = LocalPlaybackPosition.current.collectAsStateWithLifecycle()
    val out = remember { mutableLongStateOf(raw.value) }
    LaunchedEffect(Unit) {
        // The player reports twice a second: go on a little between its reports. When they stop (the music is paused) no more frames are asked for.
        snapshotFlow { raw.value }.collectLatest { value ->
            val at = System.nanoTime()
            out.longValue = value
            var ahead = 0L
            while (ahead < 600) withFrameNanos { ahead = ((System.nanoTime() - at) / 1_000_000).coerceAtMost(600); out.longValue = value + ahead }
        }
    }
    return out
}

/** The strength of the bass, for the styles that move with it. It listens only while [active], and asks for no frames once the sound has stopped. */
@Composable
private fun rememberBass(active: Boolean): State<Float> {
    val out = remember { mutableFloatStateOf(0f) }
    DisposableEffect(active) { if (active) AudioSpectrum.watch(); onDispose { if (active) AudioSpectrum.release() } }
    LaunchedEffect(active) {
        if (!active) { out.floatValue = 0f; return@LaunchedEffect }
        val samples = FloatArray(2_048); val meter = BassMeter()
        var last = 0L; var seen = -1L; var quiet = 0f
        while (true) {
            if (meter.level == 0f && AudioSpectrum.stamp == seen) { last = 0L; delay(100); continue }
            withFrameNanos { now ->
                val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceAtMost(.1f)
                last = now
                val stamp = AudioSpectrum.stamp
                if (stamp != seen && AudioSpectrum.latest(samples)) { seen = stamp; quiet = 0f; out.floatValue = meter.feed(samples, AudioSpectrum.sampleRate, dt) }
                // The sound comes in blocks: between two of them the level stands, and after a while without one it falls.
                else { quiet += dt; if (quiet > .12f) out.floatValue = meter.rest(dt) }
            }
        }
    }
    return out
}

@Composable
fun rememberLyricClock(style: LyricStyle): LyricClock {
    val position = rememberSmoothPosition()
    val bass = rememberBass(style.bass && !LocalStill.current)
    return remember(position, bass) { LyricClock(position, bass) }
}

/** The size of the line that sings, from the width of the panel: [choice] 0 is normal, 1 large and 2 huge. Very large system text grows it only so far. */
@Composable
fun lyricSize(width: Dp, choice: Int): TextUnit {
    val scale = LocalDensity.current.fontScale
    return ((width.value / 10.6f).coerceIn(32f, 44f) * floatArrayOf(1f, 1.2f, 1.42f)[choice.coerceIn(0, 2)] * scale.coerceAtMost(1.3f) / scale).sp
}

@Composable
private fun lyricText(style: LyricStyle, size: TextUnit, align: TextAlign = TextAlign.Start) =
    if (style == LyricStyle.Typewriter) TextStyle(fontFamily = AppFonts.mono, fontWeight = FontWeight.Medium, fontSize = size * .78f, lineHeight = size, textAlign = align)
    else TextStyle(fontFamily = AppFonts.body, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.14f,
        // Letters that move on their own need a little air, or the edge of one is drawn with the next.
        letterSpacing = (if (style == LyricStyle.Wave || style == LyricStyle.Drop) .03 else if (style == LyricStyle.Mist) .008 else -.02).em, textAlign = align)

/** A part of a line that moves as one: a letter, or a whole word in the scripts whose letters are joined. */
private class Piece(val rect: Rect, val fromMs: Long, val word: Int)

/** A line that is laid out, with the place and the time of each of its parts. */
private class LineInk(val layout: TextLayoutResult, val words: List<WordTime>) {
    /** How far over and under its row a letter may be drawn. Between two rows that is next to nothing, or parts of the other row would be drawn with it. */
    fun above(r: Rect) = r.height * if (r.top <= 1f) .15f else .05f
    fun below(r: Rect) = if (r.bottom >= layout.size.height - 1f) r.height * .15f else r.height * .07f

    // Found out only for the line that sings: the others are drawn as they are.
    val wordParts: List<Piece> by lazy(LazyThreadSafetyMode.NONE) { parts(true) }
    val letters: List<Piece> by lazy(LazyThreadSafetyMode.NONE) {
        if (layout.layoutInput.text.text.any { it.code in 0x0590..0x109F || it.code in 0x1780..0x18AF }) wordParts else parts(false)
    }

    private fun parts(whole: Boolean): List<Piece> {
        val text = layout.layoutInput.text.text
        val out = ArrayList<Piece>()
        for ((n, word) in words.withIndex()) {
            var from = word.start
            while (from < word.end) {
                val line = layout.getLineForOffset(from)
                var until = from + 1
                // A mark, and the second half of a character outside the basic plane, go with what is before them.
                while (until < word.end && layout.getLineForOffset(until) == line && (whole || text[until].isLowSurrogate() || Character.getType(text[until]) == Character.NON_SPACING_MARK.toInt() || text[until] == '\u200D' || text[until - 1] == '\u200D')) until++
                var box = layout.getBoundingBox(from)
                for (i in from + 1 until until) layout.getBoundingBox(i).let { box = Rect(minOf(box.left, it.left), minOf(box.top, it.top), maxOf(box.right, it.right), maxOf(box.bottom, it.bottom)) }
                out += Piece(box, if (whole) word.fromMs else LyricTiming.characterMs(words, from), n)
                from = until
            }
        }
        return out
    }
}

private fun settle(x: Float): Float { val u = x.coerceIn(0f, 1f); return 1f - (1f - u) * (1f - u) * (1f - u) }

/** Goes past its end and comes back. */
private fun overshoot(x: Float): Float { val u = x.coerceIn(0f, 1f) - 1f; return 1f + u * u * (2.9f * u + 1.9f) }

private fun bounce(x: Float): Float {
    val u = x.coerceIn(0f, 1f)
    return when {
        u < .364f -> 7.5625f * u * u
        u < .727f -> 7.5625f * (u - .545f).pow(2) + .75f
        u < .909f -> 7.5625f * (u - .818f).pow(2) + .9375f
        else -> 7.5625f * (u - .955f).pow(2) + .984f
    }.coerceAtMost(1f)
}

/** Writes a laid-out line. The shadow and the outline are always said: the paint of the line keeps the last ones it was given. */
private fun DrawScope.write(layout: TextLayoutResult, color: Color, alpha: Float = 1f, shadow: Shadow? = null, drawStyle: DrawStyle = Fill) =
    drawText(layout, color, alpha = alpha.coerceIn(0f, 1f), shadow = shadow ?: Shadow.None, drawStyle = drawStyle)

private fun DrawScope.write(layout: TextLayoutResult, brush: Brush) = drawText(layout, brush, shadow = Shadow.None, drawStyle = Fill)

/** Draws one part of a line, moved, turned and scaled around its own middle. */
private fun DrawScope.part(ink: LineInk, piece: Piece, color: Color, alpha: Float, dx: Float = 0f, dy: Float = 0f, scale: Float = 1f, turn: Float = 0f, shadow: Shadow? = null) {
    if (alpha <= .004f) return
    val r = piece.rect
    // A glow reaches past its letter.
    val spill = if (shadow != null) shadow.blurRadius else 0f
    withTransform({
        translate(dx, dy)
        if (turn != 0f) rotate(turn, r.center)
        if (scale != 1f) scale(scale, scale, r.center)
        clipRect(r.left - spill, r.top - ink.above(r) - spill, r.right + spill, r.bottom + ink.below(r) + spill)
    }) { write(ink.layout, color, alpha = alpha, shadow = shadow) }
}

/** The line that sings, in the styles that draw it part by part. */
private fun DrawScope.sing(style: LyricStyle, ink: LineInk, now: Long, bass: Float, base: Color, accent: Color) {
    val unit = ink.layout.layoutInput.style.fontSize.toPx()
    when (style) {
        // What is sung is full; what is to come waits a shade below.
        LyricStyle.Classic, LyricStyle.Cylinder -> for (p in ink.wordParts) part(ink, p, base, .55f + .45f * settle((now - p.fromMs + 80) / 260f))
        LyricStyle.Mist -> {
            // The fog is the blur of the whole line alone: the line itself is written far to the side and only its shadow falls here. Each letter clears its own part.
            val far = size.width * 2f + 100f
            val fog = Shadow(base, Offset(far, 0f), unit * .3f)
            val last = ink.layout.size.height - 1f
            for ((i, p) in ink.letters.withIndex()) {
                val q = settle((now - p.fromMs + 250) / 750f)
                // The parts of the fog lie edge to edge, over the spaces too, and it runs out freely around the line.
                val before = ink.letters.getOrNull(i - 1)?.rect?.takeIf { it.top == p.rect.top }; val after = ink.letters.getOrNull(i + 1)?.rect?.takeIf { it.top == p.rect.top }
                val left = if (before == null) p.rect.left - unit else p.rect.left; val right = if (after == null) p.rect.right + unit else maxOf(p.rect.right, after.left)
                if (q < 1f) clipRect(left, if (p.rect.top <= 1f) -unit * .6f else p.rect.top, right, if (p.rect.bottom >= last) last + unit * .6f else p.rect.bottom) { translate(-far, -q * unit * .1f) { write(ink.layout, base, alpha = (1f - q) * .5f, shadow = fog) } }
                part(ink, p, base, q, dy = (1f - q) * unit * .18f, scale = 1f + (1f - q) * .15f)
            }
        }
        LyricStyle.Typewriter -> {
            var last: Piece? = null
            for (p in ink.letters) {
                val since = now - p.fromMs
                if (since < 0) continue
                last = p
                // The key strikes: the letter lands large and its ink is fresh for a moment.
                val hit = (since / 110f).coerceIn(0f, 1f)
                part(ink, p, lerp(accent, base, (since / 600f).coerceIn(0f, 1f)), .5f + .5f * hit, scale = 1.35f - .35f * hit, turn = (1f - hit) * if (p.rect.left.toInt() % 2 == 0) 5f else -5f)
            }
            val done = last === ink.letters.lastOrNull()
            val box = last?.rect ?: ink.letters.firstOrNull()?.rect?.let { Rect(it.left, it.top, it.left, it.bottom) }
            if (box != null && (!done || (now / 450) % 2 == 0L)) drawRect(accent, Offset(box.right + unit * .08f, box.top + box.height * .12f), Size(unit * .5f, box.height * .74f), alpha = .85f)
        }
        LyricStyle.Karaoke -> {
            write(ink.layout, base, alpha = .34f)
            val sung = LyricTiming.sungCharacters(ink.words, now)
            val soft = unit * .55f
            for (line in 0 until ink.layout.lineCount) {
                val from = ink.layout.getLineStart(line); val until = ink.layout.getLineEnd(line, true)
                if (sung <= from) break
                clipRect(0f, ink.layout.getLineTop(line), size.width, ink.layout.getLineBottom(line)) {
                    if (sung >= until) write(ink.layout, accent)
                    else {
                        val box = ink.layout.getBoundingBox(sung.toInt().coerceIn(from, until - 1)); val part = sung - sung.toInt()
                        val rtl = ink.layout.getBidiRunDirection(sung.toInt().coerceIn(from, until - 1)) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl
                        val x = if (rtl) box.right - box.width * part else box.left + box.width * part
                        // The edge that moves on is the brightest: a light that runs along the line.
                        val colours = listOf(accent, lerp(accent, Color.White, .6f), Color.Transparent)
                        write(ink.layout, if (rtl) Brush.horizontalGradient(colours.reversed(), x - soft, x + soft) else Brush.horizontalGradient(colours, x - soft, x + soft))
                    }
                }
            }
        }
        LyricStyle.Words -> for (p in ink.wordParts) {
            val x = (now - p.fromMs + 90) / 380f
            if (x <= 0f) part(ink, p, base, .13f)
            else { val q = overshoot(x); part(ink, p, base, (.13f + x * 2f).coerceAtMost(1f), dy = (1f - q) * unit * .7f, scale = .7f + .3f * q, turn = (1f - q) * if (p.word % 2 == 0) -9f else 9f) }
        }
        LyricStyle.Glow -> {
            val since = now - ink.words.first().fromMs + 250
            // A tube that lights: two short flashes, then it stays.
            val lit = when { since < 60 -> .9f; since < 130 -> .15f; since < 190 -> .8f; since < 290 -> .25f; since < 420 -> .6f + .4f * (since - 290) / 130f; else -> 1f }
            val beat = .45f + .55f * bass
            write(ink.layout, accent, alpha = .55f * lit, shadow = Shadow(accent, blurRadius = unit * (.5f + .7f * beat)))
            write(ink.layout, accent, alpha = lit * beat, shadow = Shadow(accent, blurRadius = unit * .22f))
            write(ink.layout, lerp(base, Color.White, .35f * lit), alpha = .25f + .75f * lit)
        }
        LyricStyle.Wave -> for ((i, p) in ink.letters.withIndex()) {
            val sung = settle((now - p.fromMs + 100) / 300f)
            val swell = unit * (.035f + .22f * bass) * (.35f + .65f * sung)
            part(ink, p, lerp(base, accent, sung * .5f), .42f + .58f * sung, dy = sin(now / 210f - i * .55f) * swell, turn = cos(now / 210f - i * .55f) * 5f * bass)
        }
        LyricStyle.Drop -> for ((i, p) in ink.letters.withIndex()) {
            val x = (now - p.fromMs + 260) / 620f
            if (x > 0f) part(ink, p, base, (x * 5f).coerceAtMost(1f), dy = (bounce(x) - 1f) * unit * 1.9f, turn = (1f - bounce(x)) * if (i % 2 == 0) 22f else -22f)
        }
        LyricStyle.Echo -> {
            // The echoes grow away from where the line begins, so that none of them runs off that edge.
            val middle = Offset(if (ink.layout.getParagraphDirection(0) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl) size.width else 0f, size.height / 2f)
            val since = ((now - ink.words.first().fromMs + 250) / 500f).coerceIn(0f, 1f)
            for (k in 4 downTo 1) withTransform({
                scale(1f + k * .018f * (.35f + bass) * settle(since), 1f + k * .11f * (.35f + bass) * settle(since), middle)
                translate(0f, -k * unit * .05f * (1f + bass))
            }) { write(ink.layout, accent, alpha = .34f / k * settle(since)) }
            write(ink.layout, base)
        }
        LyricStyle.Focus, LyricStyle.Poster -> for (p in ink.wordParts) {
            val x = (now - p.fromMs + 120) / 320f
            part(ink, p, base, .2f + .8f * settle(x), scale = if (x <= 0f) .96f else .96f + .04f * overshoot(x))
        }
    }
}

/** One line of the lyrics in [style]. [index] is its place, and [current] the place of the line that sings (-1 before the first). */
@Composable
fun LyricLineView(style: LyricStyle, text: String, startMs: Long, endMs: Long, index: Int, current: Int, rtl: Boolean, clock: LyricClock, size: TextUnit, onClick: (() -> Unit)?) {
    val active = index == current
    val past = current >= 0 && index < current
    val d = if (current < 0) index + 1 else abs(index - current)
    if (text.isBlank()) { LyricRest(active, startMs, endMs, clock, size, onClick); return }
    val misty = style == LyricStyle.Mist
    val alphaTarget = when (style) {
        LyricStyle.Mist -> if (active) 1f else if (past) (.5f - d * .2f).coerceAtLeast(0f) else (.46f - d * .1f).coerceAtLeast(.1f)
        LyricStyle.Typewriter -> if (active) 1f else if (past) (.55f - d * .08f).coerceAtLeast(.22f) else 0f
        LyricStyle.Drop -> if (active) 1f else if (past) (.55f - d * .1f).coerceAtLeast(.2f) else .16f
        LyricStyle.Cylinder -> if (active) 1f else (.72f - d * .17f).coerceAtLeast(0f)
        else -> if (active) 1f else (.55f - d * .07f).coerceAtLeast(.26f)
    }
    val scaleTarget = if (active) 1f else when (style) {
        LyricStyle.Classic -> (.80f - d * .035f).coerceAtLeast(.62f)
        LyricStyle.Cylinder -> .92f
        LyricStyle.Typewriter -> .9f
        else -> .76f
    }
    val alpha by animateFloatAsState(alphaTarget, tween(if (misty) 700 else 260), label = "line-alpha")
    val scale by animateFloatAsState(scaleTarget, if (misty) tween(700) else spring(dampingRatio = .68f, stiffness = 380f), label = "line-scale")
    val lift by animateFloatAsState(if (misty && past) -d * 12f else 0f, tween(700), label = "line-lift")
    val blur by animateDpAsState(if (misty && !active) (if (past) 4f + d * 4f else 2f + d * 1.5f).coerceAtMost(12f).dp else 0.dp, tween(700), label = "line-blur")
    // How far round the cylinder the line is, in lines.
    val around by animateFloatAsState((if (current < 0) index + 1 else index - current).coerceIn(-5, 5).toFloat(), spring(dampingRatio = .85f, stiffness = 260f), label = "line-round")
    val base = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val content = text.trim()
    val words = remember(content, startMs, endMs) { LyricTiming.words(content, startMs, endMs) }
    val ink = remember(content) { mutableStateOf<LineInk?>(null) }
    val moving = active && !LocalStill.current
    Text(content, Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp)
        .then(if (blur > .1.dp) Modifier.blur(blur, BlurredEdgeTreatment.Unbounded) else Modifier)
        .graphicsLayer {
            transformOrigin = TransformOrigin(if (rtl) 1f else 0f, .5f)
            scaleX = scale; scaleY = scale; translationY = lift.dp.toPx(); this.alpha = alpha
            if (style == LyricStyle.Cylinder) {
                rotationX = (-around * 24f).coerceIn(-84f, 84f); cameraDistance = 9f
                // The lines far round stand closer together, as on a drum that turns.
                translationY = -around * abs(around) * 5.dp.toPx()
            }
        }
        // Only the line that sings reads the clock, and it does so while drawing: nothing is laid out again as it moves.
        .drawWithContent {
            val line = ink.value
            if (!moving || line == null || line.words.isEmpty()) drawContent() else sing(style, line, clock.position.value, clock.bass.value, base, accent)
        },
        style = lyricText(style, size), color = base, onTextLayout = { result -> if (ink.value?.layout !== result) ink.value = LineInk(result, words) })
}

/** A rest: three dots that fill as the wait for the next line goes by. */
@Composable
fun LyricRest(active: Boolean, startMs: Long, endMs: Long, clock: LyricClock, size: TextUnit, onClick: (() -> Unit)?, modifier: Modifier = Modifier, centred: Boolean = false) {
    val base = MaterialTheme.colorScheme.onSurface
    val label = stringResource(R.string.lyric_rest)
    val grown by animateFloatAsState(if (active) 1f else .45f, spring(dampingRatio = .7f, stiffness = 300f), label = "rest")
    val still = LocalStill.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val unit = with(LocalDensity.current) { size.toDp() }
    Canvas(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).semantics { contentDescription = label }.padding(vertical = 10.dp).height(unit)) {
        val now = if (active) clock.position.value else startMs
        val done = ((now - startMs).toFloat() / (endMs - startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
        val r = unit.toPx() * .17f * grown; val step = unit.toPx() * .62f * grown
        val first = if (centred) this.size.width / 2f - step else r * 1.4f
        for (i in 0..2) {
            val part = (done * 3f - i).coerceIn(0f, 1f)
            val bob = if (active && !still) sin(now / 330f - i * .9f) * r * .35f else 0f
            val x = first + i * step
            drawCircle(base.copy(alpha = .22f + .78f * part), r * (.8f + .35f * part), Offset(if (rtl && !centred) this.size.width - x else x, this.size.height / 2f + bob))
        }
    }
}

/** One phrase on the whole panel, for the styles that give each line a stage of its own, with the next one small at the foot. */
@Composable
fun LyricStage(style: LyricStyle, lines: List<LyricLine>, current: Int, clock: LyricClock, size: TextUnit, modifier: Modifier = Modifier, showNext: Boolean = true, onSeek: ((Long) -> Unit)?) {
    val still = LocalStill.current
    Column(modifier) {
        AnimatedContent(current, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
            if (still) fadeIn(tween(1)) togetherWith fadeOut(tween(1))
            else (fadeIn(tween(200)) + scaleIn(tween(320), .9f)) togetherWith (fadeOut(tween(180)) + scaleOut(tween(260), 1.12f))
        }, label = "lyric-stage") { at ->
            val line = lines.getOrNull(at)
            val end = lines.getOrNull(at + 1)?.timeMs ?: ((line?.timeMs ?: 0L) + 5_000L)
            val seek: (() -> Unit)? = onSeek?.let { go -> { go(line?.timeMs ?: 0L) } }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    line == null || line.text.isBlank() -> LyricRest(at == current, line?.timeMs ?: 0L, end, clock, size, seek, centred = true)
                    style == LyricStyle.Poster -> PosterPhrase(line.text.trim(), line.timeMs, end, clock, at == current && !still, seek)
                    else -> FocusPhrase(line.text.trim(), line.timeMs, end, clock, at == current && !still, size, seek)
                }
            }
        }
        if (showNext) Text(lines.getOrNull(current + 1)?.text.orEmpty(), Modifier.fillMaxWidth().padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f),
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A phrase as large as the panel lets it be. */
@Composable
private fun FocusPhrase(text: String, startMs: Long, endMs: Long, clock: LyricClock, moving: Boolean, least: TextUnit, onClick: (() -> Unit)?) {
    val base = MaterialTheme.colorScheme.onSurface; val accent = MaterialTheme.colorScheme.primary
    val words = remember(text, startMs, endMs) { LyricTiming.words(text, startMs, endMs) }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val style = lyricText(LyricStyle.Focus, 1.sp, TextAlign.Center)
        val wide = constraints.maxWidth; val tall = (constraints.maxHeight * .9f).toInt()
        val size = remember(text, wide, tall, least) {
            fun sized(sp: Float) = style.copy(fontSize = sp.sp, lineHeight = (sp * 1.16f).sp)
            fun fits(sp: Float) = measurer.measure(text, sized(sp), constraints = Constraints(maxWidth = wide)).size.height <= tall &&
                text.split(' ').all { measurer.measure(it, sized(sp), softWrap = false, maxLines = 1).size.width <= wide }
            var low = 12f; var high = maxOf(96f, least.value * 1.6f)
            repeat(7) { val middle = (low + high) / 2f; if (fits(middle)) low = middle else high = middle }
            low
        }
        val ink = remember(text) { mutableStateOf<LineInk?>(null) }
        Text(text, Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).drawWithContent {
            val line = ink.value
            if (!moving || line == null || words.isEmpty()) drawContent() else sing(LyricStyle.Focus, line, clock.position.value, 0f, base, accent)
        }, style = style.copy(fontSize = size.sp, lineHeight = (size * 1.16f).sp), color = base, onTextLayout = { if (ink.value?.layout !== it) ink.value = LineInk(it, words) })
    }
}

/** A phrase set as a poster: rows as wide as the page, each as tall as its letters make it, that slide in from both sides as they are sung. */
@Composable
private fun PosterPhrase(text: String, startMs: Long, endMs: Long, clock: LyricClock, moving: Boolean, onClick: (() -> Unit)?) {
    val base = MaterialTheme.colorScheme.onSurface; val accent = MaterialTheme.colorScheme.primary
    val words = remember(text, startMs, endMs) { LyricTiming.words(text, startMs, endMs) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = lyricText(LyricStyle.Poster, 100.sp)
    BoxWithConstraints(Modifier.fillMaxSize().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).semantics { contentDescription = text }) {
        val wide = constraints.maxWidth.toFloat(); val tall = constraints.maxHeight.toFloat()
        class Line(val ink: LineInk, val top: Float)
        val page = remember(text, wide, tall, density) {
            val parts = words.map { text.substring(it.start, it.end).uppercase() }
            fun sized(px: Float) = with(density) { style.copy(fontSize = px.toSp(), lineHeight = (px * 1.02f).toSp()) }
            val at = 100f
            val widths = parts.map { measurer.measure(it, sized(at), softWrap = false, maxLines = 1).size.width / at }
            val rows = PosterRows.of(widths, .24f, wide * .985f, tall * .94f, tall * .40f)
            var top = (tall - rows.sumOf { it.size * 1.02 }.toFloat()) / 2f
            rows.map { row ->
                val times = ArrayList<WordTime>(); val line = StringBuilder()
                for (i in row.from until row.until) { if (i > row.from) line.append(' '); times += WordTime(line.length, line.length + parts[i].length, words[i].fromMs, words[i].toMs); line.append(parts[i]) }
                Line(LineInk(measurer.measure(line.toString(), sized(row.size), softWrap = false, maxLines = 1), times), top).also { top += row.size * 1.02f }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val now = if (moving) clock.position.value else Long.MAX_VALUE / 4
            page.forEachIndexed { n, line ->
                val x = (now - line.ink.words.first().fromMs + 260) / 420f
                // The rows that are still to come stand faintly in their places, so that the page is a page from the first word.
                if (x <= 0f) { translate((size.width - line.ink.layout.size.width) / 2f, line.top) { write(line.ink.layout, if (n % 2 == 0) base else accent, alpha = .10f) }; return@forEachIndexed }
                val q = settle(x)
                val from = (1f - q) * size.width * if (n % 2 == 0) -.12f else .12f
                translate(from + (size.width - line.ink.layout.size.width) / 2f, line.top) {
                    // Every other row is set in the accent; a word is faint until it is sung.
                    val colour = if (n % 2 == 0) base else accent
                    write(line.ink.layout, colour, alpha = .10f + .1f * q)
                    for (p in line.ink.wordParts) part(line.ink, p, colour, settle((now - p.fromMs + 60) / 200f))
                }
            }
        }
    }
}

/** A short line that sings over and over, to show what a style does. Only the one that is [playing] moves. */
@Composable
fun LyricPreview(style: LyricStyle, playing: Boolean, modifier: Modifier = Modifier) {
    val text = stringResource(R.string.lyric_sample)
    val position = remember { mutableLongStateOf(PREVIEW_STILL_MS) }
    val bass = remember { mutableFloatStateOf(.4f) }
    val still = LocalStill.current
    LaunchedEffect(playing, still) {
        if (!playing || still) { position.longValue = PREVIEW_STILL_MS; bass.floatValue = .4f; return@LaunchedEffect }
        val began = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val ms = (now - began) / 1_000_000
            position.longValue = ms % PREVIEW_MS
            bass.floatValue = (1f - (ms % 500) / 500f).pow(2)
        }
    }
    val clock = remember { LyricClock(position, bass) }
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (style.stage) LyricStage(style, listOf(LyricLine(0, text), LyricLine(PREVIEW_MS, "")), 0, clock, 15.sp, Modifier.fillMaxSize(), showNext = false, onSeek = null)
        else LyricLineView(style, text, 0, PREVIEW_MS - 600, 0, 0, false, clock, 21.sp, null)
    }
}

private const val PREVIEW_MS = 3_600L
private const val PREVIEW_STILL_MS = 1_100L
