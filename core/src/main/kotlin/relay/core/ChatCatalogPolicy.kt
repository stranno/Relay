package relay.core

/** Local, account-scoped chat organization. Never infers contents from messages. */
object ChatCatalogPolicy {
    data class Selection(val pins: Set<Long> = emptySet(), val hidden: Set<Long> = emptySet()) {
        fun visible(id: Long): Boolean = id !in hidden
        // Hiding unpins; pinning an ID explicitly restores it.
        fun withPins(ids: Set<Long>) = Selection(ids.toSet(), hidden - ids)
        fun withHidden(ids: Set<Long>) = Selection(pins - ids, ids.toSet())
    }
    fun <T> ordered(items: List<T>, id: (T) -> Long, pins: Set<Long>): List<T> =
        items.sortedBy { if (id(it) in pins) 0 else 1 }
}
