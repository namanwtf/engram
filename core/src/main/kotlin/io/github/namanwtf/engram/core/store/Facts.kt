package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.Fact
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.ProfileLine
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.SensitiveClass
import java.time.Instant

/**
 * What Engram knows about the person (schema 15, D439; spec/cosmos-link-v1-memory.md sections 2.1, 3.1, 3.2 and 6.2). All under the
 * store's lock.
 *
 * - A fact has a time: [Fact.validFrom], and [Fact.validTo] once it stopped being true. A newer fact closes the ones it names
 *   ([NewFact.supersedes]): their `valid_to` and `superseded_by` are set, and nothing a caller sends ever deletes one.
 * - The same fact is not kept twice: the same type and the same words ([FactRules.norm]) among the facts not closed.
 * - A guess ([FactOrigin.INFERRED]) is gated: it stays out of the profile until the person confirms it ([confirm]) or it was said on
 *   [GATE_DAYS] different local days, or said in so many words ([FactOrigin.USER], [FactOrigin.EXTRACTED]). A gated fact closes nothing.
 * - A secret is never kept ([FactRules.holdsSecret]), nor a text the person marked "Not true" ([reject]).
 */
class Facts(private val store: MemoryStore) {
    private val db get() = store.db

    /** Keeps [f], or says why not. The text must be 1 to [FactRules.MAX_TEXT_CHARS] characters once cleaned. */
    fun remember(f: NewFact): RememberResult = synchronized(store.lock) {
        val text = FactRules.clean(f.text)
        require(text.isNotEmpty() && text.length <= FactRules.MAX_TEXT_CHARS) { "a fact is 1 to ${FactRules.MAX_TEXT_CHARS} characters" }
        // cut, then cleaned again: a cut never leaves a space at the end or half a character, so the export reads it back
        val about = f.about?.let { FactRules.clean(cut(FactRules.clean(it), FactRules.MAX_ABOUT_CHARS)) }?.takeIf { it.isNotEmpty() }
        val source = cut(f.source?.let(FactRules::clean)?.takeIf { it.isNotEmpty() } ?: f.author, FactRules.MAX_SOURCE_CHARS)
        if (FactRules.anySecret(f)) return RememberResult.Refused(RememberResult.Reason.SECRET)
        if (db.count("SELECT COUNT(*) FROM fact_rejections WHERE hash = ?", listOf(FactRules.rejectionHash(text))) > 0) {
            return RememberResult.Refused(RememberResult.Reason.REJECTED)
        }
        val now = store.now()
        val validFrom = f.validFrom ?: f.at
        require(f.validTo == null || f.validTo >= validFrom) { "a fact cannot end before it begins" }
        val sensitive = FactRules.classOf(text, about, f.sensitive)
        val norm = FactRules.norm(text)
        val day = Instant.ofEpochMilli(f.at).atZone(store.zone).toLocalDate().toEpochDay()
        db.transaction {
            val same = db.queryOne(
                "SELECT id, gated, seen_days FROM facts WHERE type = ? AND norm = ? AND (valid_to IS NULL OR valid_to > ?) ORDER BY created_at LIMIT 1",
                listOf(f.type.wire, norm, now),
            ) { Same(it.getString(0), it.getLong(1) == 1L, days(it.getString(2))) }
            if (same != null) {
                var gated = same.gated
                var origin: FactOrigin? = null
                var seen = same.days
                if (gated) {
                    if (f.origin == FactOrigin.INFERRED) { seen = seen + day; if (seen.size >= GATE_DAYS) gated = false } else { gated = false; origin = f.origin }
                }
                // the class only ever goes up: an earlier one stays, a fact that had none takes this one's
                db.execute(
                    "UPDATE facts SET gated = ?, seen_days = ?, origin = COALESCE(?, origin), sensitive = COALESCE(sensitive, ?), updated_at = ? WHERE id = ?",
                    listOf(if (gated) 1 else 0, daysText(seen), origin?.wire, sensitive?.wire, now, same.id),
                )
                return@transaction RememberResult.Stored(same.id, if (gated) emptyList() else supersede(f, same.id, validFrom, now), gated, duplicate = true)
            }
            val id = "f_" + Ids.new(now)
            val gated = f.origin == FactOrigin.INFERRED
            db.execute(
                "INSERT INTO facts(id, type, text, norm, about, valid_from, valid_to, superseded_by, origin, confidence, gated, seen_days, source, author, note_id, sensitive, in_profile, pinned, created_at, updated_at) " +
                    "VALUES(?,?,?,?,?,?,?,NULL,?,?,?,?,?,?,?,?,1,0,?,?)",
                listOf(id, f.type.wire, text, norm, about, validFrom, f.validTo, f.origin.wire, f.confidence?.coerceIn(0.0, 1.0), if (gated) 1 else 0,
                    if (gated) daysText(setOf(day)) else "", source, cut(f.author, MAX_AUTHOR_CHARS), f.noteId, sensitive?.wire, now, now),
            )
            RememberResult.Stored(id, if (gated) emptyList() else supersede(f, id, validFrom, now), gated, duplicate = false)
        }
    }

