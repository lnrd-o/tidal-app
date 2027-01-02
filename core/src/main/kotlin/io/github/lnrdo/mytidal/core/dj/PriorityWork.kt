package io.github.lnrdo.mytidal.core.dj

import kotlinx.coroutines.channels.Channel

/** What is prepared first. An earlier one goes before a later one, and takes the place of a later one that is being done. */
enum class Urgency {
    /** The listener put the song next by hand. */
    MANUAL,
    /** It plays next. */
    NEXT,
    /** It plays now, or the listener asked for it from a menu. */
    CURRENT,
    /** It is further down the queue. */
    AHEAD,
}

/**
 * The songs that wait to be prepared, the most urgent first and, among equals, the one that came first. A song is in it once: asked for again, it only gets more urgent.
 * Who does the work asks [shouldYield] now and then, and gives the song back with [putBack] when something more urgent waits and nobody else is free for it.
 */
class PriorityWork<T : Any>(private val keyOf: (T) -> String) {
    inner class Job internal constructor(val item: T, @Volatile var urgency: Urgency, internal val order: Long)

    private val waiting = ArrayList<Job>()
    private val running = ArrayList<Job>()
    private var counter = 0L
    private val bell = Channel<Unit>(Channel.CONFLATED)
    /** How many take work at once. */
    @Volatile var workers = 1

    fun add(item: T, urgency: Urgency) {
        synchronized(this) {
            val key = keyOf(item)
            // A song that is being done only gets its new urgency, so that it is not put aside for a lesser one.
            running.firstOrNull { keyOf(it.item) == key }?.let { if (urgency < it.urgency) it.urgency = urgency; return }
            val there = waiting.firstOrNull { keyOf(it.item) == key }
            if (there == null) waiting.add(Job(item, urgency, counter++)) else if (urgency < there.urgency) there.urgency = urgency
        }
        bell.trySend(Unit)
    }

    /** Waits for the next song to do. */
    suspend fun take(): Job {
        while (true) {
            synchronized(this) {
                waiting.minWithOrNull(compareBy({ it.urgency }, { it.order }))?.let { waiting.remove(it); running.add(it); if (waiting.isNotEmpty()) bell.trySend(Unit); return it }
            }
            bell.receive()
        }
    }

    /** True when a more urgent song waits, all are busy, and this is the least urgent of what is being done. */
    fun shouldYield(job: Job): Boolean = synchronized(this) {
        val best = waiting.minOfOrNull { it.urgency } ?: return false
        best < job.urgency && running.size >= workers && running.none { it !== job && (it.urgency > job.urgency || (it.urgency == job.urgency && it.order > job.order)) }
    }

    fun done(job: Job) { synchronized(this) { running.remove(job) } }

    /** The song goes back to where it was in the line. */
    fun putBack(job: Job) { synchronized(this) { running.remove(job); waiting.add(job) }; bell.trySend(Unit) }

    /** Songs that were only to be listened to ahead and are no longer in the queue. */
    fun dropAhead(keep: Set<String>) { synchronized(this) { waiting.removeAll { it.urgency == Urgency.AHEAD && keyOf(it.item) !in keep } } }

    val size: Int get() = synchronized(this) { waiting.size }
}
