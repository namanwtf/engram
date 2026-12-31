package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.extract.WordEdge
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.model.Sensitivity
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset

/** Encrypted bytes on disk (the app) or in memory (tests). The store gives it ciphertext only; names are random ids. */
interface BlobStore {
    fun write(name: String, input: InputStream)
    /**
     * Writes what [body] puts into the stream. A store on disk streams it to the file; the default collects it in memory. Used for
     * attachments so a long voice note is encrypted straight to its file instead of into another array first.
     */
    fun writeWith(name: String, body: (OutputStream) -> Unit) {
        val b = java.io.ByteArrayOutputStream()
        body(b)
        write(name, java.io.ByteArrayInputStream(b.toByteArray()))
    }
    fun read(name: String): InputStream
    fun delete(name: String)
    fun names(): List<String>
    /** True when the file [name] is there. The default lists them all; a store on disk looks at the one file. */
    fun exists(name: String): Boolean = name in names()
}

class MemoryBlobStore : BlobStore {
    val blobs = LinkedHashMap<String, ByteArray>()
    override fun write(name: String, input: InputStream) { blobs[name] = input.readBytes() }
    override fun read(name: String): InputStream = (blobs[name] ?: throw java.io.FileNotFoundException(name)).inputStream()
    override fun delete(name: String) { blobs.remove(name) }
    override fun names() = blobs.keys.toList()
}

/** The actions the audit log knows by name. Rows written by other apps' calls carry the tool name; reads are listed in [AuditAction.reads]. */
object AuditAction {
    const val READ = "read"
    const val SEARCH = "memory.search"
    const val GET = "memory.get"
    const val OPEN = "open"
    const val CARDS_LIST = "cards.list"
    const val CARDS_ACT = "cards.act"
    const val CAPTURE = "memory.capture"
    const val REFUSED = "refused"
    /** Engram handed items to an AI provider for one request the person made (D113); the actor is the provider's package. */
    const val AI_GENERATE = "ai.generate"
    /** The person shared an item's text to Atom with "Open in Atom" (D116); the actor is Atom's package. */
    const val OPEN_IN_ATOM = "open_in_atom"
    /** A note written for a screenshot joined that screenshot's item (D320): the note's own item went, its words did not. */
    const val JOIN_SCREENSHOT = "join_screenshot"
    /** An app read the person's profile (`memory.profile`, D439). */
    const val PROFILE = "memory.profile"
    /** An app sent a fact (`memory.remember`, D439); the detail says what came of it, never the words. */
    const val REMEMBER = "memory.remember"
    /** An app sent a session (`memory.session`, D441); the detail says what came of it, never the words. */
    const val SESSION = "memory.session"
    /** An app sent a to-do (`memory.todo.add`, D441). */
    const val TODO_ADD = "memory.todo.add"
    /** An app read the person's to-dos (`memory.todo.list`, D441). */
    const val TODO_LIST = "memory.todo.list"
    /** An app read what is coming up (`memory.upcoming`, D456). */
    const val UPCOMING = "memory.upcoming"
    /** An app read the person's routines (`memory.patterns`, D476). */
    const val PATTERNS = "memory.patterns"
    /** An app ticked off a to-do (`memory.todo.done`, D441). */
    const val TODO_DONE = "memory.todo.done"
    /** The class a write is logged under (the Link's `memory.write`). */
    const val WRITE_CLASS = "memory.write"
    /** Every action that hands memory content to another app: counted per app on the Privacy screen. */
    val reads = listOf(READ, SEARCH, GET, OPEN, CARDS_LIST, AI_GENERATE, OPEN_IN_ATOM, PROFILE, TODO_LIST)

    /** The audit detail of a [TODO_ADD]: kept, the same as one kept, or refused and why. */
    fun todoDetail(r: TodoResult, queued: Boolean = false): String {
        val what = when (r) {
            is TodoResult.Stored -> if (r.duplicate) "duplicate" else "stored"
            is TodoResult.Refused -> "refused ${r.reason.wire}"
        }
        return if (queued) "$what (waited while locked)" else what
    }

    /** The audit detail of a [SESSION]: kept or updated, with how many to-dos and lessons, or refused and why. */
    fun sessionDetail(r: SessionResult, queued: Boolean = false): String {
        val what = when (r) {
            is SessionResult.Stored -> (if (r.updated) "updated" else "stored") + " todos ${r.todos} lessons ${r.lessons}"
            is SessionResult.Refused -> "refused ${r.reason.wire}"
            SessionResult.Forgotten -> "refused forgotten"
        }
        return if (queued) "$what (waited while locked)" else what
    }

