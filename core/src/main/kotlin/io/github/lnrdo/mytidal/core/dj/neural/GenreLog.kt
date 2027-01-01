package io.github.lnrdo.mytidal.core.dj.neural

import io.github.lnrdo.mytidal.core.dj.MusicGenre
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

/** What a network heard in a song: its scores for the genres, and its embedding, from which [GenreHead] learns. */
class HeardSong(val id: String, val model: String, val scores: Map<MusicGenre, Float>, val embedding: FloatArray)

/**
 * The songs that were listened to, in one file to which each song is added at its end, so that keeping one does not write all the others again. A record that was
 * cut by a crash is taken off when the file is read. The file is written anew only when most of it is out of date.
 */
class GenreLog(private val file: File) {
    private var records = 0

    private fun encode(song: HeardSong): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).run {
            writeUTF(song.id); writeUTF(song.model)
            writeShort(song.scores.size); for ((g, s) in song.scores) { writeUTF(g.name); writeFloat(s) }
            writeShort(song.embedding.size); for (v in song.embedding) writeFloat(v)
        }
        val bytes = body.toByteArray()
        val out = ByteArrayOutputStream(bytes.size + 12)
        DataOutputStream(out).run { writeInt(bytes.size); writeInt(CRC32().apply { update(bytes) }.value.toInt()); write(bytes) }
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray): HeardSong = DataInputStream(ByteArrayInputStream(bytes)).run {
        val id = readUTF(); val model = readUTF()
        val scores = LinkedHashMap<MusicGenre, Float>()
        repeat(readShort().toInt()) { val name = readUTF(); val s = readFloat(); MusicGenre.entries.firstOrNull { it.name == name }?.let { scores[it] = s } }
        HeardSong(id, model, scores, FloatArray(readShort().toInt()) { readFloat() })
    }

    /** The songs of the file, oldest first. Of a song that was kept twice by the same model, the last one. */
    fun read(): List<HeardSong> {
        val songs = LinkedHashMap<Pair<String, String>, HeardSong>()
        records = 0
        if (!file.exists()) return emptyList()
        var good = 0L
        DataInputStream(file.inputStream().buffered(1 shl 16)).use { input ->
            runCatching {
                while (true) {
                    val size = input.readInt()
                    if (size !in 1..(1 shl 20)) break
                    val sum = input.readInt(); val bytes = ByteArray(size).also(input::readFully)
                    if (CRC32().apply { update(bytes) }.value.toInt() != sum) break
                    val song = decode(bytes)
                    songs.remove(song.id to song.model); songs[song.id to song.model] = song
                    good += 8 + size; records++
                }
            }
        }
        if (good < file.length()) RandomAccessFile(file, "rw").use { it.setLength(good) }
        return songs.values.toList()
    }

    /** Adds [song]. [all] are the songs to keep, for when it is time to write the file anew. */
    fun add(song: HeardSong, all: Collection<HeardSong>) {
        if (records > 64 && records > all.size * 2) { write(all); return }
        file.parentFile?.mkdirs()
        java.io.FileOutputStream(file, true).use { it.write(encode(song)) }
        records++
    }

    fun write(all: Collection<HeardSong>) {
        file.parentFile?.mkdirs()
        val next = File(file.path + ".new")
        next.outputStream().buffered(1 shl 16).use { out -> for (song in all) out.write(encode(song)) }
        if (!next.renameTo(file)) { file.delete(); next.renameTo(file) }
        records = all.size
    }
}
