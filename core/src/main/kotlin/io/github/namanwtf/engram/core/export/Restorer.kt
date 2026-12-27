package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.calls.CallCursor
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CallPresentation
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules
import io.github.namanwtf.engram.core.model.SensitiveClass
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.TypeBy
import io.github.namanwtf.engram.core.nudge.NudgeOutcome
import io.github.namanwtf.engram.core.nudge.NudgeState
import io.github.namanwtf.engram.core.places.Geo
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.FactRules
import io.github.namanwtf.engram.core.store.Facts
import io.github.namanwtf.engram.core.store.LinkTodos
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.PlaceLabel
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

data class RestoreSummary(val items: Long, val files: Long, val cardsMatched: Int, val consentsKeptOff: Int, val consentsReset: Int)

enum class RestorePhase { READING, REBUILDING }

/**
 * Restores an export into an empty memory (a new vault). Only what the person made or decided is taken from the file: the event log,
 * the items and their files, people and places with their names, aliases and merges, the facts and links they confirmed, corrected or
 * rejected, promises and to-dos they marked, wrote or edited (with who wrote each), and what they did with cards. Everything derived (full-text rows, vectors, automatic facts and links,
 * cards) is made again by running the same analysis as at capture, so a crafted file cannot plant search results or cards.
 *
 * Capture sources are never switched on by a restore: every consent row of the export comes back **off** (one app's notifications,
 * one calendar with the identity it was given for, each source), and every source in [SOURCES_OFF] (every way of capturing but a
 * note typed in Engram) is set off at the end whatever the export says (decisions D93). The person switches on what they want.
 *
 * What a source or a model already did comes back as it was: items keep their source keys and keys forgotten one by one stay forgotten,
 * transcripts and text read from pictures are kept, so only a file that was never read or transcribed waits for a model again. A
 * calendar key is made of the phone's own calendar and event ids, so it only matches on the same phone: there a calendar read updates
 * the restored items in place and a forgotten event stays forgotten; on a new phone the events are read again as new items. The models
 * themselves are not in an export: they are imported again on the new phone.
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
                        if (header.schema < ExportFormat.TYPES_SCHEMA) deriveTypes()
                        // a file from before origins (D426): each note gets the one its content allows, as an unlock after the migration gives it
                        if (header.schema < ExportFormat.ORIGINS_SCHEMA) while (store.origins.backfill() > 0) Unit
                        rebuild()
                        // a transcript or a reading belongs to a file of its own item, which must have come with the export; a transcript
                        // with no file is only the person's own words on a voice note that has no audio
                        val orphans = db.count(
                            "SELECT COUNT(*) FROM transcripts t WHERE CASE WHEN t.attachment_id = '' " +
                                "THEN EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = t.item_id AND a.kind = 'audio') " +
                                "ELSE NOT EXISTS (SELECT 1 FROM attachments a WHERE a.id = t.attachment_id AND a.item_id = t.item_id) END",
                        ) +
                            db.count("SELECT COUNT(*) FROM recognized_text r WHERE r.attachment_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM attachments a WHERE a.id = r.attachment_id AND a.item_id = r.item_id)")
                        if (orphans > 0) throw damaged("text read from a file that is not in the export")
                        // an image recorded as removed did not come with its item
                        val removedButThere = db.count(
                            "SELECT COUNT(*) FROM image_expiry e JOIN attachments a ON a.item_id = e.item_id AND a.kind = 'image' WHERE e.state = 'removed'",
                        )
                        if (removedButThere > 0) throw damaged("an image recorded as removed is in the export")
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
            // the next read of the call log starts after the newest call that came back, so a call is not read in twice on the same phone
            // the call log of this phone has other row ids: only the time counts, so calls forgotten before the export stay forgotten
            db.queryOne("SELECT MAX(started_at) FROM calls") { it.getLongOrNull(0) }?.let { store.local.setCallCursor(CallCursor(date = it)) }
            store.local.placesChanged()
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
            // a table the file's schema did not have yet (calls and places came with schema 6, what matters with 7, the screenshot images with 8)
            if (t.since > header.schema) throw damaged("a table schema ${header.schema} does not have")
            lastTable = t.code
            // a file of an earlier schema has only the fields of its schema (a commitment's origin came with schema 10)
            val v = Fields.decode(p, 1, t.colsAt(header.schema))
            records++
            when (t) {
                Table.EVENTS -> { id(v[1]); id(v[8], nullable = true); known(v[5], SENSITIVITIES, "sensitivity"); capped(v[7], "app"); insert(t, v) }
                Table.ITEMS -> {
                    id(v[0]); id(v[13])
                    // a value this build does not know is refused, never read as a default: a sensitivity must not quietly become a lower one
                    known(v[1], ITEM_KINDS, "item kind"); known(v[2], SOURCES, "item source"); known(v[8], SENSITIVITIES, "sensitivity")
                    known(v[9], DIRECTIONS, "direction"); known(v[14], ITEM_STATES, "item state")
                    capped(v[10], "sender"); capped(v[11], "app"); capped(v[12], "thread")
                    // a source key may be anything the source said, within reason; its fingerprint is what Engram writes (hex SHA-256)
                    if ((v[15] as String?)?.let { it.isEmpty() || it.length > MAX_KEY_CHARS } == true) throw damaged("source key")
                    if ((v[16] as String?)?.let { !HASH.matches(it) } == true) throw damaged("source fingerprint")
                    // two items with the same source key break the unique index: that is damage, not a row to drop quietly
                    if (v[15] != null && db.count("SELECT COUNT(*) FROM items WHERE source = ? AND source_key = ?", listOf(v[2], v[15])) > 0) throw damaged("two items with one source key")
                    // the person's own summary: Engram stores a blank one as none, so a blank one is not something it wrote
                    if ((v[17] as String?)?.isBlank() == true) throw damaged("blank summary")
                    if ((v[5] as String).length > MemoryStore.MAX_TITLE_CHARS || (v[6] as String).length > MemoryStore.MAX_TEXT_CHARS ||
                        ((v[17] as String?)?.length ?: 0) > MemoryStore.MAX_TITLE_CHARS) {
                        throw ExportException(ExportException.Reason.TOO_LARGE, "an item is longer than Engram keeps")
                    }
                    // whether the person pinned it came with schema 11 (D419): an older file's notes are not pinned; only 0 or 1 is a pin
                    val pinned = if (v.size > 18) v else v + 0L
                    if (pinned[18] != 0L && pinned[18] != 1L) throw damaged("pinned")
                    // its type and who gave it came with schema 13 (D425): an older file's notes get theirs from their files at the end
                    val i = if (pinned.size == t.cols.size) pinned else pinned + listOf(NoteType.derive(v[1] as String, v[2] as String, emptyList()).wire, TypeBy.CAPTURE.wire)
                    if (!NoteType.known(i[19] as String)) throw damaged("note type")
                    // the person's or the capture's; an AI's comes with a later schema (step 6), and a call or a stay is never the person's choice
                    if (i[20] != TypeBy.CAPTURE.wire && i[20] != TypeBy.PERSON.wire) throw damaged("who gave the type")
                    if (i[20] == TypeBy.PERSON.wire && NoteType.parse(i[19] as String) !in NoteType.choosable) throw damaged("a type the person cannot give")
                    // nor does the person give a call or a stay a type, as the store refuses it (`MemoryStore.setType`)
                    if (i[20] == TypeBy.PERSON.wire && LocalOnly.isLocalOnly(ItemKind.parse(v[1] as String), CaptureSource.parse(v[2] as String))) throw damaged("a type the person gave a call or a stay")
                    insert(t, i)
                }
                Table.ENTITIES -> { id(v[0]); userState(v[5]); insert(t, v) }
                Table.ALIASES -> { id(v[0]); insert(t, v) }
                Table.EXTRACTIONS -> {
                    userState(v[10])
                    // an automatic fact is made again by the analysis, but a promise's is kept for now: when the rules find it again it
                    // keeps its id, so the promise the person judged (put in their own words) stays tied to it and is not made a second
                    // time; one not found again is deleted by the analysis like every automatic fact
                    if (!(v[10] == "auto" && (v[7] as String).startsWith("extractor:")) || v[2] == "promise") { id(v[0]); itemExists(v[1]); insert(t, v) }
                }
                Table.LINKS -> {
                    userState(v[11])
                    if (!(v[11] == "auto" && (v[9] as String).startsWith("extractor:"))) { id(v[0]); id(v[2]); id(v[5]); id(v[7], nullable = true); id(v[8], nullable = true); insert(t, v) }
                }
                Table.COMMITMENTS -> {
                    if (v[10] !in COMMITMENT_USER_STATES) throw damaged("user state")
                    // a hand-written to-do came with schema 9 (D285): an older file cannot hold one
                    if (v[10] == "kept" && header.schema < KEPT_SINCE) throw damaged("a to-do schema ${header.schema} does not have")
                    // who wrote it came with schema 10 (D352): an older file's are the rules', but a hand-written one is the person's
                    val o = if (v.size > 11) v else v + (if (v[10] == "kept") CommitmentOrigin.PERSON.wire else CommitmentOrigin.RULES.wire)
                    // who sent it, its label, reminder and times came with schema 16 (D441): an older file's have none
                    val c = if (o.size == t.cols.size) o else o + listOf(null, null, null, null, null)
                    val origin = c[11]
                    if (origin !in ORIGINS) throw damaged("origin")
                    // a hand-written to-do is the person's; a person's words are a row they judged (never one the rules may drop)
                    if ((c[10] == "kept" && origin != CommitmentOrigin.PERSON.wire) || (origin == CommitmentOrigin.PERSON.wire && c[10] == "auto")) throw damaged("origin")
                    // another app's to-do came with schema 16, and always says which app sent it
                    val app = origin == CommitmentOrigin.APP.wire
                    if (app && (header.schema < ExportFormat.LINK_TODOS_SCHEMA || c[12] == null)) throw damaged("origin")
                    if ((c[12] as String?)?.let { it.isEmpty() || it.length > Facts.MAX_AUTHOR_CHARS } == true) throw damaged("to-do author")
                    if ((c[13] as String?)?.let { it.isEmpty() || it.length > LinkTodos.MAX_LABEL_CHARS } == true) throw damaged("to-do label")
                    if (listOf(c[14], c[15], c[16]).any { (it as Long?)?.let { x -> x < 0L } == true }) throw damaged("to-do times")
                    if (c[15] != null && c[7] != "done") throw damaged("a to-do ticked off that is not done")
                    if (c[10] != "auto" || c[7] != "open" || app) { id(c[0]); id(c[1]); id(c[2], nullable = true); id(c[4], nullable = true); insert(t, c) }
                }
                Table.CONSENTS -> {
                    // every switch comes back, and every one comes back off: one app's notifications, one calendar (with what it was
                    // given for), each source. The person switches on again what they want, each through its own permission flow.
                    val key = v[0] as String
                    if (key.length > MAX_KEY_CHARS || key.substringBefore(':') !in SOURCES || (key.contains(':') && key.substringAfter(':').isEmpty())) throw damaged("consent key")
                    if (v[1] != 0L && v[1] != 1L) throw damaged("consent state")
                    capped(v[4], "consent identity")
                    // a note typed in Engram needs no switch: a row for it is not a switch to bring back
                    if (key.substringBefore(':') != CaptureSource.MANUAL.wire) {
                        store.consents.set(key, false, if (v[1] == 0L) "kept off by a restore" else "set off by a restore", v[4] as String?)
                        if (v[1] == 0L) keptOff++ else reset++
                    }
                }
                Table.TOMBSTONES -> { known(v[0], SOURCES, "source"); if (!HASH.matches(v[1] as String)) throw damaged("forgotten key"); insert(t, v) }
                Table.TRANSCRIPTS -> {
                    // no attachment id: text the person wrote on a voice note that has no audio (checked at the end, once the files are in)
                    id(v[0]); if (v[1] != "") id(v[1]); itemExists(v[0]); userState(v[7]); confidence(v[4])
                    if ((v[2] as String).length > MemoryStore.MAX_MODEL_CHARS || (v[3] as String).length > MemoryStore.MAX_LANGUAGE_CHARS) throw damaged("transcript model")
                    insert(t, v)
                }
                Table.RECOGNIZED -> {
                    id(v[0]); id(v[1]); id(v[2], nullable = true); itemExists(v[1]); known(v[3], RECOGNIZED_KINDS, "kind of read text"); confidence(v[5])
                    if ((v[4] as String).length > MemoryStore.MAX_TEXT_CHARS) throw ExportException(ExportException.Reason.TOO_LARGE, "read text longer than Engram keeps")
                    if ((v[6] as String).length > MemoryStore.MAX_MODEL_CHARS) throw damaged("model of read text")
                    insert(t, v)
                }
                Table.CARD_STATES -> { rebuild(); cardState(v) }
                Table.CALLS -> {
                    id(v[0]); itemOfKind(v[0], ItemKind.CALL)
                    if ((v[1] as String).length > CallRules.MAX_NUMBER_CHARS || ((v[2] as String?)?.let { it.isBlank() || it.length > CallRules.MAX_NAME_CHARS } == true)) throw damaged("call number or name")
                    if (CallType.parse(v[3] as String) == null) throw damaged("unknown call type")
                    if ((v[4] as Long) <= 0 || (v[5] as Long) < 0) throw damaged("call time")
                    val shown = CallPresentation.parse(v[6] as String) ?: throw damaged("unknown call presentation")
                    if (shown != CallPresentation.ALLOWED && (v[1] as String).isNotEmpty()) throw damaged("a number the network withheld")
                    if (v[7] != 0L && v[7] != 1L) throw damaged("call name flag")
                    insert(t, v)
                }
                Table.PLACES -> {
                    id(v[0])
                    val state = v[6] as String
                    known(state, PLACE_STATES, "place state"); known(v[2], PLACE_LABELS, "place label")
                    if (v[2] == PlaceLabel.HOTEL.wire && header.schema < ExportFormat.HOTEL_SCHEMA) throw damaged("a place label schema ${header.schema} does not have")
                    val name = v[1] as String
                    if (name.length > LocalSources.MAX_PLACE_NAME || (state == LocalSources.STATE_NAMED && name.isBlank())) throw damaged("place name")
                    if (!Geo.valid(v[3] as Double, v[4] as Double)) throw damaged("place position")
                    val r = v[5] as Double
                    if (r.isNaN() || r <= 0.0 || r > MAX_PLACE_RADIUS) throw damaged("place radius")
                    insert(t, v)
                }
                Table.STAYS -> {
                    id(v[0]); itemOfKind(v[0], ItemKind.STAY); id(v[6], nullable = true)
                    if (!Geo.valid(v[1] as Double, v[2] as Double)) throw damaged("stay position")
                    val acc = v[3] as Double
                    if (acc.isNaN() || acc < 0.0 || acc > MAX_ACCURACY) throw damaged("stay accuracy")
                    val from = v[4] as Long; val to = v[5] as Long
                    if (from <= 0 || to < from || to - from > StayConfig.MAX_STAY_MS) throw damaged("stay times")
                    if (v[6] != null && db.count("SELECT COUNT(*) FROM places WHERE id = ?", listOf(v[6])) == 0L) throw damaged("a stay at a place that is not in the export")
                    insert(t, v)
                }
                Table.MATTERS -> {
                    id(v[0]); id(v[5], nullable = true); known(v[1], MATTERS_KINDS, "kind of what matters")
                    val target = v[2] as String; val name = v[3] as String; val value = v[4] as String
                    // a label on one item carries no name (D174): the item's id is all it says
                    val itemLabel = v[1] == KIND_LABEL && target.startsWith(LABEL_ITEM)
                    if (target.isEmpty() || target.length > MAX_KEY_CHARS || (name.isBlank() != itemLabel) || name.length > MemoryStore.MAX_NAME_CHARS) throw damaged("what matters: name")
                    if (db.count("SELECT COUNT(*) FROM matters WHERE kind = ? AND target = ?", listOf(v[1], target)) > 0) throw damaged("what matters, twice")
                    when (v[1]) {
                        KIND_PERSON -> if (value != "" || v[6] != null || target != Text.normName(target)) throw damaged("an important person")
                        KIND_GOAL -> if (target != v[0] || value != "") throw damaged("a goal")
                        KIND_LABEL -> {
                            known(value, LABELS, "label")
                            val ok = (target.startsWith(LABEL_APP) && target.length > LABEL_APP.length && v[5] == null) ||
                                (target.startsWith(LABEL_PERSON) && target.removePrefix(LABEL_PERSON).let { it.isNotEmpty() && it == Text.normName(it) }) ||
                                (itemLabel && v[5] == null && target.removePrefix(LABEL_ITEM).let { id -> id(id); itemExists(id); true })
                            if (!ok || v[6] != null) throw damaged("a label")
                        }
                    }
                    insert(t, v)
                }
                Table.FEEDBACK -> {
                    id(v[0]); id(v[3]); id(v[7], nullable = true); itemExists(v[3])
                    known(v[2], SIGNALS, "feedback"); known(v[4], SHOWN, "kind of thing shown"); capped(v[5], "person"); capped(v[6], "app")
                    if ((v[5] as String?)?.let { it.isEmpty() || it != Text.normName(it) } == true) throw damaged("feedback person")
                    if (v[7] != null && db.count("SELECT COUNT(*) FROM matters WHERE id = ? AND kind = ?", listOf(v[7], KIND_GOAL)) == 0L) throw damaged("feedback about a goal that is not in the export")
                    val off = v[8] as String
                    if (off.isNotEmpty() && off.split(',').any { it !in FEATURE_TYPES }) throw damaged("feedback undone")
                    insert(t, v)
                }
                Table.IMAGE_EXPIRY -> {
                    // only screenshots have images that can be removed or kept (D190); whether a removed one really came without its
                    // image is checked at END, once the files are in
                    id(v[0]); known(v[1], IMAGE_STATES, "image state")
                    if ((v[2] as Long) <= 0L) throw damaged("image state time")
                    if (db.count("SELECT COUNT(*) FROM items WHERE id = ? AND source = ?", listOf(v[0], CaptureSource.SCREENSHOT.wire)) == 0L) throw damaged("an image state for an item that is not a screenshot")
                    insert(t, v)
                }
                Table.ORIGINS -> {
                    // where the note's thing lives (D426): only what the store itself would write, for a note that came from outside
                    // Engram (never a typed note, a call or a stay), one per note; the gallery's kind comes with a later schema (PR 4)
                    id(v[0])
                    val kind = OriginKind.parse(v[1] as String)?.takeIf { it in OriginKind.written } ?: throw damaged("origin kind")
                    val how = OriginHow.parse(v[7] as String) ?: throw damaged("how an origin was learned")
                    val o = Origin(v[0] as String, kind, v[2] as String?, v[3] as String?, v[4] as String?, v[5] as String?, v[6] as Long, how)
                    if (!OriginRules.valid(o)) throw damaged("origin")
                    val owner = db.queryOne("SELECT kind, source FROM items WHERE id = ?", listOf(o.itemId)) { ItemKind.parse(it.getString(0)) to CaptureSource.parse(it.getString(1)) }
                        ?: throw damaged("an origin for an item that is not in the file")
                    if (owner.second !in OriginRules.sources || LocalOnly.isLocalOnly(owner.first, owner.second)) throw damaged("an origin for an item that has none")
                    if (db.count("SELECT COUNT(*) FROM origins WHERE item_id = ?", listOf(o.itemId)) > 0) throw damaged("two origins for one item")
                    insert(t, v)
                }
                Table.FACTS -> insert(t, fact(v))
                Table.FACT_REJECTIONS -> {
                    // a text the person said is not true, as its hash only (D439)
                    if (v[0] !is String || !HASH.matches(v[0] as String)) throw damaged("a rejected fact that is not a hash")
                    if ((v[1] as Long) < 0L) throw damaged("rejection time")
                    if (db.count("SELECT COUNT(*) FROM fact_rejections WHERE hash = ?", listOf(v[0])) > 0) throw damaged("one rejection twice")
                    insert(t, v)
                }
                Table.NUDGES -> {
                    // a reminder Engram worked out and what became of it (D458, spec 5, 6.6, 6.9): only what the store itself writes. Its
                    // own id and the signal's (both the shapes Engram makes), a known state, and — only once it has ended — a known
                    // outcome and the time it was answered. Times are never negative, and no two nudges share an id.
                    val id = v[0] as String
                    if (!NUDGE_ID.matches(id)) throw damaged("a nudge id that Engram does not make")
                    if (!SIGNAL_ID.matches(v[1] as String)) throw damaged("a nudge signal id that Engram does not make")
                    val kind = v[2] as String
                    if (kind.isEmpty() || kind.length > NUDGE_KIND_MAX) throw damaged("a nudge kind that is empty or too long")
                    known(v[5], NUDGE_STATES, "nudge state")
                    val ended = v[5] == NudgeState.ENDED.wire
                    if ((v[6] != null) != ended || (v[11] != null) != ended) throw damaged("a nudge outcome or answer time without an ending, or an ending without them")
                    if (v[6] != null) known(v[6], NUDGE_OUTCOMES, "nudge outcome")
                    // a posted time goes only with being shown or having since ended (a held, cancelled or expired one was never shown), and a
                    // posted nudge always has one
                    if (v[10] != null && v[5] != NudgeState.POSTED.wire && v[5] != NudgeState.ENDED.wire) throw damaged("a nudge posted in a state that was never shown")
                    if (v[5] == NudgeState.POSTED.wire && v[10] == null) throw damaged("a posted nudge with no posted time")
                    capped(v[7], "nudge prepared id"); capped(v[8], "nudge task id")
                    if (listOf(v[3], v[4], v[9], v[10], v[11], v[12], v[13]).any { (it as Long?)?.let { x -> x < 0L } == true }) throw damaged("nudge times")
                    if (db.count("SELECT COUNT(*) FROM nudges WHERE id = ?", listOf(id)) > 0) throw damaged("two nudges with one id")
                    insert(t, v)
                }
            }
        }

        /**
         * A fact (D439): only what the store itself writes. Its words as Engram cleans them, known type, origin and class, a time that
         * does not end before it begins, a guess gated only when it is one, and the note it came from in the file. Its compared form is
         * worked out again from its words, as this build compares them (a newer Unicode may fold a letter another way): the row to keep.
         */
        private fun fact(v: List<Any?>): List<Any?> {
            val id = v[0] as? String
            if (id == null || !FactRules.ID.matches(id)) throw damaged("a fact id that Engram does not make")
            if (db.count("SELECT COUNT(*) FROM facts WHERE id = ?", listOf(id)) > 0) throw damaged("two facts with one id")
            if (FactType.parse(v[1] as String) == null) throw damaged("fact type")
            val text = v[2] as String
            if (text.isEmpty() || text.length > FactRules.MAX_TEXT_CHARS || FactRules.clean(text) != text) throw damaged("fact text")
            (v[4] as String?)?.let { if (it.isEmpty() || it.length > FactRules.MAX_ABOUT_CHARS || FactRules.clean(it) != it) throw damaged("what a fact is about") }
            val from = v[5] as Long
            val to = v[6] as Long?
            if (from < 0L || (to != null && to < from)) throw damaged("when a fact was true")
            (v[7] as String?)?.let { if (!FactRules.ID.matches(it)) throw damaged("what replaced a fact") }
            val origin = FactOrigin.parse(v[8] as String) ?: throw damaged("fact origin")
            (v[9] as Double?)?.let { if (it !in 0.0..1.0) throw damaged("fact confidence") }
            val gated = v[10] as Long
            if (gated !in 0L..1L || (gated == 1L && origin != FactOrigin.INFERRED)) throw damaged("a gated fact that is not a guess")
            val days = v[11] as String
            if (days.isNotEmpty() && days.split(',').let { d -> d.size > Facts.GATE_DAYS || d.any { it.toLongOrNull() == null } }) throw damaged("the days a guess was said")
            val source = v[12] as String
            if (source.isEmpty() || source.length > FactRules.MAX_SOURCE_CHARS) throw damaged("fact source")
            val author = v[13] as String
            if (author.isEmpty() || author.length > Facts.MAX_AUTHOR_CHARS) throw damaged("who wrote a fact")
            (v[14] as String?)?.let { note -> if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(note)) == 0L) throw damaged("a fact from a note that is not in the file") }
            (v[15] as String?)?.let { if (SensitiveClass.parse(it) == null) throw damaged("fact class") }
            if ((v[16] as Long) !in 0L..1L || (v[17] as Long) !in 0L..1L) throw damaged("fact flags")
            if ((v[18] as Long) < 0L || (v[19] as Long) < 0L) throw damaged("fact times")
            return v.toMutableList().also { it[3] = FactRules.norm(text) }
        }

        private fun insert(t: Table, v: List<Any?>) {
            db.execute("INSERT INTO ${t.sqlName}(${t.cols.joinToString(", ") { it.name }}) VALUES(${t.cols.joinToString(",") { "?" }})", v)
        }

        /** A file of a schema before 13: each note's type from its source, kind and files (D425), as the migration to schema 13 gives it. */
        private fun deriveTypes() {
            val mimes = HashMap<String, MutableList<String>>()
            db.query("SELECT item_id, mime FROM attachments WHERE kind != 'thumb'") { it.getString(0) to it.getString(1) }.forEach { (id, m) -> mimes.getOrPut(id) { ArrayList() } += m }
            for ((id, kind, source) in db.query("SELECT id, kind, source FROM items") { Triple(it.getString(0), it.getString(1), it.getString(2)) }) {
                db.execute("UPDATE items SET type = ? WHERE id = ?", listOf(NoteType.derive(kind, source, mimes[id].orEmpty()).wire, id))
            }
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
            // a kind of file the export's schema did not have yet (the small preview of a screenshot came with schema 8)
            if ((FILE_KINDS_SINCE[fileKind] ?: Int.MAX_VALUE) > header.schema) throw damaged("a kind of file schema ${header.schema} does not have")
            if (mime.length > 127 || !MIME.matches(mime)) throw damaged("file type")
            if (((fileKind == "image" || fileKind == "thumb") && !mime.startsWith("image/")) || (fileKind == "audio" && !mime.startsWith("audio/"))) throw damaged("file kind and type disagree")
            // a preview is small and belongs to a screenshot, one per item
            if (fileKind == "thumb") {
                if (size > ShotFiles.MAX_THUMB_BYTES) throw ExportException(ExportException.Reason.TOO_LARGE, "a preview of $size bytes")
                if (db.count("SELECT COUNT(*) FROM items WHERE id = ? AND source = ?", listOf(itemId, CaptureSource.SCREENSHOT.wire)) == 0L) throw damaged("a preview of an item that is not a screenshot")
                if (db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'thumb'", listOf(itemId)) > 0L) throw damaged("two previews of one item")
            }
            if (size < 0 || size > MAX_FILE_BYTES) throw ExportException(ExportException.Reason.TOO_LARGE, "a file of $size bytes")
            val text = db.queryOne("SELECT text FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) } ?: throw damaged("a file for an item that is not in the export")
            val data = FileBody(reader, size, cancelled)
            store.storeBlob(id, itemId, meta[2] as String, meta[3] as String, size, meta[5] as Long, data, written)
            data.drainToEnd()
            files++
            // what was already read or transcribed came with the export: only what was not waits for a model again (models are not exported)
            val needs = when (fileKind) {
                // a voice note waits for transcription as at capture: no text of its own yet, and no transcript
                "audio" -> text.isBlank() && db.count("SELECT COUNT(*) FROM transcripts WHERE item_id = ?", listOf(itemId)) == 0L
                // a picture waits for OCR when it has no reading, even when the person typed text next to it
                "image" -> db.count("SELECT COUNT(*) FROM recognized_text WHERE item_id = ? AND (attachment_id = ? OR attachment_id IS NULL)", listOf(itemId, id)) == 0L
                else -> false
            }
            val job = if (fileKind == "audio") "transcribe" else MemoryStore.JOB_OCR
            if (needs && db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(itemId, job)) == 0L) {
                db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(store.now()), itemId, job, store.now()))
            }
        }

        private fun id(v: Any?, nullable: Boolean = false) {
            if (v == null && nullable) return
            if (v !is String || !ID.matches(v)) throw damaged("an id that Engram does not make")
        }

        private fun userState(v: Any?) { if (v !in USER_STATES) throw damaged("user state") }

        /** A call or stay row belongs to an item of its own kind and source. */
        private fun itemOfKind(v: Any?, kind: ItemKind) {
            val src = if (kind == ItemKind.CALL) CaptureSource.CALL_LOG else CaptureSource.PLACES
            if (db.count("SELECT COUNT(*) FROM items WHERE id = ? AND kind = ? AND source = ?", listOf(v, kind.wire, src.wire)) == 0L) throw damaged("a ${kind.wire} for an item that is not one")
        }

        private fun itemExists(v: Any?) { if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(v)) == 0L) throw damaged("text for an item that is not in the export") }

        private fun confidence(v: Any?) { if (v !is Double || v.isNaN() || v < 0.0 || v > 1.0) throw damaged("confidence") }

        private fun known(v: Any?, allowed: Set<String>, what: String) { if (v !in allowed) throw damaged("unknown $what") }

        /** Names of senders, apps, threads and identities: anything a source said, within reason. */
        private fun capped(v: Any?, what: String) { if ((v as String?)?.let { it.length > MemoryStore.MAX_NAME_CHARS } == true) throw damaged("$what too long") }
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
         * The consents a restore sets off: every capture source but a note typed in Engram itself (which needs no switch; a note typed on
         * the Day page is one, D152). The app's
         * switchable sources (share sheet, tile, screenshots, and those to come) are all in it.
         */
        val SOURCES_OFF: List<String> = CaptureSource.entries.filter { it != CaptureSource.MANUAL && it != CaptureSource.DAY_PAGE }.map { it.wire }

        private const val MAX_FILE_BYTES = 4L shl 30
        private val ID = Regex("[0-9A-Za-z]{1,64}")
        private val USER_STATES = setOf("auto", "confirmed", "corrected", "rejected")
        /** A commitment may also be a to-do the person wrote by hand (D281). */
        private val COMMITMENT_USER_STATES = USER_STATES + "kept"
        /** The schema that brought the user state `kept` on a commitment (D285). */
        private const val KEPT_SINCE = 9
        private val ORIGINS = CommitmentOrigin.entries.map { it.wire }.toSet()
        private val CARD_STATES = setOf("open", "snoozed", "dismissed", "acted", "resolved", "expired")
        private val ITEM_KINDS = ItemKind.entries.map { it.wire }.toSet()
        private val SENSITIVITIES = Sensitivity.entries.map { it.wire }.toSet()
        private val DIRECTIONS = Direction.entries.map { it.name.lowercase() }.toSet()
        private val ITEM_STATES = setOf("active", "done", "archived")
        private val FILE_KINDS = FILE_KINDS_SINCE.keys
        private val IMAGE_STATES = setOf(ShotFiles.STATE_KEEP, ShotFiles.STATE_REMOVED)
        private val SOURCES = CaptureSource.entries.map { it.wire }.toSet()
        private val RECOGNIZED_KINDS = setOf(MemoryStore.KIND_OCR)
        private val HASH = Regex("[0-9a-f]{64}")
        // the shapes Engram makes for a nudge id and a signal id (spec 6.9, 2.4): a prefix and 26 Crockford base-32 characters (Ids.stable26)
        private val NUDGE_ID = Regex("n_[0123456789ABCDEFGHJKMNPQRSTVWXYZ]{26}")
        private val SIGNAL_ID = Regex("sg_[0123456789ABCDEFGHJKMNPQRSTVWXYZ]{26}")
        private val NUDGE_STATES = NudgeState.entries.map { it.wire }.toSet()
        private val NUDGE_OUTCOMES = NudgeOutcome.entries.map { it.wire }.toSet()
        private const val NUDGE_KIND_MAX = 40 // spec 5.1: a kind is at most 40 characters
        private val PLACE_STATES = setOf(LocalSources.STATE_NAMED, LocalSources.STATE_IGNORED)
        private val PLACE_LABELS = PlaceLabel.entries.map { it.wire }.toSet()
        private const val MAX_PLACE_RADIUS = 10_000.0
        private const val MAX_ACCURACY = 100_000.0
        // What matters and its feedback (tables 16 and 17): no engine reads them since D421, but a restore still checks every row of
        // an older backup against the values that version wrote, so the dormant tables stay as safe to restore as before
        private const val KIND_PERSON = "person"
        private const val KIND_GOAL = "goal"
        private const val KIND_LABEL = "label"
        private val MATTERS_KINDS = setOf(KIND_PERSON, KIND_GOAL, KIND_LABEL)
        /** What a label is on: an app, a person (by their normalised name) or one item (by its id alone, D174). */
        private const val LABEL_APP = "app:"
        private const val LABEL_PERSON = "person:"
        private const val LABEL_ITEM = "item:"
        private val LABELS = setOf("work", "personal")
        private val SIGNALS = setOf("less", "more")
        /** The kinds of thing a "Not important" or "More like this" tap was on. */
        private val SHOWN = setOf("reply_owed", "follow_up", "travel", "date", "promise", "item")
        /** What a tap's learning was undone for ("Stop using this"). */
        private val FEATURE_TYPES = setOf("person", "app", "kind", "goal")
        private const val MAX_KEY_CHARS = MemoryStore.MAX_KEY_CHARS
        private val MIME = Regex("[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*")
        private fun damaged(why: String) = ExportException(ExportException.Reason.DAMAGED, why)
    }
}