    /**
     * Closes the facts [f] names that are current and not sensitive (what the caller could have read), at [validFrom] (never before the
     * closed fact began), and says which. A caller that may not read facts closes none. What a reader can see is the profile: a
     * fact or preference the person leaves in it. Anything else (a lesson, a line the person took out of the profile) only the app
     * that wrote it may close: ids are long and random, but an id is not a permission (the review of D439).
     */
    private fun supersede(f: NewFact, by: String, validFrom: Long, now: Long): List<String> {
        if (!f.canSupersede) return emptyList()
        val closed = ArrayList<String>()
        for (old in f.supersedes.distinct().take(FactRules.MAX_SUPERSEDES)) {
            if (old == by) continue
            val n = db.execute(
                "UPDATE facts SET valid_to = MAX(valid_from, ?), superseded_by = ?, updated_at = ? " +
                    "WHERE id = ? AND gated = 0 AND sensitive IS NULL AND (valid_to IS NULL OR valid_to > ?) " +
                    "AND ((in_profile = 1 AND type IN (${FactType.inProfile.joinToString(",") { "'${it.wire}'" }})) OR author = ?)",
                listOf(validFrom, by, now, old, now, cut(f.author, MAX_AUTHOR_CHARS)),
            )
            if (n > 0) closed += old
        }
        return closed
    }

    /** The fact [id], or null. */
    fun get(id: String): Fact? = synchronized(store.lock) { db.queryOne("SELECT $COLS FROM facts WHERE id = ?", listOf(id), ::fact) }

    /** Every fact, newest first: for the person's own page and the tests. */
    fun all(): List<Fact> = synchronized(store.lock) { db.query("SELECT $COLS FROM facts ORDER BY created_at DESC, id", map = ::fact) }

    /** The person says a guess is true: it is no longer gated. False when there was no gated fact [id]. */
    fun confirm(id: String): Boolean = synchronized(store.lock) {
        db.execute("UPDATE facts SET gated = 0, updated_at = ? WHERE id = ? AND gated = 1", listOf(store.now(), id)) > 0
    }

    /**
     * The person says [id] is not true: it is deleted, and its words are refused from then on (only their hash is kept). False when there
     * was no such fact.
     */
    fun reject(id: String): Boolean = synchronized(store.lock) {
        db.transaction {
            val text = db.queryOne("SELECT text FROM facts WHERE id = ?", listOf(id)) { it.getString(0) } ?: return@transaction false
            db.execute("INSERT OR IGNORE INTO fact_rejections(hash, created_at) VALUES(?, ?)", listOf(FactRules.rejectionHash(text), store.now()))
            db.execute("UPDATE facts SET superseded_by = NULL WHERE superseded_by = ?", listOf(id))
            db.execute("DELETE FROM facts WHERE id = ?", listOf(id)) > 0
        }
    }

