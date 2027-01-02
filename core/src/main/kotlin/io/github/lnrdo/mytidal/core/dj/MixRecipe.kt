package io.github.lnrdo.mytidal.core.dj

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The ways in which D'JAI takes one song into the next. */
enum class Recipe {
    /** The bass changes hands on a phrase, for songs that are alike. */
    BASS_SWAP,
    /** A high-pass climbs on the song that leaves, over 8 or 16 bars. */
    FILTER_OUT,
    /** A low-pass opens on the song that comes in, over 8 or 16 bars. */
    LOWPASS_IN,
    /** The song that comes in repeats its first bars until the bass changes hands. */
    LOOP_INTRO,
    /** The song that leaves is caught in a loop that gets shorter, and lets go on the drop of the other. */
    TENSION,
    /** The last words of the song that leaves ring on in an echo. */
    ECHO_OUT,
    /** The voices or the basses of the songs change on their own, from their stems. */
    STEMS,
    /** A plain blend of two songs without a common beat. */
    BLEND,
    /** The song that leaves is too short for the mix: a few of its last bars repeat under the one that comes in. */
    LOOP_OUTRO,
}

/** One thing that the mix does. */
enum class MixMove { BLEND, LOWPASS, HIGHPASS, LOOP, BASS_SWAP, ECHO, CUT, STEM, LEAVE }

/**
 * One step of a transition, from the beat [from] to the beat [to] of it, on the song that comes in or on the one that leaves. The mixer does the steps and the screen
 * draws them, so what is seen is what is heard. A [MixMove.LOOP] repeats [loopBeats] beats from the beat [anchor]; a [MixMove.STEM] fades the stem [stem] out on the
 * song that leaves, or in on the one that comes.
 */
class MixStep(val move: MixMove, val incoming: Boolean, val from: Double, val to: Double, val loopBeats: Double = 0.0, val anchor: Double = from, val stem: Int = -1) {
    fun part(beat: Double) = if (to <= from) (if (beat >= from) 1.0 else 0.0) else ((beat - from) / (to - from)).coerceIn(0.0, 1.0)
}

/** What each part of the sound does at each beat of a transition, worked out from its steps. It is made once and then only read. */
class MixScript(val beats: Double, val swap: Double, val steps: List<MixStep>) {
    constructor(plan: MixPlan) : this(max(1, plan.beats).toDouble(), plan.swap, plan.steps.ifEmpty { standard(plan.blendBeats, plan.tailBeats) })

    private val highs = steps.filter { it.move == MixMove.HIGHPASS }
    private val lows = steps.filter { it.move == MixMove.LOWPASS }
    private val loops = steps.filter { it.move == MixMove.LOOP }
    private val stems = steps.filter { it.move == MixMove.STEM }
    /** The beat at which the next song starts at once, in place of growing under the other. */
    val cut: Double? = steps.firstOrNull { it.move == MixMove.CUT }?.from
    private val cutAt = cut ?: Double.NaN
    /** The beats at which a loop or a cut starts or ends: the mixer meets these to the frame. */
    val edges: DoubleArray = (loops.flatMap { listOf(it.from, it.to) } + listOfNotNull(cut)).distinct().sorted().toDoubleArray()

    /** Six gains: low, middle and high of the song that leaves, then of the one that comes in. */
    fun gains(u: Double, g: DoubleArray) {
        val c = cutAt
        if (c.isNaN()) { MixCurves.gains(u, swap, g, 0.25 / beats); return }
        val beat = u * beats
        val leaving = if (beat >= c) 0.0 else 1.0
        for (i in 0..2) { g[i] = leaving; g[i + 3] = if (beat >= c) 1.0 else 0.0 }
    }

    /** How far the high-pass of the song that leaves has closed, from 0 (off) to 1. It stays where its last step left it until the song is gone. */
    fun highpassClosed(u: Double): Double = most(highs, u * beats)
    fun highpassHz(u: Double) = MixCurves.highpassAt(highpassClosed(u))

    /** How far the low-pass of the song that comes in is open, from 0 to 1. */
    fun lowpassOpen(u: Double): Double = least(lows, u * beats)
    fun lowpassHz(u: Double) = MixCurves.lowpassAt(lowpassOpen(u))

