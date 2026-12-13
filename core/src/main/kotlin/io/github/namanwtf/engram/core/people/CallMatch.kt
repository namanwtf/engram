package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * Joins calls to people in Engram's own screens (D184), never in the graph: calls stay out of the people graph (D142), so a dialer's name
 * never becomes a person and no other app sees the join. A call is a person's when the name the phone gave it (or the person's own
 * correction) is the person's name or one of their aliases, written the same way after normalising; and every call from a number one
 * of those calls had is theirs too (a call the dialer did not name). A bare first name is not enough here: "Asha" on a call is not
 * "Asha Sharma" unless the person said so (rename, merge, an alias).
 *
 * Made for one query, under the store's lock; it reads the call log rows once.
 */
internal class CallMatch(private val store: MemoryStore) {
    private val db get() = store.db
    private val byName = HashMap<String, String?>()

    /** Every call kept, as (item id, number key, normalised name, started at, type, duration), read once. */
    private val calls: List<CallRow> by lazy {
        db.query("SELECT c.item_id, c.number, c.name, c.started_at, c.type, c.duration_s FROM calls c JOIN items i ON i.id = c.item_id WHERE i.state != 'archived'") {
            CallRow(it.getString(0), CallRules.matchKey(it.getString(1)), it.getStringOrNull(2)?.let(Text::normName), it.getLong(3), it.getString(4), it.getLong(5))
        }
    }

    /** The person a call's name stands for (exact name or alias, not a bare first name), or null. */
    fun personForName(normName: String): String? = byName.getOrPut(normName) { store.graph.find("person", normName, firstName = false) }

    /** The person of a call, by its name first, then by its number. */
    fun personOf(name: String?, number: String): String? {
        name?.let(Text::normName)?.takeIf { it.isNotEmpty() }?.let { n -> personForName(n)?.let { return it } }
        val key = CallRules.matchKey(number)
        if (key.length < MIN_KEY) return null
        // the person the named calls from this number belong to; a shared number (an office, a family phone) is nobody's in particular
        val people = calls.filter { it.key == key && it.name != null }.mapNotNull { personForName(it.name!!) }.toSet()
        return people.singleOrNull()
    }

    /** The calls of one person: named as them, or from a number their named calls had. */
    fun callsOf(entityId: String): List<CallRow> {
        val names = (listOfNotNull(db.query("SELECT norm FROM entities WHERE id = ?", listOf(entityId)) { it.getString(0) }.firstOrNull()) + store.graph.aliases(entityId)).toSet()
        if (names.isEmpty()) return emptyList()
        val own = calls.filter { it.name != null && it.name in names }
        // the numbers of their named calls, unless another person's named calls had the same number (an office, a family phone)
        val keys = own.map { it.key }.filter { it.length >= MIN_KEY }.toSet()
        val shared = calls.filter { it.key in keys && it.name != null && it.name !in names && personForName(it.name)?.let { p -> p != entityId } == true }.map { it.key }.toSet()
        return calls.filter { (it.name != null && it.name in names) || (it.name == null && it.key in keys && it.key !in shared) }
    }

    data class CallRow(val itemId: String, val key: String, val name: String?, val startedAt: Long, val type: String, val durationS: Long)

    companion object {
        /** A number key shorter than this (a short code, a hidden number) never ties calls together. */
        const val MIN_KEY = 7
    }
}
