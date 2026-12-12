package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

data class RestoreSummary(val items: Long, val files: Long, val cardsMatched: Int, val consentsKeptOff: Int, val consentsReset: Int)

enum class RestorePhase { READING, REBUILDING }

/**
 * Restores an export into an empty memory (a new vault). Only what the person made or decided is taken from the file: the event log,
 * the items and their files, people and places with their names, aliases and merges, the facts and links they confirmed, corrected or
 * rejected, promises they marked, and what they did with cards. Everything derived (full-text rows, vectors, automatic facts and links,
 * cards) is made again by running the same analysis as at capture, so a crafted file cannot plant search results or cards.
 *
 * Capture sources are never switched on by a restore: every source in [SOURCES_OFF] (every way of capturing but a note typed in
 * Engram) is set off, whatever the export says, and per-app switches (notifications of one app) are only carried when they are off
 * (decisions D43). The person switches on what they want afterwards.
 *
 * All of it happens in one database transaction under the store lock. If anything is wrong (wrong phrase, damage, truncation at any
 * point, a record out of order, an oversize part, a cancel) the transaction is rolled back and the files written so far are deleted:
 * nothing of a bad export is kept. The text in the file is data: it is only ever bound as a parameter of an INSERT.
 */
class Restorer(private val store: MemoryStore) {
    private val db get() = store.db

    /** Reads the header, checks [phrase] against it, then restores. */
    fun restore(input: InputStream, phrase: String, progress: (RestorePhase, Long, Long) -> Unit = { _, _, _ -> }, cancelled: () -> Boolean = { false }): RestoreSummary {
        val header = ExportFormat.readHeader(input)
        val key = header.unlock(phrase)
        try { return restore(header, key, input, progress, cancelled) } finally { key.fill(0) }
    }

    /** [body] is positioned just after the header that [ExportFormat.readHeader] read; [key] came from [ExportHeader.unlock]. */
    fun restore(
        header: ExportHeader,
        key: ByteArray,
        body: InputStream,
        progress: (RestorePhase, Long, Long) -> Unit = { _, _, _ -> },
        cancelled: () -> Boolean = { false },
    ): RestoreSummary = synchronized(store.lock) {
        if (db.count("SELECT COUNT(*) FROM items") > 0 || db.count("SELECT COUNT(*) FROM events") > 0 || db.count("SELECT COUNT(*) FROM entities") > 0) {
            throw ExportException(ExportException.Reason.NOT_EMPTY, "restore goes into an empty memory only")
        }
        val written = ArrayList<String>()
        try {
            db.transaction { Run(header, key, ReadTagged(body), progress, cancelled, written).go() }
        } catch (e: Throwable) {
            written.forEach { store.deleteBlob(it) }
            store.vectors.clear()
            throw map(e)
        }
    }

    /** What went wrong, as one of the reasons the screens know. A failure to read the export, to write the phone and damage are kept apart. */
    private fun map(e: Throwable): Throwable = when {
        e is ExportException -> e
        e is ReadFailed -> ExportException(ExportException.Reason.UNREADABLE, "the export could not be read", e.cause)
        e is StreamAead.StreamDamaged -> ExportException(ExportException.Reason.DAMAGED, "the export is damaged or cut short", e)
        e is CryptoException -> ExportException(ExportException.Reason.DAMAGED, "the export is damaged", e)
        // everything read from the export has been checked by then: an IOException left is a write of a file on this phone
        e is IOException -> ExportException(ExportException.Reason.NO_ROOM, "a file could not be stored", e)
        isSql(e) && isFull(e) -> ExportException(ExportException.Reason.NO_ROOM, "the database could not grow", e)
        isSql(e) -> ExportException(ExportException.Reason.DAMAGED, "the export holds rows that do not fit", e)
        else -> e
    }

    private fun isSql(e: Throwable) = e is java.sql.SQLException || (e is RuntimeException && e.javaClass.name.contains("SQL", ignoreCase = true))

