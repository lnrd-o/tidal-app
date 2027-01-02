package io.github.lnrdo.mytidal.core.dj

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/** Where a deck gets its audio. The ring can be replaced, for example when the next track has another sample rate. */
fun interface RingSource { fun ring(): PcmRing? }

/**
 * Mixes two decks into one stream at [outRate]. One thread calls [render]; everything else talks to it through commands,
 * so the state of the mixer is never touched by two threads.
 *
 * Both decks are read by ring position, and the transition is defined by positions too, so the two tracks stay aligned to the frame
 * however the decks are scheduled. When a deck has no data (a pause, a stall), both decks wait, and the transition does not advance.
 */
class DjMixer(val outRate: Int = 48_000) {
    private class Deck {
        var source: RingSource? = null
        var ring: PcmRing? = null
        var pos = 0.0
        var gain = 1f
        var level = 0f
        var starving = true
        /** How much of the deck is heard through the equalizer, from 0 (as it is) to 1. It moves slowly, so that no step is heard at the edges of a mix. */
        var eqBlend = 0f
        /** A loop: while [loopLen] is above zero the deck repeats the frames from [loopStart] to [loopEnd], and [shadow] is the position that it would have without it. */
        var loopStart = 0.0
        var loopEnd = 0.0
        var loopLen = 0.0
        var shadow = 0.0
        /** A jump is faded: the position that the deck left, and how many frames of the fade remain. */
        var fadeOld = 0.0
        var fadeLeft = 0
        var fadeAlike = 0f
        /** The stage of the roll that the deck is in, or -1 before it. */
        var rollStage = -1
        /** The step of the transition whose loop the deck is in, or null. */
        var step: MixStep? = null
        /** The player of the deck was sent to another place ([rejoin]): until its new audio is there, the deck plays on from what it has. */
        var joining = false
        var joinMark = 0L
        var joinKeepsTime = false
        var joinKeepsLoop = false
        var joinElapsed = 0.0
        var joinLeft = 0
        /** How much faster than its own tempo the song plays, and how it gets back to it: [rampAt] of [rampLen] frames of the output have passed since [rampFrom]. */
        var speed = 1.0
        var rampFrom = 1.0
        var rampLen = 0
        var rampAt = 0
        val lock = KeyLock()

        /** The song is at its own tempo at once: it was sent to another place, or it is the one that the next mix leaves. */
        fun settle() { if (lock.on) { if (loopLen <= 0.0) pos = lock.head; lock.stop() }; speed = 1.0; rampLen = 0 }
    }

    private val decks = arrayOf(Deck(), Deck())
    private val commands = ConcurrentLinkedQueue<Runnable>()
    private val eq = arrayOf(ThreeBandEq(outRate), ThreeBandEq(outRate))
    /** The filter sweep of a transition: a high-pass on the outgoing track and a low-pass that opens on the incoming one. */
    private val sweepOut = SweepFilter(outRate, highpass = true)
    private val sweepIn = SweepFilter(outRate, highpass = false)
    /** The echo that washes out the outgoing song in a soft transition, and the frames that it still rings after the transition. */
    private val echo = EchoTail(outRate)
    private var echoTail = 0
    /** Tone Lab: studio glue, tape and vinyl, applied to everything that is heard. */
    val elzar = ElZar(outRate)

    /** Sets Tone Lab: its switch, the amount and kind of each stage, and the bypass. */
    fun setElZar(config: ElZarConfig) = post { elzar.apply(config) }

    fun setElZar(on: Boolean, glue: Float, tape: Float, vinyl: Float, flavor: Flavor = Flavor.STUDIO) =
        setElZar(ElZarConfig(on = on, glue = glue, tape = tape, vinyl = vinyl, flavor = flavor))

    /** While the player is paused the mixer holds: it plays nothing, and no deck and no transition moves, so that playing again continues from the same place. */
    @Volatile private var hold = false
    fun setHold(on: Boolean) { hold = on }

