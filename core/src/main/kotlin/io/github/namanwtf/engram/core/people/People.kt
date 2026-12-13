package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * The header of a person page (D184): who they are, how often they come up ([mentions] memories, [calls] calls, [recent] of both in the
 * last 30 days) and when the owner was last in touch ([lastContact], any source, calls included, nothing in the future).
 */
data class PersonSummary(
    val person: Entity,
    val mentions: Int,
    val calls: Int,
    val recent: Int,
    val lastContact: Long?,
    val lastContactItemId: String?,
)

/** Where the next page of a person's timeline starts: before this memory (newest first, ties by id). */
data class TimelineCursor(val at: Long, val itemId: String)

/** One page of a person's timeline, and where the next one starts (null at the end). */
data class TimelinePage(val items: List<Item>, val next: TimelineCursor?)

/**
 * The person pages (D184): a person's header, their timeline (the memories that mention them, and their calls, newest first, a page at a
 * time) and the person's corrections (rename, merge, split one memory off, not a person), each in one transaction with an audit line
 * that says what kind of change it was and never whose. Calls are joined here, at read time, never in the graph (D142, [CallMatch]).
 * Engram's own screens only.
 */
class People internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    fun summary(entityId: String, now: Long = store.now()): PersonSummary? = synchronized(store.lock) {
        val person = store.graph.entity(entityId)?.takeIf { it.type == EntityType.PERSON } ?: return null
        val mentions = db.count(
            "SELECT COUNT(DISTINCT l.src_id) FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.rel = 'mentions' " +
                "AND l.src_type = 'item' AND l.user_state != 'rejected' AND i.state != 'archived'",
            listOf(entityId),
        ).toInt()
        val since = now - RECENT_MS
        val recentMentions = db.count(
            "SELECT COUNT(DISTINCT l.src_id) FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.rel = 'mentions' " +
                "AND l.src_type = 'item' AND l.user_state != 'rejected' AND i.state != 'archived' AND i.created_at >= ? AND i.created_at <= ?",
            listOf(entityId, since, now),
        ).toInt()
        val calls = CallMatch(store).callsOf(entityId)
        val lastMention = db.query(
            "SELECT i.id, i.created_at FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.rel = 'mentions' " +
                "AND l.src_type = 'item' AND l.user_state != 'rejected' AND i.state != 'archived' AND i.created_at <= ? ORDER BY i.created_at DESC LIMIT 1",
            listOf(entityId, now),
        ) { it.getString(0) to it.getLong(1) }.firstOrNull()
        val lastCall = calls.filter { it.startedAt <= now }.maxByOrNull { it.startedAt }?.let { it.itemId to it.startedAt }
        val last = listOfNotNull(lastMention, lastCall).maxByOrNull { it.second }
        PersonSummary(person, mentions, calls.size, recentMentions + calls.count { it.startedAt in since..now }, last?.second, last?.first)
    }

    /**
     * A page of the person's timeline, newest first: every memory that mentions them (messages, notifications, meetings, notes) and
     * every call that is theirs. [before] is the cursor of the previous page. Keyset paging, so a long history two years back costs the
     * same per page; the memories come from the `links_dst` index, the calls from one read of the call rows.
     */
    fun timeline(entityId: String, before: TimelineCursor? = null, limit: Int = PAGE): TimelinePage = synchronized(store.lock) {
        if (limit <= 0) return TimelinePage(emptyList(), null)
        val cut = if (before == null) "" else " AND (i.created_at < ? OR (i.created_at = ? AND i.id < ?))"
        val args = ArrayList<Any?>(); args += entityId
        if (before != null) { args += before.at; args += before.at; args += before.itemId }
        args += limit + 1
        val mentioned = db.query(
            "SELECT DISTINCT i.id, i.created_at FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.rel = 'mentions' " +
                "AND l.src_type = 'item' AND l.user_state != 'rejected' AND i.state != 'archived'$cut ORDER BY i.created_at DESC, i.id DESC LIMIT ?",
            args,
        ) { it.getString(0) to it.getLong(1) }
        val calls = CallMatch(store).callsOf(entityId)
            .map { it.itemId to it.startedAt }
            .filter { (id, at) -> before == null || at < before.at || (at == before.at && id < before.itemId) }
        val merged = (mentioned + calls).distinctBy { it.first }
            .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenByDescending { it.first })
        val page = merged.take(limit)
        val next = if (merged.size > limit) page.last().let { TimelineCursor(it.second, it.first) } else null
        TimelinePage(store.itemsByIds(page.map { it.first }), next)
    }

    // ---- the person's corrections ------------------------------------------------------------------------------------------------------

    /** A new name; the old one stays an alias, so the memories that wrote it still find them. A name another person has merges the two. */
    fun rename(entityId: String, name: String): Boolean = correct("person_renamed") {
        if (name.isBlank() || store.graph.entity(entityId) == null) return@correct false
        store.graph.renameEntity(entityId, name.trim())
        true
    }

    /** "Asha" and "Asha R" are the same person: everything of [drop] moves onto [keep], each link keeping where it came from. */
    fun merge(keep: String, drop: String): Boolean = correct("person_merged") {
        if (keep == drop || store.graph.entity(keep) == null || store.graph.entity(drop) == null) return@correct false
        store.graph.mergeEntities(keep, drop)
        true
    }

    /** This memory is about someone else: see [io.github.namanwtf.engram.core.store.Graph.splitMention]. Returns the person it went to. */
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

    companion object {
        const val PAGE = 30
        /** "Recently": the last 30 days. */
        const val RECENT_MS = 30 * OpenLoop.DAY
    }
}
