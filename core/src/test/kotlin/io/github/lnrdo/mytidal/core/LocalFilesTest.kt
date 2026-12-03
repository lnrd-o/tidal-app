package io.github.lnrdo.mytidal.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFilesTest {
    private val direct = "content://com.android.externalstorage.documents/document/primary%3AMusic%2FAlbums%2FNight%20Walk.flac"
    private val viaTree = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2FAlbums%2FNight%20Walk.flac"

    @Test fun theSameFileHasOneKeyWhateverTheRoute() {
        assertEquals(DocumentKey.of(direct), DocumentKey.of(viaTree))
        assertEquals("com.android.externalstorage.documents|primary:Music/Albums/Night Walk.flac", DocumentKey.of(direct))
    }

    @Test fun differentFilesHaveDifferentKeys() {
        assertFalse(DocumentKey.of(direct) == DocumentKey.of(direct.replace("Night%20Walk", "Glass%20Rooms")))
        assertFalse(DocumentKey.of(direct) == DocumentKey.of(direct.replace("com.android.externalstorage.documents", "com.example.provider")))
    }

    @Test fun anAddressThatIsNotADocumentKeepsItsText() {
        assertEquals("file:///data/user/0/app/files/a.flac", DocumentKey.of("file:///data/user/0/app/files/a.flac"))
    }

    @Test fun theLocationSplitsTheVolumeAndThePath() {
        val location = DocumentKey.location(viaTree)!!
        assertEquals("primary", location.volume)
        assertEquals(listOf("Music", "Albums"), location.folders)
        assertEquals("Night Walk.flac", location.fileName)
        assertNull(DocumentKey.location("content://media/external/audio/media/42"))
    }

    @Test fun aPlusSignInAFileNameStaysAPlusSign() {
        assertEquals("a+b.flac", DocumentKey.location("content://x.documents/document/primary%3AMusic%2Fa+b.flac")!!.fileName)
    }

    private fun flacHead(rate: Int, bits: Int, channels: Int = 2): ByteArray {
        val head = ByteArray(42)
        "fLaC".toByteArray(Charsets.ISO_8859_1).copyInto(head)
        head[4] = 0; head[7] = 34
        head[18] = (rate ushr 12).toByte()
        head[19] = (rate ushr 4).toByte()
        head[20] = (((rate and 0xF) shl 4) or ((channels - 1) shl 1) or ((bits - 1) ushr 4)).toByte()
        head[21] = (((bits - 1) and 0xF) shl 4).toByte()
        return head
    }

    @Test fun aFlacHeaderGivesTheBitDepthAndTheSampleRate() {
        val info = AudioHeaders.flac(flacHead(96_000, 24))!!
        assertEquals(24, info.bitDepth); assertEquals(96_000, info.sampleRate)
        assertEquals("FLAC · 24-bit · 96.0 kHz", info.label)
        assertEquals("FLAC · 16-bit · 44.1 kHz", AudioHeaders.flac(flacHead(44_100, 16))!!.label)
        assertEquals(192_000, AudioHeaders.flac(flacHead(192_000, 24))!!.sampleRate)
    }

    @Test fun somethingThatIsNotFlacGivesNothing() {
        assertNull(AudioHeaders.flac(ByteArray(64)))
        assertNull(AudioHeaders.flac("fLaC".toByteArray()))
    }

    @Test fun aWavHeaderGivesTheFormat() {
        val head = ByteArray(44)
        "RIFF".toByteArray().copyInto(head); "WAVE".toByteArray().copyInto(head, 8); "fmt ".toByteArray().copyInto(head, 12)
        head[16] = 16
        val rate = 48_000
        head[24] = rate.toByte(); head[25] = (rate ushr 8).toByte(); head[26] = (rate ushr 16).toByte()
        head[34] = 24
        val info = AudioHeaders.wav(head)!!
        assertEquals("WAV · 24-bit · 48.0 kHz", info.label)
    }

    @Test fun theLabelLeavesOutWhatIsUnknown() {
        assertEquals("MP3 · 44.1 kHz · 320 kbps", AudioFormatInfo("MP3", null, 44_100, 320).label)
        assertEquals("OPUS", AudioFormatInfo("OPUS").label)
    }

    @Test fun filesAndDevicePlaylistsShareThePrefixAndTidalIdsDoNot() {
        assertTrue(isDeviceId("local:3f2a"))
        assertFalse(isDeviceId("123456789"))
        assertTrue(Track("local:1", "a", "b", localUri = "content://x").isFile)
        assertTrue(Track("1", "a", "b", localUri = "opentune-offline://1").isDownload)
        assertFalse(Track("1", "a", "b").onDevice)
    }
}