    /** Turns the filter sweep on or off. */
    @Volatile var filters = true
    /** Songs whose tempo is moved keep their pitch. Turned off while one plays, the song goes on at the same speed with the pitch of a record, without a click. */
    @Volatile var keyLock = true
    private val bufA = FloatArray(BLOCK * 2)
    private val bufB = FloatArray(BLOCK * 2)
    private val g0 = DoubleArray(6)
    private val g1 = DoubleArray(6)
    private var plan: MixPlan? = null
    private var mixFrame = -1
    private var script: MixScript? = null

    /** The deck that is heard when no transition runs. */
    @Volatile var primary = 0
        private set
    @Volatile var mixing = false
        private set
    /** The progress of the running transition from 0 to 1. */
    @Volatile var progress = 0f
        private set
    /** Counts the transitions that ended, so that a poller sees each one. */
    @Volatile var finishedSeq = 0
        private set
    /** The gains of the last block: outgoing low, mid, high, then incoming low, mid, high. */
    val liveGains = FloatArray(6)
    @Volatile var position0 = 0.0
        private set
    @Volatile var position1 = 0.0
        private set

    fun position(slot: Int) = if (slot == 0) position0 else position1
    @Volatile private var speed0 = 1.0
    @Volatile private var speed1 = 1.0
    /** How fast the song of a deck goes now, where 1 is its own tempo. */
    fun speed(slot: Int) = if (slot == 0) speed0 else speed1
    /** For how many more frames of the output the song that is heard is on its way back to its own tempo. */
    @Volatile var settling = 0
        private set

    private fun post(action: () -> Unit) { commands.add(Runnable(action)) }
    fun setSource(slot: Int, source: RingSource?) = post { val d = decks[slot]; d.source = source; if (source == null) { d.ring = null; d.level = 0f; d.starving = true; d.settle() } }
    fun setGain(slot: Int, gain: Float) = post { decks[slot].gain = gain }
    fun setPrimary(slot: Int) = post { primary = slot }
    fun setPlan(next: MixPlan?) = post { plan = next; mixFrame = -1; mixing = false; progress = 0f; clearLoops(); clearEcho() }

    /** Repeats [lengthFrames] frames of the ring of [slot] from [startFrame], for as long as it takes to call [endLoop]. */
    fun setLoop(slot: Int, startFrame: Double, lengthFrames: Double) = post { beginLoop(decks[slot], startFrame, lengthFrames) }

    /** Ends the loop of [slot]. With [toShadow] the deck goes to where it would be without the loop, and without it to the next frame. */
    fun endLoop(slot: Int, toShadow: Boolean) = post { endLoop(decks[slot], toShadow) }

    /**
     * Call this just before the player of [slot] is sent to another place. The deck plays on from the audio that it has until the new audio has come, and then
     * goes over to it without a gap. [mark] is the last discontinuity of the ring before the jump. With [keepTime] the new audio is joined as far in as time has
     * passed since, so that the beat goes on; without it, at its start. With [keepLoop] the new audio starts at the start of the loop that runs, which goes on in it.
     */
    fun rejoin(slot: Int, mark: Long, keepTime: Boolean, keepLoop: Boolean = false) = post {
        decks[slot].run { joining = true; joinMark = mark; joinKeepsTime = keepTime; joinKeepsLoop = keepLoop; joinElapsed = 0.0; joinLeft = JOIN_SECONDS * outRate + (if (keepLoop) (loopLen * outRate / (ring?.rate ?: outRate)).toInt() else 0) }
    }

    private fun clearLoops() { for (d in decks) { d.loopLen = 0.0; d.fadeLeft = 0; d.rollStage = -1; d.step = null } }

    private fun clearEcho() { echo.reset(); echoTail = 0 }

    private fun timeline(d: Deck) = if (d.loopLen > 0.0) d.shadow else d.pos

    /** Moves the deck to [target]. The sound that it was about to play fades out over a few milliseconds while the new one fades in. */
    private fun jump(d: Deck, target: Double) {
        val r = d.ring
        if (d.lock.on && r != null) d.lock.jump(r, target, r.rate.toDouble() / outRate)
        else { d.fadeOld = d.pos; d.fadeLeft = FADE_FRAMES; d.fadeAlike = if (r == null) 0f else Cubic.alike(r, d.pos, target, (FADE_FRAMES * r.rate.toDouble() / outRate).toInt()) }
        d.pos = target
    }

