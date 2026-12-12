package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventRecord
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.Embedder
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.search.VectorCodec
import io.github.namanwtf.engram.core.search.VectorIndex
import java.time.ZoneId

/** One attachment's decrypted content, produced a chunk at a time. Holds the file key until it is used or closed. */
class AttachmentSource internal constructor(val mime: String, val size: Long, private val blob: java.io.InputStream, private var dek: ByteArray?) : java.io.Closeable {
    /** Decrypts the file into [out] chunk by chunk, then closes this source (also when [out] or the file fails). */
    fun copyTo(out: java.io.OutputStream) {
        val key = dek ?: throw IllegalStateException("already used")
        try { StreamAead.decrypt(key, blob, out) } finally { close() }
    }

    override fun close() {
        try { blob.close() } finally { dek?.fill(0); dek = null }
    }
}

sealed interface CaptureResult {
    data class Stored(val itemId: String, val eventId: String) : CaptureResult
    /** The source is switched off; nothing was stored. */
    data class Refused(val reason: String) : CaptureResult
}

/**
 * The one encrypted memory. All methods are serialised on one lock (the database handle is not thread-safe).
 * Everything derived (extractions, graph, embeddings, cards) can be rebuilt from items; the user's corrections are kept.
 */
class MemoryStore(
    val db: SqlDb,
    private val keys: VaultKeys,
    private val blobs: BlobStore,
    val embedder: Embedder = HashingEmbedder(),
    val extractor: Extractor = RuleExtractor,
    val now: () -> Long = System::currentTimeMillis,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val lock = Any()
    val vectors = VectorIndex()
    val audit = Audit(db, now)
    val consents = CaptureConsents(db, now)
    val metrics = Metrics(db, now)
    val graph = Graph(db, now)
    val search = SearchEngine(this)
    val cards = CardEngine(this)
    val forgetter = Forgetter(this, keys, blobs)

    /** Loads vectors into memory after unlock. Vectors from another model are recomputed lazily by [reindexVectors]. */
    fun open() = synchronized(lock) {
        db.query("SELECT item_id, vec FROM embeddings WHERE model_id = ?", listOf(embedder.modelId)) { it.getString(0) to it.getBlob(1) }
            .forEach { (id, b) -> vectors.put(id, VectorCodec.decode(b)) }
    }

    /** Called on lock: drop the in-memory index. The database handle is closed by the caller. */
    fun close() = synchronized(lock) { vectors.clear() }

    // ---- capture --------------------------------------------------------------------------------------------------------

    fun capture(raw: NewCapture): CaptureResult = synchronized(lock) {
        // one huge item must not make every list and search fail (a cursor window is about 2 MB)
        val c = raw.copy(text = raw.text.take(MAX_TEXT_CHARS), title = raw.title.take(MAX_TITLE_CHARS))
        val consentKey = if (c.source == CaptureSource.NOTIFICATION && c.app != null) "notification:${c.app}" else c.source.wire
        if (c.source != CaptureSource.IMPORT && c.source != CaptureSource.LINK && !consents.isEnabled(consentKey)) {
            audit.log(c.actor, "capture_refused", c.source.wire, "source is off")
            return CaptureResult.Refused("${c.source.label} is off")
        }
        val itemId = Ids.new(c.createdAt)
        val eventId = Ids.new(now())
        val sens = c.sensitivity ?: SensitivityRules.classify(c.text + " " + c.title, if (c.kind == ItemKind.WEB) Sensitivity.GENERAL else Sensitivity.PERSONAL)
        val written = ArrayList<String>()
        try {
            db.transaction {
                db.execute(
                    "INSERT INTO events(id, ts, source, kind, sensitivity, consent, app, item_id) VALUES(?,?,?,?,?,?,?,?)",
                    listOf(eventId, now(), c.source.wire, "capture", sens.wire, consents.consentRef(consentKey), c.app, itemId),
                )
                db.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, event_id) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    listOf(itemId, c.kind.wire, c.source.wire, c.createdAt, now(), c.title, c.text, c.dueAt, sens.wire, c.direction.name.lowercase(), c.sender, c.app, c.thread, eventId),
                )
                for (a in c.attachments) {
                    val attId = Ids.new(now())
                    val dek = Aead.randomBytes(32)
                    val blobName = Ids.new(now())
                    blobs.write(blobName, StreamAead.encrypt(dek, a.bytes).inputStream())
                    written.add(blobName)
                    db.execute(
                        "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
                        listOf(attId, itemId, a.kind, a.mime, a.bytes.size.toLong(), blobName, Aead.seal(keys.files, dek, attId.toByteArray()), now()),
                    )
                    // an image or a voice note without text waits for OCR / transcription
                    if ((a.kind == "image" && c.text.isBlank()) || (a.kind == "audio" && c.text.isBlank())) {
                        db.execute(
                            "INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)",
                            listOf(Ids.new(now()), itemId, if (a.kind == "audio") "transcribe" else "ocr", now()),
                        )
                    }
                }
                db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, '' FROM items WHERE id = ?", listOf(itemId))
                for (p in c.people) graph.mention(itemId, "person", p, 0.9f, null, "user")
                if (!c.sender.isNullOrBlank()) graph.mention(itemId, "person", c.sender, 0.95f, null, "sender")
                analyze(itemId)
                audit.log(c.actor, "write", sens.wire, c.source.wire, 1)
                metrics.bump(Metrics.QUIET)
            }
        } catch (e: Throwable) {
            written.forEach { runCatching { blobs.delete(it) } }
            throw e
        }
        runCatching { cards.refreshForItem(itemId) } // derived work after the commit never turns a stored capture into an error
        CaptureResult.Stored(itemId, eventId)
    }

    /**
     * Runs rules and the embedder on an item's current text and rebuilds what is derived from it. The user's corrections are kept:
     * a rejected extraction is not added again, a confirmed or corrected one is not touched.
     */
    fun analyze(itemId: String) = synchronized(lock) {
        db.transaction {
            val item = getItemInternal(itemId) ?: return@transaction
            val ctx = ExtractionContext(item.createdAt, zone, item.direction, item.sender)
            val found = extractor.extract(item.title + (if (item.title.isNotEmpty() && item.text.isNotEmpty()) "\n" else "") + item.text, ctx)
            graph.replaceExtractions(item, found, extractor)
            // the full-text row also carries what was extracted, so "asha" finds "Hi A." from a person named Asha
            val extra = (graph.peopleOf(itemId) + found.filter { it.kind.name in setOf("PLACE", "ORG", "BOOKING") }.map { it.value }).distinct().joinToString(" ")
            db.execute("DELETE FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(itemId))
            db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, ? FROM items WHERE id = ?", listOf(extra, itemId))
            val vec = embedder.embed(item.title + " " + item.text + " " + extra)
            db.execute(
                "INSERT INTO embeddings(item_id, model_id, dim, vec) VALUES(?,?,?,?) ON CONFLICT(item_id) DO UPDATE SET model_id = excluded.model_id, dim = excluded.dim, vec = excluded.vec",
                listOf(itemId, embedder.modelId, vec.size, VectorCodec.encode(vec)),
            )
            vectors.put(itemId, vec)
        }
    }

    /** Rebuilds an item's full-text row (the "extra" column holds the people, places and organisations found in it). */
    internal fun refreshFts(itemId: String) {
        val extra = (graph.peopleOf(itemId) + db.query("SELECT value FROM extractions WHERE item_id = ? AND kind IN ('place','org','booking') AND user_state != 'rejected'", listOf(itemId)) { it.getString(0) })
            .distinct().joinToString(" ")
        db.execute("DELETE FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(itemId))
        db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, ? FROM items WHERE id = ?", listOf(extra, itemId))
        val item = getItemInternal(itemId) ?: return
        val vec = embedder.embed(item.title + " " + item.text + " " + extra)
        db.execute("UPDATE embeddings SET dim = ?, vec = ? WHERE item_id = ?", listOf(vec.size, VectorCodec.encode(vec), itemId))
        vectors.put(itemId, vec)
    }

    /** Sets the text that OCR or speech recognition produced for an item and re-analyses it. */
    fun setRecognizedText(itemId: String, text: String, jobKind: String) = synchronized(lock) {
        db.transaction {
            val old = getItemInternal(itemId) ?: return@transaction
            val merged = (if (old.text.isBlank()) text else old.text + "\n" + text).take(MAX_TEXT_CHARS)
            db.execute("UPDATE items SET text = ?, updated_at = ? WHERE id = ?", listOf(merged, now(), itemId))
            db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = ?", listOf(itemId, jobKind))
            reclassify(itemId) // an OTP in a screenshot is only known once the text is
            analyze(itemId)
        }
        cards.refreshForItem(itemId)
    }

    fun failJob(itemId: String, jobKind: String, error: String) = synchronized(lock) {
        db.execute("UPDATE jobs SET state = 'failed', attempts = attempts + 1, last_error = ? WHERE item_id = ? AND kind = ?", listOf(error.take(200), itemId, jobKind))
    }

    /** (itemId, kind) pairs waiting for OCR or transcription. */
    fun pendingJobs(kind: String? = null): List<Pair<String, String>> = synchronized(lock) {
        db.query(
            "SELECT item_id, kind FROM jobs WHERE state = 'pending'" + (if (kind != null) " AND kind = ?" else "") + " ORDER BY created_at",
            if (kind != null) listOf(kind) else emptyList(),
        ) { it.getString(0) to it.getString(1) }
    }

    fun requeueFailedJobs() = synchronized(lock) { db.execute("UPDATE jobs SET state = 'pending' WHERE state = 'failed'") }

    // ---- reading --------------------------------------------------------------------------------------------------------

    fun getItem(id: String): Item? = synchronized(lock) { getItemInternal(id) }

    internal fun getItemInternal(id: String): Item? =
        db.queryOne("SELECT $ITEM_COLS FROM items WHERE id = ?", listOf(id)) { toItem(it) }?.let { withExtras(it) }

    fun items(limit: Int = 50, beforeCreatedAt: Long? = null, source: CaptureSource? = null, maxSensitivity: Sensitivity = Sensitivity.SENSITIVE): List<Item> = synchronized(lock) {
        val where = ArrayList<String>(); val args = ArrayList<Any?>()
        where += "state != 'archived'"
        if (beforeCreatedAt != null) { where += "created_at < ?"; args += beforeCreatedAt }
        if (source != null) { where += "source = ?"; args += source.wire }
        where += "sensitivity IN (${allowed(maxSensitivity)})"
        args += limit
        db.query("SELECT $ITEM_COLS FROM items WHERE ${where.joinToString(" AND ")} ORDER BY created_at DESC, rid DESC LIMIT ?", args) { toItem(it) }.map { withExtras(it) }
    }

    fun itemsByIds(ids: List<String>): List<Item> = synchronized(lock) { itemsByIdsLight(ids).map { withExtras(it) } }

    /** Like [itemsByIds] in the order of [ids], without people and attachments (for ranking many candidates before a page is chosen). */
    internal fun itemsByIdsLight(ids: List<String>): List<Item> = synchronized(lock) {
        if (ids.isEmpty()) return emptyList()
        val byId = HashMap<String, Item>()
        for (chunk in ids.chunked(400)) { // far below the limit on the number of SQL variables
            db.query("SELECT $ITEM_COLS FROM items WHERE id IN (${chunk.joinToString(",") { "?" }})", chunk) { toItem(it) }.forEach { byId[it.id] = it }
        }
        ids.mapNotNull { byId[it] }
    }

    /** A page of items, newest first, not archived, filtered and cut in SQL: [offset] and [limit] are applied by the database. */
    fun itemsPage(limit: Int, offset: Int, kinds: Set<ItemKind>?, since: Long?, allowed: Set<Sensitivity>): List<Item> = synchronized(lock) {
        if (limit <= 0 || offset < 0 || allowed.isEmpty() || (kinds != null && kinds.isEmpty())) return emptyList()
        val where = ArrayList<String>(); val args = ArrayList<Any?>()
        where += "state != 'archived'"
        where += "sensitivity IN (${allowed.joinToString(",") { "'${it.wire}'" }})"
        if (kinds != null) { where += "kind IN (${kinds.joinToString(",") { "?" }})"; kinds.forEach { args += it.wire } }
        if (since != null) { where += "created_at >= ?"; args += since }
        args += limit; args += offset
        db.query("SELECT $ITEM_COLS FROM items WHERE ${where.joinToString(" AND ")} ORDER BY created_at DESC, rid DESC LIMIT ? OFFSET ?", args) { toItem(it) }.map { withExtras(it) }
    }

    fun itemCount(): Long = synchronized(lock) { db.count("SELECT COUNT(*) FROM items") }

    fun events(limit: Int = 100): List<EventRecord> = synchronized(lock) {
        db.query("SELECT seq, id, ts, source, kind, sensitivity, consent, app, item_id FROM events ORDER BY seq DESC LIMIT ?", listOf(limit)) {
            EventRecord(it.getLong(0), it.getString(1), it.getLong(2), it.getString(3), it.getString(4), Sensitivity.parse(it.getString(5)), it.getString(6), it.getStringOrNull(7), it.getStringOrNull(8))
        }
    }

    /** Opens an attachment's decrypted bytes. The caller must close the stream. */
    fun readAttachment(attachmentId: String): ByteArray? = synchronized(lock) {
        val row = db.queryOne("SELECT blob_name, wrapped_key FROM attachments WHERE id = ?", listOf(attachmentId)) { it.getString(0) to it.getBlob(1) } ?: return null
        val dek = Aead.open(keys.files, row.second, attachmentId.toByteArray())
        try {
            blobs.read(row.first).use { StreamAead.decrypt(dek, it.readBytes()) }
        } finally { dek.fill(0) }
    }

    /**
     * An attachment ready to be decrypted a chunk at a time, for callers that must not hold a whole file in memory (see [readAttachment]).
     * The file key is unwrapped here, under the lock; reading the file happens afterwards and holds no lock. The caller must call
     * [AttachmentSource.copyTo] or [AttachmentSource.close].
     */
    fun openAttachment(attachmentId: String): AttachmentSource? = synchronized(lock) {
        val row = db.queryOne("SELECT blob_name, wrapped_key, mime, size FROM attachments WHERE id = ?", listOf(attachmentId)) { arrayOf(it.getString(0), it.getBlob(1), it.getString(2), it.getLong(3)) } ?: return null
        val dek = Aead.open(keys.files, row[1] as ByteArray, attachmentId.toByteArray())
        val input = try { blobs.read(row[0] as String) } catch (e: java.io.IOException) { dek.fill(0); return null }
        AttachmentSource(row[2] as String, row[3] as Long, input, dek)
    }

    fun updateItem(id: String, title: String? = null, text: String? = null, sensitivity: Sensitivity? = null, dueAt: Long? = null, clearDue: Boolean = false) = synchronized(lock) {
        db.transaction {
            if (title != null) db.execute("UPDATE items SET title = ?, updated_at = ? WHERE id = ?", listOf(title, now(), id))
            if (text != null) db.execute("UPDATE items SET text = ?, updated_at = ? WHERE id = ?", listOf(text.take(MAX_TEXT_CHARS), now(), id))
            if (sensitivity != null) db.execute("UPDATE items SET sensitivity = ?, updated_at = ? WHERE id = ?", listOf(sensitivity.wire, now(), id))
            if (dueAt != null) db.execute("UPDATE items SET due_at = ?, updated_at = ? WHERE id = ?", listOf(dueAt, now(), id))
            if (clearDue) db.execute("UPDATE items SET due_at = NULL, updated_at = ? WHERE id = ?", listOf(now(), id))
            if (sensitivity == null && (title != null || text != null)) reclassify(id)
            if (title != null || text != null) analyze(id)
        }
        cards.refreshForItem(id)
    }

    /** Raises (never lowers) an item's sensitivity when its text now looks private. The user can still set it by hand. */
    private fun reclassify(id: String) {
        val i = getItemInternal(id) ?: return
        val s = Sensitivity.max(i.sensitivity, SensitivityRules.classify(i.title + "\n" + i.text, i.sensitivity))
        if (s != i.sensitivity) db.execute("UPDATE items SET sensitivity = ? WHERE id = ?", listOf(s.wire, id))
    }

    // ---- helpers --------------------------------------------------------------------------------------------------------

    internal fun allowed(max: Sensitivity): String = Sensitivity.entries.filter { it.ordinal <= max.ordinal }.joinToString(",") { "'${it.wire}'" }

    internal fun toItem(r: Row) = Item(
        id = r.getString(0), kind = ItemKind.parse(r.getString(1)), source = CaptureSource.parse(r.getString(2)),
        createdAt = r.getLong(3), updatedAt = r.getLong(4), title = r.getString(5), text = r.getString(6), dueAt = r.getLongOrNull(7),
        sensitivity = Sensitivity.parse(r.getString(8)), direction = Direction.entries.firstOrNull { it.name.equals(r.getString(9), true) } ?: Direction.SELF,
        sender = r.getStringOrNull(10), app = r.getStringOrNull(11), thread = r.getStringOrNull(12), state = r.getString(13),
    )

    internal fun withExtras(i: Item): Item = i.copy(
        people = graph.peopleOf(i.id),
        attachments = db.query("SELECT id, item_id, kind, mime, size, created_at FROM attachments WHERE item_id = ? ORDER BY created_at", listOf(i.id)) {
            Attachment(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), it.getLong(5))
        },
    )

    companion object {
        const val MAX_TEXT_CHARS = 256_000
        const val MAX_TITLE_CHARS = 500
        const val ITEM_COLS = "id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, state"
    }
}
