package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.search.Text

data class ForgetReport(val items: Int, val files: Int)

/**
 * Forget cascades through the event log, items, attachments (rows, keys and files), extractions, graph links, commitments, cards,
 * embeddings, full-text rows, queued jobs and pending confirmations, then the in-memory vector index. After the transaction the files
 * are deleted, the full-text segments are merged and the database is vacuumed so no page keeps the old text (secure_delete is on for
 * the SQLCipher handle). The audit log records that a forget happened and how much, never what.
 */
class Forgetter(private val store: MemoryStore, @Suppress("unused") private val keys: VaultKeys, private val blobs: BlobStore) {
    private val db get() = store.db

    fun forgetItem(id: String): ForgetReport = forgetItems(listOf(id))

    fun forgetSource(source: CaptureSource): ForgetReport = synchronized(store.lock) {
        forgetItems(db.query("SELECT id FROM items WHERE source = ?", listOf(source.wire)) { it.getString(0) }, "source:${source.wire}")
    }

    /**
     * Forgets a person (or organisation, or place). Always: the entity, its aliases, links and commitments, the cards about them, the
     * extracted facts that name them and their name in the full-text index. With [withItems] the items that mention them go too.
     * Without, the items stay, and the name stays in their text (Engram will recognise it again if it re-reads them; forget the items
     * to remove the name completely).
     */
    fun forgetEntity(entityId: String, withItems: Boolean = false): ForgetReport = synchronized(store.lock) {
        val row = db.query("SELECT name, norm FROM entities WHERE id = ?", listOf(entityId)) { it.getString(0) to it.getString(1) }.firstOrNull()
            ?: return ForgetReport(0, 0)
        val names = (listOf(row.second, Text.normName(row.first)) + store.graph.aliases(entityId)).filter { it.isNotEmpty() }.toSet()
        // every item that mentions it, whatever its state and whatever the user said about the link
        val items = (db.query("SELECT DISTINCT src_id FROM links WHERE dst_type = 'entity' AND dst_id = ? AND src_type = 'item'", listOf(entityId)) { it.getString(0) } +
            db.query("SELECT DISTINCT item_id FROM commitments WHERE entity_id = ?", listOf(entityId)) { it.getString(0) }).distinct()
        if (withItems) {
            val r = forgetItems(items, "entity")
            if (db.count("SELECT COUNT(*) FROM entities WHERE id = ?", listOf(entityId)) > 0) dropEntity(entityId)
            return r
        }
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            for (itemId in items) {
                for ((id, value) in db.query("SELECT id, value FROM extractions WHERE item_id = ? AND kind IN ('person','org','place')", listOf(itemId)) { it.getString(0) to it.getString(1) })
                    if (Text.normName(value) in names) db.execute("DELETE FROM extractions WHERE id = ?", listOf(id))
                val sender = db.query("SELECT sender FROM items WHERE id = ?", listOf(itemId)) { it.getStringOrNull(0) }.firstOrNull()
                if (sender != null && Text.normName(sender) in names) {
                    db.execute("UPDATE items SET sender = NULL WHERE id = ?", listOf(itemId))
                    db.execute("DELETE FROM cards WHERE kind = 'reply_owed' AND item_id = ?", listOf(itemId))
                }
            }
            for (cid in db.query("SELECT id FROM commitments WHERE entity_id = ?", listOf(entityId)) { it.getString(0) }) db.execute("DELETE FROM cards WHERE dedupe_key = ?", listOf("follow_up:$cid"))
            dropEntity(entityId)
            for (itemId in items) store.refreshFts(itemId)
            db.execute("DELETE FROM forget_lock")
            store.audit.log("user", "forget", "entity", "entity", 1)
        }
        compact()
        ForgetReport(0, 0)
    }

    private fun dropEntity(entityId: String) {
        db.execute("DELETE FROM links WHERE dst_type = 'entity' AND dst_id = ?", listOf(entityId))
        db.execute("DELETE FROM commitments WHERE entity_id = ?", listOf(entityId))
        db.execute("DELETE FROM entity_aliases WHERE entity_id = ?", listOf(entityId))
        db.execute("DELETE FROM entities WHERE id = ?", listOf(entityId))
    }

    fun forgetAll(): ForgetReport = synchronized(store.lock) {
        val ids = db.query("SELECT id FROM items") { it.getString(0) }
        val r = forgetItems(ids, "all")
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            for (t in listOf("links", "commitments", "entity_aliases", "entities", "extractions", "cards", "jobs", "pending_confirmations", "events")) db.execute("DELETE FROM $t")
            db.execute("DELETE FROM forget_lock")
        }
        blobs.names().forEach { runCatching { blobs.delete(it) } }
        store.vectors.clear()
        compact()
        r
    }

    fun forgetItems(ids: List<String>, why: String = "item"): ForgetReport = synchronized(store.lock) {
        if (ids.isEmpty()) return ForgetReport(0, 0)
        val files = ArrayList<String>()
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            for (id in ids) {
                db.query("SELECT blob_name FROM attachments WHERE item_id = ?", listOf(id)) { it.getString(0) }.let { files.addAll(it) }
                db.execute("DELETE FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id))
                db.execute("DELETE FROM events WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM attachments WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM extractions WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM links WHERE item_id = ? OR (src_type = 'item' AND src_id = ?)", listOf(id, id))
                db.execute("DELETE FROM commitments WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM embeddings WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM jobs WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM cards WHERE item_id = ?", listOf(id))
                // a request names the item either alone ("forget") or as the last part of "card|action|item"
                db.execute("DELETE FROM pending_confirmations WHERE payload = ? OR payload LIKE ? ESCAPE '!'", listOf(id, "%|" + id.replace("!", "!!").replace("%", "!%").replace("_", "!_")))
                db.execute("DELETE FROM items WHERE id = ?", listOf(id))
            }
            store.graph.collectOrphans()
            db.execute("DELETE FROM forget_lock")
            store.audit.log("user", "forget", why, why, ids.size)
        }
        ids.forEach { store.vectors.remove(it) }
        files.forEach { runCatching { blobs.delete(it) } }
        compact()
        ForgetReport(ids.size, files.size)
    }

    /**
     * Merges full-text segments and rewrites the file so deleted text leaves no page behind. VACUUM needs free space (about the size of
     * the database); when it cannot run, a flag is kept and [compactIfNeeded] tries again at the next unlock.
     */
    private fun compact(): Boolean {
        val ok = try {
            db.execute("INSERT INTO items_fts(items_fts) VALUES('optimize')")
            db.execute("VACUUM")
            true
        } catch (_: Exception) { false }
        if (ok) db.execute("DELETE FROM meta WHERE key = 'needs_compact'")
        else db.execute("INSERT INTO meta(key, value) VALUES('needs_compact', '1') ON CONFLICT(key) DO UPDATE SET value = '1'")
        return ok
    }

    /** True while an earlier forget could not finish compacting (the user is told on the Privacy screen). */
    fun compactionPending(): Boolean = db.count("SELECT COUNT(*) FROM meta WHERE key = 'needs_compact'") > 0

    fun compactIfNeeded(): Boolean = synchronized(store.lock) { if (compactionPending()) compact() else true }
}