    private fun beginLoop(d: Deck, start: Double, length: Double) {
        if (length < 1.0) return
        val now = timeline(d)
        if (d.loopLen <= 0.0) d.shadow = d.pos
        d.loopStart = start; d.loopEnd = start + length; d.loopLen = length
        val offset = ((now - start) % length + length) % length
        jump(d, start + offset)
    }

    private fun endLoop(d: Deck, toShadow: Boolean) {
        if (d.loopLen <= 0.0) return
        if (toShadow) jump(d, d.shadow)
        d.loopLen = 0.0
    }
    /** Ends the plan without finishing it. The deck [primarySlot] is heard afterwards. */
    fun cancel(primarySlot: Int) = post { plan = null; mixFrame = -1; mixing = false; progress = 0f; primary = primarySlot; clearLoops(); clearEcho()
        decks[1 - primarySlot].settle()
        decks[primarySlot].let { if (it.speed != 1.0 && it.rampLen == 0) back(it, CANCEL_RAMP_SECONDS * outRate) }
    }

    /** Lets a song go back to its own tempo over [frames] frames of the output, so slowly that nobody notices. */
    private fun back(d: Deck, frames: Int) { if (d.speed == 1.0) d.settle() else { d.rampFrom = d.speed; d.rampLen = max(1, frames); d.rampAt = 0 } }

    private fun ride(d: Deck, n: Int) {
        if (d.rampLen > 0) {
            d.rampAt += n
            if (d.rampAt >= d.rampLen) { d.speed = 1.0; d.rampLen = 0 }
            else { val x = d.rampAt.toDouble() / d.rampLen; d.speed = d.rampFrom + (1.0 - d.rampFrom) * x * x * (3 - 2 * x) }
        }
        // At its own tempo the sound is read as it is: where the head is, the song is.
        if (d.speed == 1.0 && d.rampLen == 0 && d.lock.on && d.loopLen <= 0.0 && !d.lock.joining) d.settle()
    }

    fun render(out: FloatArray, frames: Int) {
        while (true) { (commands.poll() ?: break).run() }
        var done = 0
        while (done < frames) {
            var n = min(BLOCK, frames - done)
            val p = plan
            if (p != null && mixFrame < 0) {
                val a = decks[p.outgoing]
                val ring = refresh(a)
                if (ring != null) {
                    val remain = p.startOutgoing - a.pos
                    if (remain <= 0.0 && !a.starving) startMix(p)
                    else if (!a.starving) n = min(n, max(1, ceil(remain / (ring.rate.toDouble() / outRate * a.speed)).toInt()))
                }
            }
            val running = plan
            if (running != null && mixFrame >= 0) {
                n = min(n, running.lengthOut - mixFrame)
                n = min(n, framesToRollBoundary(running, n))
                n = min(n, framesToEdge(running, n))
            }
            renderBlock(out, done * 2, n)
            done += n
        }
    }

    private fun startMix(p: MixPlan) {
        mixFrame = 0
        mixing = true
        script = if (p.kind == MixKind.CROSSFADE) null else MixScript(p)
        sweepOut.reset(); sweepIn.reset()
        p.echo?.let { echo.reset(); echo.configure(it.delayFrames, it.feedback); echoTail = 0 }
        decks[p.outgoing].settle()
        val b = decks[p.incoming]
        refresh(b)
        b.settle()
        b.pos = p.startIncoming
        b.speed = p.speedIncoming
        if (p.keyLock && keyLock && p.speedIncoming != 1.0) b.lock.start(b.pos)
        b.starving = false
        // The incoming deck starts silent, so it can go through the equalizer at once. The outgoing deck moves into it over a few milliseconds.
        b.eqBlend = 1f
    }

    /** Keeps the deck attached to the current ring of its source and moves its position past flushes and overwritten frames. */
    private fun refresh(d: Deck): PcmRing? {
        val r = d.source?.ring()
        if (r !== d.ring) { d.joining = false; d.ring = r; d.settle(); if (r != null) { d.pos = r.discontinuity.toDouble(); d.starving = true } }
        if (r != null && d.joining && join(d, r)) return r
        if (r != null) {
            if (r.discontinuity > d.pos) { d.settle(); d.pos = r.discontinuity.toDouble(); d.starving = true }
            val oldest = r.oldest()
            if (d.pos < oldest) { d.pos = max(oldest.toDouble(), r.written - CUSHION_SECONDS * r.rate); d.starving = true }
        }
        return r
    }