    /** The audit detail of a [REMEMBER]: kept, the same as one kept, a guess kept, or refused and why. */
    fun rememberDetail(r: RememberResult, queued: Boolean = false): String {
        val what = when (r) {
            is RememberResult.Stored -> when {
                r.duplicate -> "duplicate"
                r.gated -> "gated"
                else -> "stored"
            } + if (r.superseded.isEmpty()) "" else " superseded ${r.superseded.size}"
            is RememberResult.Refused -> "refused ${r.reason.wire}"
        }
        return if (queued) "$what (waited while locked)" else what
    }
}

/**
 * The audit log: what was captured, what each app read, what was forgotten. Never holds the content itself.
 * It cannot grow without bound: rows older than [RETENTION_MS] go at unlock ([prune]) and the table never keeps more than [MAX_ROWS]
 * (checked every [CHECK_EVERY] rows written), and a caller that is refused again and again is written once a minute ([logRefusal]).
 */
class Audit(private val db: SqlDb, private val now: () -> Long, private val maxRows: Int = MAX_ROWS) {
    private var sinceCheck = 0

    /** [maxDetail]: the detail is cut to this many characters (200; an AI request keeps the ids it sent, so it allows more). */
    /** Returns the new row's id (for [update]). */
    fun log(actor: String, action: String, dataClass: String, detail: String = "", n: Int = 0, allowed: Boolean = true, maxDetail: Int = 200): Long {
        db.execute(
            "INSERT INTO audit(ts, actor, action, data_class, detail, n, allowed) VALUES(?,?,?,?,?,?,?)",
            listOf(now(), actor, action, dataClass, detail.take(maxDetail), n, if (allowed) 1 else 0),
        )
        val id = db.lastInsertRowId()
        if (++sinceCheck >= CHECK_EVERY) { sinceCheck = 0; capRows() }
        return id
    }

    /** The row [id], or null when it is gone (pruned). */
    fun get(id: Long): AuditEntry? = db.query(
        "SELECT id, ts, actor, action, data_class, detail, n, allowed FROM audit WHERE id = ?", listOf(id),
    ) { AuditEntry(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1) }.firstOrNull()

    /** Rewrites what a row says happened (a request logged before it was sent, then its result). Actor, action, class and time stay. */
    fun update(id: Long, detail: String, n: Int, allowed: Boolean, maxDetail: Int = 200) {
        db.execute("UPDATE audit SET detail = ?, n = ?, allowed = ? WHERE id = ?", listOf(detail.take(maxDetail), n, if (allowed) 1 else 0, id))
    }

    /** Every row of [action], oldest first, for a rewrite inside a forget ([update]). */
    fun rowsOf(action: String): List<AuditEntry> = db.query(
        "SELECT id, ts, actor, action, data_class, detail, n, allowed FROM audit WHERE action = ? ORDER BY id", listOf(action),
    ) { AuditEntry(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1) }

    /** A refusal of [actor] for [dataClass]: one row per caller, class and minute, however often it asks. */
    fun logRefusal(actor: String, dataClass: String) {
        val recent = db.query(
            "SELECT 1 FROM audit WHERE ts >= ? AND actor = ? AND action = ? AND data_class = ? AND allowed = 0 LIMIT 1",
            listOf(now() - REFUSAL_WINDOW_MS, actor, AuditAction.REFUSED, dataClass),
        ) { 1 }
        if (recent.isEmpty()) log(actor, AuditAction.REFUSED, dataClass, "", 0, allowed = false)
    }

    /** The newest [limit] rows, newest first; only [actor]'s when given, and only rows of [actions] when given (an empty set: none). */
    fun list(limit: Int = 200, actor: String? = null, actions: Collection<String>? = null): List<AuditEntry> {
        if (actions != null && actions.isEmpty()) return emptyList()
        val clauses = listOfNotNull(
            if (actor != null) "actor = ?" else null,
            if (actions != null) "action IN (${actions.joinToString(",") { "?" }})" else null,
        )
        val where = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        return db.query(
            "SELECT id, ts, actor, action, data_class, detail, n, allowed FROM audit $where ORDER BY id DESC LIMIT ?",
            listOfNotNull(actor) + actions.orEmpty() + limit,
        ) { AuditEntry(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1) }
    }

