package io.github.lnrdo.mytidal.core.dj

import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** What keeps a mix from being as good as it gets. The window says the one that costs most. */
enum class Lack { BEATS, BAR, VOICES, TEMPO, KEY, ENERGY, GROOVE, STYLE, PHRASE, UNKNOWN }

/**
 * How good the mix is that was planned, and not only how alike the two songs are: the same pair can be mixed well at one place and badly at another. [match] is what
 * the listener sees, from 0 to 1. What is not known is left out and not guessed; [known] tells how much of the weight is known.
 */
class MixQuality(val match: Double, val known: Double, val gold: Boolean, val lack: Lack?, val voices: Double)

object MixJudge {
    /** A bar must be at least this sure in both songs for a mix to be a golden one. */
    const val SURE_BAR = .6f
    /** Gold needs this share of what counts to be known. */
    const val GOLD_KNOWN = .8
    /** Two voices over each other for less than this, in seconds, are a breath and no clash. */
    const val CLASH_SECONDS = .5

    /** The tempo is heard as the same song up to here; beyond, the score falls until the limit. */
    const val FREE_TEMPO = .03
    private const val LIMIT_SCORE = .5

    fun tempo(speed: Double, limit: Double): Double { val x = kotlin.math.abs(speed - 1.0); return if (x <= FREE_TEMPO) 1.0 else (1.0 - (1.0 - LIMIT_SCORE) * (x - FREE_TEMPO) / max(1e-6, limit - FREE_TEMPO)).coerceIn(0.0, 1.0) }

    /**
     * How well the keys agree as they are heard. A song that is played faster without its pitch kept is heard higher: 6 percent are a whole semitone, and the key with it.
     * Between two semitones it is in none, which is heard as out of tune.
     */
    fun key(a: String?, b: String?, rising: Boolean, speed: Double, locked: Boolean): Double {
        if (locked || speed == 1.0) return Camelot.compatibility(a, b, rising)
        val up = 12 * ln(speed) / ln(2.0); val low = floor(up)
        // A fifth of a semitone off is hardly heard.
        val part = ((up - low - .2) / .6).coerceIn(0.0, 1.0)
        val near = Camelot.compatibility(a, Camelot.transpose(b, low.toInt()), rising) * (1 - part) + Camelot.compatibility(a, Camelot.transpose(b, low.toInt() + 1), rising) * part
        return near * (1 - .3 * 4 * part * (1 - part))
    }

    /** Whether the change falls where a phrase begins in both songs, or null when that is not known. */
    private fun onPhrase(plan: MixPlan, c: MixContext): Boolean? {
        val a = c.a.beat ?: return null; val b = c.b.beat ?: return null
        val first = c.a.origin ?: return null
        fun begins(frame: Double, origin: Double, period: Double, perBar: Int): Boolean { val x = (frame - origin) / (MixScheduler.PHRASE_BEATS / 4 * perBar * period); return kotlin.math.abs(x - Math.round(x)) * MixScheduler.PHRASE_BEATS < .5 }
        if (!begins(plan.startOutgoing + plan.blendBeats * a.periodSamples, first, a.periodSamples, a.beatsPerBar)) return false
        // A drop, a chorus or the first words begin a phrase by themselves.
        if (plan.entry == Spot.DROP || plan.entry == Spot.CHORUS || plan.entry == Spot.VOICE) return true
        return begins(plan.startIncoming + plan.blendBeats * b.periodSamples, c.b.origin ?: return null, b.periodSamples, b.beatsPerBar)
    }

    /** The judgement of [plan], with the pair scored in the decision of [c]. */
    fun of(plan: MixPlan, c: MixContext): MixQuality {
        val d = c.decision
        val swapOnPhrase = if (plan.kind == MixKind.BEAT) onPhrase(plan, c) else null
        val voices = RecipePlanner.clash(plan, c)
        // Keys only meet where melodies do: an intro of drums under a voice hardly clashes.
        val meet = melodies(plan, c)
        val key = if (d.keyKnown) 1 - (1 - d.keyScore) * meet else null
        val parts = ArrayList<Triple<Lack, Double, Double>>()
        if (d.tempoKnown) parts.add(Triple(Lack.TEMPO, d.tempoScore, .30))
        if (key != null) parts.add(Triple(Lack.KEY, key, .25))
        if (d.energyKnown) parts.add(Triple(Lack.ENERGY, d.energyScore, .20))
        d.grooveScore?.let { parts.add(Triple(Lack.GROOVE, it, .08)) }
        d.genreScore?.let { parts.add(Triple(Lack.STYLE, it, .07 * d.genreSure)) }
        if (swapOnPhrase != null) parts.add(Triple(Lack.PHRASE, if (swapOnPhrase) 1.0 else .4, .10))
        val weight = parts.sumOf { it.third }
        if (weight <= 0) return MixQuality(.5, 0.0, false, Lack.UNKNOWN, voices)
        // Voices on top of each other are heard by everybody: they take away from the whole, and not a share of it.
        val clash = if (voices < CLASH_SECONDS) 0.0 else min(.3, .06 * voices)
        val match = (parts.sumOf { it.second * it.third } / weight - clash).coerceIn(0.0, 1.0)
        val beats = plan.kind == MixKind.BEAT
        val bar = beats && min(c.a.beat?.confidence ?: 0f, c.b.beat?.confidence ?: 0f) >= SURE_BAR && c.a.beat?.barKnown == true && c.b.beat?.barKnown == true
        val known = (weight / TOTAL).coerceAtMost(1.0)
        val gold = match >= MixPlanner.PERFECT_MATCH && beats && bar && voices < CLASH_SECONDS && known >= GOLD_KNOWN
        val worst = parts.maxByOrNull { (1 - it.second) * it.third }
        val lack = when { gold -> null; !beats -> Lack.BEATS; clash > 0 -> Lack.VOICES; match < MixPlanner.PERFECT_MATCH -> worst?.first; !bar -> Lack.BAR; else -> Lack.UNKNOWN }
        return MixQuality(match, known, gold, lack, voices)
    }

    private const val TOTAL = .85

    /** How much the melodies of both songs are heard together, from 0 to 1: by how loud each is over the mix, and whether the part that is heard has a melody at all. */
    private fun melodies(plan: MixPlan, c: MixContext): Double {
        val script = MixScript(plan); val g = DoubleArray(6)
        // An outro or an intro is mostly drums. Anything else, or a place that is not known, is taken as full.
        val out = if (plan.exit == Spot.OUTRO) THIN else 1.0; val inn = if (plan.entry == Spot.INTRO) THIN else 1.0
        var sum = 0.0
        for (i in 0 until POINTS) { val u = (i + .5) / POINTS; script.gains(u, g); sum += min(g[1] * (1 - .7 * script.highpassClosed(u)), g[4] * (.2 + .8 * script.lowpassOpen(u))) }
        // A plain blend has both in the middle for about a third of it: that is the measure of a full meeting.
        return (sum / POINTS / FULL).coerceIn(0.0, 1.0) * max(THIN, min(1.0, (out + inn) / 2))
    }

    private const val THIN = .5
    private const val POINTS = 48
    private const val FULL = .3
}