    // These run on the audio thread for every block: no iterator, no lambda and no boxed number.
    private fun most(list: List<MixStep>, beat: Double): Double { var v = 0.0; for (i in list.indices) v = max(v, list[i].part(beat).pow(1.4)); return v }
    private fun least(list: List<MixStep>, beat: Double): Double { var v = 1.0; for (i in list.indices) v = min(v, list[i].part(beat).pow(1.6)); return v }

    /** The loop that a song is in at [beat], or null. */
    fun loop(incoming: Boolean, beat: Double): MixStep? {
        for (i in loops.indices) { val s = loops[i]; if (s.incoming == incoming && beat >= s.from - EPSILON && beat < s.to - EPSILON) return s }
        return null
    }

    /** The level of a stem at [beat], from 0 to 1. */
    fun stem(incoming: Boolean, stem: Int, beat: Double): Double {
        var level = 1.0
        for (s in stems) if (s.incoming == incoming && s.stem == stem) s.part(beat).let { p -> val x = p * p * (3 - 2 * p); level *= if (incoming) x else 1 - x }
        return level
    }

    /** The beat of the song that leaves (or comes in) that is heard at [beat], with its loops. */
    fun songBeat(incoming: Boolean, beat: Double): Double = loop(incoming, beat)?.let { s -> s.anchor + (beat - s.anchor).mod(s.loopBeats) } ?: if (!incoming) beat else {
        // A loop on the song that comes in holds it back: after it the song goes on from the end of the loop.
        val held = loops.filter { it.incoming && it.to <= beat + EPSILON }.sumOf { it.to - it.anchor - it.loopBeats }
        beat - held
    }

    companion object {
        private const val EPSILON = 1e-6

        /** The mix that D'JAI always made: the low-pass opens until the bass changes hands, and then the high-pass closes on the song that leaves. */
        fun standard(blend: Int, tail: Int, filters: Boolean = true): List<MixStep> {
            val b = blend.toDouble(); val end = b + tail
            return listOfNotNull(MixStep(MixMove.BLEND, true, 0.0, b), if (filters) MixStep(MixMove.LOWPASS, true, 0.0, b) else null, MixStep(MixMove.BASS_SWAP, true, b - .125, b + .125),
                if (filters) MixStep(MixMove.HIGHPASS, false, b, end) else null, MixStep(MixMove.LEAVE, false, b, end))
        }
    }
}

/** Everything that the choice of a recipe looks at. The frames are those of the rings of the two decks. */
class MixContext(
    val outgoing: Int, val incoming: Int, val decision: MixDecision, val a: TrackSummary, val b: TrackSummary, val rateOutgoing: Int, val rateIncoming: Int, val outRate: Int,
    val posOutgoing: Double, val endOutgoing: Double, val firstIncoming: Double,
    /** Where the songs are sung, when their timed lyrics are known, and whether they have stems. */
    val voicesOut: DeckVoices? = null, val voicesIn: DeckVoices? = null, val stemsOut: Boolean = false, val stemsIn: Boolean = false,
    /** The listener's own cues: where to come into the next song and where to leave this one. */
    val enterAt: Double? = null, val exitAt: Double? = null,
    /** Without the recipes only the plain mixes are made. */
    val recipes: Boolean = true,
    /** The recipe of the last mix, which is not made twice in a row without a reason. */
    val last: Recipe? = null,
    /** A number of the pair of songs, so that sets differ and the same pair is always mixed alike. */
    val seed: Int = 0,
    /** Where D'JAI would leave this song, the best first, and where it would enter the next one. See [AutoCues.pair]. */
    val exits: List<MixSpot> = emptyList(), val entry: MixSpot? = null,
    /** Whether the phone can keep the pitch of a song whose tempo is moved. */
    val keyLock: Boolean = false,
)

/**
 * Chooses how and where two songs are mixed. Each recipe that suits the songs is tried on the next phrase boundaries, and the one with the lowest cost is taken: voices on
 * top of each other cost most, then leaving the listener's cue or the outro aside, then waiting and a short blend.
 */
object RecipePlanner {
    private const val CLASH_COST = 0.6
    private const val WAIT_COST = 1.0
    private const val SHORT_COST = 1.2
    private const val ANCHOR_COST = 4.0
    private const val MAX_SECONDS = 40.0
    private const val LOUD = 5.0
    /** How much a worse match costs, next to the other costs. */
    private const val MATCH_COST = 2.0
    /** The song that leaves must still have this much of it when the other takes over, in seconds: its player is ahead of what is heard. */
    private const val HOLD_SPARE = 8.0

