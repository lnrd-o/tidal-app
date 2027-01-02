package io.github.lnrdo.mytidal.core.dj

/** The songs that the listener put next by hand, in the order in which they will play. D'JAI prepares them first, and never moves, replaces or skips one. */
object Pins {
    /** The listener put [id] next: it comes after the ones that were put next before it. */
    fun add(pins: List<String>, id: String): List<String> = pins - id + id

    /** The listener dragged [id] right behind the song that plays. */
    fun first(pins: List<String>, id: String): List<String> = listOf(id) + (pins - id)

    /** [id] plays now, or was taken out. */
    fun without(pins: List<String>, id: String?): List<String> = if (id in pins) pins - id!! else pins

    /** How many places behind the song that plays a new one goes, where [ahead] are the songs that follow: behind those that were put there before. */
    fun place(pins: List<String>, ahead: List<String>, id: String): Int = ahead.takeWhile { it in pins && it != id }.size

    /** The song that must play next and does not, among [ahead], or null when the order is right. A song that left the queue is no longer waited for. */
    fun misplaced(pins: List<String>, ahead: List<String>): String? = pins.firstOrNull { it in ahead }?.takeIf { it != ahead.firstOrNull() }

    /** What is left of [pins] when the queue holds [queue]. */
    fun within(pins: List<String>, queue: Collection<String>): List<String> = if (pins.all { it in queue }) pins else pins.filter { it in queue }
}
