package io.github.lnrdo.mytidal.core

import org.json.JSONObject
import java.time.Month
import java.time.YearMonth
import java.util.Locale

/**
 * One of the "My Most Listened" mixes that TIDAL builds from what the account listened to: the top songs of all time, of a year (HISTORY_YEARLY_MIX) or of a month
 * (HISTORY_MONTHLY_MIX), most listened first. The title says which: "November 2026" or "2025".
 */
class HistoryMix(val id: String, val type: String, val title: String, val updated: Long) {
    val isMonthly get() = type == "HISTORY_MONTHLY_MIX"
    val isYearly get() = type == "HISTORY_YEARLY_MIX"

    /** The month of a monthly mix, read from its title in English ("November 2026"), which the request asks for. */
    val month: YearMonth? get() = if (!isMonthly) null else Regex("""^\s*([A-Za-z]+)\s+(\d{4})\s*$""").find(title)?.let { match ->
        val name = Month.entries.firstOrNull { it.name.equals(match.groupValues[1], true) || it.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH).equals(match.groupValues[1], true) }
        name?.let { YearMonth.of(match.groupValues[2].toInt(), it) }
    }

    /** The year of a yearly mix, read from its title ("2025"). */
    val year: Int? get() = if (!isYearly) null else title.trim().toIntOrNull()
}

object HistoryParser {
    /** The history mixes in an answer of TIDAL's view-all of "Your listening history": every entry whose data is of a HISTORY type. */
    fun mixes(json: JSONObject): List<HistoryMix> {
        val items = json.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { index ->
            val data = items.optJSONObject(index)?.let { it.optJSONObject("data") ?: it } ?: return@mapNotNull null
            val type = data.optString("type")
            val id = data.optString("id")
            if (!type.startsWith("HISTORY_") || id.isBlank()) return@mapNotNull null
            HistoryMix(id, type, data.optJSONObject("titleTextInfo")?.optString("text").orEmpty(), data.optLong("updated"))
        }
    }
}