    private class Shape(val recipe: Recipe, val blend: Int, val tail: Int, val bias: Double, val loop: Int = 0, val needsDrop: Boolean = false, val hold: Int = 0, val holdFrom: Int = 0)

    fun plan(c: MixContext): MixPlan? = if (c.decision.kind == MixKind.BEAT && c.a.beat != null && c.b.beat != null) beat(c, c.a.beat, c.b.beat) else soft(c)

    private fun jitter(c: MixContext, r: Recipe) = java.util.SplittableRandom(c.seed * 64L + r.ordinal).nextDouble() * .6 + (if (c.last == r && r != Recipe.BASS_SWAP) .8 else 0.0)

    private fun shapes(c: MixContext): List<Shape> {
        val d = c.decision
        val list = ArrayList<Shape>()
        val blends = if (d.blendBeats >= 32) listOf(32, 16) else listOf(16)
        for ((i, blend) in blends.withIndex()) list.add(Shape(Recipe.BASS_SWAP, blend, MixScheduler.TAIL_BEATS, i * SHORT_COST))
        if (!c.recipes) return list
        val out = d.energyOutgoing ?: 5.0; val inn = d.energyIncoming ?: 5.0
        val dance = listOfNotNull(c.a.genre, c.b.genre).let { g -> g.isNotEmpty() && g.all { it.family == GenreFamily.ELECTRONIC || it.family == GenreFamily.BASS } }
        // Keys that do not agree, or a set that calms down: the song that leaves is thinned out from the start.
        if (d.keyScore < .6 || inn < out - .5) for ((i, n) in blends.withIndex()) list.add(Shape(Recipe.FILTER_OUT, n, n, -.5 + i * SHORT_COST))
        // Keys that agree and a song that lifts: it is opened slowly.
        if (d.keyScore >= .8 && inn >= out - .5 && d.blendBeats >= 32) { if (dance) list.add(Shape(Recipe.LOWPASS_IN, 64, 16, -.3)); list.add(Shape(Recipe.LOWPASS_IN, 32, 16, -.2)) }
        for ((i, blend) in blends.withIndex()) {
            list.add(Shape(Recipe.LOOP_INTRO, blend, 16, -.8 + i * SHORT_COST, loop = blend / 2))
            // More than two turns only carry where the beat is the music.
            if (dance) list.add(Shape(Recipe.LOOP_INTRO, blend, 16, -.6 + i * SHORT_COST, loop = blend / 4))
        }
        for ((i, blend) in blends.withIndex()) for ((from, n) in listOf(blend to 8, blend to 4, blend / 2 to 8, 0 to 16)) if ((blend + 16 - from) / n <= (if (dance) 4 else 2)) list.add(Shape(Recipe.LOOP_OUTRO, blend, 16, .4 + i * SHORT_COST, hold = n, holdFrom = from))
        if (out >= LOUD && inn >= LOUD && c.a.beat?.beatsPerBar == 4) for ((i, blend) in blends.withIndex()) {
            list.add(Shape(Recipe.TENSION, blend, 8, (if (dance) -1.6 else -.9) + i * SHORT_COST, needsDrop = true))
            // Eight bars of it, from two bars down to half a beat.
            if (dance && blend >= 32) list.add(Shape(Recipe.TENSION, blend, 8, -1.5, needsDrop = true, hold = 8))
        }
        if (c.stemsOut || c.stemsIn) for ((i, blend) in blends.withIndex()) list.add(Shape(Recipe.STEMS, blend, 16, -.2 + i * SHORT_COST))
        return list
    }

