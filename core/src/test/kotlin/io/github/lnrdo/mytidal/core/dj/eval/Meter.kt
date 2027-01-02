package io.github.lnrdo.mytidal.core.dj.eval

import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** The scores of one method over a set of songs, and the report that compares two methods. */
class MeterResult(val method: String, val songs: List<SongScore>) {
    /** The songs in which the bar can be told. The ambiguous ones are judged by their confidence alone. */
    val judged = songs.filter { !it.ambiguous }

    fun summary(of: List<SongScore> = judged): Map<String, Double?> {
        if (of.isEmpty()) return emptyMap()
        val bars = of.flatMap { it.bars }
        fun mean(f: (SongScore) -> Double?): Double? = of.mapNotNull(f).takeIf { it.isNotEmpty() }?.average()
        return linkedMapOf(
            "beat_f1" to mean { it.beatF1 }, "beat_f1_35ms" to mean { it.beatF1Strict }, "downbeat_f1" to mean { it.downbeatF1 }, "downbeat_f1_100ms" to mean { it.downbeatF1Wide },
            "cmlt" to mean { it.cmlt }, "amlt" to mean { it.amlt }, "half_bar" to mean { it.halfBar },
            "song_flip_rate" to mean { if (it.flipped) 1.0 else 0.0 },
            "flip_plus_1" to mean { if (!it.meterWrong && it.offset == 1) 1.0 else 0.0 }, "flip_plus_2" to mean { if (!it.meterWrong && it.offset == 2) 1.0 else 0.0 },
            "flip_plus_3" to mean { if (!it.meterWrong && it.offset == 3) 1.0 else 0.0 }, "meter_wrong" to mean { if (it.meterWrong) 1.0 else 0.0 },
            "mix_window_flip_rate" to mean { it.windowFlips / 2.0 },
            "mid_track_jumps_per_100" to of.sumOf { it.jumps } * 100.0 / of.size,
            "phrase_mae_8" to mean { it.phraseError[8] }, "phrase_mae_16" to mean { it.phraseError[16] }, "phrase_mae_32" to mean { it.phraseError[32] },
            "phase_median_ms" to mean { it.phaseMedianMs }, "phase_p95_ms" to mean { it.phaseP95Ms },
            "brier" to Metrics.brier(bars), "ece" to Metrics.ece(bars),
        )
    }

    fun worst(n: Int = 5): List<SongScore> = judged.sortedWith(compareBy({ it.cmlt }, { it.downbeatF1 })).take(n)
}

object MeterReport {
    private fun JSONObject.fill(values: Map<String, Double?>) = apply { for ((k, v) in values) put(k, v?.let { Math.round(it * 10_000) / 10_000.0 } ?: JSONObject.NULL) }

    private fun json(r: MeterResult) = JSONObject().apply {
        put("overall", JSONObject().fill(r.summary()))
        put("by_bucket", JSONObject().also { b -> for ((name, songs) in r.songs.groupBy { it.bucket }.toSortedMap()) b.put(name, JSONObject().fill(r.summary(songs))) })
        put("ambiguous_confidence", r.songs.filter { it.ambiguous }.map { it.confidence }.takeIf { it.isNotEmpty() }?.average() ?: JSONObject.NULL)
        put("worst_5_tracks", JSONArray(r.worst().map { s -> JSONObject().put("id", s.id).put("offset", s.offset ?: JSONObject.NULL).put("meter_wrong", s.meterWrong)
            .put("confidence", Math.round(s.confidence * 1000) / 1000.0).put("first_error_s", s.firstErrorAt ?: JSONObject.NULL).put("cmlt", Math.round(s.cmlt * 1000) / 1000.0) }))
        put("jumps", JSONArray(r.songs.filter { it.jumps > 0 }.map { JSONObject().put("id", it.id).put("count", it.jumps).put("reasons", JSONArray(it.jumpReasons.distinct())) }))
    }

    /** Writes the report of [results] (the baseline first) as JSON and Markdown, and returns the Markdown. */
    fun write(folder: File, name: String, title: String, results: List<MeterResult>, notes: List<String>): String {
        folder.mkdirs()
        val root = JSONObject().put("title", title).put("songs", results.first().songs.size).put("synth_version", SynthSongs.VERSION).put("notes", JSONArray(notes))
        for (r in results) root.put(r.method, json(r))
        File(folder, "$name.json").writeText(root.toString(1))
        fun show(v: Double?) = v?.let { "%.3f".format(Locale.ROOT, it) } ?: "-"
        val text = buildString {
            append("# $title\n\n"); for (n in notes) append("- $n\n")
            append("\n| Metric | ${results.joinToString(" | ") { it.method }} |\n|---|${"---|".repeat(results.size)}\n")
            val all = results.map { it.summary() }
            for (k in all.first().keys) append("| $k | ${all.joinToString(" | ") { show(it[k]) }} |\n")
            append("\n## By case: downbeat F1 / CMLt / song flips / jumps\n\n| Case | ${results.joinToString(" | ") { it.method }} |\n|---|${"---|".repeat(results.size)}\n")
            for (b in results.first().songs.map { it.bucket }.distinct()) append("| $b | ${results.joinToString(" | ") { r -> val s = r.songs.filter { it.bucket == b }
                if (s.all { it.ambiguous }) "confidence ${show(s.map { it.confidence }.average())}"
                else "${show(s.map { it.downbeatF1 }.average())} / ${show(s.map { it.cmlt }.average())} / ${s.count { it.flipped }} of ${s.size} / ${s.sumOf { it.jumps }}" }} |\n")
            for (r in results) { append("\n## Worst five: ${r.method}\n\n"); for (s in r.worst()) append("- ${s.id}: offset ${s.offset ?: "none"}${if (s.meterWrong) ", wrong meter" else ""}, confidence ${show(s.confidence)}, first error at ${s.firstErrorAt?.let { "%.1f s".format(Locale.ROOT, it) } ?: "-"}, CMLt ${show(s.cmlt)}\n") }
        }
        File(folder, "$name.md").writeText(text)
        return text
    }
}
