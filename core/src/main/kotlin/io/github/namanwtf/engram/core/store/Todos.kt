package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.brief.PromiseFixes
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.UserState

/**
 * The to-dos of one capture, as its page edits them (D281, D282). A to-do is a commitment of the person's own ("mine"): one the rules
 * found in the text, or one the person wrote by hand. A hand-written one has no fact behind it (`extraction_id` NULL) and is
 * [UserState.KEPT], so analysing the text again never removes it; it is forgotten with its capture like every other commitment.
 * Both a hand-written one and one the person edited are [CommitmentOrigin.PERSON] (D351): their words are the person's.
 * Ticking one off is [CardEngine.promiseDone], with its Undo, as on Home. One transaction each: all or nothing.
 */
object Todos {
    /** The longest to-do kept, in characters: one line of a list, not a second note. */
    const val MAX_CHARS = 300

    /** Writes a new to-do on [itemId]. Null when the item is gone or [what] is blank. */
    fun add(store: MemoryStore, itemId: String, what: String): String? = synchronized(store.lock) {
        val text = clean(what) ?: return null
        store.db.transaction {
            if (store.db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(itemId)) == 0L) return@transaction null
            val now = store.now()
            val id = Ids.new(now)
            store.db.execute(
                "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at, user_state, origin) " +
                    "VALUES(?, ?, NULL, 'mine', NULL, ?, NULL, 1.0, ?, ?, ?)",
                listOf(id, itemId, text, now, UserState.KEPT.wire, CommitmentOrigin.PERSON.wire),
            )
            id
        }
    }

    /**
     * New words for a to-do. One the rules (or Atom) found becomes the person's ([UserState.CORRECTED], [CommitmentOrigin.PERSON]): the
     * rules then neither write over it nor add the old words back beside it (they know it by the fact it came from). False when it is
     * gone or [what] is blank.
     */
    fun edit(store: MemoryStore, id: String, what: String): Boolean = synchronized(store.lock) {
        val text = clean(what) ?: return false
        store.db.transaction {
            store.db.execute(
                "UPDATE commitments SET what = ?, user_state = CASE WHEN user_state = 'auto' THEN 'corrected' ELSE user_state END, origin = ? WHERE id = ?",
                listOf(text, CommitmentOrigin.PERSON.wire, id),
            ) > 0
        }
    }

    /**
     * Deletes a to-do. A hand-written one ([UserState.KEPT]) is deleted outright, with the follow-up card made from it. One the rules found is "not a
     * to-do" ([PromiseFixes.notAPromise]): dropped and its fact rejected, so it does not come back when the text is read again.
     */
    fun delete(store: MemoryStore, id: String): Boolean {
        val handWritten = synchronized(store.lock) {
            store.db.queryOne("SELECT user_state FROM commitments WHERE id = ?", listOf(id)) { it.getString(0) == UserState.KEPT.wire }
        } ?: return false
        if (!handWritten) return PromiseFixes.notAPromise(store, id)
        return synchronized(store.lock) {
            store.db.transaction {
                store.db.execute("DELETE FROM cards WHERE dedupe_key = ?", listOf("follow_up:$id"))
                store.db.execute("DELETE FROM commitments WHERE id = ? AND user_state = ?", listOf(id, UserState.KEPT.wire)) > 0
            }
        }
    }

    /** Opens a ticked-off to-do again (its circle tapped once more). */
    fun reopen(store: MemoryStore, id: String): Boolean = synchronized(store.lock) {
        store.db.transaction { store.db.execute("UPDATE commitments SET state = 'open' WHERE id = ? AND state = 'done'", listOf(id)) > 0 }
    }

    /** One line, trimmed, at most [MAX_CHARS]; null when nothing is left. */
    internal fun clean(what: String): String? =
        what.replace(Regex("\\s+"), " ").trim().take(MAX_CHARS).trim().takeIf { it.isNotEmpty() }
}