    /** Returns true while the deck still plays the audio from before the jump, or has just gone over to the new one. */
    private fun join(d: Deck, r: PcmRing): Boolean {
        val fresh = r.discontinuity
        // The jump has not reached the ring yet.
        if (fresh <= d.joinMark) { if (d.joinLeft <= 0) d.joining = false; return false }
        val loop = d.joinKeepsLoop && d.loopLen > 0.0
        val into = if (loop) d.pos - d.loopStart else if (d.joinKeepsTime) d.joinElapsed else 0.0
        val cushion = CUSHION_SECONDS * r.rate
        if (r.written - fresh >= (if (loop) d.loopLen else into) + cushion) {
            jump(d, fresh + into)
            if (loop) { d.loopStart = fresh.toDouble(); d.loopEnd = fresh + d.loopLen; d.shadow = d.pos } else d.loopLen = 0.0
            d.joining = false
            return true
        }
        // What was decoded before the jump is still in the ring, up to where the new audio starts.
        val left = (if (loop) Double.MAX_VALUE else fresh - d.pos) > 4 * BLOCK && d.pos > r.written - r.capacity + PcmRing.MARGIN
        if (!left || d.joinLeft <= 0) { d.joining = false; return false }
        return true
    }

    /** The frames until the next loop or cut of the transition starts or ends, at most [n]. */
    private fun framesToEdge(p: MixPlan, n: Int): Int {
        val s = script ?: return n
        for (edge in s.edges) { val at = Math.round(edge / s.beats * p.lengthOut).toInt(); if (at > mixFrame) return min(n, at - mixFrame) }
        return n
    }

    /** Puts a deck in the loop that the transition has for it at [beat]. [origin] is the frame of the deck at the start of the transition, and [beatFrames] its beat. */
    private fun applyLoop(d: Deck, incoming: Boolean, beat: Double, origin: Double, beatFrames: Double) {
        val next = script?.loop(incoming, beat)
        val old = d.step
        if (next === old) return
        d.step = next
        if (next != null) { beginLoop(d, origin + next.anchor * beatFrames, next.loopBeats * beatFrames); return }
        if (!incoming) endLoop(d, true)
        else if (d.loopLen > 0.0) {
            // The song goes on from the end of the loop, also when the last frame has just turned back to its start.
            if (d.pos - d.loopStart < d.loopLen / 2) { d.pos += d.loopLen; d.fadeLeft = 0 }
            if (d.lock.on && d.lock.head - d.loopStart < d.loopLen / 2) d.lock.shift(d.loopLen)
            d.loopLen = 0.0
        }
    }

    private fun ready(d: Deck, r: PcmRing, step: Double, n: Int): Boolean {
        val avail = (if (d.joining && r.discontinuity > d.joinMark && d.pos < r.discontinuity) r.discontinuity else r.written) - d.pos
        val need = n * step + 3.0 + if (d.lock.on) d.lock.ahead * r.rate else 0.0
        return if (d.starving) avail >= need + CUSHION_SECONDS * r.rate else avail >= need
    }

    /** The frames until the roll of [p] next changes stage, at most [n]. */
    private fun framesToRollBoundary(p: MixPlan, n: Int): Int {
        val roll = p.roll ?: return n
        val d = decks[p.outgoing]
        val ring = d.ring ?: return n
        val step = ring.rate.toDouble() / outRate
        val t = timeline(d)
        val beat = roll.beatFrames
        val next = if (roll.startFrame > t) roll.startFrame else if (roll.startFrame + beat > t) roll.startFrame + beat else if (roll.startFrame + 1.5 * beat > t) roll.startFrame + 1.5 * beat
            else if (roll.endFrame > t) roll.endFrame else return n
        return min(n, max(1, ceil((next - t) / step).toInt()))
    }

