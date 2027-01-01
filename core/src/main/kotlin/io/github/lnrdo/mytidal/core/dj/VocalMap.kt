package io.github.lnrdo.mytidal.core.dj

import io.github.lnrdo.mytidal.core.LyricLine
import io.github.lnrdo.mytidal.core.LyricTiming

/** Where a song is sung, in milliseconds from its start, from its timed lyrics. A line has only its start: its end is worked out from its syllables. */
class VocalMap(val spans: List<LongRange>) {
    fun singing(ms: Double): Boolean {
        var low = 0; var high = spans.size - 1
        while (low <= high) {
            val mid = (low + high) / 2; val s = spans[mid]
            if (ms < s.first) high = mid - 1 else if (ms > s.last) low = mid + 1 else return true
        }
        return false
    }

    /** Where the voice first comes in, or null. */
    val firstMs: Long? get() = spans.firstOrNull()?.first

    /** Where the last sung line that starts before [ms] ends, or null. */
    fun lastEndBefore(ms: Double): Long? = spans.lastOrNull { it.first < ms }?.last

    companion object {
        fun of(lines: List<LyricLine>): VocalMap? {
            val sorted = lines.sortedBy { it.timeMs }
            val spans = ArrayList<LongRange>()
            for ((i, line) in sorted.withIndex()) {
                if (line.text.none { it.isLetterOrDigit() }) continue
                val room = (sorted.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 8_000L)) - line.timeMs
                if (room <= 0) continue
                val end = line.timeMs + LyricTiming.sungMs(line.text, room)
                val last = spans.lastOrNull()
                // A breath between two lines is not a place to put another voice.
                if (last != null && line.timeMs - last.last < BREATH_MS) spans[spans.size - 1] = last.first..maxOf(end, last.last) else spans.add(line.timeMs..end)
            }
            return if (spans.isEmpty()) null else VocalMap(spans)
        }

        private const val BREATH_MS = 900L
    }
}

/** The voice of the song of a deck, asked by the frames of its ring. [zeroFrame] is where the start of the song is, or would be, in the ring. */
class DeckVoices(val map: VocalMap, val zeroFrame: Double, val rate: Int) {
    fun at(frame: Double) = map.singing((frame - zeroFrame) * 1000.0 / rate)
    fun frameOf(ms: Long) = zeroFrame + ms * rate / 1000.0
    fun msOf(frame: Double) = (frame - zeroFrame) * 1000.0 / rate
}
