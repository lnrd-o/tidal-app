package io.github.lnrdo.mytidal.core.dj.neural

import io.github.lnrdo.mytidal.core.dj.MusicGenre
import io.github.lnrdo.mytidal.core.dj.MusicGenre.*

/**
 * Turns the 400 styles of Discogs, which the network names as `Parent---Style`, into the genres of D'JAI. A style that says nothing of a genre (experimental,
 * spoken word...) is not read. Bachata and corridos have no style of their own: those are learned from the listener's answers.
 */
object DiscogsGenres {
    /** What a whole parent is, when its style has no genre of its own below. */
    private val PARENTS = mapOf("Blues" to BLUES, "Classical" to CLASSICAL, "Hip Hop" to HIPHOP, "Jazz" to JAZZ, "Latin" to TROPICAL, "Pop" to POP, "Reggae" to REGGAE, "Rock" to ROCK,
        "Folk, World, & Country" to FOLK, "Funk / Soul" to SOUL, "Electronic" to EDM, "Stage & Screen" to CLASSICAL, "Brass & Military" to CLASSICAL)

    private val STYLES: Map<String, MusicGenre?> = buildMap {
        fun put(genre: MusicGenre?, parent: String, vararg styles: String) { for (s in styles) this["$parent---$s"] = genre }
        val e = "Electronic"
        put(HOUSE, e, "Acid House", "Bassline", "Beatdown", "Deep House", "Euro House", "Garage House", "Ghetto House", "Hip-House", "House", "Italo House", "Progressive House", "Speed Garage", "Tech House", "Tribal", "Tribal House", "Tropical House", "UK Garage", "Hard House", "Ghetto", "Donk")
        put(TECHNO, e, "Acid", "Deep Techno", "Dub Techno", "Hard Techno", "Minimal", "Minimal Techno", "Schranz", "Techno", "EBM", "New Beat", "Bleep")
        put(TRANCE, e, "Goa Trance", "Hard Trance", "Progressive Trance", "Psy-Trance", "Tech Trance", "Trance")
        put(DNB, e, "Drum n Bass", "Jungle", "Halftime", "Breakcore"); put(DUBSTEP, e, "Dubstep", "Grime")
        put(DISCO, e, "Disco", "Euro-Disco", "Italo-Disco", "Nu-Disco", "Hi NRG", "Disco Polo", "Freestyle")
        put(AMBIENT, e, "Ambient", "Berlin-School", "Dark Ambient", "Downtempo", "Drone", "New Age", "Chillwave", "Dungeon Synth", "Trip Hop", "Illbient")
        put(CLASSICAL, e, "Modern Classical"); put(HIPHOP, e, "Hip Hop"); put(JAZZ, e, "Acid Jazz", "Future Jazz", "Jazzdance"); put(REGGAE, e, "Dub"); put(LATIN, e, "Latin")
        put(POP, e, "Dance-pop", "Synth-pop"); put(INDIE, e, "New Wave", "Darkwave"); put(FOLK, e, "Neofolk")
        put(null, e, "Experimental", "Musique Concrète", "Noise", "Power Electronics", "Rhythmic Noise", "Sound Collage", "Abstract")
        put(TRAP, "Hip Hop", "Trap", "Cloud Rap", "Crunk", "Bounce"); put(RNB, "Hip Hop", "RnB/Swing"); put(DUBSTEP, "Hip Hop", "Grime"); put(EDM, "Hip Hop", "Electro", "Bass Music", "Miami Bass"); put(AMBIENT, "Hip Hop", "Trip Hop")
        put(REGGAETON, "Latin", "Reggaeton"); put(LATIN, "Latin", "Bolero", "Mariachi", "Norteño", "Nueva Cancion", "Ranchera", "Tango", "Tejano")
        put(DANCEHALL, "Reggae", "Dancehall", "Ragga", "Soca"); put(TROPICAL, "Reggae", "Calypso"); put(PUNK, "Reggae", "Ska")
        put(INDIE, "Pop", "Indie Pop")
        put(AFROBEATS, "Funk / Soul", "Afrobeat"); put(AFROBEATS, "Jazz", "Afrobeat"); put(RNB, "Funk / Soul", "Contemporary R&B", "Neo Soul", "New Jack Swing", "Swingbeat", "Rhythm & Blues", "UK Street Soul")
        put(DISCO, "Funk / Soul", "Disco", "Boogie"); put(FUNK, "Funk / Soul", "Free Funk", "Funk", "P.Funk", "Psychedelic"); put(TROPICAL, "Jazz", "Bossa Nova"); put(FUNK, "Jazz", "Jazz-Funk")
        put(null, "Jazz", "Easy Listening", "Space-Age")
        val w = "Folk, World, & Country"
        put(COUNTRY, w, "Bluegrass", "Cajun", "Country", "Hillbilly", "Honky Tonk"); put(AFROBEATS, w, "African", "Highlife", "Soukous", "Zouk", "Séga"); put(LATIN, w, "Flamenco", "Fado"); put(SOUL, w, "Gospel")
        val r = "Rock"
        put(METAL, r, "Atmospheric Black Metal", "Black Metal", "Death Metal", "Deathcore", "Depressive Black Metal", "Doom Metal", "Folk Metal", "Funeral Doom Metal", "Funk Metal", "Goregrind", "Gothic Metal", "Grindcore", "Heavy Metal", "Melodic Death Metal", "Metalcore",
            "Noisecore", "Nu Metal", "Pornogrind", "Post-Metal", "Power Metal", "Power Violence", "Progressive Metal", "Sludge Metal", "Speed Metal", "Stoner Rock", "Technical Death Metal", "Thrash", "Viking Metal")
        put(PUNK, r, "Crust", "Deathrock", "Emo", "Hardcore", "Melodic Hardcore", "Oi", "Pop Punk", "Post-Hardcore", "Psychobilly", "Punk", "Ska")
        put(INDIE, r, "Alternative Rock", "Brit Pop", "Coldwave", "Dream Pop", "Ethereal", "Goth Rock", "Indie Rock", "Lo-Fi", "Math Rock", "New Wave", "No Wave", "Post Rock", "Post-Punk", "Shoegaze")
        put(POP, r, "Yé-Yé", "Soft Rock", "Twist"); put(SOUL, r, "Doo Wop"); put(COUNTRY, r, "Country Rock", "Southern Rock"); put(FOLK, r, "Acoustic", "Folk Rock", "Neofolk"); put(AMBIENT, r, "Lounge")
        put(null, r, "Avantgarde", "Experimental", "Noise", "Parody", "Industrial")
    }

    /** For each of the [names] of the network, its genre, or null. */
    fun table(names: List<String>): Array<MusicGenre?> = Array(names.size) { i -> if (names[i] in STYLES) STYLES[names[i]] else PARENTS[names[i].substringBefore("---")] }

    /**
     * The score of each genre from the mean scores of the styles. Several styles of a genre speak for it together: the best one in full and the others in part, so
     * that a genre of many styles (rock) does not win by their number.
     */
    fun scores(mean: FloatArray, table: Array<MusicGenre?>): Map<MusicGenre, Float> {
        val best = FloatArray(MusicGenre.entries.size); val sum = FloatArray(best.size)
        for (i in mean.indices) { val g = (table.getOrNull(i) ?: continue).ordinal; sum[g] += mean[i]; if (mean[i] > best[g]) best[g] = mean[i] }
        return MusicGenre.entries.filter { sum[it.ordinal] > 0f }.associateWith { best[it.ordinal] + .35f * (sum[it.ordinal] - best[it.ordinal]) }
    }
}
