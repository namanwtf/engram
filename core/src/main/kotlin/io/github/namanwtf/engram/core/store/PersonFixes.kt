package io.github.namanwtf.engram.core.store

/**
 * The corrections of a person on a memory's page (D341): "About someone else…" moves one memory to another person, and "Not a person"
 * hides one for good. Each runs in one transaction with an audit line that says what kind of change it was and never whose, then the
 * cards are worked out again. (Kept from the person pages, which D421 removed with the rest of their engine.)
 */
class PersonFixes internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    /** This memory is about someone else: see [Graph.splitMention]. Returns the person it went to. */
    fun split(entityId: String, itemId: String, name: String): String? {
        var target: String? = null
        correct("person_split") { store.graph.splitMention(entityId, itemId, name).also { target = it } != null }
        return target
    }

    /** "This is not a person": hidden, never made again; the memories stay. */
    fun notAPerson(entityId: String): Boolean = correct("person_rejected") {
        if (store.graph.entity(entityId) == null) return@correct false
        store.graph.rejectEntity(entityId)
        true
    }

    private fun correct(action: String, block: () -> Boolean): Boolean {
        val ok = synchronized(store.lock) {
            db.transaction {
                val ok = block()
                if (ok) store.audit.log("user", action, "entity", "", 1)
                ok
            }
        }
        if (ok) runCatching { store.cards.refresh() }
        return ok
    }
}