class RepeatPolicyTest {
    private val ids = listOf("a", "b", "c", "d")

    @Test fun recentTracksGoToTheEndAndKeepTheirOrder() {
        assertEquals(listOf("a", "c", "b", "d"), RepeatPolicy.deferRecent(ids, { it }, setOf("b", "d")))
        assertEquals(ids, RepeatPolicy.deferRecent(ids, { it }, emptySet()))
    }

    @Test fun recentTracksAreLeftOutUnlessNothingElseIsLeft() {
        assertEquals(listOf("a", "c"), RepeatPolicy.dropRecent(ids, { it }, setOf("b", "d")))
        assertEquals(ids, RepeatPolicy.dropRecent(ids, { it }, ids.toSet()))
    }

    @Test fun shuffleOfANewQueueKeepsTheChosenSongFirstAndMixesAllTheOthers() {
        val songs = (0 until 500).map(Int::toString)
        val queue = RepeatPolicy.shuffleAfterFirst(songs, { it }, emptySet(), kotlin.random.Random(1))
        assertEquals("0", queue.first())
        assertEquals(songs.sorted(), queue.sorted())
        assertTrue(queue != songs)
        val recent = setOf("3", "4", "5")
        assertEquals(recent, RepeatPolicy.shuffleAfterFirst(songs, { it }, recent, kotlin.random.Random(2)).takeLast(3).toSet())
    }
}

class SpectrumTest {
    private fun tone(hz: Double, rate: Int, amplitude: Double = 1.0) = FloatArray(Spectrum.SIZE) { (amplitude * kotlin.math.sin(2 * Math.PI * hz * it / rate)).toFloat() }

    @Test fun silenceGivesNoLevel() {
        assertTrue(Spectrum.bands(FloatArray(Spectrum.SIZE), 44_100).all { it == 0f })
    }

    @Test fun aToneLightsTheBandThatHoldsItsFrequency() {
        val bands = Spectrum.bands(tone(1_000.0, 44_100), 44_100)
        val loudest = bands.indices.maxByOrNull { bands[it] }!!
        val from = 40f * (16_000f / 40f).let { Math.pow(it.toDouble(), loudest / 32.0).toFloat() }
        val to = 40f * Math.pow((16_000f / 40f).toDouble(), (loudest + 1) / 32.0).toFloat()
        assertTrue("1000 Hz lies in the band from $from to $to Hz", 1_000f in (from * .85f)..(to * 1.15f))
        assertTrue(bands[loudest] > .8f)
    }

    @Test fun aQuieterToneGivesALowerLevel() {
        val loud = Spectrum.bands(tone(2_000.0, 48_000, 1.0), 48_000).max()
        val quiet = Spectrum.bands(tone(2_000.0, 48_000, 0.05), 48_000).max()
        assertTrue(quiet < loud)
    }
}

class MaxQualityTest {
    @Test fun theBestTagWinsWhateverPlaysNow() {
        assertEquals(MaxTier.MAX, MaxQuality.of(listOf("LOSSLESS", "HIRES_LOSSLESS", "DOLBY_ATMOS")))
        assertEquals(MaxTier.HIFI, MaxQuality.of(listOf("LOSSLESS")))
        assertEquals(MaxTier.LOSSY, MaxQuality.of(listOf("DOLBY_ATMOS")))
        assertEquals(MaxTier.UNKNOWN, MaxQuality.of(emptyList()))
    }

    @Test fun anUnknownTierGivesWayToAKnownOne() {
        assertEquals(MaxTier.HIFI, MaxQuality.best(MaxTier.UNKNOWN, MaxTier.HIFI))
        assertEquals(MaxTier.MAX, MaxQuality.best(MaxTier.MAX, MaxTier.LOSSY))
    }
}

class RewindTest {
    private val zone = java.time.ZoneOffset.UTC
    private fun at(month: Int, day: Int, hour: Int) = java.time.LocalDateTime.of(2026, month, day, hour, 0).toInstant(zone).toEpochMilli()
    private fun song(id: String, artist: String, vararg tags: String) = Track(id = id, title = "Song $id", artist = artist, artistId = "a-$artist", tags = tags.toList(), durationMs = 200_000)

