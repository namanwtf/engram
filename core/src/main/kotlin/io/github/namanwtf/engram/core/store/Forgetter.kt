package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.model.CaptureSource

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

    /** Forgets a person (or organisation, or place): the entity, its links and commitments. With [withItems], the items that mention it too. */
    fun forgetEntity(entityId: String, withItems: Boolean = false): ForgetReport = synchronized(store.lock) {
        val items = if (withItems) store.graph.itemsOf(entityId, 100_000) else emptyList()
        var report = if (items.isNotEmpty()) forgetItems(items, "entity") else ForgetReport(0, 0)
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            db.execute("DELETE FROM links WHERE dst_type = 'entity' AND dst_id = ?", listOf(entityId))
            db.execute("DELETE FROM commitments WHERE entity_id = ?", listOf(entityId))
            db.execute("DELETE FROM entity_aliases WHERE entity_id = ?", listOf(entityId))
            db.execute("DELETE FROM entities WHERE id = ?", listOf(entityId))
            db.execute("DELETE FROM forget_lock")
            store.audit.log("user", "forget", "entity", "entity", 1)
        }
        compact()
        report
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
                db.execute("DELETE FROM pending_confirmations WHERE payload LIKE ?", listOf("%$id%"))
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

    /** Merges full-text segments and rewrites the file so deleted text leaves no page behind. */
    private fun compact() {
        runCatching { db.execute("INSERT INTO items_fts(items_fts) VALUES('optimize')") }
        runCatching { db.execute("VACUUM") }
    }
}
