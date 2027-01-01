package io.github.lnrdo.mytidal.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A word of a line of lyrics: the characters [start] until [end], and when it is sung, from [fromMs] until [toMs] in the song. */
class WordTime(val start: Int, val end: Int, val fromMs: Long, val toMs: Long)

/**
 * When the words of a line are sung. The lyrics only say when a line starts, so the rest is an estimate: each word takes time by its syllables, and a line
 * that waits long for the next one is not stretched over the wait.
 */
object LyricTiming {
    private const val SYLLABLE_MS = 290L
    private const val LEAST_MS = 700L

    /** A wait this long between what is sung and the next line is shown as a rest. */
    const val REST_MS = 5_000L

    private fun wide(c: Char) = c.code in 0x3040..0x30FF || c.code in 0x3400..0x9FFF || c.code in 0xAC00..0xD7AF

    /** About how many syllables [word] has: its groups of vowels, or its characters in a script that writes syllables. At least one. */
    fun syllables(word: String): Int {
        val wide = word.count(::wide)
        if (wide > 0) return wide
        val plain = java.text.Normalizer.normalize(word.lowercase(), java.text.Normalizer.Form.NFD)
        var count = 0
        var vowel = false
        var latin = false
        for (c in plain) {
            if (c in 'a'..'z') latin = true
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            val now = c in "aeiouyаеёиоуыэюяαεηιουω"
            if (now && !vowel) count++
            vowel = now
        }
        // A script whose vowels are not written (Arabic, Hebrew): about one for two letters.
        if (count == 0 && !latin) count = word.count { it.isLetter() } / 2
        return count.coerceAtLeast(1)
    }

    /** How long singing [text] takes, in a line that has [roomMs] until the next one. */
    fun sungMs(text: String, roomMs: Long): Long {
        val syllables = text.split(' ').filter { it.isNotBlank() }.sumOf(::syllables)
        // A little before the next line, and not slower than people sing: the rest of a long wait is silence.
        return min((roomMs * 9 / 10).coerceAtLeast(min(roomMs, LEAST_MS)), max(LEAST_MS, syllables * SYLLABLE_MS * 3 / 2)).coerceAtLeast(1)
    }

    fun words(text: String, startMs: Long, endMs: Long): List<WordTime> {
        val spans = ArrayList<IntArray>()
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            val from = i
            // Scripts without spaces are taken a character at a time.
            if (wide(text[i])) i++ else while (i < text.length && !text[i].isWhitespace() && !wide(text[i])) i++
            spans += intArrayOf(from, i)
        }
        if (spans.isEmpty()) return emptyList()
        val weights = spans.map { syllables(text.substring(it[0], it[1])) }
        val total = weights.sum().toDouble()
        val sung = sungMs(text, (endMs - startMs).coerceAtLeast(1))
        var before = 0
        return spans.mapIndexed { n, span ->
            val from = startMs + (sung * (before / total)).toLong()
            before += weights[n]
            WordTime(span[0], span[1], from, startMs + (sung * (before / total)).toLong())
        }
    }

    /** How many characters of the line are sung at [nowMs], with the part of the one that is being sung. */
    fun sungCharacters(words: List<WordTime>, nowMs: Long): Float {
        var last = 0f
        for (word in words) {
            if (nowMs < word.fromMs) return last
            if (nowMs < word.toMs) return word.start + (word.end - word.start) * ((nowMs - word.fromMs).toFloat() / (word.toMs - word.fromMs).coerceAtLeast(1))
            last = word.end.toFloat()
        }
        return last
    }

    /** When the character at [index] is sung. */
    fun characterMs(words: List<WordTime>, index: Int): Long {
        val word = words.firstOrNull { index < it.end } ?: return words.lastOrNull()?.toMs ?: 0
        if (index <= word.start) return word.fromMs
        return word.fromMs + (word.toMs - word.fromMs) * (index - word.start) / (word.end - word.start)
    }

    /** The lines with a blank one at each long rest: before the first line, and where the singing stops long before the next line. */
    fun withRests(lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return lines
        val out = ArrayList<LyricLine>(lines.size + 4)
        if (lines.first().timeMs >= REST_MS && lines.first().text.isNotBlank()) out += LyricLine(0, "")
        for ((i, line) in lines.withIndex()) {
            // Two blank lines that follow each other are one rest.
            if (line.text.isBlank() && out.lastOrNull()?.text?.isBlank() == true) continue
            out += line
            val next = lines.getOrNull(i + 1) ?: continue
            if (line.text.isBlank() || next.text.isBlank()) continue
            val end = line.timeMs + sungMs(line.text, next.timeMs - line.timeMs) + 600
            if (next.timeMs - end >= REST_MS) out += LyricLine(end, "")
        }
        return out
    }
}

/**
 * The words of a line as the rows of a poster: each row is as wide as the page, so a row with few letters is tall. [weight] is the width of a word at size 1.
 * The rows are chosen so that together they come as near as they can to the height that there is.
 */
object PosterRows {
    class Row(val from: Int, val until: Int, val size: Float)

    fun of(weights: List<Float>, space: Float, width: Float, height: Float, largest: Float, leading: Float = 1.02f): List<Row> {
        if (weights.isEmpty() || width <= 0f || height <= 0f) return emptyList()
        var best: List<Row> = emptyList()
        var bestScore = Float.MAX_VALUE
        val total = weights.sum() + space * (weights.size - 1)
        for (count in 1..min(weights.size, 7)) {
            val goal = total / count
            val rows = ArrayList<Row>()
            var from = 0
            while (from < weights.size) {
                var wide = weights[from]
                var until = from + 1
                while (until < weights.size && abs(wide + space + weights[until] - goal) <= abs(wide - goal)) { wide += space + weights[until]; until++ }
                rows += Row(from, until, min(width / wide, largest))
                from = until
            }
            val tall = rows.sumOf { (it.size * leading).toDouble() }.toFloat()
            // Too tall is made smaller as a whole; too low leaves the page empty. Either costs the same.
            val fitted = if (tall > height) rows.map { Row(it.from, it.until, it.size * height / tall) } else rows
            val score = if (tall > height) tall / height - 1f else 1f - tall / height
            if (score < bestScore) { bestScore = score; best = fitted }
        }
        return best
    }
}

/** How strong the low end of the sound is now, from 0 to 1, for what moves with the bass. It rises at once and falls softly. */
class BassMeter {
    private var loudest = .05f
    var level = 0f
        private set

    /** [samples] are the last ones heard, at [rate] a second, and [dt] the seconds since the last call. */
    fun feed(samples: FloatArray, rate: Int, dt: Float): Float {
        val a = (2 * Math.PI * 130.0 / rate.coerceAtLeast(8_000)).toFloat().coerceAtMost(1f)
        var low = 0f
        var sum = 0.0
        val from = max(0, samples.size - 2_048)
        for (i in from until samples.size) { low += a * (samples[i] - low); sum += low * low }
        val now = sqrt(sum / max(1, samples.size - from)).toFloat()
        // Measured against the loudest bass of late, so that a quiet song moves as much as a loud one.
        loudest = max(now, loudest - loudest * dt * .08f).coerceAtLeast(.01f)
        return settle((now / loudest).coerceIn(0f, 1f), dt)
    }

    fun rest(dt: Float): Float = settle(0f, dt)

    private fun settle(to: Float, dt: Float): Float {
        level = if (to > level) level + (to - level) * min(1f, dt * 28f) else max(to, level - dt * 2.6f)
        return level
    }
}
