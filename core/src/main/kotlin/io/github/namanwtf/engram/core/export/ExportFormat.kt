package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.Hkdf
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.crypto.StreamAead
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Why an export could not be read or written. The screens turn each reason into a sentence. [older] is set with
 * [Reason.UNSUPPORTED_VERSION] when the file comes from an older Engram (an earlier schema), not a newer one.
 */
class ExportException(val reason: Reason, message: String, cause: Throwable? = null, val older: Boolean = false) : Exception(message, cause) {
    enum class Reason {
        /** Not an Engram export at all. */
        NOT_AN_EXPORT,
        /** An export of a format or schema this build does not read: a newer Engram made it, or an older one ([ExportException.older]). */
        UNSUPPORTED_VERSION,
        /** The words are not a recovery phrase (wrong number of words, a word that cannot be one, the check word does not match). */
        BAD_PHRASE,
        /** A valid phrase, but not the one this export was made with. */
        WRONG_PHRASE,
        /** Cut short, changed, reordered or otherwise damaged. Nothing of it is kept. */
        DAMAGED,
        /** A part of the file is larger than any export Engram writes. */
        TOO_LARGE,
        /** Restoring only goes into a new, empty memory. */
        NOT_EMPTY,
        /** Export only: a file kept in this memory could not be read back (its stored copy is damaged or missing). */
        STORED_DAMAGED,
        /** Restore only: the export file itself could not be read (the document went away, its app failed). */
        UNREADABLE,
        /** Restore only: the restored memory could not be written on this phone (most often: no room left). */
        NO_ROOM,
        CANCELLED,
    }
}

/**
 * The header of an export file (see docs/export-format.md). It is plain text so that a person can see what the file is, and every
 * byte of it, from the magic on, is bound into every body chunk as associated data: changing any of it makes the body fail.
 *
 * ```
 * "ENGX" | format (1 byte) | header length (2 bytes, big endian) | header (UTF-8 lines "key=value\n", fixed order) | body
 * ```
 */
class ExportHeader internal constructor(
    val format: Int,
    val schema: Int,
    val createdAt: Long,
    val exportId: ByteArray,
    internal val check: ByteArray,
    /** Every byte from the magic to the end of the header text: the associated data of the body. */
    internal val bytes: ByteArray,
) {
    /** Hex of the random export id, for display and for a later sync to recognise the same export. */
    val exportIdHex: String get() = hex(exportId)

    /**
     * The body key for [phrase], or [ExportException] with [ExportException.Reason.BAD_PHRASE] (not a phrase) or
     * [ExportException.Reason.WRONG_PHRASE] (a phrase, but not this export's). The check value in the header tells the two apart from
     * damage before any of the body is read.
     */
    fun unlock(phrase: String): ByteArray {
        val entropy = Recovery.fromPhrase(phrase) ?: throw ExportException(ExportException.Reason.BAD_PHRASE, "not a recovery phrase")
        val root = try { ExportFormat.exportRoot(entropy) } finally { entropy.fill(0) }
        try { return unlockWithRoot(root) } finally { root.fill(0) }
    }

    /** As [unlock], from the export root ([ExportFormat.exportRoot]) instead of the phrase. */
    fun unlockWithRoot(exportRoot: ByteArray): ByteArray {
        val key = ExportFormat.exportKey(exportRoot, exportId)
        val mine = ExportFormat.checkValue(key)
        try {
            if (!MessageDigest.isEqual(mine, check)) {
                key.fill(0)
                throw ExportException(ExportException.Reason.WRONG_PHRASE, "this export was made with another recovery phrase")
            }
        } finally { mine.fill(0) }
        return key
    }
}