    /** Reads per calling app: (actor, number of read calls, items returned), for the Privacy screen. */
    fun readsByActor(): List<Triple<String, Int, Int>> = db.query(
        "SELECT actor, COUNT(*), SUM(n) FROM audit WHERE action IN (${AuditAction.reads.joinToString(",") { "'$it'" }}) AND allowed = 1 GROUP BY actor ORDER BY COUNT(*) DESC",
    ) { Triple(it.getString(0), it.getInt(1), it.getInt(2)) }

    /** Deletes rows older than the retention (90 days), and rows beyond the cap. Called at unlock. */
    fun prune() {
        db.execute("DELETE FROM audit WHERE ts < ?", listOf(now() - RETENTION_MS))
        capRows()
    }

    private fun capRows() { db.execute("DELETE FROM audit WHERE id <= (SELECT MAX(id) FROM audit) - ?", listOf(maxRows)) }

    companion object {
        const val RETENTION_MS = 90L * 24 * 3_600_000
        const val MAX_ROWS = 20_000
        const val CHECK_EVERY = 200
        const val REFUSAL_WINDOW_MS = 60_000L
    }
}

/**
 * Which capture sources may write into the memory. A source is a [CaptureSource] wire name, "notification:<package>" for one app or
 * "calendar:<id>" for one calendar; a capture from one app or one calendar needs both its own key and its source's key switched on.
 * Sources that act without a user gesture (screenshots, notifications, calendar, other apps) are off until enabled; the ones that
 * are a user's own gesture (typing, share, tile, camera, voice, paste) are on by default and can be switched off.
 */
class CaptureConsents(private val db: SqlDb, private val now: () -> Long) {
    fun isEnabled(key: String): Boolean {
        val stored = db.query("SELECT enabled FROM capture_consents WHERE source = ?", listOf(key)) { it.getInt(0) }.firstOrNull()
        if (stored != null) return stored == 1
        return defaultFor(key)
    }

    /** Whether the consent [key] was ever recorded, on or off (a choice made, or kept from a backup), rather than read as its default. */
    fun isSet(key: String): Boolean = db.query("SELECT 1 FROM capture_consents WHERE source = ?", listOf(key)) { 1 }.isNotEmpty()

    /** [identity], when given, records what the consent is for (a calendar: account, type and name); null keeps the one stored. */
    fun set(key: String, enabled: Boolean, detail: String = "", identity: String? = null) {
        db.execute(
            "INSERT INTO capture_consents(source, enabled, updated_at, detail, identity) VALUES(?,?,?,?,?) " +
                "ON CONFLICT(source) DO UPDATE SET enabled = excluded.enabled, updated_at = excluded.updated_at, detail = excluded.detail, " +
                "identity = COALESCE(excluded.identity, capture_consents.identity)",
            listOf(key, if (enabled) 1 else 0, now(), detail, identity),
        )
    }

    /** What the consent [key] was given for, when that was recorded. */
    fun identityOf(key: String): String? = db.query("SELECT identity FROM capture_consents WHERE source = ?", listOf(key)) { it.getStringOrNull(0) }.firstOrNull()

    /**
     * True when calendar [id] on the phone is still the calendar its consent was given for ([identity] is what the phone says now). A
     * calendar whose consent has no identity, or another one, needs choosing again: the id may belong to another calendar by now.
     */
    fun calendarMatches(id: String, identity: String): Boolean = identityOf("calendar:$id") == identity

    fun enabledAt(key: String): Long? = db.query("SELECT updated_at FROM capture_consents WHERE source = ? AND enabled = 1", listOf(key)) { it.getLong(0) }.firstOrNull()

    /** Packages whose notifications are captured. */
    fun notificationApps(): List<String> = db.query("SELECT source FROM capture_consents WHERE source LIKE 'notification:%' AND enabled = 1") { it.getString(0).removePrefix("notification:") }

    /** Every app that has been switched on or off, with its current state, so an app that was switched off stays in the list to be switched on again. */
    fun notificationAppStates(): List<Pair<String, Boolean>> =
        db.query("SELECT source, enabled FROM capture_consents WHERE source LIKE 'notification:%' ORDER BY source") { it.getString(0).removePrefix("notification:") to (it.getInt(1) == 1) }

    /** Calendars (by their id on the phone) that have been switched on or off, with their current state. */
    fun calendarStates(): Map<String, Boolean> =
        db.query("SELECT source, enabled FROM capture_consents WHERE source LIKE 'calendar:%'") { it.getString(0).removePrefix("calendar:") to (it.getInt(1) == 1) }.toMap()