    /** The person keeps [id] first in their profile, or not. */
    fun setPinned(id: String, pinned: Boolean): Boolean = synchronized(store.lock) {
        db.execute("UPDATE facts SET pinned = ?, updated_at = ? WHERE id = ?", listOf(if (pinned) 1 else 0, store.now(), id)) > 0
    }

    /** The person lets [id] be in their profile, or not. */
    fun setInProfile(id: String, shown: Boolean): Boolean = synchronized(store.lock) {
        db.execute("UPDATE facts SET in_profile = ?, updated_at = ? WHERE id = ?", listOf(if (shown) 1 else 0, store.now(), id)) > 0
    }

    /**
     * The profile (spec 3.1): current, confirmed facts and preferences the person lets be in it, never a lesson and never one with a
     * sensitive class; the ones the person pinned first, then the newest. Each text is cut to [lineChars]; lines are taken in that order
     * while each line's length plus one still fits [capChars], and the first that does not ends the list, so a caller that keeps lines
     * in order until the cap keeps all of them.
     */
    fun profile(capChars: Int = PROFILE_CAP_CHARS, lineChars: Int = PROFILE_LINE_CHARS): List<ProfileLine> = synchronized(store.lock) {
        val rows = db.query(
            "SELECT id, text, author, updated_at FROM facts WHERE type IN (${FactType.inProfile.joinToString(",") { "'${it.wire}'" }}) AND gated = 0 AND sensitive IS NULL " +
                "AND in_profile = 1 AND (valid_to IS NULL OR valid_to > ?) ORDER BY pinned DESC, updated_at DESC, id",
            listOf(store.now()),
        ) { ProfileLine(it.getString(0), cut(it.getString(1), lineChars), it.getString(2), it.getLong(3)) }
        val out = ArrayList<ProfileLine>()
        var used = 0
        for (l in rows) {
            if (used + l.text.length + 1 > capChars) break
            out += l
            used += l.text.length + 1
        }
        out
    }

    private data class Same(val id: String, val gated: Boolean, val days: Set<Long>)

    private fun days(s: String): Set<Long> = s.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
    private fun daysText(d: Set<Long>): String = d.sorted().takeLast(GATE_DAYS).joinToString(",")

    private fun fact(r: Row) = Fact(
        id = r.getString(0), type = FactType.parse(r.getString(1)) ?: FactType.FACT, text = r.getString(2), about = r.getStringOrNull(3),
        validFrom = r.getLong(4), validTo = r.getLongOrNull(5), supersededBy = r.getStringOrNull(6),
        origin = FactOrigin.parse(r.getString(7)) ?: FactOrigin.EXTRACTED, confidence = if (r.isNull(8)) null else r.getDouble(8),
        gated = r.getLong(9) == 1L, source = r.getString(10), author = r.getString(11), noteId = r.getStringOrNull(12),
        sensitive = SensitiveClass.parse(r.getStringOrNull(13)), inProfile = r.getLong(14) == 1L, pinned = r.getLong(15) == 1L,
        createdAt = r.getLong(16), updatedAt = r.getLong(17),
    )

    companion object {
        /** A guess said on this many different local days is no longer gated (spec 6.2). */
        const val GATE_DAYS = 3
        /** The profile's whole size, and one line's (spec 3.1). */
        const val PROFILE_CAP_CHARS = 1200
        const val PROFILE_LINE_CHARS = 200
        const val MAX_AUTHOR_CHARS = 200
        private const val COLS = "id, type, text, about, valid_from, valid_to, superseded_by, origin, confidence, gated, source, author, note_id, sensitive, in_profile, pinned, created_at, updated_at"

        /** [s] cut to [max] characters, never inside a surrogate pair. */
        internal fun cut(s: String, max: Int): String {
            if (s.length <= max) return s
            var end = max
            if (end > 0 && Character.isHighSurrogate(s[end - 1])) end--
            return s.substring(0, end)
        }
    }
}