object ExportFormat {
    /** The format this build writes (format 2, schema 15). It reads format 1 too, see [FORMAT1_SCHEMA]. */
    const val FORMAT = 2
    /** The oldest format this build reads. */
    const val MIN_FORMAT = 1
    /**
     * Format 1 holds the tables and columns of database schemas 5 to 9, and only those: the header says which. A migration that changes
     * what is stored needs a new format or new tables of this one (a guard test walks the schema to make sure of it).
     * Schema 5 (titles and summaries, D103) came before format 1 shipped, so it is part of format 1: the person's own summary is
     * exported; the titles and summaries the rules make are made again by analysis after a restore. Schema 6 (calls and places, D145)
     * only added tables, which come after all the others ([Table.since]): a file of schema 5 is read as it is, and simply has none of
     * them; a file of schema 5 that holds a row of one is damaged. Schema 7 (what matters to the
     * person, D170) did the same: a file of schema 5 or 6 has none of its tables. Schema 8 (screenshot images, D193) likewise only
     * added a table and a kind of file, the small preview of a screenshot (`thumb`, [FILE_KINDS_SINCE]): a file of an earlier schema
     * that holds either is damaged. Schema 9 (hand-written to-dos, D285) only allowed the user state `kept` on a commitment: a file of
     * an earlier schema that holds one is damaged. An older build refuses a file of a later schema as made by a newer Engram.
     */
    const val FORMAT1_SCHEMA = 9
    /** The oldest schema format 1 reads (see [FORMAT1_SCHEMA]). */
    const val FORMAT1_MIN_SCHEMA = 5
    /**
     * Format 2 is format 1 of schema 10 (D352): the same header, records and tables, and one more field at the end of a commitment's
     * record, who wrote it (`origin`, [Col.since]). Atom's digests (schema 10's new table) are not exported: they are made again from
     * the text. The format byte moved, not only the schema, so a build that reads format 1 alone says "made by a newer Engram". A
     * commitment of a format 1 file is restored with origin `rules`, or `person` when it is a hand-written to-do (`kept`).
     */
    const val FORMAT2_SCHEMA = 10
    /**
     * Schema 11 (D419) added one field at the end of an item's record, whether the person pinned it (`pinned`, [Col.since]); format 2
     * holds it too. A file of schema 10 restores every note unpinned. A build that knows schema 10 only refuses a file of schema 11 as
     * made by a newer Engram (its schema is past what format 2 held for that build), so the format byte did not need to move.
     */
    const val PINNED_SCHEMA = 11
    /**
     * Schema 12 (D424) only allowed the label `hotel` on a place: a file of an earlier schema that holds one is damaged. A build that
     * knows schema 11 only refuses a file of schema 12 as made by a newer Engram, so the format byte did not need to move.
     */
    const val HOTEL_SCHEMA = 12
    /**
     * Schema 13 (D425) added two fields at the end of an item's record: what kind of memory it is (`type`) and who said so (`type_by`,
     * the capture's or the person's; `ai` is not written yet and is damage in a file). A file of an earlier schema gets each note's type
     * from its source, kind and files, as the migration does. A build that knows schema 12 only refuses a file of schema 13 as made by a
     * newer Engram, so the format byte did not need to move.
     */
    const val TYPES_SCHEMA = 13
    /**
     * Schema 14 (D426) added a table after all the others, `origins` (where each note's thing lives), so it stays in format 2 as schemas
     * 6 to 8 did in format 1: a file of an earlier schema has none, and its notes get theirs from what they hold at the end of the
     * restore (`Origins.backfill`), as an unlock after the migration gives them.
     */
    const val ORIGINS_SCHEMA = 14
    /**
     * Schema 15 (D439) added two tables after all the others, `facts` (what Engram knows about the person) and `fact_rejections` (the
     * hashes of what the person said is not true), so it stays in format 2 as schema 14 did: a file of an earlier schema has neither.
     */
    const val FACTS_SCHEMA = 15
    /**
     * Schema 16 (D441) added five fields at the end of a commitment's record: who sent it over the Link (`author`), the label it gave
     * (`label`), when to remind (`remind_at`), when it was ticked off (`done_at`) and when it last changed (`updated_at`); and the origin
     * `app` (sent by another app), which a file of an earlier schema cannot hold. A file of an earlier schema restores each commitment
     * with none of them. A build that knows schema 15 only refuses a file of schema 16 as made by a newer Engram.
     */
    const val LINK_TODOS_SCHEMA = 16
    /**
     * Schema 17 (D458) added the `nudges` table: the reminders Engram worked out and what became of them (spec sections 5, 6.6, 6.9).
     * A file of an earlier schema holds no nudges, and restores none; a restored phone then works them out afresh from the signals. A
     * build that knows schema 16 only refuses a file of schema 17 as made by a newer Engram.
     */
    const val NUDGES_SCHEMA = 17
    /** The schema of the files this build writes. */
    const val SCHEMA = NUDGES_SCHEMA

    /** The format that holds [schema] (format 1 up to schema 9, format 2 from schema 10). */
    internal fun formatOf(schema: Int): Int = if (schema > FORMAT1_SCHEMA) 2 else 1