    /** SQLite's "database or disk is full" (SQLITE_FULL), whichever driver reports it. */
    private fun isFull(e: Throwable): Boolean {
        var c: Throwable? = e
        while (c != null) {
            val m = c.message.orEmpty()
            if (c.javaClass.simpleName.contains("SQLiteFull") || m.contains("SQLITE_FULL") || m.contains("disk is full")) return true
            c = c.cause
        }
        return false
    }

    /** Marks a failure to read the export itself, so it is not taken for a failure to write the phone. */
    private class ReadFailed(cause: IOException) : IOException(cause.message, cause)

    private class ReadTagged(input: InputStream) : FilterInputStream(input) {
        override fun read(): Int = try { super.read() } catch (e: IOException) { throw if (e is ReadFailed) e else ReadFailed(e) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try { super.read(b, off, len) } catch (e: IOException) { throw if (e is ReadFailed) e else ReadFailed(e) }
    }

    private inner class Run(
        private val header: ExportHeader,
        private val key: ByteArray,
        private val body: InputStream,
        private val progress: (RestorePhase, Long, Long) -> Unit,
        private val cancelled: () -> Boolean,
        private val written: MutableList<String>,
    ) {
        private var lastTable = 0
        private var filesStarted = false
        private var rebuilt = false
        private var records = 0L
        private var files = 0L
        private var cardsMatched = 0
        private var keptOff = 0
        private var reset = 0

        fun go(): RestoreSummary {
            val reader = RecordReader(StreamAead.decryptingStream(key, body, header.bytes))
            while (true) {
                if (cancelled()) throw ExportException(ExportException.Reason.CANCELLED, "cancelled")
                val rec = reader.next() ?: throw damaged("the export ends before its last record")
                when (rec.type) {
                    Rec.ROW -> row(rec.payload)
                    Rec.FILE_BEGIN -> file(rec.payload, reader)
                    Rec.END -> {
                        rebuild()
                        val n = Fields.decode(rec.payload, 0, listOf(Col("n", ColType.INT)))[0] as Long
                        if (n != records) throw damaged("the export says $n records, it holds $records")
                        // reaching the end of the decrypted stream is what proves the last chunk is there and is the last one
                        if (!reader.atEnd()) throw damaged("data after the end")
                        break
                    }
                    else -> throw damaged("unexpected record ${rec.type}")
                }
                progress(RestorePhase.READING, records, -1)
            }
            // every way of capturing but a typed note is off now, whatever the export said: the person switches on what they want
            for (src in SOURCES_OFF) store.consents.set(src, false, "set off by a restore")
            val items = db.count("SELECT COUNT(*) FROM items")
            store.audit.log("user", "restore", "all", "restored from an export (file id ${header.exportIdHex.take(8)}); every capture source set off", items.toInt())
            return RestoreSummary(items, files, cardsMatched, keptOff, reset)
        }

        private fun row(p: ByteArray) {
            if (p.isEmpty()) throw damaged("empty row")
            val t = Table.of(p[0].toInt() and 0xff) ?: throw damaged("unknown table")
            if (filesStarted || t.code < lastTable) throw damaged("rows out of order")
            lastTable = t.code
            val v = Fields.decode(p, 1, t.cols)
            records++
            when (t) {
                Table.EVENTS -> { id(v[1]); id(v[8], nullable = true); known(v[5], SENSITIVITIES, "sensitivity"); insert(t, v) }
                Table.ITEMS -> {
                    id(v[0]); id(v[13])
                    // a value this build does not know is refused, never read as a default: a sensitivity must not quietly become a lower one
                    known(v[1], ITEM_KINDS, "item kind"); known(v[8], SENSITIVITIES, "sensitivity"); known(v[9], DIRECTIONS, "direction"); known(v[14], ITEM_STATES, "item state")
                    if ((v[5] as String).length > MemoryStore.MAX_TITLE_CHARS || (v[6] as String).length > MemoryStore.MAX_TEXT_CHARS) {
                        throw ExportException(ExportException.Reason.TOO_LARGE, "an item is longer than Engram keeps")
                    }
                    insert(t, v)
                }
                Table.ENTITIES -> { id(v[0]); userState(v[5]); insert(t, v) }
                Table.ALIASES -> insert(t, v)
                Table.EXTRACTIONS -> { userState(v[10]); if (v[10] != "auto") insert(t, v) }
                Table.LINKS -> { userState(v[11]); if (!(v[11] == "auto" && (v[9] as String).startsWith("extractor:"))) insert(t, v) }
                Table.COMMITMENTS -> { userState(v[10]); if (v[10] != "auto" || v[7] != "open") insert(t, v) }
                Table.CONSENTS -> {
                    // never on: an "off" is kept; an "on" is not carried (and every source is set off at the end anyway)
                    if (v[1] == 0L) { store.consents.set(v[0] as String, false, "kept off by a restore"); keptOff++ } else reset++
                }
                Table.CARD_STATES -> { rebuild(); cardState(v) }
            }
        }

        private fun insert(t: Table, v: List<Any?>) {
            db.execute("INSERT INTO ${t.sqlName}(${t.cols.joinToString(", ") { it.name }}) VALUES(${t.cols.joinToString(",") { "?" }})", v)
        }

        /**
         * Everything derived is made again from the restored items, as at capture: facts, links, promises, full-text rows and vectors
         * (keeping what the person confirmed, corrected or rejected), then the cards. Runs once, before the card states are applied.
         */
        private fun rebuild() {
            if (rebuilt) return
            rebuilt = true
            val total = db.count("SELECT COUNT(*) FROM items")
            var done = 0L
            var after = Long.MIN_VALUE
            while (true) {
                val page = db.query("SELECT rid, id FROM items WHERE rid > ? ORDER BY rid LIMIT 256", listOf(after)) { it.getLong(0) to it.getString(1) }
                for ((rid, id) in page) {
                    if (cancelled()) throw ExportException(ExportException.Reason.CANCELLED, "cancelled")
                    store.analyze(id)
                    after = rid
                    progress(RestorePhase.REBUILDING, ++done, total)
                }
                if (page.size < 256) break
            }
            store.graph.collectOrphans()
            store.cards.refresh()
        }

        private fun cardState(v: List<Any?>) {
            val kind = v[0] as String; val itemId = v[1] as String; val anchor = v[2] as String
            val key: String? = when (kind) {
                "reply_owed" -> "reply_owed:$itemId"
                "follow_up" -> db.queryOne(
                    "SELECT id FROM commitments WHERE item_id = ? AND direction = ? AND what = ? ORDER BY created_at LIMIT 1",
                    listOf(itemId, anchor.substringBefore('\n'), anchor.substringAfter('\n')),
                ) { "follow_up:" + it.getString(0) }
                "travel" -> db.queryOne(
                    "SELECT id FROM extractions WHERE item_id = ? AND kind = 'booking' AND value = ? AND span_start = ? ORDER BY created_at LIMIT 1",
                    listOf(itemId, anchor.substringBeforeLast('\n'), anchor.substringAfterLast('\n').toLongOrNull() ?: -1L),
                ) { "travel:" + it.getString(0) }
                else -> null
            }
            if (v[3] !in CARD_STATES) throw damaged("card state")
            if (key == null) return
            val n = db.execute(
                "UPDATE cards SET state = ?, created_at = ?, shown_at = ?, acted_at = ?, snooze_until = ? WHERE dedupe_key = ?",
                listOf(v[3], v[4], v[5], v[6], v[7], key),
            )
            if (n > 0) cardsMatched++
        }

        private fun file(p: ByteArray, reader: RecordReader) {
            rebuild()
            filesStarted = true
            val meta = Fields.decode(p, 0, FILE_COLS)
            records++
            val id = meta[0] as String; val itemId = meta[1] as String; val size = meta[4] as Long
            id(id); id(itemId)
            val fileKind = meta[2] as String; val mime = meta[3] as String
            known(fileKind, FILE_KINDS, "file kind")
            if (mime.length > 127 || !MIME.matches(mime)) throw damaged("file type")
            if ((fileKind == "image" && !mime.startsWith("image/")) || (fileKind == "audio" && !mime.startsWith("audio/"))) throw damaged("file kind and type disagree")
            if (size < 0 || size > MAX_FILE_BYTES) throw ExportException(ExportException.Reason.TOO_LARGE, "a file of $size bytes")
            val text = db.queryOne("SELECT text FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) } ?: throw damaged("a file for an item that is not in the export")
            val data = FileBody(reader, size, cancelled)
            store.storeBlob(id, itemId, meta[2] as String, meta[3] as String, size, meta[5] as Long, data, written)
            data.drainToEnd()
            files++
            // a picture or a voice note without text waits for OCR or transcription again, as at capture
            val kind = meta[2] as String
            if ((kind == "image" || kind == "audio") && text.isBlank()) {
                db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(store.now()), itemId, if (kind == "audio") "transcribe" else "ocr", store.now()))
            }
        }

