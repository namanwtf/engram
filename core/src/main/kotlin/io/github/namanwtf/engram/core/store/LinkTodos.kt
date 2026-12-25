package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LinkTodo
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.NewSession
import io.github.namanwtf.engram.core.model.NewTodo
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.model.UserState

/**
 * To-dos and sessions from other apps (schema 16, D441; spec/cosmos-link-v1-memory.md sections 2.2, 2.3, 3.4 and 3.10). There is one
 * to-do table, `commitments`: a to-do an app sends is a row of it ([CommitmentOrigin.APP], with its [NewTodo.author]), on a note, so
 * Home's TASKS, the Day page, the backup, retention and every forget treat it as they treat the person's own. All under the store's lock.
 *
 * - **Its note.** The one the caller named, when it may read it ([noteFor]); else the caller's own "AI to-dos" note, one per app,
 *   made the first time ([holderOf]). A session is a note of type AI chat ([NoteType.AI_SESSION]) whose to-dos hang off it.
 * - **Not twice.** An open to-do with the same words from the same app is that to-do. One the person deleted ("dropped") is not
 *   sent back: the answer is "rejected", as for a fact the person said is not true.
 * - **Never a secret** ([FactRules.holdsSecret]) in what is kept: the words, the label, the names.
 * - **What another app sees** ([list], [done]): the person's own to-dos, Engram's, Atom's and the apps', but never one on a sensitive
 *   note, a call or a stay, an archived note, one whose words give a sensitive class ([FactRules.sensitiveClass]) or hold a secret.
 */