    /** The schemas a file of [format] may say it holds. */
    internal fun schemasOf(format: Int): IntRange = if (format == 1) FORMAT1_MIN_SCHEMA..FORMAT1_SCHEMA else FORMAT2_SCHEMA..SCHEMA
    const val MAX_HEADER = 4096
    /** No record is larger than this (an item's text is at most 256,000 characters, under 1 MiB of UTF-8). */
    const val MAX_RECORD = 4 * 1024 * 1024
    const val FILE_PIECE = StreamAead.CHUNK
    const val FILE_EXTENSION = "engram"
    const val MIME = "application/octet-stream"

    private val MAGIC = "ENGX".toByteArray(Charsets.US_ASCII)
    private const val ROOT_LABEL = "engram/export-root/v1"
    private const val EXPORT_LABEL = "engram/export/v1"
    private const val CHECK_LABEL = "engram/export/check/v1"
    private const val ID_LEN = 16
    private val KEYS = listOf("engram-export", "format", "schema", "created", "export_id", "kdf", "key", "root_info", "info", "chunk", "check")

    /**
     * The export root: HKDF-SHA-256 of the phrase's entropy (no salt) under its own label. It is not the recovery key (which is the
     * AES-GCM key of the vault's recovery wrap, `mk.rec`): the two are siblings from the same entropy, so neither says anything about
     * the other. The caller zeroes it.
     */
    fun exportRoot(entropy: ByteArray): ByteArray = Hkdf.derive(entropy, null, ROOT_LABEL)

    /** The body key of one export: HKDF-SHA-256 of the export root, salted with the export id, under a label used for nothing else. */
    fun exportKey(exportRoot: ByteArray, exportId: ByteArray): ByteArray = Hkdf.derive(exportRoot, exportId, EXPORT_LABEL)

    internal fun checkValue(exportKey: ByteArray): ByteArray = Hkdf.derive(exportKey, null, CHECK_LABEL, 16)

    /** A new header (new random export id). Returns the header and the body key; the caller wipes the key. */
    internal fun newHeader(exportRoot: ByteArray, createdAt: Long, exportId: ByteArray = Aead.randomBytes(ID_LEN), schema: Int = SCHEMA): Pair<ExportHeader, ByteArray> {
        val format = formatOf(schema)
        val key = exportKey(exportRoot, exportId)
        val check = checkValue(key)
        val text = buildString {
            append("engram-export=1\n")
            append("format=").append(format).append('\n')
            append("schema=").append(schema).append('\n')
            append("created=").append(createdAt).append('\n')
            append("export_id=").append(hex(exportId)).append('\n')
            append("kdf=hkdf-sha256\n")
            append("key=recovery-phrase\n")
            append("root_info=").append(ROOT_LABEL).append('\n')
            append("info=").append(EXPORT_LABEL).append('\n')
            append("chunk=").append(StreamAead.CHUNK).append('\n')
            append("check=").append(hex(check)).append('\n')
        }.toByteArray(Charsets.UTF_8)
        val bytes = MAGIC + byteArrayOf(format.toByte(), (text.size ushr 8).toByte(), text.size.toByte()) + text
        return ExportHeader(format, schema, createdAt, exportId, check, bytes) to key
    }

