package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import java.security.MessageDigest

/**
 * A capture's digest as Atom's on-device model made it (D350): a title and a summary, with what made them. Only Atom's output is kept
 * here; the rules' title and summary stay in the item (`auto_title`, `auto_summary`), and the person's own in `title` and `summary`.
 */
data class StoredDigest(
    val itemId: String,
    val title: String,
    val summary: String,
    /** Which engine wrote it, and where: [Digests.ENGINE_ATOM] (on this phone) or [Digests.ENGINE_ATOM_CLOUD] (D418). */
    val engine: String,
    /** The model Atom named; a new model alone never makes a digest again. */
    val model: String,
    /** [Digests.inputHash] of what it was made from. */
    val inputHash: String,
    /** The version of the request template that made it. */
    val templateV: Int,
    val createdAt: Long,
)

/**
 * The digests of captures (schema 10, D350). One row per item at most, replaced when it is made again, forgotten with its item, never
 * exported (it is made again from the text after a restore). Nothing in this build writes one but tests: Atom's digests come with the
 * queue that asks it. All under the store's lock.
 */
class Digests(private val store: MemoryStore) {
    private val db get() = store.db

    /** The stored digest of [itemId], or null. */
    fun get(itemId: String): StoredDigest? = synchronized(store.lock) {
        db.queryOne("SELECT item_id, title, summary, engine, model, input_hash, template_v, created_at FROM digests WHERE item_id = ?", listOf(itemId)) {
            StoredDigest(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6), it.getLong(7))
        }
    }

    /**
     * Keeps [d] as the digest of its item, in place of any earlier one. False (nothing written) when the item is gone, the engine is not
     * one this build knows, the hash is not a SHA-256 in hex, or the digest says nothing. Title and summary are cut to the lengths an
     * item's own title and summary may have.
     */
    fun put(d: StoredDigest): Boolean = synchronized(store.lock) {
        if (d.engine !in ENGINES || !HASH.matches(d.inputHash) || (d.title.isBlank() && d.summary.isBlank())) return false
        db.transaction {
            if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(d.itemId)) == 0L) return@transaction false
            db.execute(
                "INSERT OR REPLACE INTO digests(item_id, title, summary, engine, model, input_hash, template_v, created_at) VALUES(?,?,?,?,?,?,?,?)",
                listOf(d.itemId, d.title.trim().take(MemoryStore.MAX_TITLE_CHARS), d.summary.trim().take(MAX_SUMMARY_CHARS), d.engine,
                    d.model.take(MemoryStore.MAX_MODEL_CHARS), d.inputHash, d.templateV, d.createdAt),
            )
            true
        }
    }

    /** True when [itemId] has a digest made from [inputHash] with template [templateV]: nothing to make again. */
    fun isCurrent(itemId: String, inputHash: String, templateV: Int): Boolean = synchronized(store.lock) {
        db.count("SELECT COUNT(*) FROM digests WHERE item_id = ? AND input_hash = ? AND template_v = ?", listOf(itemId, inputHash, templateV)) > 0
    }

    /** Drops the digest of [itemId] ("Summarise again" makes a new one). True when there was one. */
    fun delete(itemId: String): Boolean = synchronized(store.lock) {
        db.transaction { db.execute("DELETE FROM digests WHERE item_id = ?", listOf(itemId)) > 0 }
    }

    companion object {
        const val ENGINE_ATOM = "atom"
        /** Atom, with a model that it said ran in the cloud: only for a request the person allowed it for (D418). */
        const val ENGINE_ATOM_CLOUD = "atom_cloud"
        private val ENGINES = setOf(ENGINE_ATOM, ENGINE_ATOM_CLOUD)
        /** The longest summary kept: a few short lines, never a second copy of the text. */
        const val MAX_SUMMARY_CHARS = 2000
        private val HASH = Regex("[0-9a-f]{64}")

        /**
         * SHA-256 in hex of the parts a digest is made from (title, text, text read from pictures, transcript), each with its length in
         * front, so moving words from one part to the next changes the hash.
         */
        fun inputHash(parts: List<String>): String {
            val md = MessageDigest.getInstance("SHA-256")
            for (p in parts) {
                val b = p.toByteArray(Charsets.UTF_8)
                md.update(byteArrayOf((b.size ushr 24).toByte(), (b.size ushr 16).toByte(), (b.size ushr 8).toByte(), b.size.toByte()))
                md.update(b)
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