    /** The string kept in the event log to show under which consent an item arrived. */
    fun consentRef(key: String): String = "consent:$key@" + (enabledAt(key) ?: 0L)

    companion object {
        // sources that read on their own are off until the person switches them on (calls and places too, D140 and D141)
        private val PASSIVE = setOf(CaptureSource.SCREENSHOT.wire, CaptureSource.NOTIFICATION.wire, CaptureSource.CALENDAR.wire, CaptureSource.LINK.wire,
            CaptureSource.CALL_LOG.wire, CaptureSource.PLACES.wire)
        fun defaultFor(key: String): Boolean = key.substringBefore(':') !in PASSIVE
    }
}

/** Three counters per day, kept on the phone, shown on the Privacy screen. Nothing is sent anywhere. */
class Metrics(private val db: SqlDb, private val now: () -> Long) {
    /** The day a [bump] made now is counted on (UTC), as written in the table: an Undo keeps it, to take back that very day's count. */
    fun today(): String = Instant.ofEpochMilli(now()).atZone(ZoneOffset.UTC).toLocalDate().toString()

    fun bump(key: String, by: Int = 1) {
        val day = today()
        db.execute(
            "INSERT INTO metrics(day, key, n) VALUES(?,?,?) ON CONFLICT(day, key) DO UPDATE SET n = n + excluded.n",
            listOf(day, key, by),
        )
    }

    /**
     * Takes back one [bump] made on [day] (the Undo right after a tap, which may come just after midnight): the count goes down by one,
     * and a row that reaches 0 is removed, as if never made.
     */
    fun unbump(key: String, day: String) {
        db.execute("UPDATE metrics SET n = n - 1 WHERE day = ? AND key = ? AND n > 0", listOf(day, key))
        db.execute("DELETE FROM metrics WHERE day = ? AND key = ? AND n <= 0", listOf(day, key))
    }

    fun total(key: String, sinceDay: String? = null): Long =
        db.count("SELECT COALESCE(SUM(n),0) FROM metrics WHERE key = ?" + (if (sinceDay != null) " AND day >= ?" else ""), if (sinceDay != null) listOf(key, sinceDay) else listOf(key))

    companion object {
        const val CARD_SHOWN = "card_shown"
        const val CARD_ACTED = "card_acted"
        const val CARD_DISMISSED = "card_dismissed"
        /** Items prepared into cards or the "later" list that did not interrupt anyone. */
        const val QUIET = "quiet_prepared"
    }
}

/** First guess at how private a piece of text is. The user can change it; apps get nothing above what they were approved for. */
object SensitivityRules {
    // Word and number edges are spelled out, never `\b` or `\d`, so the phone (ICU) reads these as the tests (the JVM) do (D410). A Latin
    // keyword's edge is any character but an ASCII letter or digit, so a word written right next to Hindi ("हैOTP 482913") still counts.
    private const val B = WordEdge.LATIN_BEFORE
    private const val E = WordEdge.LATIN_AFTER
    private const val D = WordEdge.DIGIT
    private const val ND = """\p{Nd}""" // the same digits, inside a class
    private const val NE = WordEdge.NUMBER_AFTER

