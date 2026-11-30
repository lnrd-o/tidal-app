package io.github.lnrdo.mytidal.core

/** Keeps tracks that played a short while ago from coming back soon. */
object RepeatPolicy {
    /** A new queue with shuffle on: the first item, which was chosen, stays first; all the others follow in random order, those played recently last. */
    fun <T> shuffleAfterFirst(items: List<T>, id: (T) -> String, recent: Set<String>, random: kotlin.random.Random = kotlin.random.Random): List<T> =
        if (items.size < 3) items else listOf(items.first()) + deferRecent(items.drop(1).shuffled(random), id, recent)

    /** Puts the items that played recently after the others. The order inside each group stays as it is. */
    fun <T> deferRecent(items: List<T>, id: (T) -> String, recent: Set<String>): List<T> {
        if (recent.isEmpty()) return items
        val (old, played) = items.partition { id(it) !in recent }
        return old + played
    }

    /** Leaves out the items that played recently. When nothing else is left, all of them stay, so that a short list never turns empty. */
    fun <T> dropRecent(items: List<T>, id: (T) -> String, recent: Set<String>): List<T> {
        if (recent.isEmpty()) return items
        return items.filter { id(it) !in recent }.ifEmpty { items }
    }
}