    /** Puts the outgoing deck in the stage of the roll that its time calls for. */
    private fun applyRoll(roll: RollPlan, d: Deck) {
        val t = timeline(d)
        val beat = roll.beatFrames
        val stage = when {
            t >= roll.endFrame -> 3
            t >= roll.startFrame + 1.5 * beat -> 2
            t >= roll.startFrame + beat -> 1
            t >= roll.startFrame -> 0
            else -> -1
        }
        if (stage == d.rollStage) return
        d.rollStage = stage
        when (stage) {
            0 -> beginLoop(d, roll.startFrame, beat / 2)
            1 -> beginLoop(d, roll.startFrame + beat, beat / 4)
            2 -> beginLoop(d, roll.startFrame + 1.5 * beat, beat / 8)
            3 -> endLoop(d, true)
        }
    }

    /** Reads [n] frames at [step] ring frames per output frame with cubic interpolation, repeating a loop and fading a jump. */
    private fun fetch(d: Deck, r: PcmRing, step: Double, n: Int, buf: FloatArray) {
        var pos = d.pos
        val looping = d.loopLen > 0.0
        if (d.lock.on) {
            if (keyLock) {
                d.lock.fetch(r, pos, step, r.rate.toDouble() / outRate, n, buf, d.loopStart, d.loopEnd, d.loopLen)
                pos += n * step
                if (looping) { while (pos >= d.loopEnd) pos -= d.loopLen; d.shadow += n * step }
                d.pos = pos
                return
            }
            // The phone cannot keep up, or is hot: from here on the song is read like a record, at the speed that it has.
            d.fadeOld = d.lock.head; d.fadeLeft = FADE_FRAMES; d.fadeAlike = Cubic.alike(r, d.fadeOld, pos, (FADE_FRAMES * step).toInt())
            d.lock.stop()
        }
        for (i in 0 until n) {
            if (looping && pos >= d.loopEnd) {
                // The loop wraps: the frames after its end fade out while its start fades in.
                d.fadeOld = pos; d.fadeLeft = FADE_FRAMES
                d.fadeAlike = Cubic.alike(r, pos, pos - d.loopLen, (FADE_FRAMES * step).toInt())
                pos -= d.loopLen
            }
            var l = Cubic.left(r, pos); var rr = Cubic.right(r, pos)
            if (d.fadeLeft > 0) {
                val w = d.fadeLeft.toFloat() / FADE_FRAMES
                // Sounds that are alike add up by themselves; others are faded with equal power, so that the level does not dip.
                val level = 1f / sqrt((1 - w) * (1 - w) + w * w + 2 * (1 - w) * w * d.fadeAlike)
                l = (l * (1 - w) + Cubic.left(r, d.fadeOld) * w) * level
                rr = (rr * (1 - w) + Cubic.right(r, d.fadeOld) * w) * level
                d.fadeOld += step; d.fadeLeft--
            }
            buf[i * 2] = l
            buf[i * 2 + 1] = rr
            pos += step
        }
        d.pos = pos
        if (looping) d.shadow += n * step
    }