    @Test fun countsTheYearAndRanksArtistsAndSongs() {
        val plays = listOf(
            RewindPlay(song("1", "Mina", "HIRES_LOSSLESS"), at(3, 1, 23), 180_000), RewindPlay(song("1", "Mina", "HIRES_LOSSLESS"), at(3, 2, 23), 180_000),
            RewindPlay(song("2", "Mina, Other", "LOSSLESS"), at(3, 3, 22), 120_000), RewindPlay(song("3", "Zed", "DOLBY_ATMOS"), at(4, 1, 8), 60_000),
            RewindPlay(song("4", "Old", "LOSSLESS"), java.time.LocalDateTime.of(2025, 12, 31, 12, 0).toInstant(zone).toEpochMilli(), 60_000),
        )
        val rewind = RewindBuilder.fromPlays(2026, plays, zone)
        assertEquals(4, rewind.plays)
        assertEquals(9L, rewind.minutes)
        assertEquals("Mina", rewind.artists.first().name)
        assertEquals(3, rewind.artists.first().plays)
        assertEquals("1", rewind.songs.first().track.id)
        assertEquals(3, rewind.longestStreak)
        assertEquals(2, rewind.max); assertEquals(1, rewind.hifi); assertEquals(1, rewind.lossy)
        assertEquals(RewindPersona.NIGHT_OWL, rewind.persona)
        assertEquals(2, rewind.peakMonth)
    }

    @Test fun aYearWithNothingIsEmpty() {
        assertTrue(RewindBuilder.fromPlays(2026, emptyList(), zone).isEmpty)
        assertEquals(RewindPersona.NONE, RewindBuilder.fromPlays(2026, emptyList(), zone).persona)
    }

    @Test fun theTidalSideCountsSavesOfTheYearOnly() {
        val saves = listOf(song("1", "Mina") to at(5, 5, 0), song("2", "Mina") to at(5, 9, 0), song("3", "Zed") to at(6, 1, 0), song("4", "Zed") to java.time.LocalDateTime.of(2024, 1, 1, 0, 0).toInstant(zone).toEpochMilli(), song("5", "Zed") to null)
        val rewind = RewindBuilder.fromSaves(2026, saves)
        assertEquals(3, rewind.plays)
        assertEquals("Mina", rewind.artists.first().name)
        assertEquals(4, rewind.peakMonth)
        assertEquals(RewindSource.TIDAL, rewind.source)
    }

    @Test fun theLongestStreakIsTheLongestRunOfDays() {
        val days = listOf(1, 2, 3, 7, 8).map { java.time.LocalDate.of(2026, 1, it) }
        assertEquals(3, RewindBuilder.longestStreak(days))
    }
}

class HistoryTest {
    private fun mix(type: String, id: String, title: String) = """{"type":"MIX","data":{"type":"$type","id":"$id","updated":1,"titleTextInfo":{"text":"$title"}}}"""
    private fun song(id: String, artist: String, vararg tags: String) = Track(id = id, title = "Song $id", artist = artist, artistId = "a-$artist", tags = tags.toList())

    @Test fun readsTheHistoryMixesAndTheirMonthsAndYears() {
        val json = org.json.JSONObject("""{"items":[${mix("HISTORY_ALLTIME_MIX", "a", "My Most Listened")},${mix("HISTORY_MONTHLY_MIX", "m", "November 2026")},${mix("HISTORY_YEARLY_MIX", "y", "2025")},${mix("DAILY_MIX", "d", "My Mix 1")}]}""")
        val mixes = HistoryParser.mixes(json)
        assertEquals(3, mixes.size)
        assertEquals(java.time.YearMonth.of(2026, 11), mixes.first { it.isMonthly }.month)
        assertEquals(2025, mixes.first { it.isYearly }.year)
        assertNull(mixes.first { it.type == "HISTORY_ALLTIME_MIX" }.month)
    }

    @Test fun theYearRanksByTheOrderOfEachMonthAndAddsTheMonthsUp() {
        val a = song("1", "Mina", "HIRES_LOSSLESS"); val b = song("2", "Zed", "LOSSLESS"); val c = song("3", "Mina", "DOLBY_ATMOS"); val d = song("4", "Old")
        val review = RewindBuilder.fromHistory(2026, mapOf(1 to listOf(a, b, c), 2 to listOf(b, a), 5 to listOf(d, c, a)), null)
        assertEquals(RewindSource.TIDAL, review.source)
        assertEquals(listOf(1, 2, 5), review.months.map { it.month })
        assertEquals("Mina", review.artists.first().name)
        assertEquals("1", review.songs.first().track.id)
        assertEquals(1, review.max); assertEquals(1, review.hifi); assertEquals(1, review.lossy); assertEquals(1, review.other)
        assertEquals(3, review.byMonth.let { it[0] })
    }

    @Test fun aYearlyMixSetsTheOrderOfTheYear() {
        val a = song("1", "Mina"); val b = song("2", "Zed")
        val review = RewindBuilder.fromHistory(2025, mapOf(3 to listOf(a, b)), listOf(b, a))
        assertEquals("2", review.songs.first().track.id)
        assertEquals("Zed", review.artists.first().name)
    }
}
