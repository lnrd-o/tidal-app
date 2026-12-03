package io.github.lnrdo.mytidal.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Where the numbers of a year in review come from: what was played in this app, or what the TIDAL account holds (saved songs, with the day each was saved). */
enum class RewindSource { MYTIDAL, TIDAL }

/** The kind of listener that the hours of a year show. */
enum class RewindPersona { NIGHT_OWL, EARLY_BIRD, DAYTIME, EVENING, MARATHON, NONE }

class RewindPlay(val track: Track, val at: Long, val listenedMs: Long)
class RewindArtist(val name: String, val artistId: String, val artwork: String?, val plays: Int, val minutes: Long)
class RewindSong(val track: Track, val plays: Int, val minutes: Long)

/**
 * A year in review: how much, who, what and when. [byHour], [byWeekday] (Monday first) and [byMonth] count plays (or saves). [max], [hifi], [lossy] and [other] count
 * the plays by the best quality that TIDAL has for the song; [other] are songs whose tags are not known.
 */
class Rewind(
    val year: Int, val source: RewindSource, val plays: Int, val minutes: Long, val days: Int, val longestStreak: Int,
    val artists: List<RewindArtist>, val songs: List<RewindSong>, val byHour: IntArray, val byWeekday: IntArray, val byMonth: IntArray,
    val max: Int, val hifi: Int, val lossy: Int, val other: Int, val persona: RewindPersona,
) {
    val isEmpty: Boolean get() = plays == 0
    val peakHour: Int get() = byHour.indices.maxByOrNull { byHour[it] } ?: 0
    val peakWeekday: Int get() = byWeekday.indices.maxByOrNull { byWeekday[it] } ?: 0
    val peakMonth: Int get() = byMonth.indices.maxByOrNull { byMonth[it] } ?: 0

    /** The share of plays in Max or HiFi among those whose quality is known, from 0 to 1. */
    val losslessShare: Float get() = (max + hifi + lossy).let { if (it == 0) 0f else (max + hifi).toFloat() / it }
}

object RewindBuilder {
    /** The first name of the artists of a track, which is who the song is counted for. */
    private fun artistName(track: Track) = track.artist.substringBefore(",").trim().ifBlank { track.artist }

    private fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** The longest run of days in a row that [days] holds. */
    fun longestStreak(days: Collection<LocalDate>): Int {
        var best = 0; var run = 0; var last: LocalDate? = null
        for (date in days.toSortedSet()) {
            run = if (last != null && last.plusDays(1) == date) run + 1 else 1
            if (run > best) best = run
            last = date
        }
        return best
    }

    fun persona(byHour: IntArray, streak: Int): RewindPersona {
        if (byHour.sum() == 0) return RewindPersona.NONE
        if (streak >= 30) return RewindPersona.MARATHON
        return when (byHour.indices.maxByOrNull { byHour[it] } ?: 0) {
            in 22..23, in 0..4 -> RewindPersona.NIGHT_OWL
            in 5..9 -> RewindPersona.EARLY_BIRD
            in 10..16 -> RewindPersona.DAYTIME
            else -> RewindPersona.EVENING
        }
    }

    private fun artistsOf(entries: List<Triple<Track, Int, Long>>): List<RewindArtist> = entries.groupBy { artistName(it.first) }.map { (name, list) ->
        val top = list.maxByOrNull { it.second }!!.first
        RewindArtist(name, top.artistId, top.artwork, list.sumOf { it.second }, list.sumOf { it.third } / 60_000)
    }.sortedWith(compareByDescending<RewindArtist> { it.plays }.thenByDescending { it.minutes }).take(10)

    /** The year as it was played in this app: [plays] are the listens that the app recorded. */
    fun fromPlays(year: Int, plays: List<RewindPlay>, zone: ZoneId = ZoneId.systemDefault()): Rewind {
        val inYear = plays.filter { day(it.at, zone).year == year }
        val byHour = IntArray(24); val byWeekday = IntArray(7); val byMonth = IntArray(12)
        val dates = HashSet<LocalDate>()
        var max = 0; var hifi = 0; var lossy = 0; var other = 0
        for (play in inYear) {
            val time = Instant.ofEpochMilli(play.at).atZone(zone)
            byHour[time.hour]++; byWeekday[time.dayOfWeek.value - 1]++; byMonth[time.monthValue - 1]++; dates += time.toLocalDate()
            when (MaxQuality.of(play.track.tags)) { MaxTier.MAX -> max++; MaxTier.HIFI -> hifi++; MaxTier.LOSSY -> lossy++; MaxTier.UNKNOWN -> other++ }
        }
        val perTrack = inYear.groupBy { it.track.id }.map { (_, list) -> Triple(list.first().track, list.size, list.sumOf { it.listenedMs }) }
        val songs = perTrack.sortedWith(compareByDescending<Triple<Track, Int, Long>> { it.second }.thenByDescending { it.third }).take(10).map { RewindSong(it.first, it.second, it.third / 60_000) }
        val streak = longestStreak(dates)
        return Rewind(year, RewindSource.MYTIDAL, inYear.size, inYear.sumOf { it.listenedMs } / 60_000, dates.size, streak, artistsOf(perTrack), songs, byHour, byWeekday, byMonth,
            max, hifi, lossy, other, persona(byHour, streak))
    }

    /** The year as the TIDAL account holds it: the songs saved in it, each with the day it was saved. TIDAL does not tell apps what was played. */
    fun fromSaves(year: Int, saves: List<Pair<Track, Long?>>): Rewind {
        val inYear = saves.filter { (_, at) -> at != null && day(at, ZoneOffset.UTC).year == year }
        val byWeekday = IntArray(7); val byMonth = IntArray(12)
        val dates = HashSet<LocalDate>()
        var max = 0; var hifi = 0; var lossy = 0; var other = 0
        for ((track, at) in inYear) {
            val date = day(at!!, ZoneOffset.UTC)
            byWeekday[date.dayOfWeek.value - 1]++; byMonth[date.monthValue - 1]++; dates += date
            when (MaxQuality.of(track.tags)) { MaxTier.MAX -> max++; MaxTier.HIFI -> hifi++; MaxTier.LOSSY -> lossy++; MaxTier.UNKNOWN -> other++ }
        }
        val perTrack = inYear.map { Triple(it.first, 1, it.first.durationMs) }
        val latest = inYear.sortedByDescending { it.second }.take(10).map { RewindSong(it.first, 1, it.first.durationMs / 60_000) }
        return Rewind(year, RewindSource.TIDAL, inYear.size, inYear.sumOf { it.first.durationMs } / 60_000, dates.size, longestStreak(dates), artistsOf(perTrack), latest,
            IntArray(24), byWeekday, byMonth, max, hifi, lossy, other, RewindPersona.NONE)
    }
}
