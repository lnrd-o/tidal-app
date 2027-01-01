package io.github.lnrdo.mytidal.core.dj.neural

import io.github.lnrdo.mytidal.core.dj.MusicGenre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class DiscogsGenresTest {
    private val names = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(File("../app/src/main/assets/discogs/discogs_classes.json").readText()).map { it.groupValues[1] }.toList()
    private val table = DiscogsGenres.table(names)
    private fun genre(name: String) = table[names.indexOf(name).also { assertTrue(name, it >= 0) }]

    @Test fun theFourHundredStylesGoToTheirGenres() {
        assertEquals(400, names.size)
        for ((name, expected) in mapOf("Latin---Reggaeton" to MusicGenre.REGGAETON, "Hip Hop---Trap" to MusicGenre.TRAP, "Reggae---Dancehall" to MusicGenre.DANCEHALL, "Latin---Cumbia" to MusicGenre.TROPICAL, "Latin---Salsa" to MusicGenre.TROPICAL,
            "Rock---Indie Rock" to MusicGenre.INDIE, "Electronic---Drum n Bass" to MusicGenre.DNB, "Rock---Thrash" to MusicGenre.METAL, "Hip Hop---Boom Bap" to MusicGenre.HIPHOP, "Pop---K-pop" to MusicGenre.POP, "Latin---Ranchera" to MusicGenre.LATIN)) assertEquals(name, expected, genre(name))
        // What is not music of a genre is not read, and every genre can be named.
        for (i in names.indices) if (names[i].startsWith("Non-Music") || names[i].startsWith("Children")) assertNull(names[i], table[i])
        assertEquals(MusicGenre.entries.toSet(), table.filterNotNull().toSet())
    }

    @Test fun theStylesOfTheTableExist() {
        // A name that is misspelt here would fall back to its parent in silence.
        val field = DiscogsGenres::class.java.getDeclaredField("STYLES").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val styles = (field.get(DiscogsGenres) as Map<String, MusicGenre?>).keys
        assertEquals(emptySet<String>(), styles - names.toSet())
    }

    /** The values that the same steps give in Python (numpy), for the same sound. */
    @Test fun theInputIsThatOfTheReference() {
        val audio = FloatArray(6 * 16_000) { i ->
            val t = i / 16_000.0; val beat = (t * 2) % 1
            (.5 * exp(-beat * 18) * sin(2 * PI * (55 + 60 * exp(-beat * 30)) * t) + .2 * sin(2 * PI * 440 * t) * (.5 + .5 * sin(2 * PI * .5 * t)) + .1 * sin(2 * PI * 3000 * t)).toFloat()
        }
        assertEquals(375, DiscogsFeatures.frames(audio.size)); assertEquals(4, DiscogsFeatures.patches(audio.size))
        val first = DiscogsFeatures.patch(audio, 0); val last = DiscogsFeatures.patch(audio, 3)
        for ((at, v) in mapOf((0 to 0) to 3.7875, (0 to 3) to 3.7725, (0 to 20) to 2.3901, (0 to 47) to .675, (0 to 80) to 1.4384, (0 to 95) to 1.1741, (1 to 0) to 3.8345, (1 to 20) to .3897, (50 to 0) to .1322, (50 to 20) to .473, (50 to 47) to .0082))
            assertEquals("$at", v, first[at.first * 96 + at.second].toDouble(), .0006)
        for ((band, v) in mapOf(0 to 1.0744, 3 to .2192, 20 to .1869, 80 to .0011)) assertEquals(v, last[(200 - 186) * 96 + band].toDouble(), .0006)
    }

    private val g = MusicGenre.entries.associateBy { it.name }
    private fun decide(listener: String? = null, heard: Map<String, Float>? = null, learned: Map<String, Double>? = null, catalogue: String? = null, rhythm: String? = null) =
        GenreFusion.decide(listener?.let(g::getValue), heard?.mapKeys { g.getValue(it.key) }, .3f, learned?.mapKeys { g.getValue(it.key) }, catalogue?.let(g::getValue), rhythm?.let(g::getValue))

    @Test fun theListenerIsAlwaysRight() {
        val reading = decide("ROCK", mapOf("HOUSE" to .9f), mapOf("HOUSE" to .99), "HOUSE", "HOUSE")!!
        assertEquals(MusicGenre.ROCK, reading.genre); assertTrue(reading.fromListener); assertEquals(1.0, reading.confidence, 0.0)
    }

    @Test fun whatTheNetworkHearsClearlyBeatsTheGenreOfTheAlbum() {
        val reading = decide(heard = mapOf("REGGAETON" to .6f, "POP" to .1f, "TRAP" to .12f), catalogue = "POP")!!
        assertEquals(MusicGenre.REGGAETON, reading.genre); assertEquals(MusicGenre.POP, reading.second)
        // When the network is unsure of everything the album helps.
        assertEquals(MusicGenre.JAZZ, decide(heard = mapOf("JAZZ" to .03f, "BLUES" to .03f, "SOUL" to .028f), catalogue = "JAZZ")!!.genre)
    }

    @Test fun aDoubtIsSaidAsADoubt() {
        val doubt = decide(heard = mapOf("HOUSE" to .3f, "TECHNO" to .29f))!!
        assertNull(doubt.genre); assertEquals(setOf(MusicGenre.HOUSE, MusicGenre.TECHNO), setOf(doubt.first, doubt.second))
        val guess = decide(rhythm = "DNB")!!
        assertNull(guess.genre); assertTrue(guess.confidence < .3)
        assertNull(decide())
        assertTrue(decide(heard = mapOf("HOUSE" to .8f, "POP" to .05f))!!.confidence > decide(heard = mapOf("HOUSE" to .4f, "TECHNO" to .25f))!!.confidence)
    }

    private val random = Random(3)
    private fun song(genre: MusicGenre, noise: Float = .25f) = FloatArray(200) { j -> (if (j / 6 == genre.ordinal) 1f else .05f) + noise * random.nextFloat() }

    @Test fun aGenreWithFewSongsIsNotForgotten() {
        val data = List(90) { GenreExample("p$it", song(MusicGenre.POP, 1.2f), MusicGenre.POP, false) } + List(6) { GenreExample("s$it", song(MusicGenre.SOUL, 1.2f), MusicGenre.SOUL, false) } + List(8) { GenreExample("r$it", song(MusicGenre.ROCK, 1.2f), MusicGenre.ROCK, false) }
        val head = GenreHead(200).apply { train(data) }
        val right = (0 until 40).count { head.likely(song(MusicGenre.SOUL, 1.2f))!!.maxBy { it.value }.key == MusicGenre.SOUL }
        assertTrue("$right of 40", right >= 32)
    }

    @Test fun theHeadIsMeasuredOnSongsThatItDidNotSee() {
        val genres = listOf(MusicGenre.POP, MusicGenre.ROCK, MusicGenre.REGGAETON)
        val learnable = List(48) { genres[it % 3].let { g -> GenreExample("$it", song(g), g, true) } }
        val (head, alone) = GenreHead.measure(learnable) { MusicGenre.POP }!!
        assertTrue(head > .9); assertEquals(1 / 3.0, alone, .01)
        // Labels that have nothing to do with the sound cannot be learned, and the measure says so.
        val nonsense = List(48) { GenreExample("$it", song(MusicGenre.POP), genres[random.nextInt(3)], true) }
        assertTrue(GenreHead.measure(nonsense) { it.genre }!!.let { it.first < it.second })
        assertNull(GenreHead.measure(learnable.take(10)) { null })
    }

    @Test fun theLogKeepsSongsAndSurvivesACut() {
        val file = File.createTempFile("genres", ".bin"); file.delete()
        val songs = List(5) { HeardSong("id$it", "discogs", mapOf(MusicGenre.POP to it / 10f), FloatArray(8) { j -> it + j / 8f }) }
        GenreLog(file).run { read(); for (s in songs) add(s, songs) }
        file.appendBytes(byteArrayOf(0, 0, 1, 0, 9, 9)) // a record that a crash cut
        val log = GenreLog(file); val read = log.read()
        assertEquals(songs.map { it.id }, read.map { it.id }); assertEquals(.3f, read[3].scores[MusicGenre.POP]); assertEquals(songs[4].embedding.toList(), read[4].embedding.toList())
        // What is added after the cut is read, and the last word on a song stands.
        log.add(HeardSong("id1", "discogs", emptyMap(), FloatArray(8)), read); log.add(HeardSong("id1", "yamnet", emptyMap(), FloatArray(4)), read)
        val again = GenreLog(file).read()
        assertEquals(6, again.size); assertEquals(8, again.first { it.id == "id1" && it.model == "discogs" }.embedding.size); assertTrue(again.first { it.id == "id1" && it.model == "discogs" }.scores.isEmpty())
        val busy = GenreLog(file).apply { read() }; val one = listOf(songs[0]); repeat(200) { busy.add(songs[0], one) }
        assertTrue("the file is written anew when it is mostly old: ${file.length()}", file.length() < 130 * 90)
        assertEquals(1, GenreLog(file).read().size); assertNotNull(busy); file.delete()
    }
}