        private fun id(v: Any?, nullable: Boolean = false) {
            if (v == null && nullable) return
            if (v !is String || !ID.matches(v)) throw damaged("an id that Engram does not make")
        }

        private fun userState(v: Any?) { if (v !in USER_STATES) throw damaged("user state") }

        private fun known(v: Any?, allowed: Set<String>, what: String) { if (v !in allowed) throw damaged("unknown $what") }
    }

    /** The bytes of one file, read from FILE_DATA records up to its FILE_END, as a stream the blob store pulls through encryption. */
    private class FileBody(private val reader: RecordReader, private val size: Long, private val cancelled: () -> Boolean) : InputStream() {
        private var piece = ByteArray(0)
        private var pos = 0
        private var seen = 0L
        private var ended = false

        private fun refill(): Boolean {
            if (ended) return false
            // a large file is many pieces: a cancel or a lock must not wait for all of them
            if (cancelled()) throw ExportException(ExportException.Reason.CANCELLED, "cancelled")
            val r = reader.next() ?: throw damaged("the export ends inside a file")
            when (r.type) {
                Rec.FILE_DATA -> {
                    seen += r.payload.size
                    if (seen > size) throw damaged("a file is longer than it says")
                    piece = r.payload; pos = 0
                }
                Rec.FILE_END -> {
                    if (r.payload.isNotEmpty() || seen != size) throw damaged("a file is shorter than it says")
                    ended = true
                    return false
                }
                else -> throw damaged("unexpected record inside a file")
            }
            return true
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= piece.size) if (!refill()) return -1
            val k = minOf(len, piece.size - pos)
            System.arraycopy(piece, pos, b, off, k)
            pos += k
            return k
        }