    private fun beat(c: MixContext, gridA: BeatAnalysis, gridB: BeatAnalysis): MixPlan? {
        val period = gridA.periodSamples
        val beatOut = period * c.outRate / c.rateOutgoing
        val perBar = gridA.beatsPerBar
        val earliest = c.posOutgoing + MixScheduler.LEAD_SECONDS * c.rateOutgoing
        val silence = c.a.cues.firstOrNull { it.kind == CueKind.END && it.frame > earliest }?.frame
        val latest = min(c.endOutgoing, silence ?: c.endOutgoing) - MixScheduler.TAIL_SECONDS * c.rateOutgoing
        // Where the song is left, each with its cost: the listener's cue, else the spots that fit the next song, else the outro.
        class Anchor(val frame: Double, val cost: Double, val spot: Spot?)
        val anchors: List<Anchor> = c.exitAt?.takeIf { it >= c.posOutgoing }?.let { listOf(Anchor(it, 0.0, null)) } ?: c.exits.filter { it.frame >= c.posOutgoing }.map { Anchor(it.frame, it.cost, it.spot) }.ifEmpty {
            listOfNotNull(c.a.cues.firstOrNull { it.kind == CueKind.OUTRO && it.frame >= c.posOutgoing }?.let { Anchor(it.frame, 0.0, Spot.OUTRO) }) }
        // What comes just as the next song takes over: its drop, or its first chorus.
        val landing = c.entry?.takeIf { it.spot != Spot.INTRO } ?: c.b.cues.firstOrNull { it.kind == CueKind.DROP }?.let { MixSpot(Spot.DROP, it.frame) }
        val drop = landing?.frame
        // The song is better begun at its start: what lands on the drop then costs more.
        val calm = c.entry?.spot == Spot.INTRO
        val origin = c.b.origin ?: gridB.nextDownbeat(c.firstIncoming)
        // The bar in which the next song is first sung.
        val voice = c.voicesIn?.let { v -> v.map.firstMs?.let { gridB.nextDownbeat(v.frameOf(it) - gridB.periodSamples * (gridB.beatsPerBar - .5)) } }
        var best: MixPlan? = null; var cost = Double.MAX_VALUE
        for (shape in shapes(c)) {
            val blend = shape.blend * perBar / 4; val tail = shape.tail * perBar / 4; val total = blend + tail; val loop = shape.loop * perBar / 4
            val lengthOut = (total * beatOut).roundToInt()
            if (shape.blend > 32 && lengthOut > MAX_SECONDS * c.outRate) continue
            // Where the next song can be come into, each with what it costs.
            class Entry(val frame: Double, val spot: Spot?, val cost: Double)
            val entries = ArrayList<Entry>()
            fun before(frame: Double, beats: Int) = frame - beats * gridB.periodSamples
            when {
                shape.loop > 0 -> {
                    // The loop is for an intro that is too short: what follows it comes just when the loop lets go.
                    val target = drop ?: voice ?: continue
                    if (c.enterAt != null || before(target, blend) >= c.firstIncoming) continue
                    // Words that are cut and begin again are heard at once: such a loop is not made.
                    if (sings(c.voicesIn, before(target, loop), target)) continue
                    entries.add(Entry(before(target, loop), if (target == drop) landing!!.spot else Spot.VOICE, 0.0))
                }
                // The listener's cue, on the nearest beat: the beats of the two songs must meet.
                c.enterAt != null -> if (!shape.needsDrop) entries.add(Entry(gridB.anchorSample + Math.round((c.enterAt - gridB.anchorSample) / gridB.periodSamples) * gridB.periodSamples, null, 0.0))
                else -> {
                    val atDrop = drop?.let { before(it, blend) }?.takeIf { it >= c.firstIncoming }
                    if (atDrop != null) entries.add(Entry(atDrop, landing!!.spot, if (calm) 1.0 else 0.0))
                    if (!shape.needsDrop) {
                        entries.add(Entry(origin, Spot.INTRO, if (atDrop != null && !calm) 1.0 else 0.0))
                        voice?.let { before(it, blend) }?.takeIf { it > origin }?.let { entries.add(Entry(it, Spot.VOICE, if (atDrop != null && !calm) 1.2 else .3)) }
                    }
                }
            }
            for (k in 0..3) for (n in 0..anchors.size) {
                val anchor = anchors.getOrNull(n)
                val from = if (anchor != null) max(earliest, anchor.frame - period) else earliest
                val swapFrame = MixScheduler.nextBoundary(gridA, c.a.origin, from + blend * period) + k * MixScheduler.PHRASE_BEATS / 4 * perBar * period
                val start = swapFrame - blend * period
                val whole = start + lengthOut.toDouble() * c.rateOutgoing / c.outRate <= latest
                if (start < earliest) continue
                if (shape.recipe == Recipe.LOOP_OUTRO) {
                    // Only for a song that ends before the mix would: then its last bars are held.
                    val from = start + shape.holdFrom * perBar / 4 * period; val to = from + shape.hold * perBar / 4 * period
                    if (whole || to > latest || swapFrame > c.endOutgoing - HOLD_SPARE * c.rateOutgoing || sings(c.voicesOut, from, to)) continue
                } else {
                    if (!whole) continue
                    if (shape.recipe == Recipe.TENSION) { val from = swapFrame - (if (shape.hold > 0) 32 else 16) * period; if (sings(c.voicesOut, from, from + (if (shape.hold > 0) 8 else 4) * period)) continue }
                }
                for (entry in entries) {
                    val enter = entry.frame
                    if (enter < c.firstIncoming) continue
                    val steps = steps(shape.recipe, blend, tail, loop, c, shape.hold * perBar / 4, shape.holdFrom * perBar / 4)
                    val plan = MixPlan(c.outgoing, c.incoming, start, enter, lengthOut, c.decision.speedIncoming, MixKind.BEAT, blend, tail, blend.toDouble() / total, dropEntry = entry.spot == Spot.DROP || entry.spot == Spot.CHORUS, recipe = shape.recipe, steps = steps, exit = anchor?.spot, entry = entry.spot, keyLock = c.keyLock)
                    val now = shape.bias + jitter(c, shape.recipe) + entry.cost + k * WAIT_COST + (anchor?.cost ?: if (anchors.isNotEmpty()) ANCHOR_COST else 0.0)
                    // The voices are only looked at where they can still change the choice.
                    if (now >= cost) continue
                    val judged = MixJudge.of(plan, c)
                    val all = now + CLASH_COST * judged.voices + MATCH_COST * (1 - judged.match)
                    if (all < cost) { cost = all; best = plan }
                }
            }
        }
        return best
    }