    /** Reads and checks the header; [input] is left at the first byte of the body. Never reads more than [MAX_HEADER] bytes of header. */
    fun readHeader(input: InputStream): ExportHeader {
        val pre = ByteArray(MAGIC.size + 3)
        try { readExactly(input, pre) } catch (e: EOFException) { throw ExportException(ExportException.Reason.NOT_AN_EXPORT, "too short", e) }
        if (!pre.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw ExportException(ExportException.Reason.NOT_AN_EXPORT, "no export magic")
        val format = pre[4].toInt() and 0xff
        if (format !in MIN_FORMAT..FORMAT) throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "export format $format", older = format < MIN_FORMAT)
        val len = ((pre[5].toInt() and 0xff) shl 8) or (pre[6].toInt() and 0xff)
        if (len > MAX_HEADER) throw ExportException(ExportException.Reason.TOO_LARGE, "header of $len bytes")
        val text = ByteArray(len)
        try { readExactly(input, text) } catch (e: EOFException) { throw ExportException(ExportException.Reason.DAMAGED, "header cut short", e) }
        val lines = String(text, Charsets.UTF_8).split('\n')
        if (lines.size != KEYS.size + 1 || lines.last().isNotEmpty()) throw damaged("header lines")
        val map = LinkedHashMap<String, String>()
        for ((i, line) in lines.dropLast(1).withIndex()) {
            val k = line.substringBefore('=', "")
            if (k != KEYS[i]) throw damaged("header key ${i + 1}")
            map[k] = line.substringAfter('=')
        }
        if (map["engram-export"] != "1" || map["format"] != format.toString()) throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "header format")
        val schema = map["schema"]?.toIntOrNull() ?: throw damaged("schema")
        val schemas = schemasOf(format)
        if (schema !in schemas) {
            throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "schema $schema, format $format holds schemas ${schemas.first} to ${schemas.last}", older = schema < schemas.first)
        }
        if (map["kdf"] != "hkdf-sha256" || map["key"] != "recovery-phrase" || map["root_info"] != ROOT_LABEL || map["info"] != EXPORT_LABEL || map["chunk"] != StreamAead.CHUNK.toString()) {
            throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "key derivation")
        }
        val created = map["created"]?.toLongOrNull() ?: throw damaged("created")
        val id = unhex(map["export_id"]!!)?.takeIf { it.size == ID_LEN } ?: throw damaged("export id")
        val check = unhex(map["check"]!!)?.takeIf { it.size == 16 } ?: throw damaged("check")
        return ExportHeader(format, schema, created, id, check, pre + text)
    }

    private fun damaged(what: String) = ExportException(ExportException.Reason.DAMAGED, "damaged header: $what")

    internal fun readExactly(input: InputStream, buf: ByteArray, off: Int = 0, len: Int = buf.size) {
        var n = 0
        while (n < len) {
            val r = input.read(buf, off + n, len - n)
            if (r < 0) throw EOFException()
            n += r
        }
    }
}