class LinkTodos(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * Keeps [t] on its note: [noteFor] of its [NewTodo.noteId] for a caller that may read [NewTodo.readable], else the caller's "AI to-dos"
     * note.
     * The words must be 1 to [Todos.MAX_CHARS] characters once cleaned.
     */
    fun add(t: NewTodo): TodoResult = synchronized(store.lock) {
        val text = FactRules.clean(t.text)
        require(text.isNotEmpty() && text.length <= Todos.MAX_CHARS) { "a to-do is 1 to ${Todos.MAX_CHARS} characters" }
        val label = Facts.cut(FactRules.clean(t.label), MAX_LABEL_CHARS).trim().ifEmpty { t.author }
        val people = t.people.map { Facts.cut(FactRules.clean(it), MAX_NAME_CHARS).trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_PEOPLE)
        if ((listOf(text, label) + people).any(FactRules::holdsSecret)) return TodoResult.Refused(RememberResult.Reason.SECRET)
        db.transaction {
            val itemId = t.noteId?.let { noteFor(it, t.readable) } ?: holderOf(t.author, label, t.at)
            put(itemId, text, t.due, t.remindAt, label, people, t.author)
        }
    }

    /**
     * Writes one to-do of [author]'s on [itemId], or finds the one already there: the same words, open, from the same app (on any note).
     * One the person deleted from that app is refused. In the caller's transaction.
     */
    private fun put(itemId: String, text: String, due: Long?, remindAt: Long?, label: String, people: List<String>, author: String): TodoResult {
        val a = Facts.cut(author, Facts.MAX_AUTHOR_CHARS)
        db.queryOne(
            "SELECT id, state FROM commitments WHERE author = ? AND direction = 'mine' AND state IN ('open', 'dropped') AND lower(what) = lower(?) ORDER BY state DESC, created_at LIMIT 1",
            listOf(a, text),
        ) { it.getString(0) to it.getString(1) }?.let { (id, state) ->
            return if (state == "open") TodoResult.Stored(PREFIX + id, duplicate = true) else TodoResult.Refused(RememberResult.Reason.REJECTED)
        }
        // who it is for is the to-do's person, as a promise's is; every name is on the note, as `memory.capture`'s people are
        for (p in people) store.graph.mention(itemId, "person", p, PEOPLE_CONFIDENCE, null, "user")
        val entityId = people.firstOrNull()?.let { store.graph.find("person", it) }
        val now = store.now()
        val id = Ids.new(now)
        db.execute(
            "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at, user_state, origin, author, label, remind_at, updated_at) " +
                "VALUES(?, ?, NULL, 'mine', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            listOf(id, itemId, entityId, text, due, TODO_CONFIDENCE, now, UserState.AUTO.wire, CommitmentOrigin.APP.wire, a, label, remindAt, now),
        )
        return TodoResult.Stored(PREFIX + id)
    }

    /**
     * The item a caller's `noteId` names (an item id, or a session's `s_` id), when it may have a to-do put on it for that caller: it
     * is there, not archived, not a call or a stay, and of a class in [readable]. Null otherwise.
     */
    fun noteFor(noteId: String, readable: Set<Sensitivity>): String? = synchronized(store.lock) {
        val id = noteId.removePrefix(SESSION_PREFIX)
        val item = store.getItem(id) ?: return null
        item.id.takeIf { item.state != "archived" && !LocalOnly.isLocalOnly(item) && item.sensitivity in readable }
    }

    /** The caller's own "AI to-dos" note, made the first time it is needed (titled with the label its first to-do gave). */
    private fun holderOf(author: String, label: String, at: Long): String {
        val key = HOLDER_KEY + Facts.cut(author, Facts.MAX_AUTHOR_CHARS)
        db.queryOne("SELECT id FROM items WHERE source = ? AND source_key = ?", listOf(CaptureSource.LINK.wire, key)) { it.getString(0) }?.let { return it }
        // a forgotten one is made again: it holds nothing of its own, only the to-dos that come next
        val c = NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = "", title = label, createdAt = at, sensitivity = Sensitivity.PERSONAL,
            actor = author, sourceKey = key, type = NoteType.AI_SESSION)
        return when (val r = store.captureNote(c, honourTombstone = false)) {
            is CaptureResult.Stored -> r.itemId
            // an app's note needs no switch and no forgotten key stops it: nothing else refuses one
            is CaptureResult.Refused -> throw IllegalStateException("an app's to-do note was refused: ${r.reason}")
        }
    }

    /**
     * Keeps [s] as an AI chat note: the task is its title, the outcome and what was decided its words. Each `todo` becomes a to-do on it,
     * each `learned` a lesson ([FactType.LESSON]) learned from it, so forgetting the note forgets both. Sent again (the same app and
     * `workId`, or without one the same app, end time and task), the same note is updated: its words are replaced, and its open to-dos
     * from that app that the person has not touched give way to the new ones. A secret in the task, the outcome or the app's label
     * refuses it all; a line that holds one is left out. A session the person forgot stays forgotten.
     */
    fun session(s: NewSession): SessionResult = synchronized(store.lock) {
        val task = FactRules.clean(s.task)
        val outcome = FactRules.clean(s.outcome)
        require(task.isNotEmpty() && task.length <= MAX_TASK_CHARS && outcome.isNotEmpty() && outcome.length <= MAX_OUTCOME_CHARS) { "a session has a task and an outcome" }
        val label = Facts.cut(FactRules.clean(s.label), MAX_LABEL_CHARS).trim().ifEmpty { s.author }
        if (FactRules.holdsSecret(task) || FactRules.holdsSecret(outcome) || FactRules.holdsSecret(label)) return SessionResult.Refused(RememberResult.Reason.SECRET)
        fun lines(l: List<String>) = l.map { FactRules.clean(it) }.filter { it.isNotEmpty() && it.length <= MAX_LINE_CHARS && !FactRules.holdsSecret(it) }.distinct().take(MAX_LINES)
        val decided = lines(s.decided)
        val author = Facts.cut(s.author, Facts.MAX_AUTHOR_CHARS)
        val key = SESSION_KEY + author + "\u0000" + (s.workId?.let { "w:$it" } ?: "t:${s.at}:$task")
        val text = outcome + decided.joinToString("") { "\n$BULLET$it" }
        db.transaction {
            val before = db.queryOne("SELECT id FROM items WHERE source = ? AND source_key = ?", listOf(CaptureSource.LINK.wire, MemoryStore.boundedKey(key))) { it.getString(0) }
            val c = NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = text, title = task, createdAt = s.at, actor = author, sourceKey = key, type = NoteType.AI_SESSION)
            val itemId = when (val r = store.captureNote(c, honourTombstone = true)) {
                is CaptureResult.Stored -> r.itemId
                is CaptureResult.Refused -> return@transaction SessionResult.Forgotten
            }
            if (before != null) {
                db.execute(
                    "DELETE FROM commitments WHERE item_id = ? AND origin = ? AND author = ? AND user_state = ? AND state = 'open'",
                    listOf(itemId, CommitmentOrigin.APP.wire, author, UserState.AUTO.wire),
                )
            }
            val todos = lines(s.todo).count { put(itemId, it, null, null, label, emptyList(), author) is TodoResult.Stored }
            val lessons = lines(s.learned).count { l ->
                store.facts.remember(NewFact(text = l, type = FactType.LESSON, origin = FactOrigin.EXTRACTED, author = author, canSupersede = false, noteId = itemId, at = s.at)) is RememberResult.Stored
            }
            SessionResult.Stored(SESSION_PREFIX + itemId, updated = before != null, todos = todos, lessons = lessons)
        }
    }

    /**
     * The to-dos another app may see, a page of them from [offset]: open ones first, by when they are due (or the reminder), earliest
     * first, then those with neither, newest first; with [open] false, the ticked-off ones after them, the latest first. [more] says
     * whether there are more.
     */
    fun list(open: Boolean, limit: Int, offset: Int): Page = synchronized(store.lock) {
        val seen = shown(open).drop(offset)
        Page(seen.take(limit), seen.size > limit)
    }

    data class Page(val todos: List<LinkTodo>, val more: Boolean)

    /**
     * Ticks off the to-do [id] (its `t_` id) for another app, as the person's tap does (its follow-up card goes at the next refresh).
     * One ticked off already stays as it is. False when there is no such to-do the app may see ([list]).
     */
    fun done(id: String): Boolean = synchronized(store.lock) {
        val row = byId(id) ?: return false
        if (row.done) return true
        db.transaction {
            val now = store.now()
            db.execute("UPDATE commitments SET state = 'done', done_at = ?, updated_at = ? WHERE id = ? AND state = 'open'", listOf(now, now, id.removePrefix(PREFIX)))
        }
        true
    }

    /** The to-do [id] (its `t_` id) when another app may see it, else null. */
    fun byId(id: String): LinkTodo? = synchronized(store.lock) {
        if (!id.startsWith(PREFIX)) return null
        db.query("$SELECT AND c.id = ? AND c.state IN ('open', 'done')", listOf(id.removePrefix(PREFIX)), ::row).firstOrNull()?.takeIf(::mayShow)
    }

    private fun shown(open: Boolean): List<LinkTodo> =
        db.query("$SELECT AND c.state IN (${if (open) "'open'" else "'open', 'done'"}) $ORDER LIMIT $MAX_SCAN", emptyList(), ::row).filter(::mayShow)

    /** The words decide too: a sensitive class or a secret keeps a to-do from every other app, whatever its note is. */
    private fun mayShow(t: LinkTodo): Boolean = FactRules.sensitiveClass(t.text) == null && !FactRules.holdsSecret(t.text)

    private fun row(r: Row): LinkTodo {
        val origin = CommitmentOrigin.parse(r.getString(4))
        val itemId = r.getString(6)
        return LinkTodo(
            id = PREFIX + r.getString(0), text = r.getString(1), due = r.getLongOrNull(2), remindAt = r.getLongOrNull(3),
            from = when (origin) {
                CommitmentOrigin.PERSON -> FROM_PERSON
                CommitmentOrigin.RULES -> FROM_ENGRAM
                CommitmentOrigin.ATOM -> FROM_ATOM
                CommitmentOrigin.APP -> r.getStringOrNull(5) ?: r.getStringOrNull(12) ?: FROM_ENGRAM
            },
            noteId = if (r.getLong(11) == 1L) SESSION_PREFIX + itemId else itemId,
            people = listOfNotNull(r.getStringOrNull(7)), done = r.getString(8) == "done", doneAt = r.getLongOrNull(9),
            createdAt = r.getLong(10), updatedAt = r.getLongOrNull(13) ?: r.getLong(10),
        )
    }

    companion object {
        /** The prefix of a to-do's id on the Link (spec section 1): `t_` and the commitment's id. */
        const val PREFIX = "t_"
        /** The prefix of a session's id on the Link: `s_` and its note's id. */
        const val SESSION_PREFIX = "s_"
        const val MAX_LABEL_CHARS = 40
        const val MAX_NAME_CHARS = 60
        const val MAX_PEOPLE = 10
        const val MAX_TASK_CHARS = 300
        const val MAX_OUTCOME_CHARS = 600
        /** One `decided`, `learned` or `todo` line of a session, and how many of each are kept. */
        const val MAX_LINE_CHARS = 200
        const val MAX_LINES = 5
        const val FROM_PERSON = "person"
        const val FROM_ENGRAM = "engram"
        const val FROM_ATOM = "atom"
        /** How sure an app's to-do is said to be: as sure as one of Atom's (D395), below what the person's own words are. */
        const val TODO_CONFIDENCE = 0.7
        /** The most rows one list looks at: a page is cut from the first of them. */
        const val MAX_SCAN = 2000
        private const val PEOPLE_CONFIDENCE = 0.9f
        /** The source key of an app's "AI to-dos" note, and of a session's note. */
        internal const val HOLDER_KEY = "todos:"
        internal const val SESSION_KEY = "session:"
        /** What starts each line of what was decided in a session's words. */
        private const val BULLET = "• "

        private val LOCAL_KINDS = LocalOnly.kinds.joinToString(",") { "'${it.wire}'" }
        private val LOCAL_SOURCES = LocalOnly.sources.joinToString(",") { "'${it.wire}'" }
        private val SELECT =
            "SELECT c.id, c.what, c.due_at, c.remind_at, c.origin, c.label, c.item_id, e.name, c.state, c.done_at, c.created_at, " +
                "CASE WHEN i.type = '${NoteType.AI_SESSION.wire}' AND i.source = '${CaptureSource.LINK.wire}' AND i.source_key LIKE '$SESSION_KEY%' THEN 1 ELSE 0 END, " +
                "c.author, c.updated_at " +
                "FROM commitments c JOIN items i ON i.id = c.item_id LEFT JOIN entities e ON e.id = c.entity_id " +
                "WHERE c.direction = 'mine' AND c.user_state != '${UserState.REJECTED.wire}' AND i.state != 'archived' AND i.sensitivity != '${Sensitivity.SENSITIVE.wire}' " +
                "AND i.kind NOT IN ($LOCAL_KINDS) AND i.source NOT IN ($LOCAL_SOURCES)"
        private const val ORDER =
            "ORDER BY CASE WHEN c.state = 'open' THEN 0 ELSE 1 END, " +
                "CASE WHEN c.state = 'open' AND COALESCE(c.due_at, c.remind_at) IS NOT NULL THEN 0 ELSE 1 END, " +
                "CASE WHEN c.state = 'open' THEN COALESCE(c.due_at, c.remind_at) END, " +
                "CASE WHEN c.state = 'open' THEN -c.created_at ELSE -COALESCE(c.done_at, c.updated_at, c.created_at) END, c.id"
    }
}
