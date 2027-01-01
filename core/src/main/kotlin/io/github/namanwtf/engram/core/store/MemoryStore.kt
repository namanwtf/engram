package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.BookingExtraAttrs
import io.github.namanwtf.engram.core.extract.DateAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.EventAttrs
import io.github.namanwtf.engram.core.extract.Precision
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.GistRules
import io.github.namanwtf.engram.core.extract.OwnerWritten
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.ai.AiTemplates
import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.EventRecord
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.nudge.RoutineFinder
import io.github.namanwtf.engram.core.model.PlainTitle
import io.github.namanwtf.engram.core.model.RecognizedText
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.TranscriptInfo
import io.github.namanwtf.engram.core.model.TranscriptWrite
import io.github.namanwtf.engram.core.model.TypeBy
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.search.Embedder
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.search.VectorCodec
import io.github.namanwtf.engram.core.search.VectorIndex
import io.github.namanwtf.engram.core.nudge.EventSignal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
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
    /** Kept. [change] says whether it is a new item or a re-import of one (by its source key) that changed it or said nothing new. */
    data class Stored(val itemId: String, val eventId: String, val change: Change = Change.NEW) : CaptureResult
    enum class Change { NEW, UPDATED, UNCHANGED }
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
    /** Notes written for one screenshot, joined to it (D320). */
    internal val shotNotes = ShotNotes(this)
    /** Calls and places (D140 to D144). */
    val local = LocalSources(this)
    /** A person's corrections on a memory's page: "About someone else…" and "Not a person" (D341, D421). */
    val personFixes = PersonFixes(this)
    /** Atom's digests of captures (schema 10, D350): read and written here, forgotten with their items, never exported. */
    val digests = Digests(this)

    /** Where each note's thing lives (schema 14, D426): written at capture, shown on the Note screen only. */
    val origins = Origins(this)

    /** What Engram knows about the person (schema 15, D439): facts, preferences and lessons, served as the profile over the Link. */
    val facts = Facts(this)
    /** To-dos and sessions from other apps, in the one to-do table (D441). */
    val linkTodos = LinkTodos(this)
    /** The reminders Engram worked out and what became of them (schema 17, D458; spec sections 5, 6.6, 6.9). */
    val nudges = NudgeStore(this)
    /** The read-only queries behind the Home screen (D445): run only when Home opens, never in the background. */
    val dashboard = Dashboard(this)

    /** When originals may go (D427): in this build only planned and counted, never deleted. */
    val retention = io.github.namanwtf.engram.core.retention.Retention(this)

    /** Loads vectors into memory after unlock. Vectors from another model are recomputed lazily by [reindexVectors]. */
    fun open() = synchronized(lock) {
        db.query("SELECT item_id, vec FROM embeddings WHERE model_id = ?", listOf(embedder.modelId)) { it.getString(0) to it.getBlob(1) }
            .forEach { (id, b) -> vectors.put(id, VectorCodec.decode(b)) }
        // items kept before titles were made (schema 5), or by older title rules, are given theirs after the unlock, in the
        // background ([backfillGists]); not here, so a large memory opens as fast as before
    }

    /** Called on lock: drop the in-memory index. The database handle is closed by the caller. */
    fun close() = synchronized(lock) { vectors.clear() }

    // ---- capture --------------------------------------------------------------------------------------------------------

    /**
     * The consents a capture needs, broadest first: the source's own switch and, for notifications one app's, for the calendar one
     * calendar's. The last key is the one recorded in the event log. Null when the capture cannot be checked (a notification that does
     * not say which app it came from, a calendar capture that does not say which calendar): such a capture is refused.
     */
    fun consentKeysOf(c: NewCapture): List<String>? = when (c.source) {
        CaptureSource.NOTIFICATION -> c.app?.takeIf { it.isNotBlank() }?.let { listOf(c.source.wire, "notification:$it") }
        CaptureSource.CALENDAR -> c.event?.calendarId?.takeIf { it.isNotBlank() }?.let { listOf(c.source.wire, "calendar:$it") }
        // a note typed on the Day page is a typed note: the typed notes' switch decides (D152)
        CaptureSource.DAY_PAGE -> listOf(CaptureSource.MANUAL.wire)
        else -> listOf(c.source.wire)
    }

    /**
     * Stores a capture. [collectOrphans] = false leaves the clean-up of people no longer named anywhere to the caller (a calendar sync
     * updates many items and cleans up once at the end).
     */
    fun capture(raw: NewCapture, collectOrphans: Boolean = true): CaptureResult {
        // a fact that waited in the sealed inbox while Engram was locked (D439): remembered, not kept as a note
        raw.fact?.let { f ->
            val r = facts.remember(f)
            audit.log(raw.actor, AuditAction.REMEMBER, AuditAction.WRITE_CLASS, AuditAction.rememberDetail(r, queued = true), if (r is RememberResult.Stored) 1 else 0)
            return when (r) {
                is RememberResult.Stored -> CaptureResult.Stored(r.id, "")
                is RememberResult.Refused -> CaptureResult.Refused(r.reason.wire)
            }
        }
        // a to-do, a tick or a session that waited in the sealed inbox (D441): filed as the Link files one, not kept as a note
        raw.todo?.let { t ->
            val r = linkTodos.add(t)
            audit.log(raw.actor, AuditAction.TODO_ADD, AuditAction.WRITE_CLASS, AuditAction.todoDetail(r, queued = true), if (r is TodoResult.Stored) 1 else 0)
            return when (r) {
                is TodoResult.Stored -> CaptureResult.Stored(r.id, "")
                is TodoResult.Refused -> CaptureResult.Refused(r.reason.wire)
            }
        }
        raw.todoDone?.let { d ->
            val ok = linkTodos.done(d.id)
            audit.log(raw.actor, AuditAction.TODO_DONE, AuditAction.WRITE_CLASS, if (ok) "done (waited while locked)" else "not found (waited while locked)", if (ok) 1 else 0)
            return if (ok) CaptureResult.Stored(d.id, "") else CaptureResult.Refused(NOT_FOUND)
        }
        raw.session?.let { s ->
            val r = linkTodos.session(s)
            audit.log(raw.actor, AuditAction.SESSION, AuditAction.WRITE_CLASS, AuditAction.sessionDetail(r, queued = true), if (r is SessionResult.Stored) 1 else 0)
            return when (r) {
                is SessionResult.Stored -> CaptureResult.Stored(r.id, "")
                is SessionResult.Refused -> CaptureResult.Refused(r.reason.wire)
                SessionResult.Forgotten -> CaptureResult.Refused(FORGOTTEN)
            }
        }
        return captureImpl(raw, collectOrphans, checkConsent = true)
    }

    /**
     * A note Engram makes for another app's to-dos or session (D441): from the Link, so no capture switch is asked. With [honourTombstone]
     * false a key the person forgot does not stop it (an app's "AI to-dos" note holds nothing of its own).
     */
    internal fun captureNote(c: NewCapture, honourTombstone: Boolean): CaptureResult {
        require(c.source == CaptureSource.LINK && c.todo == null && c.session == null && c.todoDone == null && c.fact == null)
        return captureImpl(c, collectOrphans = true, checkConsent = false, honourTombstone = honourTombstone)
    }

    /**
     * The part of a stay the person kept when they deleted an hour out of its middle (D144): not new data from a source, so it does
     * not need the source to be on (deleting is offered with the source off too).
     */
    internal fun captureKeptPart(c: NewCapture): CaptureResult {
        require(c.source == CaptureSource.PLACES && c.kind == ItemKind.STAY)
        return captureImpl(c, collectOrphans = false, checkConsent = false)
    }

    private fun captureImpl(raw: NewCapture, collectOrphans: Boolean, checkConsent: Boolean, honourTombstone: Boolean = true): CaptureResult = synchronized(lock) {
        // one huge item must not make every list and search fail (a cursor window is about 2 MB); names and keys a source sends are
        // bounded too, so whatever is stored also passes the checks of a restore
        val c = raw.copy(
            text = raw.text.take(MAX_TEXT_CHARS), title = raw.title.take(MAX_TITLE_CHARS),
            sender = raw.sender?.take(MAX_NAME_CHARS), app = raw.app?.take(MAX_NAME_CHARS), thread = raw.thread?.take(MAX_NAME_CHARS),
            sourceKey = raw.sourceKey?.let(::boundedKey), attachTo = raw.attachTo?.let(::boundedKey),
        )
        val needed = consentKeysOf(c)
        val consentKey = needed?.last() ?: c.source.wire
        if (checkConsent && c.source != CaptureSource.IMPORT && c.source != CaptureSource.LINK && (needed == null || needed.any { !consents.isEnabled(it) })) {
            audit.log(c.actor, "capture_refused", c.source.wire, "source is off")
            return CaptureResult.Refused("${c.source.label} is off")
        }
        if (c.sourceKey != null) {
            // forgotten one by one earlier: the source sending it again does not bring it back (and is not worth an audit line each time)
            if (honourTombstone && tombstoned(c.source, c.sourceKey)) return CaptureResult.Refused(FORGOTTEN)
            val existing = db.queryOne("SELECT id, source_hash FROM items WHERE source = ? AND source_key = ?", listOf(c.source.wire, c.sourceKey)) { it.getString(0) to it.getStringOrNull(1) }
            if (existing != null) return updateFromSource(existing.first, existing.second, c, consentKey, collectOrphans)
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
                    "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, event_id, source_key, source_hash, type) " +
                        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    listOf(itemId, c.kind.wire, c.source.wire, c.createdAt, now(), c.title, c.text, c.dueAt, sens.wire, c.direction.name.lowercase(), c.sender, c.app, c.thread, eventId,
                        c.sourceKey, c.sourceKey?.let { fingerprint(c) }, typeOf(c).wire),
                )
                for (a in keptFiles(c)) {
                    val attId = Ids.new(now())
                    val dek = Aead.randomBytes(32)
                    val blobName = Ids.new(now())
                    written.add(blobName)
                    blobs.writeWith(blobName) { out -> StreamAead.encrypt(dek, a.bytes.inputStream(), out) }
                    db.execute(
                        "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
                        listOf(attId, itemId, a.kind, a.mime, a.bytes.size.toLong(), blobName, Aead.seal(keys.files, dek, attId.toByteArray()), now()),
                    )
                    // a voice note without text waits for transcription
                    if (a.kind == "audio" && c.text.isBlank()) {
                        db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(now()), itemId, "transcribe", now()))
                    }
                }
                // a picture waits for OCR (one job per item, whatever the number of pictures; it never runs during the capture itself)
                if (c.attachments.any { it.kind == "image" }) {
                    db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(now()), itemId, JOB_OCR, now()))
                }
                db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, '' FROM items WHERE id = ?", listOf(itemId))
                // calls and stays never reach the people graph (D142): a name there would be shared with every other item that names
                // the same person, and from there with other apps
                if (!LocalOnly.isLocalOnly(c.kind, c.source)) {
                    for (p in c.people) graph.mention(itemId, "person", p, 0.9f, null, "user")
                    if (!c.sender.isNullOrBlank()) graph.mention(itemId, "person", c.sender, 0.95f, null, "sender")
                }
                writeSourceFacts(itemId, c)
                local.write(itemId, c)
                origins.atCapture(itemId, c)
                analyze(itemId)
                audit.log(c.actor, "write", sens.wire, c.source.wire, 1)
                metrics.bump(Metrics.QUIET)
            }
        } catch (e: Throwable) {
            written.forEach { runCatching { blobs.delete(it) } }
            throw e
        }
        runCatching { cards.refreshForItem(itemId) } // derived work after the commit never turns a stored capture into an error
        // a note written for a screenshot joins it, now or when the screenshot comes (D320); a screenshot takes the notes that waited
        // (the note is stored: a failure here leaves it on its own and must never fail the capture, which a drain would file again)
        if (c.attachTo != null && c.source != CaptureSource.SCREENSHOT) {
            runCatching { shotNotes.afterNote(itemId, c.attachTo) }.getOrNull()?.let { (shot, update) -> return CaptureResult.Stored(shot, update, CaptureResult.Change.UPDATED) }
        }
        if (c.source == CaptureSource.SCREENSHOT && c.sourceKey != null) runCatching { shotNotes.afterShot(itemId, c.sourceKey) }
        CaptureResult.Stored(itemId, eventId)
    }

    /**
     * A source sent again something it sent before (the same calendar instance). Nothing changes when it says the same as last time;
     * otherwise the item's title, text, due time and source facts are replaced, its sensitivity stays as it is (a lowering by the person included) unless the new text looks more private, the event log gets an
     * "update" entry, and the item is analysed again (the user's corrections of extracted facts are kept, as in [analyze]).
     */
    private fun updateFromSource(itemId: String, oldHash: String?, c: NewCapture, consentKey: String, collectOrphans: Boolean): CaptureResult {
        val hash = fingerprint(c)
        if (hash == oldHash) return CaptureResult.Stored(itemId, "", CaptureResult.Change.UNCHANGED)
        val eventId = Ids.new(now())
        db.transaction {
            val old = getItemInternal(itemId) ?: return@transaction
            // the person may have lowered it by hand: that stands unless the new text looks more private than the old one did
            val before = SensitivityRules.classify(old.text + " " + old.title, Sensitivity.PERSONAL)
            val after = c.sensitivity ?: SensitivityRules.classify(c.text + " " + c.title, Sensitivity.PERSONAL)
            val sens = if (after.ordinal > before.ordinal) Sensitivity.max(old.sensitivity, after) else old.sensitivity
            db.execute(
                "INSERT INTO events(id, ts, source, kind, sensitivity, consent, app, item_id) VALUES(?,?,?,?,?,?,?,?)",
                listOf(eventId, now(), c.source.wire, "update", sens.wire, consents.consentRef(consentKey), c.app, itemId),
            )
            db.execute(
                "UPDATE items SET title = ?, text = ?, due_at = ?, sensitivity = ?, updated_at = ?, source_hash = ? WHERE id = ?",
                listOf(c.title, c.text, c.dueAt, sens.wire, now(), hash, itemId),
            )
            writeSourceFacts(itemId, c)
            local.write(itemId, c)
            if (collectOrphans) graph.collectOrphans() // an attendee who left the event and is named nowhere else
            analyze(itemId)
            audit.log(c.actor, "update", sens.wire, c.source.wire, 1)
        }
        runCatching { cards.refreshForItem(itemId) }
        return CaptureResult.Stored(itemId, eventId, CaptureResult.Change.UPDATED)
    }

    /**
     * Facts the source itself states (a calendar event's start, end, place and attendees), stored as an extraction of kind `booking`
     * with [SOURCE_CALENDAR] as its extractor, so re-running the rules does not drop them and a correction by the user is kept.
     */
    private fun writeSourceFacts(itemId: String, c: NewCapture) {
        val e = c.event ?: return
        val how = SOURCE_CALENDAR
        db.execute("DELETE FROM extractions WHERE item_id = ? AND extractor = ? AND user_state = 'auto'", listOf(itemId, how))
        db.execute("DELETE FROM links WHERE item_id = ? AND how = ? AND user_state = 'auto'", listOf(itemId, how))
        if (db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND extractor = ? AND user_state != 'auto'", listOf(itemId, how)) > 0) return
        val attrs = linkedMapOf(
            BookingAttrs.TYPE to "event",
            BookingAttrs.START to e.start.toString(),
            EventAttrs.END to e.end.toString(),
            DateAttrs.START_PRECISION to if (e.allDay) Precision.DAY else Precision.TIME,
            EventAttrs.ALL_DAY to e.allDay.toString(),
            EventAttrs.CALENDAR to e.calendarId,
        )
        if (e.location.isNotBlank()) attrs[EventAttrs.LOCATION] = e.location
        if (e.attendees.isNotEmpty()) attrs[EventAttrs.ATTENDEES] = e.attendees.joinToString("; ")
        val extractionId = Ids.new(now())
        db.execute(
            "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, attrs, created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            listOf(extractionId, itemId, "booking", c.title.ifBlank { e.location }.ifBlank { "event" }, 0, 0, 1.0, how, e.start,
                JsonObject(attrs.mapValues { JsonPrimitive(it.value) }).toString(), now()),
        )
        // a name is a person; an address alone is not shown as one
        for (a in e.attendees) if (a.isNotBlank() && '@' !in a) graph.mention(itemId, "person", a, 0.9f, extractionId, how)
    }

    /** The type a capture is kept with (D425): from its source, kind and the files it keeps (a preview does not count). */
    private fun typeOf(c: NewCapture): NoteType = c.type ?: NoteType.derive(c.kind.wire, c.source.wire, keptFiles(c).filter { it.kind != ShotFiles.THUMB }.map { it.mime })

    /**
     * The files of a capture that are kept: all of them, except a screenshot preview (D192) that is not one: a preview comes only with a
     * screenshot, is a small picture, and comes once.
     */
    private fun keptFiles(c: NewCapture): List<io.github.namanwtf.engram.core.model.NewAttachment> {
        var thumbs = 0
        return c.attachments.filter { a ->
            a.kind != ShotFiles.THUMB || (c.source == CaptureSource.SCREENSHOT && a.mime.startsWith("image/") && a.mime.length <= 127 &&
                a.bytes.isNotEmpty() && a.bytes.size <= ShotFiles.MAX_THUMB_BYTES && thumbs++ == 0)
        }
    }

    /** True when an item with this source key was forgotten on its own (see [Forgetter.forgetItems]). */
    internal fun tombstoned(source: CaptureSource, sourceKey: String): Boolean =
        db.count("SELECT COUNT(*) FROM source_tombstones WHERE source = ? AND key_hash = ?", listOf(source.wire, keyHash(sourceKey))) > 0

    /** What a source said about an item, in one string, so a re-import that says the same thing again changes nothing. */
    private fun fingerprint(c: NewCapture): String {
        val e = c.event
        val parts = listOf(c.kind.wire, c.title, c.text, c.dueAt?.toString() ?: "", c.sensitivity?.wire ?: "",
            e?.let { listOf(it.calendarId, it.eventId, it.start, it.end, it.allDay, it.location, it.attendees.joinToString("\u0001")).joinToString("\u0002") } ?: "",
            c.call?.let { listOf(it.number, it.name ?: "", it.type.wire, it.startedAt, it.durationS).joinToString("\u0002") } ?: "",
            c.stay?.let { listOf(it.lat, it.lon, it.accuracyM, it.arrivedAt, it.leftAt).joinToString("\u0002") } ?: "")
        val d = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    /**
     * When something last came in, from the event log: by source ("notification") and by consent key ("notification:com.example",
     * "calendar:3"). Forgotten items take their event-log entries with them, so their times are gone too.
     */
    fun lastCaptured(): Map<String, Long> = synchronized(lock) {
        val out = HashMap<String, Long>()
        db.query("SELECT source, consent, MAX(ts) FROM events GROUP BY source, consent") { Triple(it.getString(0), it.getString(1), it.getLong(2)) }.forEach { (src, consent, ts) ->
            out.merge(src, ts, ::maxOf)
            out.merge(consent.removePrefix("consent:").substringBeforeLast('@'), ts, ::maxOf)
        }
        out
    }

    /**
     * Rebuilds what is derived from an item's current text. Atom writes its title, summary and to-dos (D418): the item is queued for
     * that first, whatever the rules find, and until Atom answers it has only its plain first line ([PlainTitle]). The extraction rules
     * still run, for the features built on what they find (cards, the calendar and people); their
     * facts no longer make the item's title, summary or to-dos, nor go into its full-text row. The user's corrections are kept: a
     * rejected extraction is not added again, a confirmed or corrected one is not touched.
     */
    fun analyze(itemId: String) = synchronized(lock) {
        db.transaction {
            val item = getItemInternal(itemId) ?: return@transaction
            // calls and stays are what their source said, not text to read (D142): no rule runs on them, nothing goes to Atom
            if (LocalOnly.isLocalOnly(item)) { analyzeLocal(item); return@transaction }
            // Atom's digest (D391, D418): asked for straight away, from the words alone; one made from other words is dropped
            DigestWork.queueIn(this, item)
            val ctx = ExtractionContext(item.createdAt, zone, item.direction, item.sender, ownerWrote = OwnerWritten.of(item))
            // the text read from the item's pictures is analysed after its own text (spans index into AnalysedText.of(item))
            val text = AnalysedText.of(item)
            val found = extractor.extract(text, ctx)
            // no rule to-dos any more (D418): the rules' earlier ones that nobody touched go, the person's and Atom's stay
            graph.replaceExtractions(item, found, extractor)
            writeGist(item)
            writeFts(item, atomWords(item))
            // the vector is made as before, with the people, places, organisations and bookings found in the text
            val extra = (graph.peopleOf(itemId) + found.filter { it.kind.name in setOf("PLACE", "ORG", "BOOKING") }.map { it.value }).distinct().joinToString(" ")
            val vec = embedder.embed(titles(itemId) + " " + bodyWithRecognized(item) + " " + extra)
            db.execute(
                "INSERT INTO embeddings(item_id, model_id, dim, vec) VALUES(?,?,?,?) ON CONFLICT(item_id) DO UPDATE SET model_id = excluded.model_id, dim = excluded.dim, vec = excluded.vec",
                listOf(itemId, embedder.modelId, vec.size, VectorCodec.encode(vec)),
            )
            vectors.put(itemId, vec)
        }
    }

    /**
     * A call or a stay (D142): what its source said, not text to read. No rule runs, nothing joins the graph (no person, place or fact
     * that another item could share), no vector is made (so it never takes a place among another app's search candidates); only its own
     * full-text row, for Engram's own search, which leaves it out for every other app.
     */
    private fun analyzeLocal(item: Item) {
        db.execute("DELETE FROM extractions WHERE item_id = ? AND user_state = 'auto'", listOf(item.id))
        db.execute("DELETE FROM links WHERE item_id = ?", listOf(item.id))
        // a to-do written by hand is never the rules' to drop (the page offers none on a call or a stay, D284, but never delete one)
        db.execute("DELETE FROM commitments WHERE item_id = ? AND user_state != 'kept'", listOf(item.id))
        writeGist(item)
        DigestWork.queueIn(this, item) // never one for a call or a stay: any job is closed
        writeFts(item, "")
        db.execute("DELETE FROM embeddings WHERE item_id = ?", listOf(item.id))
        vectors.remove(item.id)
    }

    /**
     * Rebuilds an item's full-text row (the "extra" column holds what Atom wrote of it, D418) and its plain title; with [embed], its
     * vector too (from the people, places, organisations and bookings found in it, as before).
     */
    internal fun refreshFts(itemId: String, embed: Boolean = true) {
        getItemInternal(itemId)?.takeIf { LocalOnly.isLocalOnly(it) }?.let { analyzeLocal(it); return }
        val item = getItemInternal(itemId) ?: return
        writeGist(item)
        writeFts(item, atomWords(item))
        if (!embed) return
        val extra = (graph.peopleOf(itemId) + db.query("SELECT value FROM extractions WHERE item_id = ? AND kind IN ('place','org','booking') AND user_state != 'rejected'", listOf(itemId)) { it.getString(0) })
            .distinct().joinToString(" ")
        val vec = embedder.embed(titles(itemId) + " " + bodyWithRecognized(item) + " " + extra)
        db.execute("UPDATE embeddings SET dim = ?, vec = ? WHERE item_id = ?", listOf(vec.size, VectorCodec.encode(vec), itemId))
        vectors.put(itemId, vec)
    }

    /**
     * Atom's digest of an item was written or dropped (D418): its full-text row follows, so a search finds what Atom wrote. The
     * vector is left as it is. Nothing for a call or a stay (Atom never has one).
     */
    internal fun indexDigest(itemId: String) {
        val item = getItemInternal(itemId)?.takeUnless { LocalOnly.isLocalOnly(it) } ?: return
        writeFts(item, atomWords(item))
    }

    /**
     * What Atom wrote of an item, for its full-text row: the title and summary of its current digest and the to-dos Atom gave it that
     * the person did not reject. Empty for an item Atom may not have (sensitive, a call or a stay), whatever is left of it: a to-do of
     * Atom's the person ticked stays theirs when the item turns sensitive, but its words leave the index with the digest at once.
     */
    private fun atomWords(item: Item): String {
        if (item.sensitivity == Sensitivity.SENSITIVE || LocalOnly.isLocalOnly(item)) return ""
        val itemId = item.id
        val digest = db.queryOne("SELECT title || ' ' || summary FROM digests WHERE item_id = ? AND template_v = ?", listOf(itemId, AiTemplates.DIGEST_V)) { it.getString(0) }
        val todos = db.query(
            "SELECT what FROM commitments WHERE item_id = ? AND origin = ? AND user_state != ?", listOf(itemId, CommitmentOrigin.ATOM.wire, UserState.REJECTED.wire),
        ) { it.getString(0) }
        return (listOfNotNull(digest) + todos).joinToString(" ").trim()
    }

    /** The item's body as indexed: its own text, then the text read from its pictures. */
    private fun bodyWithRecognized(item: Item): String = AnalysedText.of("", item.text, item.recognized.map { it.text })

    /**
     * Replaces the item's full-text row; the "text" column carries the text read from its pictures too, so a search finds it there, the
     * "title" column the person's title and summary and the plain title (a summary the rules wrote before D418 too, until the item is
     * analysed again), and [extra] what Atom wrote of it ([atomWords]).
     */
    private fun writeFts(item: Item, extra: String) {
        db.execute("DELETE FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(item.id))
        db.execute(
            "INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title || ' ' || auto_title || ' ' || auto_summary || ' ' || COALESCE(summary, ''), ?, ? FROM items WHERE id = ?",
            listOf(bodyWithRecognized(item), extra, item.id),
        )
    }

    /** Every title and summary of an item, for the full-text row and the vector. */
    private fun titles(itemId: String): String =
        db.queryOne("SELECT title || ' ' || auto_title || ' ' || auto_summary || ' ' || COALESCE(summary, '') FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) }.orEmpty()

    /**
     * Writes the item's plain title ([PlainTitle], D418) and clears what the rules wrote before: no rule makes a title or summary now,
     * Atom does. A call or a stay keeps none (its own card says what it is). The person's own title and summary are never touched.
     */
    private fun writeGist(item: Item) {
        val title = if (LocalOnly.isLocalOnly(item)) "" else PlainTitle.of(item)
        db.execute("UPDATE items SET auto_title = ?, auto_summary = '', gist_v = ? WHERE id = ?", listOf(title, GistRules.VERSION, item.id))
        if (!LocalOnly.isLocalOnly(item)) graph.hideCodesInTodos(item) // to-dos stored by older rules may hold a code (D411)
    }

    /** After a fact was confirmed, rejected or restored: the title may have come from it. Rebuilds the gist and the full-text row. */
    fun refreshGist(itemId: String) = synchronized(lock) {
        db.transaction {
            refreshFts(itemId)
        }
    }

    /**
     * Gives up to [limit] items made before the gist rules (or by an older version of them) a title and summary, newest first, from the
     * facts already stored (the rules that find them are not run again). The store's lock is held for one item at a time, so a capture
     * or a screen waits for one item at most; the app calls this in the background after an unlock until it returns 0. Returns how
     * many were done.
     */
    fun backfillGists(limit: Int = GIST_BATCH): Int {
        val ids = synchronized(lock) { db.query("SELECT id FROM items WHERE gist_v < ? ORDER BY created_at DESC LIMIT ?", listOf(GistRules.VERSION, limit)) { it.getString(0) } }
        var done = 0
        for (id in ids) synchronized(lock) {
            // the word index follows the new title; the vectors are left as they are (a model run per item would be slow)
            if (db.count("SELECT COUNT(*) FROM items WHERE id = ? AND gist_v < ?", listOf(id, GistRules.VERSION)) == 0L) return@synchronized // forgotten or done meanwhile
            db.transaction { refreshFts(id, embed = false) }
            done++
        }
        return done
    }

    /**
     * Stores the text OCR read from one picture of an item (replacing an earlier reading of the same picture), marks the item's OCR job
     * done, and then does what an edit of the text does: sensitivity is raised if the new text looks private (an OTP in a screenshot is
     * only known once it is read), the rules run again over title + text + read text, and the full-text row, the vector and the cards
     * follow. Blank [text] is kept as a reading with no text: the picture was read and held nothing, so it is not read again (after a
     * restore either); search, analysis and the item's readings ([Item.recognized]) leave it out. Returns false when the item is gone.
     */
    fun setImageText(itemId: String, attachmentId: String?, text: String, confidence: Float, modelId: String): Boolean = synchronized(lock) {
        val ok = db.transaction {
            if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(itemId)) == 0L) return@transaction false
            if (attachmentId != null) db.execute("DELETE FROM recognized_text WHERE item_id = ? AND kind = ? AND attachment_id = ?", listOf(itemId, KIND_OCR, attachmentId))
            else db.execute("DELETE FROM recognized_text WHERE item_id = ? AND kind = ? AND attachment_id IS NULL", listOf(itemId, KIND_OCR))
            val clean = text.trim().take(MAX_TEXT_CHARS)
            db.execute(
                "INSERT INTO recognized_text(id, item_id, attachment_id, kind, text, confidence, model_id, created_at) VALUES(?,?,?,?,?,?,?,?)",
                listOf(Ids.new(now()), itemId, attachmentId, KIND_OCR, clean, confidence.toDouble().coerceIn(0.0, 1.0), modelId.take(MAX_MODEL_CHARS), now()),
            )
            db.execute("UPDATE items SET updated_at = ? WHERE id = ?", listOf(now(), itemId))
            db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = ?", listOf(itemId, JOB_OCR))
            origins.fromScreen(itemId) // the address a screenshot shows, if any, is its way back (D426)
            reclassify(itemId)
            analyze(itemId)
            true
        }
        if (ok) runCatching { cards.refreshForItem(itemId) }
        ok
    }

    /** The readings of an item's pictures that found text (a picture read with nothing on it is not listed). */
    fun recognizedText(itemId: String): List<RecognizedText> = synchronized(lock) { recognizedInternal(itemId) }

    private fun recognizedInternal(itemId: String): List<RecognizedText> = db.query(
        "SELECT id, item_id, attachment_id, kind, text, confidence, model_id, created_at FROM recognized_text WHERE item_id = ? AND text != '' ORDER BY attachment_id, id",
        listOf(itemId),
    ) { RecognizedText(it.getString(0), it.getString(1), it.getStringOrNull(2), it.getString(3), it.getString(4), it.getDouble(5).toFloat(), it.getString(6), it.getLong(7)) }

    /**
     * Stores the transcript of a voice note: it becomes the item's text (replacing an earlier automatic transcript), and everything
     * derived from text is rebuilt (full text, vector, extraction, sensitivity, cards). Changes nothing but the job when the person has
     * already written or corrected the text by hand ([TranscriptWrite.KEPT_CORRECTION]: a corrected transcript, or text on a voice note
     * that has no transcript yet), or when the item or its audio is gone ([TranscriptWrite.GONE]: forgotten while the model ran).
     */
    fun setTranscript(itemId: String, attachmentId: String, text: String, modelId: String, language: String, confidence: Float): TranscriptWrite = synchronized(lock) {
        val result = db.transaction {
            val item = getItemInternal(itemId) ?: return@transaction TranscriptWrite.GONE
            if (db.count("SELECT COUNT(*) FROM attachments WHERE id = ? AND item_id = ?", listOf(attachmentId, itemId)) == 0L) return@transaction TranscriptWrite.GONE
            db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = 'transcribe'", listOf(itemId))
            val existing = transcriptOfInternal(itemId)
            if (existing?.userState == UserState.CORRECTED) return@transaction TranscriptWrite.KEPT_CORRECTION
            // no transcript yet but text: the person's own words, never replaced by the model's
            if (existing == null && item.text.isNotBlank()) return@transaction TranscriptWrite.KEPT_CORRECTION
            db.execute(
                "INSERT INTO transcripts(item_id, attachment_id, model_id, language, confidence, created_at, updated_at, user_state) VALUES(?,?,?,?,?,?,?,'auto') " +
                    "ON CONFLICT(item_id) DO UPDATE SET attachment_id = excluded.attachment_id, model_id = excluded.model_id, language = excluded.language, " +
                    "confidence = excluded.confidence, updated_at = excluded.updated_at, user_state = 'auto'",
                listOf(itemId, attachmentId, modelId.take(MAX_MODEL_CHARS), language.take(MAX_LANGUAGE_CHARS), confidence.toDouble().coerceIn(0.0, 1.0), now(), now()),
            )
            db.execute("UPDATE items SET text = ?, updated_at = ? WHERE id = ?", listOf(text.take(MAX_TEXT_CHARS), now(), itemId))
            reclassify(itemId)
            analyze(itemId)
            TranscriptWrite.STORED
        }
        if (result == TranscriptWrite.STORED) runCatching { cards.refreshForItem(itemId) }
        result
    }

    /** The person edited a voice note's transcript: the text is theirs from now on (a later run will not replace it). */
    fun correctTranscript(itemId: String, text: String) = updateItem(itemId, text = text)

    fun transcriptOf(itemId: String): TranscriptInfo? = synchronized(lock) { transcriptOfInternal(itemId) }

    private fun transcriptOfInternal(itemId: String): TranscriptInfo? = db.queryOne(
        "SELECT item_id, attachment_id, model_id, language, confidence, created_at, updated_at, user_state FROM transcripts WHERE item_id = ?", listOf(itemId),
    ) { TranscriptInfo(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getDouble(4).toFloat(), it.getLong(5), it.getLong(6), UserState.parse(it.getString(7))) }

    /** The state of an item's job of [kind] ("pending", "done", "failed"), or null when there is none. */
    fun jobState(itemId: String, kind: String): String? = synchronized(lock) {
        db.queryOne("SELECT state FROM jobs WHERE item_id = ? AND kind = ? ORDER BY created_at DESC", listOf(itemId, kind)) { it.getString(0) }
    }

    /**
     * Puts an item's job of [kind] back in the queue with its tries reset (or queues one), for "Transcribe now": the person asked for
     * one more go, even after it gave up.
     */
    fun requeueJob(itemId: String, kind: String) = synchronized(lock) {
        db.transaction {
            if (db.execute("UPDATE jobs SET state = 'pending', attempts = 0, last_error = NULL WHERE item_id = ? AND kind = ?", listOf(itemId, kind)) == 0 && getItemInternal(itemId) != null) {
                db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES(?,?,?,?)", listOf(Ids.new(now()), itemId, kind, now()))
            }
        }
    }

    /**
     * Counts a try of an item's job of [kind] and commits it **before** the work starts, so a try that kills the process (a native crash,
     * the low-memory killer) still counts. Returns the number of this try, or null when [maxAttempts] tries have already been made (the
     * job is then marked failed and is not tried again until it is requeued) or when the item is gone. Queues the job if the item has
     * none.
     */
    fun beginJob(itemId: String, kind: String, maxAttempts: Int): Int? = synchronized(lock) {
        db.transaction {
            // forgotten while the model loaded: queue nothing (a job row for a missing item would be re-armed for ever)
            if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(itemId)) == 0L) return@transaction null
            val attempts = db.queryOne("SELECT attempts FROM jobs WHERE item_id = ? AND kind = ? ORDER BY created_at DESC", listOf(itemId, kind)) { it.getInt(0) }
            if (attempts == null) {
                db.execute("INSERT INTO jobs(id, item_id, kind, created_at, attempts) VALUES(?,?,?,?,1)", listOf(Ids.new(now()), itemId, kind, now()))
                return@transaction 1
            }
            if (attempts >= maxAttempts) {
                db.execute("UPDATE jobs SET state = 'failed', last_error = ? WHERE item_id = ? AND kind = ?", listOf("gave up after $attempts tries", itemId, kind))
                return@transaction null
            }
            db.execute("UPDATE jobs SET attempts = attempts + 1 WHERE item_id = ? AND kind = ?", listOf(itemId, kind))
            attempts + 1
        }
    }

    /** Takes back the try counted by [beginJob] when the work was stopped from outside (the memory locked, the charger came out). */
    fun refundJobAttempt(itemId: String, kind: String) = synchronized(lock) {
        db.execute("UPDATE jobs SET attempts = MAX(0, attempts - 1) WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(itemId, kind))
    }

    /** How many tries an item's job of [kind] has had (0 when there is none). */
    fun jobAttempts(itemId: String, kind: String): Int = synchronized(lock) {
        db.queryOne("SELECT attempts FROM jobs WHERE item_id = ? AND kind = ? ORDER BY created_at DESC", listOf(itemId, kind)) { it.getInt(0) } ?: 0
    }

    /** Closes an item's job of [kind] without a result (nothing left to do for it), so it is not picked up again. */
    fun closeJob(itemId: String, kind: String) = synchronized(lock) {
        db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = ? AND state != 'done'", listOf(itemId, kind))
    }

    /**
     * Records the error of a try already counted by [beginJob]. The job stays pending, to be tried again, until it has had
     * [maxAttempts] tries; then it is marked failed. Returns true when it was marked failed.
     */
    fun jobError(itemId: String, kind: String, error: String, maxAttempts: Int): Boolean = synchronized(lock) {
        db.transaction {
            db.execute("UPDATE jobs SET last_error = ? WHERE item_id = ? AND kind = ?", listOf(error.take(200), itemId, kind))
            db.execute("UPDATE jobs SET state = 'failed' WHERE item_id = ? AND kind = ? AND attempts >= ?", listOf(itemId, kind, maxAttempts)) > 0
        }
    }

    /** Marks a job failed. [countAttempt] false when the try was already counted by [beginJob]. */
    fun failJob(itemId: String, jobKind: String, error: String, countAttempt: Boolean = true) = synchronized(lock) {
        val inc = if (countAttempt) ", attempts = attempts + 1" else ""
        db.execute("UPDATE jobs SET state = 'failed'$inc, last_error = ? WHERE item_id = ? AND kind = ?", listOf(error.take(200), itemId, jobKind))
    }

    /** (itemId, kind) pairs waiting for OCR or transcription. */
    fun pendingJobs(kind: String? = null): List<Pair<String, String>> = synchronized(lock) {
        db.query(
            "SELECT item_id, kind FROM jobs WHERE state = 'pending'" + (if (kind != null) " AND kind = ?" else "") + " ORDER BY created_at",
            if (kind != null) listOf(kind) else emptyList(),
        ) { it.getString(0) to it.getString(1) }
    }

    /** True when any [kind] job is waiting (cheaper than [pendingJobs] for "should the charging job be armed"). */
    fun hasPendingJobs(kind: String): Boolean = synchronized(lock) {
        db.count("SELECT COUNT(*) FROM (SELECT 1 FROM jobs WHERE kind = ? AND state = 'pending' LIMIT 1)", listOf(kind)) > 0
    }

    /** True while [itemId] has a [kind] job waiting. */
    fun isJobPending(itemId: String, kind: String): Boolean = synchronized(lock) {
        db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(itemId, kind)) > 0
    }

    /**
     * Counts a failed try of a job that may work later (a picture too large for the memory free right now): it stays pending until it
     * has failed [maxAttempts] times, then it is marked failed. Returns true while it is still pending.
     */
    fun retryJob(itemId: String, jobKind: String, error: String, maxAttempts: Int): Boolean = synchronized(lock) {
        db.transaction {
            db.execute("UPDATE jobs SET attempts = attempts + 1, last_error = ? WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(error.take(200), itemId, jobKind))
            db.execute("UPDATE jobs SET state = 'failed' WHERE item_id = ? AND kind = ? AND state = 'pending' AND attempts >= ?", listOf(itemId, jobKind, maxAttempts))
            db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ? AND kind = ? AND state = 'pending'", listOf(itemId, jobKind)) > 0
        }
    }

    /**
     * Failed jobs (of [kind], or of every kind) are tried again, from zero attempts: for example after a new model was installed. Never
     * the `preview` mark of a picture that cannot be decoded (D192): it is not work to run.
     */
    fun requeueFailedJobs(kind: String? = null) = synchronized(lock) {
        if (kind == null) db.execute("UPDATE jobs SET state = 'pending', attempts = 0 WHERE state = 'failed' AND kind != 'preview'")
        else db.execute("UPDATE jobs SET state = 'pending', attempts = 0 WHERE state = 'failed' AND kind = ? AND kind != 'preview'", listOf(kind))
    }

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

    /** Active, non-sensitive calendar events whose start ([due_at]) falls in [from, until), earliest first: the Home "Today" plan (D454). */
    fun eventsBetween(from: Long, until: Long, limit: Int): List<Item> = synchronized(lock) {
        db.query(
            "SELECT $ITEM_COLS FROM items WHERE state = 'active' AND sensitivity != 'sensitive' AND kind = 'event' " +
                "AND due_at IS NOT NULL AND due_at >= ? AND due_at < ? ORDER BY due_at ASC, rid ASC LIMIT ?",
            listOf(from, until, limit),
        ) { toItem(it) }.map { withExtras(it) }
    }

    /**
     * The section 2.4 enrichment — end, all-day flag, place and travel details — for each of [itemIds], read from its source `booking` facts
     * (the highest-confidence, non-rejected one per item). An item without such a fact is simply absent. The caller hands each to [EventSignal.of],
     * which bounds and filters it; a home or street address, a pincode or a coordinate given as a place is dropped there, never sent (D142).
     */
    fun eventExtras(itemIds: Collection<String>): Map<String, EventSignal.Extra> = synchronized(lock) {
        if (itemIds.isEmpty()) return emptyMap()
        val ids = itemIds.toList()
        val placeholders = ids.joinToString(",") { "?" }
        val out = LinkedHashMap<String, EventSignal.Extra>()
        db.query(
            "SELECT item_id, attrs FROM extractions WHERE kind = 'booking' AND user_state != '${UserState.REJECTED.wire}' " +
                "AND item_id IN ($placeholders) ORDER BY confidence DESC",
            ids,
        ) { it.getString(0) to it.getStringOrNull(1) }.forEach { (itemId, attrsStr) ->
            if (out.containsKey(itemId) || attrsStr == null) return@forEach // keep the highest-confidence booking per item
            val attrs = runCatching { Json.parseToJsonElement(attrsStr) as? JsonObject }.getOrNull() ?: return@forEach
            fun a(k: String) = (attrs[k] as? JsonPrimitive)?.content?.trim()?.ifEmpty { null }
            val number = a(BookingExtraAttrs.NUMBER)
            val details = a(BookingAttrs.TYPE)?.let { type ->
                EventSignal.Details(
                    mode = type,
                    number = number,
                    pnr = a(BookingAttrs.REF)?.takeIf { it != number },
                    from = a(BookingAttrs.FROM),
                    to = a(BookingAttrs.TO),
                )
            }
            out[itemId] = EventSignal.Extra(
                endAt = a(EventAttrs.END)?.toLongOrNull(),
                allDay = a(EventAttrs.ALL_DAY) == "true",
                place = a(EventAttrs.LOCATION),
                details = details,
            )
        }
        out
    }

    /**
     * The occurrences `memory.patterns` counts over (spec 3.7): notes and sessions by (type, title), and ticked-off to-dos by their words,
     * from [from] (inclusive) to [to] (exclusive). Never a call, a stay, an archived or a sensitive-class one — and the words decide too,
     * as they do for a to-do another app may see: a title or a to-do whose words carry a sensitive class or a secret is left out. A session
     * is flagged so its example carries its `s_` id. At most [PATTERN_SCAN] of each, newest cut off first.
     */
    fun patternOccurrences(from: Long, to: Long): PatternOccurrences = synchronized(lock) {
        val localKinds = LocalOnly.kinds.joinToString(",") { "'${it.wire}'" }
        val localSources = LocalOnly.sources.joinToString(",") { "'${it.wire}'" }
        val notes = db.query(
            "SELECT id, type, title, created_at, source, source_key FROM items " +
                "WHERE created_at >= ? AND created_at < ? AND state != 'archived' AND sensitivity != '${Sensitivity.SENSITIVE.wire}' " +
                "AND ${LocalOnly.SQL_SHAREABLE} AND title != '' ORDER BY created_at DESC LIMIT $PATTERN_SCAN",
            listOf(from, to),
        ) {
            val type = it.getString(1)
            val isSession = type == NoteType.AI_SESSION.wire && it.getString(4) == CaptureSource.LINK.wire && (it.getStringOrNull(5)?.startsWith(LinkTodos.SESSION_KEY) == true)
            RoutineFinder.NoteOcc(it.getString(0), type, it.getString(2), it.getLong(3), isSession)
        }.filter { FactRules.sensitiveClass(it.title) == null && !FactRules.holdsSecret(it.title) }
        val todos = db.query(
            "SELECT c.what, c.id, c.done_at FROM commitments c JOIN items i ON i.id = c.item_id " +
                "WHERE c.direction = 'mine' AND c.state = 'done' AND c.done_at IS NOT NULL AND c.done_at >= ? AND c.done_at < ? " +
                "AND c.user_state != '${UserState.REJECTED.wire}' AND i.state != 'archived' AND i.sensitivity != '${Sensitivity.SENSITIVE.wire}' " +
                "AND i.kind NOT IN ($localKinds) AND i.source NOT IN ($localSources) ORDER BY c.done_at DESC LIMIT $PATTERN_SCAN",
            listOf(from, to),
        ) { RoutineFinder.TodoOcc(it.getString(0), it.getString(1), it.getLong(2)) }
            .filter { FactRules.sensitiveClass(it.text) == null && !FactRules.holdsSecret(it.text) }
        PatternOccurrences(notes, todos)
    }

    /** What [patternOccurrences] returns: the note/session rows and the ticked-off to-do rows [RoutineFinder] groups and reads cadences from. */
    class PatternOccurrences(val notes: List<RoutineFinder.NoteOcc>, val todos: List<RoutineFinder.TodoOcc>)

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
    fun itemsPage(limit: Int, offset: Int, kinds: Set<ItemKind>?, since: Long?, allowed: Set<Sensitivity>, shareableOnly: Boolean = false): List<Item> = synchronized(lock) {
        if (limit <= 0 || offset < 0 || allowed.isEmpty() || (kinds != null && kinds.isEmpty())) return emptyList()
        val where = ArrayList<String>(); val args = ArrayList<Any?>()
        where += "state != 'archived'"
        where += "sensitivity IN (${allowed.joinToString(",") { "'${it.wire}'" }})"
        if (kinds != null) { where += "kind IN (${kinds.joinToString(",") { "?" }})"; kinds.forEach { args += it.wire } }
        if (since != null) { where += "created_at >= ?"; args += since }
        if (shareableOnly) where += LocalOnly.SQL_SHAREABLE
        args += limit; args += offset
        db.query("SELECT $ITEM_COLS FROM items WHERE ${where.joinToString(" AND ")} ORDER BY created_at DESC, rid DESC LIMIT ? OFFSET ?", args) { toItem(it) }.map { withExtras(it) }
    }

    fun itemCount(): Long = synchronized(lock) { db.count("SELECT COUNT(*) FROM items") }

    /**
     * The person says what kind of memory a note is (D425), from the Note screen: [NoteType.choosable] only, never on a call or a stay
     * (what they are is what made them). Sets `type_by` to the person's. False when the note is gone or the change is not allowed.
     */
    fun setType(id: String, type: NoteType): Boolean = synchronized(lock) {
        if (type !in NoteType.choosable) return false
        val item = db.queryOne("SELECT kind, source FROM items WHERE id = ?", listOf(id)) { ItemKind.parse(it.getString(0)) to CaptureSource.parse(it.getString(1)) } ?: return false
        if (LocalOnly.isLocalOnly(item.first, item.second)) return false
        db.execute("UPDATE items SET type = ?, type_by = ? WHERE id = ?", listOf(type.wire, TypeBy.PERSON.wire, id))
        true
    }

    /**
     * Pins or unpins a note (D419). Not an edit of what it says: its updated time, its analysis, its digest and its row in search stay
     * as they are. False when there is no such note.
     */
    fun setPinned(id: String, pinned: Boolean): Boolean = synchronized(lock) {
        db.execute("UPDATE items SET pinned = ? WHERE id = ?", listOf(if (pinned) 1 else 0, id))
        db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)) > 0
    }

    /** The notes the person pinned (D419), newest first, at most [limit], not archived: the top of the Memory screen. */
    fun pinnedItems(limit: Int = MAX_PINNED_SHOWN): List<Item> = synchronized(lock) {
        itemsByIds(db.query("SELECT id FROM items WHERE pinned = 1 AND state != 'archived' ORDER BY created_at DESC, rid DESC LIMIT ?", listOf(limit)) { it.getString(0) })
    }

    /** The newest [limit] notes that are not pinned, not archived (D419): the Memory screen's list under the pinned ones. */
    fun newestUnpinned(limit: Int): List<Item> = synchronized(lock) {
        itemsByIds(db.query("SELECT id FROM items WHERE pinned = 0 AND state != 'archived' ORDER BY created_at DESC, rid DESC LIMIT ?", listOf(limit)) { it.getString(0) })
    }

    fun events(limit: Int = 100): List<EventRecord> = synchronized(lock) {
        db.query("SELECT seq, id, ts, source, kind, sensitivity, consent, app, item_id FROM events ORDER BY seq DESC LIMIT ?", listOf(limit)) {
            EventRecord(it.getLong(0), it.getString(1), it.getLong(2), it.getString(3), it.getString(4), Sensitivity.parse(it.getString(5)), it.getString(6), it.getStringOrNull(7), it.getStringOrNull(8))
        }
    }

    /**
     * An attachment's decrypted bytes, decrypted from the file as a stream into one array of the recorded size (a long voice note is
     * not read whole and then copied). The caller should zero the array when done.
     */
    fun readAttachment(attachmentId: String): ByteArray? = synchronized(lock) {
        val row = db.queryOne("SELECT blob_name, wrapped_key, size FROM attachments WHERE id = ?", listOf(attachmentId)) { Triple(it.getString(0), it.getBlob(1), it.getLong(2)) } ?: return null
        val dek = Aead.open(keys.files, row.second, attachmentId.toByteArray())
        try {
            val out = SizedOutput(row.third)
            try {
                blobs.read(row.first).use { StreamAead.decrypt(dek, it.buffered(64 * 1024), out) }
            } catch (t: Throwable) { out.wipe(); throw t }
            out.bytes()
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

    /** Collects into an array of the expected size, grown (and the old copy zeroed) only if more arrives. */
    private class SizedOutput(expected: Long) : java.io.OutputStream() {
        private var buf = ByteArray(expected.coerceIn(0, Int.MAX_VALUE.toLong() - 16).toInt())
        private var n = 0
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (n + len > buf.size) { val bigger = buf.copyOf(maxOf(n + len, buf.size * 2)); buf.fill(0); buf = bigger }
            System.arraycopy(b, off, buf, n, len); n += len
        }
        fun bytes(): ByteArray = if (n == buf.size) buf else buf.copyOf(n).also { buf.fill(0) }
        fun wipe() = buf.fill(0)
    }

    /** The plaintext of one stored file; its key is unwrapped here and zeroed when the stream is closed. */
    internal fun openBlob(attachmentId: String, blobName: String, wrappedKey: ByteArray): java.io.InputStream {
        val dek = Aead.open(keys.files, wrappedKey, attachmentId.toByteArray())
        val plain = StreamAead.decryptingStream(dek, blobs.read(blobName))
        return object : java.io.FilterInputStream(plain) {
            override fun close() { try { super.close() } finally { dek.fill(0) } }
        }
    }

    /**
     * Stores a file for an existing item from a plaintext stream, under a new random key (used by restore). Bounded memory: the stream
     * is encrypted while it is read. Returns the blob name so a caller that rolls back can delete it.
     */
    internal fun storeBlob(attachmentId: String, itemId: String, kind: String, mime: String, size: Long, createdAt: Long, plain: java.io.InputStream, written: MutableList<String>) {
        val dek = Aead.randomBytes(32)
        val blobName = Ids.new(now())
        try {
            written += blobName
            blobs.write(blobName, StreamAead.encryptingStream(dek, plain))
            db.execute(
                "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
                listOf(attachmentId, itemId, kind, mime, size, blobName, Aead.seal(keys.files, dek, attachmentId.toByteArray()), createdAt),
            )
        } finally { dek.fill(0) }
    }

    internal fun deleteBlob(name: String) { runCatching { blobs.delete(name) } }

    /** True when the encrypted file [name] is there (read only; for the retention's check of a preview, D427). */
    internal fun blobExists(name: String): Boolean = runCatching { blobs.exists(name) }.getOrDefault(false)

    /**
     * The person's edits. [summary]: their own one-line summary; blank removes it (the rules' summary shows again). Their title and
     * summary are corrections: the rules never write those columns.
     */
    fun updateItem(id: String, title: String? = null, text: String? = null, sensitivity: Sensitivity? = null, dueAt: Long? = null, clearDue: Boolean = false, summary: String? = null) = synchronized(lock) {
        db.transaction {
            if (title != null) db.execute("UPDATE items SET title = ?, updated_at = ? WHERE id = ?", listOf(title.take(MAX_TITLE_CHARS), now(), id))
            if (summary != null) db.execute("UPDATE items SET summary = ?, updated_at = ? WHERE id = ?", listOf(summary.trim().take(MAX_TITLE_CHARS).ifEmpty { null }, now(), id))
            val before = if (text != null) db.queryOne("SELECT text, kind FROM items WHERE id = ?", listOf(id)) { it.getString(0) to it.getString(1) } else null
            val newText = text?.take(MAX_TEXT_CHARS)
            // only a real change to the text counts: saving the edit dialog with just a new title must not touch the transcript or its job
            val textChanged = newText != null && before != null && newText != before.first
            if (textChanged) {
                db.execute("UPDATE items SET text = ?, updated_at = ? WHERE id = ?", listOf(newText, now(), id))
                // the person's own words: a transcript they edited is never replaced by a later run. Words written on a voice note before
                // its first transcript are theirs too (they get a 'corrected' record with no model, and the waiting transcription is
                // dropped), but only when there are words: an empty text is not a correction (D62).
                val hasTranscript = db.count("SELECT COUNT(*) FROM transcripts WHERE item_id = ?", listOf(id)) > 0
                // a screenshot that a voice note joined (D320) has the same recording and transcript
                val voice = before!!.second == ItemKind.VOICE.wire || db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'audio'", listOf(id)) > 0
                if (voice && (hasTranscript || newText!!.isNotBlank())) {
                    db.execute(
                        "INSERT INTO transcripts(item_id, attachment_id, model_id, language, confidence, created_at, updated_at, user_state) " +
                            "SELECT i.id, COALESCE((SELECT a.id FROM attachments a WHERE a.item_id = i.id AND a.kind = 'audio' ORDER BY a.created_at LIMIT 1), ''), " +
                            "'', '', 0, ?, ?, 'corrected' FROM items i WHERE i.id = ? " +
                            "ON CONFLICT(item_id) DO UPDATE SET user_state = 'corrected', updated_at = excluded.updated_at",
                        listOf(now(), now(), id),
                    )
                    db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND kind = 'transcribe' AND state != 'done'", listOf(id))
                }
            }
            if (sensitivity != null) db.execute("UPDATE items SET sensitivity = ?, updated_at = ? WHERE id = ?", listOf(sensitivity.wire, now(), id))
            if (dueAt != null) db.execute("UPDATE items SET due_at = ?, updated_at = ? WHERE id = ?", listOf(dueAt, now(), id))
            if (clearDue) db.execute("UPDATE items SET due_at = NULL, updated_at = ? WHERE id = ?", listOf(now(), id))
            if (sensitivity == null && (title != null || textChanged)) reclassify(id)
            if (title != null || textChanged) analyze(id) else if (summary != null) refreshFts(id)
            // a sensitivity set by hand: an item marked sensitive keeps nothing of Atom's and waits for nothing (D391); one marked back
            // waits for a digest again
            if (sensitivity != null && title == null && !textChanged) getItemInternal(id)?.let { DigestWork.queueIn(this, it); indexDigest(id) }
        }
        cards.refreshForItem(id)
    }

    /** Raises (never lowers) an item's sensitivity when its text now looks private. The user can still set it by hand. */
    internal fun reclassify(id: String) {
        val i = getItemInternal(id) ?: return
        val s = Sensitivity.max(i.sensitivity, SensitivityRules.classify(AnalysedText.of(i), i.sensitivity))
        if (s != i.sensitivity) db.execute("UPDATE items SET sensitivity = ? WHERE id = ?", listOf(s.wire, id))
    }

    // ---- helpers --------------------------------------------------------------------------------------------------------

    internal fun allowed(max: Sensitivity): String = Sensitivity.entries.filter { it.ordinal <= max.ordinal }.joinToString(",") { "'${it.wire}'" }

    internal fun toItem(r: Row) = Item(
        id = r.getString(0), kind = ItemKind.parse(r.getString(1)), source = CaptureSource.parse(r.getString(2)),
        createdAt = r.getLong(3), updatedAt = r.getLong(4), title = r.getString(5), text = r.getString(6), dueAt = r.getLongOrNull(7),
        sensitivity = Sensitivity.parse(r.getString(8)), direction = Direction.entries.firstOrNull { it.name.equals(r.getString(9), true) } ?: Direction.SELF,
        sender = r.getStringOrNull(10), app = r.getStringOrNull(11), thread = r.getStringOrNull(12), state = r.getString(13),
        autoTitle = r.getString(14), autoSummary = r.getString(15), summary = r.getStringOrNull(16), pinned = r.getLong(17) != 0L,
        type = NoteType.parse(r.getString(18)), typeBy = TypeBy.parse(r.getString(19)),
    )

    /**
     * The open to-dos Atom gave [itemId] that the person did not reject, oldest first: for the digest another app is shown (D418).
     * None for an item Atom may not have (sensitive, a call or a stay): their Atom to-dos are dropped when they become so.
     */
    fun atomTodos(itemId: String): List<String> = synchronized(lock) {
        db.query(
            "SELECT what FROM commitments WHERE item_id = ? AND origin = ? AND user_state != ? AND state = 'open' ORDER BY created_at, id",
            listOf(itemId, CommitmentOrigin.ATOM.wire, UserState.REJECTED.wire),
        ) { it.getString(0) }
    }

    internal fun withExtras(i: Item): Item = i.copy(
        people = graph.peopleOf(i.id),
        attachments = db.query("SELECT id, item_id, kind, mime, size, created_at FROM attachments WHERE item_id = ? ORDER BY created_at", listOf(i.id)) {
            Attachment(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), it.getLong(5))
        },
        recognized = recognizedInternal(i.id),
        call = if (i.kind == ItemKind.CALL) local.callOf(i.id) else null,
        stay = if (i.kind == ItemKind.STAY) local.stayOf(i.id) else null,
        atom = if (LocalOnly.isLocalOnly(i) || i.sensitivity == Sensitivity.SENSITIVE) null else DigestWork.shown(this, i.id),
    )

    companion object {
        const val MAX_TEXT_CHARS = 256_000
        /** The longest model id and language tag kept with a transcript or a reading. */
        const val MAX_MODEL_CHARS = 100
        const val MAX_LANGUAGE_CHARS = 40
        /** The longest sender, app or thread name kept with an item, and the longest source key. */
        const val MAX_NAME_CHARS = 1000
        const val MAX_KEY_CHARS = 1000
        const val JOB_OCR = "ocr"
        const val KIND_OCR = "ocr"
        const val MAX_TITLE_CHARS = 500
        /** How many older items (schema 5) one call of [backfillGists] gives a title; the app calls it again until none are left. */
        const val GIST_BATCH = 300
        /** The extractor name of facts a calendar stated about an event (not found by a rule). */
        const val SOURCE_CALENDAR = "source:calendar"
        /** The reason of a [CaptureResult.Refused] for an item the person forgot on its own. */
        const val FORGOTTEN = "forgotten"
        /** The reason of a [CaptureResult.Refused] for a queued tick of a to-do that is not there (or not one the app may see) any more. */
        const val NOT_FOUND = "not_found"

        /** The hash kept for a forgotten source key (the key itself names a calendar and an event; the hash only lets it be recognised). */
        /**
         * A source key of at most [MAX_KEY_CHARS]: a longer one (an app's notification tag can be anything) keeps its start, so a
         * prefix search still finds it, and ends with the SHA-256 of the whole key, so it stays the same key and stays distinct.
         */
        fun boundedKey(key: String): String = if (key.length <= MAX_KEY_CHARS) key else key.take(MAX_KEY_CHARS - 65) + "#" + keyHash(key)

        fun keyHash(sourceKey: String): String =
            MessageDigest.getInstance("SHA-256").digest(sourceKey.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        /** The most pinned notes the Memory screen shows at once (D419). */
        const val MAX_PINNED_SHOWN = 50
        const val ITEM_COLS = "id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, state, auto_title, auto_summary, summary, pinned, type, type_by"
        /** The most notes and the most to-dos one `memory.patterns` scan reads; plenty for 400 days of a person's own notes, and a firm ceiling. */
        const val PATTERN_SCAN = 5000
    }
}