    private fun sings(v: DeckVoices?, from: Double, to: Double): Boolean { if (v == null) return false; var at = from; while (at < to) { if (v.at(at)) return true; at += v.rate * .1 }; return v.at(to) }

    private fun steps(recipe: Recipe, blend: Int, tail: Int, loop: Int, c: MixContext, hold: Int = 0, holdFrom: Int = 0): List<MixStep> {
        val b = blend.toDouble(); val end = b + tail
        val plain = MixScript.standard(blend, tail, filters = false)
        return when (recipe) {
            Recipe.FILTER_OUT -> plain + MixStep(MixMove.HIGHPASS, false, 0.0, end)
            Recipe.LOWPASS_IN -> plain + MixStep(MixMove.LOWPASS, true, 0.0, b)
            Recipe.LOOP_INTRO -> MixScript.standard(blend, tail) + MixStep(MixMove.LOOP, true, 0.0, b, loop.toDouble())
            Recipe.LOOP_OUTRO -> MixScript.standard(blend, tail) + MixStep(MixMove.LOOP, false, holdFrom.toDouble(), end, hold.toDouble())
            Recipe.TENSION -> if (hold > 0) {
                val s = b - 32
                plain + MixStep(MixMove.HIGHPASS, false, s, b) + listOf(MixStep(MixMove.LOOP, false, s, s + 16, 8.0, s), MixStep(MixMove.LOOP, false, s + 16, s + 24, 4.0, s), MixStep(MixMove.LOOP, false, s + 24, s + 28, 2.0, s),
                    MixStep(MixMove.LOOP, false, s + 28, s + 30, 1.0, s), MixStep(MixMove.LOOP, false, s + 30, b, .5, s))
            } else {
                // Two turns of a bar, two of half of it, two of a beat and four of half a beat: a loop that gets shorter over four bars, or as much as fits.
                val s = b - 16
                plain + MixStep(MixMove.HIGHPASS, false, s, b) + listOf(MixStep(MixMove.LOOP, false, s, s + 8, 4.0, s), MixStep(MixMove.LOOP, false, s + 8, s + 12, 2.0, s),
                    MixStep(MixMove.LOOP, false, s + 12, s + 14, 1.0, s), MixStep(MixMove.LOOP, false, s + 14, b, .5, s))
            }
            Recipe.STEMS -> MixScript.standard(blend, tail) + listOfNotNull(
                // The voice that leaves is gone before the other can be heard well. Without stems of its own, the voice that comes in waits for the change.
                if (c.stemsOut) MixStep(MixMove.STEM, false, b / 4, b / 2, stem = VOICE) else null,
                if (c.stemsIn && !c.stemsOut) MixStep(MixMove.STEM, true, b - 1, b + 1, stem = VOICE) else null,
                if (c.stemsIn) MixStep(MixMove.STEM, true, b - .5, b + .5, stem = BASS) else null,
                if (c.stemsOut) MixStep(MixMove.STEM, false, b - .5, b + .5, stem = BASS) else null)
            else -> MixScript.standard(blend, tail)
        }.sortedBy { it.from }
    }