    private fun renderBlock(out: FloatArray, offset: Int, n: Int) {
        val p = plan
        val running = p != null && mixFrame >= 0
        val first = if (running) decks[p!!.outgoing] else decks[primary]
        val ringA = refresh(first)
        val second = if (running) decks[p!!.incoming] else null
        val ringB = if (second != null) refresh(second) else null
        val stepA = if (ringA != null) ringA.rate.toDouble() / outRate * first.speed else 1.0
        var u0 = 0.0; var u1 = 0.0
        if (running) {
            val len = p!!.lengthOut.toDouble()
            u0 = mixFrame / len; u1 = (mixFrame + n) / len
        }
        val stepB = if (ringB != null) ringB.rate.toDouble() / outRate * second!!.speed else 1.0

        if (running && ringA != null) p!!.roll?.let { applyRoll(it, first) }
        val moves = if (running) script else null
        // Before a cut the song that comes in waits at its start.
        var waits = false
        if (moves != null) {
            val beat = mixFrame * moves.beats / p!!.lengthOut + 1e-6
            val beatOut = p.lengthOut / moves.beats / outRate
            if (ringA != null) applyLoop(first, false, beat, p.startOutgoing, beatOut * ringA.rate)
            if (ringB != null) applyLoop(second!!, true, beat, p.startIncoming, beatOut * ringB.rate * p.speedIncoming)
            waits = moves.cut?.let { beat < it } == true
        }
        var okA = ringA != null && !hold && ready(first, ringA, stepA, n)
        var okB = true
        if (running) {
            okB = ringB != null && !hold && (waits || ready(second!!, ringB, stepB, n))
            if (!(okA && okB)) { okA = false; okB = false }
        }
        if (okA) { first.starving = false; fetch(first, ringA!!, stepA, n, bufA) } else first.starving = true
        if (running) { if (okB) { second!!.starving = false; if (waits) java.util.Arrays.fill(bufB, 0, n * 2, 0f) else fetch(second, ringB!!, stepB, n, bufB) } else second!!.starving = true }

        if (first.joining) { if (okA) first.joinElapsed += n * stepA; first.joinLeft -= n }
        val warm = p != null && !running && ringA != null && p.startOutgoing - first.pos < WARM_SECONDS * ringA.rate
        val plain = running && p!!.kind == MixKind.CROSSFADE
        if (plain) { MixCurves.crossfade(u0, g0); MixCurves.crossfade(u1, g1) }
        else if (running) {
            // The bass changes hands over a quarter of a beat: quick enough to stay tight, slow enough not to click.
            moves!!.gains(u0, g0); moves.gains(u1, g1)
            val middle = (u0 + u1) / 2
            if (filters) { sweepOut.setCutoff(moves.highpassHz(middle)); sweepIn.setCutoff(moves.lowpassHz(middle)) }
            else { sweepOut.setCutoff(0.0); sweepIn.setCutoff(1e9) }
        }
        // The share of the outgoing song that goes into the echo during this block.
        val echoSend = if (running) p!!.echo?.send((u0 + u1) / 2) ?: 0.0 else 0.0
        val eqA = eq[if (running) p!!.outgoing else primary]
        val eqB = if (running) eq[p!!.incoming] else null
        val targetA = if (okA) 1f else 0f
        val targetB = if (okB && running) 1f else 0f
        for (i in 0 until n) {
            first.level += (targetA - first.level) * SMOOTH
            var l = 0f; var r = 0f
            if (first.level > 0.0001f || okA) {
                val xl = (if (okA) bufA[i * 2] else 0f) * first.gain * first.level
                val xr = (if (okA) bufA[i * 2 + 1] else 0f) * first.gain * first.level
                if (running) {
                    val f = (i + 1).toDouble() / n
                    if (plain) { val ga = lerp(g0[0], g1[0], f).toFloat(); l += xl * ga; r += xr * ga }
                    else {
                        // The equalizer is a set of filters that sum to a flat response but turn the phase. Moving into it over a few
                        // milliseconds, instead of at once, keeps the start of a mix free of a click.
                        first.eqBlend = min(1f, first.eqBlend + EQ_FADE)
                        val mix = first.eqBlend
                        val pl = sweepOut.process(0, eqA.processLeft(xl, lerp(g0[0], g1[0], f), lerp(g0[1], g1[1], f), lerp(g0[2], g1[2], f)))
                        val pr = sweepOut.process(1, eqA.processRight(xr, lerp(g0[0], g1[0], f), lerp(g0[1], g1[1], f), lerp(g0[2], g1[2], f)))
                        l += pl * mix + xl * (1 - mix); r += pr * mix + xr * (1 - mix)
                        p.echo?.let { plan ->
                            echo.process((xl * echoSend).toFloat(), (xr * echoSend).toFloat())
                            l += echo.outLeft * ECHO_WET; r += echo.outRight * ECHO_WET
                        }
                    }
                } else if (first.eqBlend > 0f) {
                    // The mix has ended: the deck leaves the equalizer the same way, with its gains at one.
                    first.eqBlend = max(0f, first.eqBlend - EQ_FADE)
                    val mix = first.eqBlend
                    l += eqA.processLeft(xl, 1.0, 1.0, 1.0) * mix + xl * (1 - mix)
                    r += eqA.processRight(xr, 1.0, 1.0, 1.0) * mix + xr * (1 - mix)
                } else {
                    if (warm) { eqA.processLeft(xl, 1.0, 1.0, 1.0); eqA.processRight(xr, 1.0, 1.0, 1.0) }
                    l += xl; r += xr
                }
            }
            if (running) {
                second!!.level += (targetB - second.level) * SMOOTH
                val xl = (if (okB) bufB[i * 2] else 0f) * second.gain * second.level
                val xr = (if (okB) bufB[i * 2 + 1] else 0f) * second.gain * second.level
                val f = (i + 1).toDouble() / n
                if (plain) { val gb = lerp(g0[3], g1[3], f).toFloat(); l += xl * gb; r += xr * gb }
                else {
                    l += sweepIn.process(0, eqB!!.processLeft(xl, lerp(g0[3], g1[3], f), lerp(g0[4], g1[4], f), lerp(g0[5], g1[5], f)))
                    r += sweepIn.process(1, eqB.processRight(xr, lerp(g0[3], g1[3], f), lerp(g0[4], g1[4], f), lerp(g0[5], g1[5], f)))
                }
            }
            if (!running && echoTail > 0) {
                echo.process(0f, 0f)
                l += echo.outLeft * ECHO_WET; r += echo.outRight * ECHO_WET
                echoTail--
            }
            out[offset + i * 2] = l
            out[offset + i * 2 + 1] = r
        }
        // Tone Lab colours the music, not the silence of a pause, and the limiter keeps the result inside full scale.
        // Without a transition only the first deck can be heard, so a dry deck means silence.
        val heard = if (running) okA || okB else okA
        if (heard && elzar.active) elzar.processBlock(out, offset / 2, n)
        for (k in offset until offset + n * 2) out[k] = limit(out[k])

        if (running && okA && okB) {
            mixFrame += n
            for (k in 0 until 6) liveGains[k] = g1[k].toFloat()
            progress = (mixFrame.toDouble() / p!!.lengthOut).toFloat().coerceIn(0f, 1f)
            if (mixFrame >= p.lengthOut) {
                primary = p.incoming; plan = null; mixFrame = -1; mixing = false; progress = 1f
                decks[p.outgoing].level = 0f; decks[p.outgoing].eqBlend = 0f
                val ringing = p.echo != null
                clearLoops()
                // The echo of the outgoing song goes on after the transition for a few seconds.
                if (ringing) echoTail = ECHO_TAIL_SECONDS * outRate
                eq[p.outgoing].reset(); sweepOut.reset(); sweepIn.reset()
                // The other song is gone: now this one may go back to its own tempo.
                back(decks[p.incoming], p.releaseFrames)
                finishedSeq++
            }
        }
        else if (!running && okA) ride(first, n)
        position0 = decks[0].pos; position1 = decks[1].pos
        speed0 = decks[0].speed; speed1 = decks[1].speed
        settling = decks[primary].let { it.rampLen - min(it.rampAt, it.rampLen) }
    }

