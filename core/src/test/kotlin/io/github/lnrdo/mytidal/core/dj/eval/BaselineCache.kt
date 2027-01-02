package io.github.lnrdo.mytidal.core.dj.eval

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * The baseline never changes, and working it out takes minutes, so its counts are kept in the build folder. They are named after the compiled code of the baseline
 * and of the songs: a change of either, or a clean build, works them out again.
 */
object BaselineCache {
    private val folder: File by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        val own = listOf(BaselineCounter::class.java, BaselineBarFinder::class.java, BaselineBeatTracker::class.java, SynthSongs::class.java,
            io.github.lnrdo.mytidal.core.dj.OnsetEnvelope::class.java, io.github.lnrdo.mytidal.core.dj.PhraseOrigin::class.java, io.github.lnrdo.mytidal.core.Spectrum::class.java)
        for (c in own) digest.update(c.getResourceAsStream(c.simpleName + ".class")!!.use { it.readBytes() })
        File("build/djai-baseline/" + digest.digest().take(8).joinToString("") { "%02x".format(it) }).apply { mkdirs() }
    }

    fun count(song: SynthSong): BeatCount? {
        val file = File(folder, song.id)
        if (!file.exists()) {
            val made = BaselineCounter.count(song) ?: return null
            val part = File(folder, song.id + ".part")
            DataOutputStream(part.outputStream().buffered()).use { o ->
                o.writeInt(made.times.size); o.writeInt(made.perBar); o.writeInt(made.phraseAt)
                for (i in made.times.indices) { o.writeDouble(made.times[i]); o.writeInt(made.inBar[i]); o.writeDouble(made.confidence[i]) }
            }
            part.renameTo(file)
            return made
        }
        return DataInputStream(file.inputStream().buffered()).use { s ->
            val n = s.readInt(); val perBar = s.readInt(); val phrase = s.readInt()
            val times = DoubleArray(n); val inBar = IntArray(n); val sure = DoubleArray(n)
            for (i in 0 until n) { times[i] = s.readDouble(); inBar[i] = s.readInt(); sure[i] = s.readDouble() }
            BeatCount(times, inBar, perBar, sure, phrase)
        }
    }
}