        /** After the blob store is done: the file must have been read up to and including its FILE_END. */
        fun drainToEnd() { while (read(ByteArray(8192)) >= 0) Unit; if (!ended) throw damaged("a file did not end") }
    }

    companion object {
        /**
         * The consents a restore sets off: every capture source but a note typed in Engram itself (which needs no switch). The app's
         * switchable sources (share sheet, tile, screenshots, and those to come) are all in it.
         */
        val SOURCES_OFF: List<String> = CaptureSource.entries.filter { it != CaptureSource.MANUAL }.map { it.wire }

        private const val MAX_FILE_BYTES = 4L shl 30
        private val ID = Regex("[0-9A-Za-z]{1,64}")
        private val USER_STATES = setOf("auto", "confirmed", "corrected", "rejected")
        private val CARD_STATES = setOf("open", "snoozed", "dismissed", "acted", "resolved", "expired")
        private val ITEM_KINDS = ItemKind.entries.map { it.wire }.toSet()
        private val SENSITIVITIES = Sensitivity.entries.map { it.wire }.toSet()
        private val DIRECTIONS = Direction.entries.map { it.name.lowercase() }.toSet()
        private val ITEM_STATES = setOf("active", "done", "archived")
        private val FILE_KINDS = setOf("image", "audio", "file")
        private val MIME = Regex("[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*")
        private fun damaged(why: String) = ExportException(ExportException.Reason.DAMAGED, why)
    }
}