    private fun lerp(a: Double, b: Double, f: Double) = a + (b - a) * f

    /** Keeps the peaks inside full scale without touching anything below 0.98. */
    private fun limit(x: Float): Float {
        val a = if (x < 0) -x else x
        if (a <= KNEE) return x
        val soft = KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE))
        return if (x < 0) -soft else soft
    }

    companion object {
        const val BLOCK = 64
        const val CUSHION_SECONDS = 0.12
        const val WARM_SECONDS = 4.0
        /** A jump whose new audio has not come after this long is taken as it comes. */
        private const val JOIN_SECONDS = 4
        private const val SMOOTH = 0.004f
        /** The level of the echo in the mix, and how long it rings after the transition, in seconds. */
        private const val ECHO_WET = 0.7f
        private const val ECHO_TAIL_SECONDS = 4
        /** A jump or the wrap of a loop is faded over about 5 ms at 48 kHz. */
        private const val FADE_FRAMES = 240
        /** The equalizer is moved into or out of in about 20 ms at 48 kHz. */
        private const val EQ_FADE = 1f / 1024f
        /** A mix that is stopped halfway leaves a song that is still fast or slow: it is at its own tempo after so many seconds. */
        private const val CANCEL_RAMP_SECONDS = 10
        private const val KNEE = 0.98f
    }
}