internal fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun unhex(s: String): ByteArray? {
    if (s.length % 2 != 0 || s.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    return ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

// ---- the body: length-prefixed records ----------------------------------------------------------------------------------------

/** Record types of formats 1 and 2. */
internal object Rec {
    const val ROW = 1
    const val FILE_BEGIN = 2
    const val FILE_DATA = 3
    const val FILE_END = 4
    const val END = 0x7f
}

internal enum class ColType { TEXT, INT, REAL }

/** A column of a table's records. [since] is the schema that brought it: a file of an earlier schema has no such field. */
internal class Col(val name: String, val type: ColType, val nullable: Boolean = false, val since: Int = ExportFormat.FORMAT1_MIN_SCHEMA)

/**
 * The tables of formats 1 and 2, in the order they appear in the body, with their columns in order. The code is the byte on the wire.
 * [where] keeps derived rows that a restore re-creates by analysis out of the file (they would be ignored anyway). A file of an
 * earlier schema has only the columns of its schema ([colsAt]).
 */
internal enum class Table(val code: Int, val sqlName: String, val cols: List<Col>, val where: String = "", val since: Int = ExportFormat.FORMAT1_MIN_SCHEMA) {
    EVENTS(1, "events", listOf(Col("seq", ColType.INT), Col("id", ColType.TEXT), Col("ts", ColType.INT), Col("source", ColType.TEXT), Col("kind", ColType.TEXT),
        Col("sensitivity", ColType.TEXT), Col("consent", ColType.TEXT), Col("app", ColType.TEXT, true), Col("item_id", ColType.TEXT, true))),
    ITEMS(2, "items", listOf(Col("id", ColType.TEXT), Col("kind", ColType.TEXT), Col("source", ColType.TEXT), Col("created_at", ColType.INT), Col("updated_at", ColType.INT),
        Col("title", ColType.TEXT), Col("text", ColType.TEXT), Col("due_at", ColType.INT, true), Col("sensitivity", ColType.TEXT), Col("direction", ColType.TEXT),
        Col("sender", ColType.TEXT, true), Col("app", ColType.TEXT, true), Col("thread", ColType.TEXT, true), Col("event_id", ColType.TEXT), Col("state", ColType.TEXT),
        Col("source_key", ColType.TEXT, true), Col("source_hash", ColType.TEXT, true), Col("summary", ColType.TEXT, true),
        Col("pinned", ColType.INT, since = ExportFormat.PINNED_SCHEMA),
        Col("type", ColType.TEXT, since = ExportFormat.TYPES_SCHEMA), Col("type_by", ColType.TEXT, since = ExportFormat.TYPES_SCHEMA))),
    ENTITIES(3, "entities", listOf(Col("id", ColType.TEXT), Col("type", ColType.TEXT), Col("name", ColType.TEXT), Col("norm", ColType.TEXT), Col("created_at", ColType.INT),
        Col("user_state", ColType.TEXT))),
    ALIASES(4, "entity_aliases", listOf(Col("entity_id", ColType.TEXT), Col("alias_norm", ColType.TEXT))),
    /**
     * Facts the user confirmed, corrected or rejected, and facts a source stated (a calendar event's start, end, place, attendees),
     * which no analysis can find again; what the rules found (`extractor:...`) is found again by analysis. The rules' fact of a promise
     * the person judged is written too, so the promise found again keeps its id and stays tied to what the person made of it.
     */
    EXTRACTIONS(5, "extractions", listOf(Col("id", ColType.TEXT), Col("item_id", ColType.TEXT), Col("kind", ColType.TEXT), Col("value", ColType.TEXT),
        Col("span_start", ColType.INT), Col("span_end", ColType.INT), Col("confidence", ColType.REAL), Col("extractor", ColType.TEXT), Col("epoch_ms", ColType.INT, true),
        Col("attrs", ColType.TEXT), Col("user_state", ColType.TEXT), Col("created_at", ColType.INT)),
        where = "NOT (user_state = 'auto' AND extractor LIKE 'extractor:%') OR (kind = 'promise' AND id IN (SELECT extraction_id FROM commitments WHERE user_state != 'auto'))"),
    /** Links the user made or judged, and links from the capture itself (people typed in, the sender); extractor links are re-made. */
    LINKS(6, "links", listOf(Col("id", ColType.TEXT), Col("src_type", ColType.TEXT), Col("src_id", ColType.TEXT), Col("rel", ColType.TEXT), Col("dst_type", ColType.TEXT),
        Col("dst_id", ColType.TEXT), Col("confidence", ColType.REAL), Col("item_id", ColType.TEXT, true), Col("extraction_id", ColType.TEXT, true), Col("how", ColType.TEXT),
        Col("created_at", ColType.INT), Col("user_state", ColType.TEXT)), where = "NOT (user_state = 'auto' AND how LIKE 'extractor:%')"),
    /**
     * Promises and to-dos the user judged, wrote or edited, those no longer open (done, dropped), so a re-analysis keeps them done, and
     * every to-do another app sent (D441).
     * Who wrote each (`origin`) came with schema 10 (D352). A row of the person's (`origin` person) is never `auto` (D393: every writer
     * of one marks it judged, and the [Restorer] refuses a file that says otherwise), so the first condition already takes all of them.
     */
    COMMITMENTS(7, "commitments", listOf(Col("id", ColType.TEXT), Col("item_id", ColType.TEXT), Col("extraction_id", ColType.TEXT, true), Col("direction", ColType.TEXT),
        Col("entity_id", ColType.TEXT, true), Col("what", ColType.TEXT), Col("due_at", ColType.INT, true), Col("state", ColType.TEXT), Col("confidence", ColType.REAL),
        Col("created_at", ColType.INT), Col("user_state", ColType.TEXT), Col("origin", ColType.TEXT, since = ExportFormat.FORMAT2_SCHEMA),
        Col("author", ColType.TEXT, true, since = ExportFormat.LINK_TODOS_SCHEMA), Col("label", ColType.TEXT, true, since = ExportFormat.LINK_TODOS_SCHEMA),
        Col("remind_at", ColType.INT, true, since = ExportFormat.LINK_TODOS_SCHEMA), Col("done_at", ColType.INT, true, since = ExportFormat.LINK_TODOS_SCHEMA),
        Col("updated_at", ColType.INT, true, since = ExportFormat.LINK_TODOS_SCHEMA)),
        // another app's to-do is not found again by analysis: it is always written (D441)
        where = "user_state != 'auto' OR state != 'open' OR origin = 'app'"),
    CONSENTS(8, "capture_consents", listOf(Col("source", ColType.TEXT), Col("enabled", ColType.INT), Col("updated_at", ColType.INT), Col("detail", ColType.TEXT),
        Col("identity", ColType.TEXT, true))),
    /** Items forgotten one by one from a source that sends them again: they stay forgotten after a restore. */
    TOMBSTONES(9, "source_tombstones", listOf(Col("source", ColType.TEXT), Col("key_hash", ColType.TEXT), Col("created_at", ColType.INT))),
    /** Where each voice note's text came from (the text itself is the item's text), keyed by the attachment, whose id survives a restore. */
    TRANSCRIPTS(10, "transcripts", listOf(Col("item_id", ColType.TEXT), Col("attachment_id", ColType.TEXT), Col("model_id", ColType.TEXT), Col("language", ColType.TEXT),
        Col("confidence", ColType.REAL), Col("created_at", ColType.INT), Col("updated_at", ColType.INT), Col("user_state", ColType.TEXT))),
    /** Text read from pictures (OCR): kept, so a restore does not need the model again, and analysed with the item. */
    RECOGNIZED(11, "recognized_text", listOf(Col("id", ColType.TEXT), Col("item_id", ColType.TEXT), Col("attachment_id", ColType.TEXT, true), Col("kind", ColType.TEXT),
        Col("text", ColType.TEXT), Col("confidence", ColType.REAL), Col("model_id", ColType.TEXT), Col("created_at", ColType.INT))),
    /** What the user did with each card, with an anchor that finds the same card again after the facts behind it are re-made. */
    CARD_STATES(12, "cards", listOf(Col("kind", ColType.TEXT), Col("item_id", ColType.TEXT), Col("anchor", ColType.TEXT), Col("state", ColType.TEXT),
        Col("created_at", ColType.INT), Col("shown_at", ColType.INT, true), Col("acted_at", ColType.INT, true), Col("snooze_until", ColType.INT, true))),
    /** Calls from the call log (schema 6, D140): who and when, next to their items. */
    CALLS(13, "calls", listOf(Col("item_id", ColType.TEXT), Col("number", ColType.TEXT), Col("name", ColType.TEXT, true), Col("type", ColType.TEXT),
        Col("started_at", ColType.INT), Col("duration_s", ColType.INT), Col("presentation", ColType.TEXT), Col("name_by_user", ColType.INT)), since = 6),
    /** Places the person named, or asked not to be asked about (schema 6, D143). Before the stays, which name them. */
    PLACES(14, "places", listOf(Col("id", ColType.TEXT), Col("name", ColType.TEXT), Col("label", ColType.TEXT), Col("lat", ColType.REAL), Col("lon", ColType.REAL),
        Col("radius_m", ColType.REAL), Col("state", ColType.TEXT), Col("created_at", ColType.INT), Col("updated_at", ColType.INT)), since = 6),
    /** Stays at places (schema 6, D141): the rounded centre, accuracy and times, next to their items. */
    STAYS(15, "stays", listOf(Col("item_id", ColType.TEXT), Col("lat", ColType.REAL), Col("lon", ColType.REAL), Col("accuracy_m", ColType.REAL),
        Col("arrived_at", ColType.INT), Col("left_at", ColType.INT), Col("place_id", ColType.TEXT, true)), since = 6),
    /** What matters to the person (schema 7, D170): important people, goals, work and personal labels. Before the feedback, which names goals. */
    MATTERS(16, "matters", listOf(Col("id", ColType.TEXT), Col("kind", ColType.TEXT), Col("target", ColType.TEXT), Col("name", ColType.TEXT), Col("value", ColType.TEXT),
        Col("entity_id", ColType.TEXT, true), Col("ends_at", ColType.INT, true), Col("created_at", ColType.INT), Col("updated_at", ColType.INT)), since = 7),
    /** The person's taps on "Not important" and "More like this" (schema 7, D173), next to their items. */
    FEEDBACK(17, "feedback", listOf(Col("id", ColType.TEXT), Col("ts", ColType.INT), Col("signal", ColType.TEXT), Col("item_id", ColType.TEXT), Col("shown", ColType.TEXT),
        Col("person", ColType.TEXT, true), Col("app", ColType.TEXT, true), Col("goal_id", ColType.TEXT, true), Col("off", ColType.TEXT)), since = 7),
    /** What the person decided about a screenshot's full image: kept, or removed and when (schema 8, D193). Its text and preview stay. */
    IMAGE_EXPIRY(18, "image_expiry", listOf(Col("item_id", ColType.TEXT), Col("state", ColType.TEXT), Col("at", ColType.INT)), since = 8),
    /** Where each note's thing lives, to open it there again (schema 14, D426): a web address, a shared file, a calendar event, or the app and time. */
    ORIGINS(19, "origins", listOf(Col("item_id", ColType.TEXT), Col("kind", ColType.TEXT), Col("url", ColType.TEXT, true), Col("app", ColType.TEXT, true),
        Col("location", ColType.TEXT, true), Col("label", ColType.TEXT, true), Col("at", ColType.INT), Col("how", ColType.TEXT)), since = ExportFormat.ORIGINS_SCHEMA),
    /** What Engram knows about the person, one line each (schema 15, D439): a fact, a preference or a lesson, with when it was true. */
    FACTS(20, "facts", listOf(Col("id", ColType.TEXT), Col("type", ColType.TEXT), Col("text", ColType.TEXT), Col("norm", ColType.TEXT), Col("about", ColType.TEXT, true),
        Col("valid_from", ColType.INT), Col("valid_to", ColType.INT, true), Col("superseded_by", ColType.TEXT, true), Col("origin", ColType.TEXT),
        Col("confidence", ColType.REAL, true), Col("gated", ColType.INT), Col("seen_days", ColType.TEXT), Col("source", ColType.TEXT), Col("author", ColType.TEXT),
        Col("note_id", ColType.TEXT, true), Col("sensitive", ColType.TEXT, true), Col("in_profile", ColType.INT), Col("pinned", ColType.INT),
        Col("created_at", ColType.INT), Col("updated_at", ColType.INT)), since = ExportFormat.FACTS_SCHEMA),
    /** The hashes of the texts the person said are not true, so they stay refused (schema 15, D439). */
    FACT_REJECTIONS(21, "fact_rejections", listOf(Col("hash", ColType.TEXT), Col("created_at", ColType.INT)), since = ExportFormat.FACTS_SCHEMA),
    /** The reminders Engram worked out and what became of them (schema 17, D458; spec sections 5, 6.6, 6.9), so a restore does not nudge again for one already answered. */
    NUDGES(22, "nudges", listOf(Col("id", ColType.TEXT), Col("signal_id", ColType.TEXT), Col("kind", ColType.TEXT), Col("occurrence_day", ColType.INT), Col("at", ColType.INT),
        Col("state", ColType.TEXT), Col("outcome", ColType.TEXT, true), Col("prepared_id", ColType.TEXT, true), Col("task_id", ColType.TEXT, true),
        Col("retry_at", ColType.INT, true), Col("posted_at", ColType.INT, true), Col("answered_at", ColType.INT, true), Col("created_at", ColType.INT), Col("updated_at", ColType.INT)),
        since = ExportFormat.NUDGES_SCHEMA);

    /** The columns a file of [schema] holds for this table. */
    fun colsAt(schema: Int): List<Col> = if (cols.all { it.since <= schema }) cols else cols.filter { it.since <= schema }

    companion object {
        fun of(code: Int): Table? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The kinds of file formats 1 and 2 carry, by the schema that brought them: pictures, sound and other files from the start, and the small
 * preview of a screenshot (`thumb`, D192) since schema 8. A file of a kind its export's schema did not have is damaged.
 */
internal val FILE_KINDS_SINCE = mapOf("image" to 5, "audio" to 5, "file" to 5, "thumb" to 8)

internal val FILE_COLS = listOf(Col("id", ColType.TEXT), Col("item_id", ColType.TEXT), Col("kind", ColType.TEXT), Col("mime", ColType.TEXT),
    Col("size", ColType.INT), Col("created_at", ColType.INT))

/** Field values: u16 count, then per value a tag (0 null, 1 i64, 2 f64, 3 UTF-8 text with u32 length) and the value. */
internal object Fields {
    fun encode(prefix: Int?, values: List<Any?>): ByteArray {
        val bo = ByteArrayOutputStream(64)
        val d = DataOutputStream(bo)
        if (prefix != null) d.writeByte(prefix)
        d.writeShort(values.size)
        for (v in values) when (v) {
            null -> d.writeByte(0)
            is Long -> { d.writeByte(1); d.writeLong(v) }
            is Int -> { d.writeByte(1); d.writeLong(v.toLong()) }
            is Double -> { d.writeByte(2); d.writeDouble(v) }
            is String -> { val b = v.toByteArray(Charsets.UTF_8); d.writeByte(3); d.writeInt(b.size); d.write(b) }
            else -> error("unsupported value ${v::class}")
        }
        d.flush()
        return bo.toByteArray()
    }

    /** Decodes values from [p] starting at [start], checking them against [cols]. Anything else is damage. */
    fun decode(p: ByteArray, start: Int, cols: List<Col>): List<Any?> {
        var i = start
        fun need(n: Int) { if (n < 0 || i + n > p.size) throw ExportException(ExportException.Reason.DAMAGED, "record too short") }
        fun u8(): Int { need(1); return p[i++].toInt() and 0xff }
        fun i64(): Long { need(8); var v = 0L; repeat(8) { v = (v shl 8) or (p[i++].toLong() and 0xff) }; return v }
        need(2)
        val count = ((p[i].toInt() and 0xff) shl 8) or (p[i + 1].toInt() and 0xff); i += 2
        if (count != cols.size) throw ExportException(ExportException.Reason.DAMAGED, "expected ${cols.size} fields, found $count")
        val out = ArrayList<Any?>(count)
        for (c in cols) {
            val v: Any? = when (u8()) {
                0 -> null
                1 -> i64()
                2 -> Double.fromBits(i64())
                3 -> { val n = i64AsLen(p, i).also { i += 4 }; need(n); String(p, i, n, Charsets.UTF_8).also { i += n } }
                else -> throw ExportException(ExportException.Reason.DAMAGED, "unknown field tag")
            }
            val ok = when {
                v == null -> c.nullable
                c.type == ColType.TEXT -> v is String
                c.type == ColType.INT -> v is Long
                else -> v is Double
            }
            if (!ok) throw ExportException(ExportException.Reason.DAMAGED, "field ${c.name} has the wrong type")
            out += v
        }
        if (i != p.size) throw ExportException(ExportException.Reason.DAMAGED, "trailing bytes in a record")
        return out
    }

    private fun i64AsLen(p: ByteArray, i: Int): Int {
        if (i + 4 > p.size) throw ExportException(ExportException.Reason.DAMAGED, "record too short")
        val n = ((p[i].toInt() and 0xff) shl 24) or ((p[i + 1].toInt() and 0xff) shl 16) or ((p[i + 2].toInt() and 0xff) shl 8) or (p[i + 3].toInt() and 0xff)
        if (n < 0) throw ExportException(ExportException.Reason.DAMAGED, "negative length")
        return n
    }
}

/** Writes records into the (encrypting) body stream. */
internal class RecordWriter(private val out: OutputStream) {
    var count = 0L
        private set

    private fun record(type: Int, payload: ByteArray, off: Int = 0, len: Int = payload.size) {
        require(len <= ExportFormat.MAX_RECORD) { "record too large" }
        out.write(byteArrayOf(type.toByte(), (len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
        out.write(payload, off, len)
    }

    fun row(table: Table, values: List<Any?>) { record(Rec.ROW, Fields.encode(table.code, values)); count++ }
    fun fileBegin(values: List<Any?>) { record(Rec.FILE_BEGIN, Fields.encode(null, values)); count++ }
    fun fileData(b: ByteArray, off: Int, len: Int) = record(Rec.FILE_DATA, b, off, len)
    fun fileEnd() = record(Rec.FILE_END, ByteArray(0))
    fun end() = record(Rec.END, Fields.encode(null, listOf(count)))

    /** For tests that build damaged bodies on purpose. */
    fun raw(type: Int, payload: ByteArray) = record(type, payload)
}

internal class Record(val type: Int, val payload: ByteArray)

/** Reads records from the (decrypting) body stream. Never allocates more than [ExportFormat.MAX_RECORD] for one record. */
internal class RecordReader(private val input: InputStream) {
    private val head = ByteArray(5)

    /** The next record, or null at a clean end of stream (which the caller treats as damage unless END was seen). */
    fun next(): Record? {
        val first = input.read()
        if (first < 0) return null
        head[0] = first.toByte()
        try { ExportFormat.readExactly(input, head, 1, 4) } catch (e: EOFException) { throw ExportException(ExportException.Reason.DAMAGED, "cut short", e) }
        val len = ((head[1].toInt() and 0xff) shl 24) or ((head[2].toInt() and 0xff) shl 16) or ((head[3].toInt() and 0xff) shl 8) or (head[4].toInt() and 0xff)
        val type = head[0].toInt() and 0xff
        val max = if (type == Rec.FILE_DATA) ExportFormat.FILE_PIECE else ExportFormat.MAX_RECORD
        if (len < 0 || len > max) throw ExportException(ExportException.Reason.TOO_LARGE, "record of $len bytes")
        val p = ByteArray(len)
        try { ExportFormat.readExactly(input, p) } catch (e: EOFException) { throw ExportException(ExportException.Reason.DAMAGED, "cut short", e) }
        return Record(type, p)
    }

    /** True when the stream has ended (for the decrypting stream: the last chunk has been authenticated). */
    fun atEnd(): Boolean = input.read() < 0
}
