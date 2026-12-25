package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count

/** A person on the Home "People" card (D445): their name, how many notes mention them, and when they were last noted. */
data class HomePerson(val entityId: String, val name: String, val mentions: Int, val lastNotedAt: Long)

/** A memory resurfaced on the Home "On this day" card (D445): the note, how many whole years ago it is, and how many notes share the day. */
data class OnThisDay(val itemId: String, val title: String, val createdAt: Long, val yearsAgo: Int, val sameDayCount: Int)

/**
 * The read-only queries behind the Home screen (D445). Every one runs only when Home is opened: there is no background work, no polling
 * and no timer, so the screen costs nothing while it is not on the phone. Nothing here writes. The caller passes the clock and the day
 * boundaries it computes in the phone's own time zone, so this module stays free of the zone.
 */
class Dashboard(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * People the person has noted, the most recently noted first, at most [limit]. Rejected people ("this is not a person", "wrong name")
     * are left out, and so is anyone no active note mentions. A person mentioned only in sensitive notes does not appear, and a sensitive
     * note never counts toward the mentions or the last-noted time, so People never hints at a sensitive note's existence or timing — the
     * same rule the to-dos, related notes and On this day already follow. This is the People card's row of faces.
     */
    fun people(limit: Int): List<HomePerson> = synchronized(store.lock) {
        db.query("$SELECT ORDER BY last_noted DESC LIMIT ?", listOf(limit), ::person)
    }

    /**
     * People who matter but have gone quiet: noted at least [minMentions] times, yet not in the last [staleMs]. The longest silence comes
     * first, at most [limit]. This is the People card's gentle nudge, and it is only a plain read of what is already stored.
     */
    fun quietPeople(now: Long, staleMs: Long, minMentions: Int, limit: Int): List<HomePerson> = synchronized(store.lock) {
        db.query(
            "$SELECT HAVING mentions >= ? AND last_noted < ? ORDER BY last_noted ASC LIMIT ?",
            listOf(minMentions, now - staleMs, limit), ::person,
        )
    }

    /** Active, non-sensitive notes made at or after [startOfToday]: the header's "N new today" (a sensitive note is never counted). */
    fun newSince(startOfToday: Long): Int = synchronized(store.lock) {
        db.count(
            "SELECT COUNT(*) FROM items WHERE state = 'active' AND sensitivity != 'sensitive' AND created_at >= ?",
            listOf(startOfToday),
        ).toInt()
    }

    /**
     * The most recent note from an earlier year made on the same calendar day as today ([monthDay], e.g. "12-25"), before [startOfToday],
     * with [yearsAgo] in whole years and how many notes share that day. Sensitive notes are never resurfaced here. Null when there is none.
     * [offsetSeconds] is the phone's current offset from UTC, so the day is matched in the person's own time, not the machine's: the caller
     * passes it, which keeps this module free of any time zone and makes the match the same on every machine.
     */
    fun onThisDay(monthDay: String, startOfToday: Long, offsetSeconds: Long): OnThisDay? = synchronized(store.lock) {
        val rows = db.query(
            "SELECT id, COALESCE(NULLIF(title, ''), substr(text, 1, 80)), created_at FROM items " +
                "WHERE state = 'active' AND sensitivity != 'sensitive' AND (title != '' OR text != '') AND created_at < ? " +
                "AND strftime('%m-%d', created_at / 1000 + ?, 'unixepoch') = ? ORDER BY created_at DESC",
            listOf(startOfToday, offsetSeconds, monthDay),
        ) { Triple(it.getString(0), it.getString(1), it.getLong(2)) }
        val top = rows.firstOrNull() ?: return null
        val yearsAgo = ((startOfToday - top.third) / YEAR_MS).toInt().coerceAtLeast(1)
        OnThisDay(top.first, top.second.trim(), top.third, yearsAgo, rows.size)
    }

    private fun person(r: io.github.namanwtf.engram.core.db.Row) = HomePerson(r.getString(0), r.getString(1), r.getInt(2), r.getLong(3))

    private companion object {
        private const val YEAR_MS = 365L * 24 * 3600 * 1000
        private const val SELECT =
            "SELECT e.id, e.name, COUNT(DISTINCT l.src_id) AS mentions, MAX(i.created_at) AS last_noted FROM entities e " +
                "JOIN links l ON l.rel = 'mentions' AND l.dst_type = 'entity' AND l.dst_id = e.id AND l.user_state != 'rejected' " +
                "JOIN items i ON i.id = l.src_id AND i.state = 'active' AND i.sensitivity != 'sensitive' " +
                "WHERE e.type = 'person' AND e.user_state != 'rejected' GROUP BY e.id, e.name"
    }
}