    private val sensitive = listOf(
        Regex("""(?i)${B}(otp|one[- ]time (password|code)|verification code|security code|passcode|cvv|cvc|password|passwd|seed phrase|recovery phrase|private key)"""),
        // the same acronyms in capitals glued to a lower-case word, as OCR reads text whose spaces it lost ("YourOTP is 482913"), and the
        // Hindi words with whatever is glued to them ("पासवर्डhunter22"): "hotpot" and "HOTPOT" hold no OTP (D411)
        Regex("""(?<![A-Z0-9])(OTP|CVV|CVC|MPIN|UPI ?PIN)(?![a-z])"""),
        Regex("(पासवर्ड|ओटीपी)"),
        Regex("""${B}[A-Z]{5}[0-9]{4}[A-Z]${E}"""),                  // PAN
        Regex("""(?<!${D})(?<!${D}\s)${D}{4}\s${D}{4}\s${D}{4}(?!\s?${D})"""), // Aadhaar-like: exactly 12 digits in 3 groups
        Regex("""(?i)${B}(diagnos|prescription|medicine|medication|blood test|lab report|symptom|therap|hiv|pregnan)"""),
        Regex("""(?i)${B}(account (number|no)|a/c no|ifsc|iban|swift)${E}"""),
        // bank and payment messages: a debit or credit, a balance, a transfer reference
        Regex("""(?i)${B}(debited|credited|withdrawn|avl\.? ?bal|available balance|upi ref|neft|imps|rtgs)${E}"""),
        Regex("""(?i)${B}(a/c|acct)\s*(no\.?\s*)?[x*]+${D}{2,}"""),
        Regex("(डेबिट|क्रेडिट|खाते में जमा|खाते से)"),
        // card spends: "Txn of INR 500 on HDFC Bank Card XX1234", "INR 500 spent on card ending 1234", "Rs 500 kharch"
        Regex("""(?i)${B}(card|a/c|acct)\s*(ending|no\.?|number)?\s*(in|with)?\s*[x*]+\s*${D}{3,4}${NE}"""),
        Regex("""(?i)${B}card\s+ending\s*(in|with)?\s*${D}{4}${NE}"""),
        Regex("""(?i)(${B}(inr|rs)\.?|₹)\s?[${ND},]+(\.${D}+)?[^\n${ND}]{0,25}?${B}(spent|debited|paid|charged|deducted|kat[A-Za-z0-9_]*|kharch[A-Za-z0-9_]*)${E}"""),
        // the verb first: "Paid Rs. 500 to Swiggy", "Sent Rs.20.00 from ...", "card se kat gaye Rs 500"
        Regex("""(?i)${B}(paid|sent|spent|charged|debited|credited|received|transferred|withdrawn|deducted|kat[A-Za-z0-9_]*|kharch[A-Za-z0-9_]*)${E}[^\n${ND}]{0,25}?(${B}(inr|rs)\.?|₹)\s?${D}"""),
        // a masked account written "AC X1234"
        Regex("""(?i)${B}ac\s*[x*]+\s*${D}{2,}"""),
        // "Use 482910 to log in", "use 4829 to verify"
        Regex("""(?i)${B}use\s+(?<!${D})${D}{4,8}(?!${D})\s+(to|for|as)${E}[^\n${ND}]{0,15}?${B}(log ?in|sign ?in|verify|verification|confirm|authenticate)"""),
        Regex("""(?i)${B}(spent|txn|transaction)${E}[^\n]{0,30}?(${B}(inr|rs)\.?|₹)\s?${D}"""),
        Regex("""(कार्ड|खर्च|लेनदेन)[^\n]{0,30}?(रु|₹|${D}{4})"""),
        // a short number next to the word code: "482910 is your Instagram code", "your code is 4829", "aapka code 482910 hai"
        Regex("""(?i)(?<!${D})${D}{4,8}(?!${D})[^\n${ND}]{0,30}(${B}code${E}|कोड|ओटीपी)"""),
        Regex("""(?i)(${B}code${E}|कोड|ओटीपी)[^\n${ND}]{0,20}(?<!${D})${D}{4,8}(?!${D})"""),
    )

    fun classify(text: String, fallback: Sensitivity = Sensitivity.PERSONAL): Sensitivity {
        // a login, security or one-time code next to its word, or its warning ("Your login code is X7K2P9", "... Don't share it")
        // the word PIN, but not an address's PIN code ("Bengaluru, PIN 560001", "PIN code of the office is 400051": D317)
        // an address's "PIN code 560001" is no code: blanked for these rules (D411)
        val read = SecretWords.withoutPostalCodes(text)
        if (sensitive.any { it.containsMatchIn(read) } || hasCardNumber(text) || SecretWords.hasSecretCode(text) || SecretWords.mentionsPin(text)) {
            return Sensitivity.SENSITIVE
        }
        return fallback
    }

    /** 13 to 19 digits of any script (Luhn reads each with `Character.digit`), in groups split by a space or a dash, with no letter or digit glued on either side. */
    private val CARD_NUMBER = Regex("""${WordEdge.NUMBER_BEFORE}(?:${D}[ -]?){12,18}${D}${NE}""")

    private fun hasCardNumber(text: String): Boolean {
        for (m in CARD_NUMBER.findAll(text)) {
            val digits = m.value.filter { it.isDigit() }
            if (digits.length in 13..19 && luhn(digits)) return true
        }
        return false
    }

    private fun luhn(d: String): Boolean {
        var sum = 0; var alt = false
        for (i in d.length - 1 downTo 0) {
            var n = Character.digit(d[i], 10)
            if (alt) { n *= 2; if (n > 9) n -= 9 }
            sum += n; alt = !alt
        }
        return sum % 10 == 0
    }
}
