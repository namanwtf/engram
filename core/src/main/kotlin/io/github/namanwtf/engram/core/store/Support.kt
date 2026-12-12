package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Sensitivity
import java.io.InputStream
import java.time.Instant
import java.time.ZoneOffset

/** Encrypted bytes on disk (the app) or in memory (tests). The store gives it ciphertext only; names are random ids. */
interface BlobStore {
    fun write(name: String, input: InputStream)
    fun read(name: String): InputStream
    fun delete(name: String)
    fun names(): List<String>
}

class MemoryBlobStore : BlobStore {
    val blobs = LinkedHashMap<String, ByteArray>()
    override fun write(name: String, input: InputStream) { blobs[name] = input.readBytes() }
    override fun read(name: String): InputStream = (blobs[name] ?: throw java.io.FileNotFoundException(name)).inputStream()
    override fun delete(name: String) { blobs.remove(name) }
    override fun names() = blobs.keys.toList()
}

/** The audit log: what was captured, what each app read, what was forgotten. Never holds the content itself. */
class Audit(private val db: SqlDb, private val now: () -> Long) {
    fun log(actor: String, action: String, dataClass: String, detail: String = "", n: Int = 0, allowed: Boolean = true) {
        db.execute(
            "INSERT INTO audit(ts, actor, action, data_class, detail, n, allowed) VALUES(?,?,?,?,?,?,?)",
            listOf(now(), actor, action, dataClass, detail.take(200), n, if (allowed) 1 else 0),
        )
    }

    fun list(limit: Int = 200, actor: String? = null): List<AuditEntry> {
        val where = if (actor != null) "WHERE actor = ?" else ""
        return db.query(
            "SELECT id, ts, actor, action, data_class, detail, n, allowed FROM audit $where ORDER BY id DESC LIMIT ?",
            if (actor != null) listOf(actor, limit) else listOf(limit),
        ) { AuditEntry(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1) }
    }

    /** Reads per calling app: (actor, number of read calls, items returned), for the Privacy screen. */
    fun readsByActor(): List<Triple<String, Int, Int>> = db.query(
        "SELECT actor, COUNT(*), SUM(n) FROM audit WHERE action = 'read' AND allowed = 1 GROUP BY actor ORDER BY COUNT(*) DESC",
    ) { Triple(it.getString(0), it.getInt(1), it.getInt(2)) }
}

/**
 * Which capture sources may write into the memory. A source is a [CaptureSource] wire name, or "notification:<package>" for one app.
 * Sources that act without a user gesture (screenshots, notifications, calendar, other apps) are off until enabled; the ones that
 * are a user's own gesture (typing, share, tile, camera, voice, paste) are on by default and can be switched off.
 */
class CaptureConsents(private val db: SqlDb, private val now: () -> Long) {
    fun isEnabled(key: String): Boolean {
        val stored = db.query("SELECT enabled FROM capture_consents WHERE source = ?", listOf(key)) { it.getInt(0) }.firstOrNull()
        if (stored != null) return stored == 1
        return defaultFor(key)
    }

    fun set(key: String, enabled: Boolean, detail: String = "") {
        db.execute(
            "INSERT INTO capture_consents(source, enabled, updated_at, detail) VALUES(?,?,?,?) " +
                "ON CONFLICT(source) DO UPDATE SET enabled = excluded.enabled, updated_at = excluded.updated_at, detail = excluded.detail",
            listOf(key, if (enabled) 1 else 0, now(), detail),
        )
    }

    fun enabledAt(key: String): Long? = db.query("SELECT updated_at FROM capture_consents WHERE source = ? AND enabled = 1", listOf(key)) { it.getLong(0) }.firstOrNull()

    /** Packages whose notifications are captured. */
    fun notificationApps(): List<String> = db.query("SELECT source FROM capture_consents WHERE source LIKE 'notification:%' AND enabled = 1") { it.getString(0).removePrefix("notification:") }

    /** Every app that has been switched on or off, with its current state, so an app that was switched off stays in the list to be switched on again. */
    fun notificationAppStates(): List<Pair<String, Boolean>> =
        db.query("SELECT source, enabled FROM capture_consents WHERE source LIKE 'notification:%' ORDER BY source") { it.getString(0).removePrefix("notification:") to (it.getInt(1) == 1) }

    /** The string kept in the event log to show under which consent an item arrived. */
    fun consentRef(key: String): String = "consent:$key@" + (enabledAt(key) ?: 0L)

    companion object {
        private val PASSIVE = setOf(CaptureSource.SCREENSHOT.wire, CaptureSource.NOTIFICATION.wire, CaptureSource.CALENDAR.wire, CaptureSource.LINK.wire)
        fun defaultFor(key: String): Boolean = key.substringBefore(':') !in PASSIVE
    }
}

/** Three counters per day, kept on the phone, shown on the Privacy screen. Nothing is sent anywhere. */
class Metrics(private val db: SqlDb, private val now: () -> Long) {
    fun bump(key: String, by: Int = 1) {
        val day = Instant.ofEpochMilli(now()).atZone(ZoneOffset.UTC).toLocalDate().toString()
        db.execute(
            "INSERT INTO metrics(day, key, n) VALUES(?,?,?) ON CONFLICT(day, key) DO UPDATE SET n = n + excluded.n",
            listOf(day, key, by),
        )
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
    private val sensitive = listOf(
        Regex("(?i)\\b(otp|one[- ]time (password|code)|verification code|security code|passcode|cvv|cvc|pin\\b|password|passwd|seed phrase|recovery phrase|private key)"),
        Regex("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b"),                  // PAN
        Regex("(?<!\\d)(?<!\\d\\s)\\d{4}\\s\\d{4}\\s\\d{4}(?!\\s?\\d)"), // Aadhaar-like: exactly 12 digits in 3 groups
        Regex("(?i)\\b(diagnos|prescription|medicine|medication|blood test|lab report|symptom|therap|hiv|pregnan)"),
        Regex("(?i)\\b(account (number|no)|a/c no|ifsc|iban|swift)\\b"),
    )

    fun classify(text: String, fallback: Sensitivity = Sensitivity.PERSONAL): Sensitivity {
        if (sensitive.any { it.containsMatchIn(text) } || hasCardNumber(text)) return Sensitivity.SENSITIVE
        return fallback
    }

    private fun hasCardNumber(text: String): Boolean {
        for (m in Regex("\\b(?:\\d[ -]?){13,19}\\b").findAll(text)) {
            val digits = m.value.filter { it.isDigit() }
            if (digits.length in 13..19 && luhn(digits)) return true
        }
        return false
    }

    private fun luhn(d: String): Boolean {
        var sum = 0; var alt = false
        for (i in d.length - 1 downTo 0) {
            var n = d[i] - '0'
            if (alt) { n *= 2; if (n > 9) n -= 9 }
            sum += n; alt = !alt
        }
        return sum % 10 == 0
    }
}
