package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.OutputStream

data class ExportSummary(val items: Long, val files: Long, val fileBytes: Long, val exportId: String)

/**
 * Writes the whole memory to [out] as an export file (docs/export-format.md): header, then one STREAM-AEAD body under a key derived
 * from the recovery key. Everything is streamed: rows are read a page at a time and files 64 KiB at a time, so memory use does not grow
 * with the size of the memory. The store's lock is held for the whole export so the file is one consistent snapshot; [cancelled] is
 * asked between records and stops it (a lock of Engram must answer true, so the close of the database is never kept waiting long).
 * Nothing in clear text is written anywhere but into the encrypting stream.
 */
class Exporter(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * [recoveryKey] is `Recovery.recoveryKey(entropy)` of the vault's phrase (the caller checked the phrase against the vault). It is
     * not kept. [progress] gets (done, total) in steps of one row or one 64 KiB piece of a file.
     */
    fun export(
        recoveryKey: ByteArray,
        out: OutputStream,
        progress: (Long, Long) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): ExportSummary = synchronized(store.lock) {
        val (header, key) = ExportFormat.newHeader(recoveryKey, store.now())
        try {
            var total = 0L
            for (t in Table.entries) total += db.count("SELECT COUNT(*) FROM ${t.sqlName}" + where(t))
            val fileBytes = db.count("SELECT COALESCE(SUM(size), 0) FROM attachments")
            val fileCount = db.count("SELECT COUNT(*) FROM attachments")
            total += fileCount + (fileBytes + StreamAead.CHUNK - 1) / StreamAead.CHUNK
            var done = 0L
            fun step(n: Long = 1) { done += n; progress(done, total); if (cancelled()) throw ExportException(ExportException.Reason.CANCELLED, "cancelled") }

            out.write(header.bytes)
            val body = StreamAead.Writer(key, out, header.bytes)
            val w = RecordWriter(body)
            for (t in Table.entries) {
                if (t == Table.CARD_STATES) { cardStates(w) { step() }; continue }
                forEachRow(t.sqlName, t.cols.joinToString(", ") { it.name }, t.where, { r -> values(r, t.cols) }) { v -> w.row(t, v); step() }
            }
            val buf = ByteArray(ExportFormat.FILE_PIECE)
            var files = 0L
            forEachRow("attachments", "id, item_id, kind, mime, size, created_at, blob_name, wrapped_key", "", { r -> Triple(values(r, FILE_COLS), r.getString(6), r.getBlob(7)) }) { (meta, blobName, wrapped) ->
                val id = meta[0] as String
                w.fileBegin(meta)
                var n = 0L
                store.openBlob(id, blobName, wrapped).use { input ->
                    while (true) {
                        val k = input.read(buf)
                        if (k < 0) break
                        if (k == 0) continue
                        w.fileData(buf, 0, k)
                        n += k
                        step()
                    }
                }
                check(n == meta[4] as Long) { "a stored file is not the size its row says" }
                w.fileEnd()
                files++
                step()
            }
            buf.fill(0)
            w.end()
            body.finish()
            out.flush()
            val items = db.count("SELECT COUNT(*) FROM items")
            store.audit.log("user", "export", "all", "export written (file id ${header.exportIdHex.take(8)})", items.toInt())
            ExportSummary(items, files, fileBytes, header.exportIdHex)
        } finally {
            key.fill(0)
        }
    }

    private fun where(t: Table) = if (t.where.isEmpty()) "" else " WHERE " + t.where

    /**
     * Calls [each] for every row of [table] in rowid order, reading [PAGE] rows at a time (keyset paging: no OFFSET scans). [map] reads
     * the columns of one row (indexes as in [cols]) while the cursor is on it.
     */
    private fun <T> forEachRow(table: String, cols: String, filter: String, map: (Row) -> T, each: (T) -> Unit) {
        val n = cols.split(",").size
        var after = Long.MIN_VALUE
        while (true) {
            val page = db.query(
                "SELECT $cols, rowid FROM $table WHERE rowid > ?" + (if (filter.isEmpty()) "" else " AND ($filter)") + " ORDER BY rowid LIMIT $PAGE",
                listOf(after),
            ) { r -> r.getLong(n) to map(r) }
            for ((rowid, v) in page) { each(v); after = rowid }
            if (page.size < PAGE) return
        }
    }

    private fun values(r: Row, cols: List<Col>): List<Any?> = cols.mapIndexed { i, c ->
        if (r.isNull(i)) null else when (c.type) {
            ColType.TEXT -> r.getString(i)
            ColType.INT -> r.getLong(i)
            ColType.REAL -> r.getDouble(i)
        }
    }

    /**
     * Cards are re-made from the facts after a restore, and the facts get new ids, so a card is written with an anchor that finds it
     * again: nothing for a reply owed (it is keyed by its item), the promise (direction and words) for a follow-up, the booking (value and
     * position) for travel.
     */
    private fun cardStates(w: RecordWriter, step: () -> Unit) {
        val cols = listOf(Col("kind", ColType.TEXT), Col("item_id", ColType.TEXT), Col("dedupe_key", ColType.TEXT), Col("state", ColType.TEXT), Col("created_at", ColType.INT),
            Col("shown_at", ColType.INT, true), Col("acted_at", ColType.INT, true), Col("snooze_until", ColType.INT, true))
        forEachRow("cards", cols.joinToString(", ") { it.name }, "", { r -> values(r, cols) }) { v ->
            val kind = v[0] as String; val key = v[2] as String
            val anchor: String? = when (kind) {
                "reply_owed" -> ""
                "follow_up" -> db.queryOne("SELECT direction, what FROM commitments WHERE id = ?", listOf(key.removePrefix("follow_up:"))) { it.getString(0) + "\n" + it.getString(1) }
                "travel" -> db.queryOne("SELECT value, span_start FROM extractions WHERE id = ?", listOf(key.removePrefix("travel:"))) { it.getString(0) + "\n" + it.getLong(1) }
                else -> null
            }
            if (anchor != null) {
                w.row(Table.CARD_STATES, listOf(kind, v[1], anchor, v[3], v[4], v[5], v[6], v[7]))
            }
            step()
        }
    }

    private companion object { const val PAGE = 64 }
}