    private const val VOICE = 0
    private const val BASS = 2

    private fun soft(c: MixContext): MixPlan? {
        // The middle of a soft blend falls on the best spot that is still ahead, as it would on an outro, and on the drop or the chorus of the next song when that was chosen.
        val exit = if (c.exitAt != null) MixSpot(Spot.OUTRO, c.exitAt) else c.exits.firstOrNull { it.frame >= c.posOutgoing }
        val leaving = if (exit == null) c.a else c.a.withCues(c.a.cues.filter { it.kind != CueKind.OUTRO } + CueMark(CueKind.OUTRO, exit.frame))
        fun base(echo: Boolean): MixPlan? {
            val plan = MixScheduler.schedule(c.outgoing, c.incoming, c.decision, leaving, c.b, c.rateOutgoing, c.rateIncoming, c.outRate, c.posOutgoing, c.endOutgoing, c.firstIncoming, echo = echo) ?: return null
            val at = c.entry?.takeIf { it.spot != Spot.INTRO && c.enterAt == null }?.let { it.frame - plan.lengthOut / 2.0 * c.rateIncoming / c.outRate }?.takeIf { it >= c.firstIncoming }
            return plan.copy(startIncoming = at ?: plan.startIncoming, exit = exit?.spot.takeIf { c.exitAt == null }, entry = if (at != null) c.entry.spot else Spot.INTRO)
        }
        if (!c.recipes) return base(false)
        val plan = base(true) ?: return null
        val grid = c.a.beat
        // The echo takes the end of the last words before the middle of the blend, half a beat behind in a swung song and three quarters in a straight one.
        val half = plan.beats / 2.0
        val seconds = plan.lengthOut.toDouble() / c.outRate
        var to = half
        c.voicesOut?.let { v ->
            val middle = v.msOf(plan.startOutgoing + seconds / 2 * c.rateOutgoing)
            v.map.lastEndBefore(middle)?.let { end -> ((end - v.msOf(plan.startOutgoing)) / 1000.0 / seconds * plan.beats).takeIf { it > 2.0 }?.let { to = min(it, plan.beats * .8) } }
        }
        val from = max(0.0, to - plan.beats * .25)
        val delay = if (grid != null) ((if ((c.a.swing ?: .5) > .55) .5 else .75) * grid.periodSamples * c.outRate / c.rateOutgoing).toInt().coerceIn(c.outRate / 8, c.outRate * 3 / 2) else plan.echo!!.delayFrames
        return plan.copy(echo = EchoPlan(delay, sendFrom = from / plan.beats, sendTo = to / plan.beats), recipe = Recipe.ECHO_OUT,
            steps = (MixScript.standard(plan.blendBeats, plan.tailBeats) + MixStep(MixMove.ECHO, false, from, to)).sortedBy { it.from })
    }

    /** For how many seconds of [plan] both songs are heard singing. */
    fun clash(plan: MixPlan, c: MixContext): Double {
        val a = c.voicesOut ?: return 0.0; val b = c.voicesIn ?: return 0.0
        val script = MixScript(plan); val g = DoubleArray(6)
        val seconds = plan.lengthOut.toDouble() / c.outRate
        val beatSeconds = seconds / plan.beats
        var t = 0.0; var clash = 0.0
        while (t < seconds) {
            val u = t / seconds; val beat = u * plan.beats
            script.gains(u, g)
            val outLevel = g[1] * script.stem(false, VOICE, beat) * (1 - script.highpassClosed(u) * .7); val inLevel = g[4] * script.stem(true, VOICE, beat) * (.2 + .8 * script.lowpassOpen(u))
            if (outLevel > .2 && inLevel > .2 && a.at(plan.startOutgoing + script.songBeat(false, beat) * beatSeconds * c.rateOutgoing) &&
                b.at(plan.startIncoming + script.songBeat(true, beat) * beatSeconds * c.rateIncoming * plan.speedIncoming)) clash += STEP
            t += STEP
        }
        return clash
    }

    private const val STEP = .25
}
