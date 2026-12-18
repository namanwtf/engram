package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * The corrections a brief offers on a promise line (D164), the same changes the item screen makes: "Done" closes it; "Not a loop"
 * says it was never a promise, so it is dropped and the fact it came from is rejected, with its links, and the item's title and
 * search text are made again (the title may have come from that fact). One transaction each: all or nothing.
 */
object PromiseFixes {
    fun done(store: MemoryStore, commitmentId: String): Boolean = synchronized(store.lock) {
        store.db.transaction { store.db.execute("UPDATE commitments SET state = 'done' WHERE id = ? AND state = 'open'", listOf(commitmentId)) > 0 }
    }

    fun notAPromise(store: MemoryStore, commitmentId: String): Boolean = synchronized(store.lock) {
        val row = store.db.queryOne("SELECT item_id, extraction_id FROM commitments WHERE id = ?", listOf(commitmentId)) {
            it.getString(0) to it.getStringOrNull(1)
        } ?: return false
        val (itemId, extractionId) = row
        // a to-do the rules made from a date or a booking (D314): the fact is still true (the bill is still due on that day), only the
        // to-do is not wanted. It stays, dropped and the person's (rejected), so the rules do not make it again from that fact
        val fromPromise = extractionId == null ||
            store.db.queryOne("SELECT kind FROM extractions WHERE id = ?", listOf(extractionId)) { it.getString(0) }.let { it == null || it == "promise" }
        if (!fromPromise) return store.db.transaction {
            store.db.execute("UPDATE commitments SET state = 'dropped', user_state = ? WHERE id = ?", listOf(UserState.REJECTED.wire, commitmentId)) > 0
        }
        store.db.transaction {
            store.graph.setCommitmentState(commitmentId, "dropped")
            if (extractionId != null) {
                store.graph.setExtractionState(extractionId, UserState.REJECTED)
                store.db.execute("UPDATE links SET user_state = ? WHERE extraction_id = ?", listOf(UserState.REJECTED.wire, extractionId))
            }
            store.refreshGist(itemId)
        }
        true
    }
}
