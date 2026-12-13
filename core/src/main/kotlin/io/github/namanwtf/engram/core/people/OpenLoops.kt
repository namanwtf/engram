package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.Graph
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What is still open between the owner and the people of their day (D180 to D186): replies owed, promises both ways, missed calls not
 * returned, and questions the owner asked that got no answer. Computed from the memory on demand, never stored as such; what the person
 * says about a loop goes where it already belongs (an item marked done, a promise done or rejected, a question rejected, which is also
 * the extraction's feedback), and only a snooze or a "still open" is kept apart, in the encrypted meta table (D186).
 *
 * For Engram's own screens (the person pages, the open loops screen) and its two daily briefs (part 5) only: no Cosmos Link tool, no data
 * class and no card exposes them, and a missed-call loop is [OpenLoop.localOnly] (D142).
 */
class OpenLoops internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    /** The order of the loops; "What matters" (part 6) replaces it with its own ranking. */
    @Volatile var ranker: LoopRanker = DueAndAge

    /** Told what the person said about a loop, after it is saved: the feedback of "What matters" (part 6) when it is there. */
    @Volatile var onVerdict: ((OpenLoop, LoopVerdict) -> Unit)? = null

    /** Every open loop that [filter] lets through, in order. */
    fun list(now: Long = store.now(), filter: LoopFilter = LoopFilter()): LoopList = synchronized(store.lock) {
        if (filter.allowed.isEmpty()) return LoopList(emptyList())
        val marks = marks()
        val calls = CallMatch(store)
        val out = ArrayList<OpenLoop>()
        val iOwe = filter.side == null || filter.side == LoopSide.I_OWE
        val owed = filter.side == null || filter.side == LoopSide.OWED_TO_ME
        if (iOwe) out += repliesOwed(now, marks)
        if (iOwe || owed) out += promises(now, marks, mine = iOwe, theirs = owed)
        if (iOwe && filter.includeLocal) out += missedCalls(now, calls)
        if (owed) out += asked(now, marks)
        val kept = out.filter { l ->
            (filter.personId == null || l.personId == filter.personId) &&
                l.sensitivity in filter.allowed && (filter.includeLocal || !l.localOnly) &&
                (filter.includeSnoozed || (marks[l.id] as? Mark.Snooze)?.let { it.until <= now } != false)
        }
        LoopList(ranker.rank(kept, now))
    }

    /** One loop by id, snoozed or not; null when it is closed or gone. */
    fun get(id: String, now: Long = store.now()): OpenLoop? = list(now, LoopFilter(includeSnoozed = true)).loops.firstOrNull { it.id == id }

    // ---- what the person says -------------------------------------------------------------------------------------------------------

    /** "Done": the loop is closed where it lives (the memory, or the promise). False when there was no such open loop. */
    fun done(id: String): Boolean = verdict(id, LoopVerdict.DONE) { loop ->
        when (loop.kind) {
            LoopKind.REPLY_OWED, LoopKind.I_ASKED, LoopKind.MISSED_CALL -> markItemDone(loop.itemId)
            LoopKind.MY_PROMISE, LoopKind.THEIR_PROMISE -> for (c in promisesOf(loop)) db.execute("UPDATE commitments SET state = 'done' WHERE id = ?", listOf(c.first))
        }
    }

    /**
     * "Not a loop": what made it is rejected, so analysing the memory again does not bring it back and the rules' mistake is recorded
     * as their feedback (a rejected question or promise, like a fact rejected on the item screen). A missed call has no rule behind it:
     * it is closed like "Done".
     */
    fun notALoop(id: String): Boolean = verdict(id, LoopVerdict.NOT_A_LOOP) { loop ->
        when (loop.kind) {
            LoopKind.REPLY_OWED -> rejectQuestions(loop.itemId, "me")
            LoopKind.I_ASKED -> rejectQuestions(loop.itemId, "them")
            LoopKind.MISSED_CALL -> markItemDone(loop.itemId)
            LoopKind.MY_PROMISE, LoopKind.THEIR_PROMISE -> for ((cid, extractionId) in promisesOf(loop)) {
                db.execute("UPDATE commitments SET user_state = 'rejected' WHERE id = ?", listOf(cid))
                if (extractionId != null) db.execute("UPDATE extractions SET user_state = 'rejected' WHERE id = ?", listOf(extractionId))
            }
        }
        store.refreshGist(loop.itemId) // the title may have come from what was rejected
    }

    /** "Snooze": hidden until [until] (the start of the day the person picked), then back where it was. */
    fun snooze(id: String, until: Long): Boolean = verdict(id, LoopVerdict.SNOOZED) { setMark(id, "snooze:$until") }

    /** "Still open" on a loop shown as probably done: it counts again from now (D183). */
    fun stillOpen(id: String): Boolean = verdict(id, LoopVerdict.STILL_OPEN) { setMark(id, "keep:${store.now()}") }

    private fun verdict(id: String, v: LoopVerdict, apply: (OpenLoop) -> Unit): Boolean {
        val loop = synchronized(store.lock) {
            val loop = get(id) ?: return false
            db.transaction {
                apply(loop)
                if (v == LoopVerdict.DONE || v == LoopVerdict.NOT_A_LOOP) setMark(id, null)
                store.audit.log("user", "loop_" + v.name.lowercase(), if (loop.localOnly) "local" else loop.sensitivity.wire, loop.kind.wire, 1)
            }
            loop
        }
        runCatching { store.cards.refresh() } // a reply or a promise closed here closes its card too
        runCatching { onVerdict?.invoke(loop, v) }
        return true
    }

    private fun markItemDone(itemId: String) { db.execute("UPDATE items SET state = 'done', updated_at = ? WHERE id = ? AND state = 'active'", listOf(store.now(), itemId)) }

    private fun rejectQuestions(itemId: String, askedOf: String) {
        db.execute(
            "UPDATE extractions SET user_state = 'rejected' WHERE item_id = ? AND kind = 'question' AND user_state != 'rejected' AND attrs LIKE ?",
            listOf(itemId, "%\"${QuestionAttrs.ASKED_OF}\":\"$askedOf\"%"),
        )
    }

    /** The commitments behind a promise loop (one, or a corrected one and the rules' copy): (id, extraction id). */
    private fun promisesOf(loop: OpenLoop): List<Pair<String, String?>> {
        val direction = if (loop.kind == LoopKind.MY_PROMISE) "mine" else "theirs"
        return db.query("SELECT id, what, extraction_id FROM commitments WHERE item_id = ? AND direction = ? AND state = 'open'", listOf(loop.itemId, direction)) {
            Triple(it.getString(0), it.getString(1), it.getStringOrNull(2))
        }.filter { OpenLoop.promiseId(loop.itemId, direction, it.second) == loop.id }.map { it.first to it.third }
    }

    // ---- the marks: a snooze, or "still open" ------------------------------------------------------------------------------------------

    private sealed interface Mark {
        data class Snooze(val until: Long) : Mark
        data class Keep(val at: Long) : Mark
    }

    private fun marks(): Map<String, Mark> = db.query("SELECT key, value FROM meta WHERE key LIKE ?", listOf("$MARK_PREFIX%")) { it.getString(0) to it.getString(1) }
        .mapNotNull { (k, v) ->
            val mark = when {
                v.startsWith("snooze:") -> v.substringAfter(':').toLongOrNull()?.let { Mark.Snooze(it) }
                v.startsWith("keep:") -> v.substringAfter(':').toLongOrNull()?.let { Mark.Keep(it) }
                else -> null
            }
            mark?.let { k.removePrefix(MARK_PREFIX) to it }
        }.toMap()

    private fun setMark(id: String, value: String?) {
        if (value == null) db.execute("DELETE FROM meta WHERE key = ?", listOf(MARK_PREFIX + id))
        else db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(MARK_PREFIX + id, value))
    }

    /** For the forget cascade: the marks of loops of these memories go with them (D186). */
    internal fun forgetMarksOf(itemIds: Collection<String>) {
        for (id in itemIds) {
            db.execute("DELETE FROM meta WHERE key LIKE ? OR key LIKE ?", listOf("$MARK_PREFIX%:$id", "$MARK_PREFIX%:$id:%"))
        }
    }

    /** For forgetting a person: the marks of the promises to and from them, which go with the promises. */
    internal fun forgetPromiseMarksOf(entityId: String) {
        for ((itemId, direction, what) in db.query("SELECT item_id, direction, what FROM commitments WHERE entity_id = ?", listOf(entityId)) { Triple(it.getString(0), it.getString(1), it.getString(2)) }) {
            setMark(OpenLoop.promiseId(itemId, direction, what), null)
        }
    }

    /** For forgetting everything. */
    internal fun forgetAllMarks() { db.execute("DELETE FROM meta WHERE key LIKE ?", listOf("$MARK_PREFIX%")) }

    /**
     * When a loop with no evidence either way began counting: when it began, or the last "still open". It is probably done after
     * [PROBABLY_DONE_MS] and closes after [AGE_OUT_MS] (D183).
     */
    private fun clock(id: String, since: Long, marks: Map<String, Mark>): Long = maxOf(since, (marks[id] as? Mark.Keep)?.at ?: Long.MIN_VALUE)

    // ---- the rules ------------------------------------------------------------------------------------------------------------------

    /**
     * Someone asked the owner something (an incoming question put to the owner, as the reply-owed card) and the owner has not replied:
     * closed by a later message of the owner's in the same conversation or to the same person, when the source shows the owner's own
     * messages; otherwise by a tap, or by age (D183).
     */
    private fun repliesOwed(now: Long, marks: Map<String, Mark>): List<OpenLoop> {
        val kept = marks.filter { it.value is Mark.Keep && it.key.startsWith(LoopKind.REPLY_OWED.wire + ":") }.keys.map { it.substringAfter(':') }
        val rows = questionRows("me", "i.direction = 'incoming'", now - AGE_OUT_MS, kept)
        val out = ArrayList<OpenLoop>()
        for (r in rows) {
            val answered = db.query(
                "SELECT 1 FROM items WHERE direction = 'outgoing' AND created_at > ? AND ((? IS NOT NULL AND thread = ?) OR (? IS NOT NULL AND sender = ?)) LIMIT 1",
                listOf(r.created, r.thread, r.thread, r.sender, r.sender),
            ) { 1 }.isNotEmpty()
            if (answered) continue
            val id = "${LoopKind.REPLY_OWED.wire}:${r.itemId}"
            val person = senderOf(r.itemId, r.sender)
            loopWithAge(id, r.created, now, marks)?.let { (probably, closes) ->
                out += OpenLoop(
                    id, LoopKind.REPLY_OWED, person?.first, person?.second ?: r.sender, r.itemId, r.value, r.created,
                    probablyDone = probably, closesAt = closes, app = r.app, sensitivity = r.sensitivity, source = r.source,
                )
            }
        }
        return out
    }

    /**
     * The owner asked someone something (D182: what the owner wrote, or an outgoing message when a source has them) and no answer came:
     * closed by a later message from them (in the same conversation, or sent by the same person), otherwise by a tap, or by age.
     */
    private fun asked(now: Long, marks: Map<String, Mark>): List<OpenLoop> {
        val kept = marks.filter { it.value is Mark.Keep && it.key.startsWith(LoopKind.I_ASKED.wire + ":") }.keys.map { it.substringAfter(':') }
        val rows = questionRows("them", "i.direction != 'incoming'", now - AGE_OUT_MS, kept, minConfidence = AskConfidence.UNSURE)
        val out = ArrayList<OpenLoop>()
        for (r in rows) {
            val to = r.attrs[QuestionAttrs.TO]
            val personId = to?.let { store.graph.find("person", it) } ?: firstPersonOf(r.itemId)?.first
            // a name in lower case or in Devanagari is only an ask when it is someone Engram knows
            if (r.confidence < AskConfidence.SURE && personId == null) continue
            val name = personId?.let { pid -> db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(pid)) { it.getString(0) } } ?: to
            val answered = db.query(
                "SELECT 1 FROM items j WHERE j.direction = 'incoming' AND j.created_at > ? AND ((? IS NOT NULL AND j.thread = ?) OR " +
                    "(? IS NOT NULL AND EXISTS (SELECT 1 FROM links l WHERE l.src_type = 'item' AND l.src_id = j.id AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
                    "AND l.dst_id = ? AND l.how IN ('sender', '${Graph.HOW_SPLIT}') AND l.user_state != 'rejected'))) LIMIT 1",
                listOf(r.created, r.thread, r.thread, personId, personId),
            ) { 1 }.isNotEmpty()
            if (answered) continue
            val id = "${LoopKind.I_ASKED.wire}:${r.itemId}"
            loopWithAge(id, r.created, now, marks)?.let { (probably, closes) ->
                out += OpenLoop(
                    id, LoopKind.I_ASKED, personId, name, r.itemId, r.value, r.created, probablyDone = probably, closesAt = closes, app = r.app,
                    sensitivity = r.sensitivity, source = r.source,
                )
            }
        }
        return out
    }

    private object AskConfidence {
        const val SURE = 0.6
        const val UNSURE = 0.5
    }

    /** Whether a loop with no evidence is still shown, and if so whether it is probably done and when it closes; null once closed. */
    private fun loopWithAge(id: String, since: Long, now: Long, marks: Map<String, Mark>): Pair<Boolean, Long>? {
        val from = clock(id, since, marks)
        val closes = from + AGE_OUT_MS
        if (now >= closes) return null
        return (now - from >= PROBABLY_DONE_MS) to closes
    }

    private class QuestionRow(
        val itemId: String, val created: Long, val sender: String?, val thread: String?, val app: String?, val sensitivity: Sensitivity,
        val value: String, val attrs: Map<String, String>, val confidence: Double, val source: CaptureSource,
    )

    /** The first question of each active memory of the last [since] (and of the memories in [alsoItems]) put to [askedOf]. */
    private fun questionRows(askedOf: String, direction: String, since: Long, alsoItems: List<String>, minConfidence: Double = 0.6): List<QuestionRow> {
        val extra = if (alsoItems.isEmpty()) "" else " OR i.id IN (${alsoItems.joinToString(",") { "?" }})"
        val rows = db.query(
            "SELECT i.id, i.created_at, i.sender, i.thread, i.app, i.sensitivity, e.value, e.attrs, e.confidence, i.source FROM items i JOIN extractions e ON e.item_id = i.id " +
                "WHERE $direction AND i.state = 'active' AND (i.created_at >= ?$extra) AND e.kind = 'question' AND e.user_state != 'rejected' AND e.confidence >= ? " +
                "AND e.attrs LIKE ? ORDER BY i.created_at DESC, e.span_start",
            listOf<Any?>(since) + alsoItems + listOf(minConfidence, "%\"${QuestionAttrs.ASKED_OF}\":\"$askedOf\"%"),
        ) {
            QuestionRow(
                it.getString(0), it.getLong(1), it.getStringOrNull(2), it.getStringOrNull(3), it.getStringOrNull(4), Sensitivity.parse(it.getString(5)), it.getString(6),
                attrs(it.getString(7)), it.getDouble(8), CaptureSource.parse(it.getString(9)),
            )
        }
        val seen = HashSet<String>()
        return rows.filter { seen.add(it.itemId) }
    }

    /** The person who sent a memory: the sender's link (or the one the person moved it to), else the sender's name if it is a known person. */
    private fun senderOf(itemId: String, sender: String?): Pair<String, String>? {
        db.queryOne(
            "SELECT e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.src_type = 'item' AND l.src_id = ? AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
                "AND l.how IN ('sender', '${Graph.HOW_SPLIT}') AND l.user_state != 'rejected' AND e.user_state != 'rejected' AND e.type = 'person' ORDER BY l.how = 'sender'",
            listOf(itemId),
        ) { it.getString(0) to it.getString(1) }?.let { return it }
        val id = sender?.let { store.graph.find("person", it, firstName = false) } ?: return null
        return db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(id)) { id to it.getString(0) }
    }

    private fun firstPersonOf(itemId: String): Pair<String, String>? = db.queryOne(
        "SELECT e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.src_type = 'item' AND l.src_id = ? AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
            "AND l.user_state != 'rejected' AND e.user_state != 'rejected' AND e.type = 'person' ORDER BY l.confidence DESC, e.name",
        listOf(itemId),
    ) { it.getString(0) to it.getString(1) }

    /**
     * Promises, both ways (the commitments the rules found, with the person they were made to or by). A promise with no date is probably
     * done after two weeks, one with a date a week after it; neither closes on its own (D183).
     */
    private fun promises(now: Long, marks: Map<String, Mark>, mine: Boolean, theirs: Boolean): List<OpenLoop> {
        val rows = db.query(
            "SELECT c.item_id, c.direction, c.entity_id, c.what, c.due_at, c.user_state, i.created_at, i.sensitivity, i.app, en.name, i.source FROM commitments c " +
                "JOIN items i ON i.id = c.item_id LEFT JOIN entities en ON en.id = c.entity_id AND en.user_state != 'rejected' " +
                "WHERE c.state = 'open' AND c.user_state != 'rejected' AND i.state != 'archived' AND c.confidence >= 0.5 ORDER BY c.user_state = 'auto', c.created_at",
        ) { r -> PromiseRow(r.getString(0), r.getString(1), r.getStringOrNull(9)?.let { r.getStringOrNull(2) }, r.getString(3), r.getLongOrNull(4), r.getLong(6), Sensitivity.parse(r.getString(7)), r.getStringOrNull(8), r.getStringOrNull(9), CaptureSource.parse(r.getString(10))) }
        val out = LinkedHashMap<String, OpenLoop>()
        for (p in rows) {
            val isMine = p.direction == "mine"
            if ((isMine && !mine) || (!isMine && !theirs)) continue
            val id = OpenLoop.promiseId(p.itemId, p.direction, p.what)
            if (id in out) continue // the person's corrected promise comes first; the rules' copy of it is the same loop
            val from = clock(id, p.created, marks)
            val probably = if (p.dueAt != null) now - p.dueAt >= OVERDUE_PROBABLY_MS else now - from >= PROBABLY_DONE_MS
            out[id] = OpenLoop(
                id, if (isMine) LoopKind.MY_PROMISE else LoopKind.THEIR_PROMISE, p.entityId, p.name, p.itemId, p.what, p.created, p.dueAt,
                probablyDone = probably, app = p.app, sensitivity = p.sensitivity, source = p.source,
            )
        }
        return out.values.toList()
    }

    private class PromiseRow(
        val itemId: String, val direction: String, val entityId: String?, val what: String, val dueAt: Long?, val created: Long,
        val sensitivity: Sensitivity, val app: String?, val name: String?, val source: CaptureSource,
    )

    /**
     * A missed call not returned (D181): part 3's call-back rule ([CallRules.callBacks]: a missed call from a number with no outgoing
     * call, and no answered call, to or from that number after it, within [CallRules.CALL_BACK_WINDOW_MS]), and also no such call with
     * the same name on another number. A missed call the person marked done counts as answered. Local only (D142).
     */
    private fun missedCalls(now: Long, match: CallMatch): List<OpenLoop> {
        val rows = db.query(
            "SELECT c.item_id, c.number, c.name, c.type, c.started_at, c.duration_s, c.presentation, c.name_by_user, i.sensitivity, i.state FROM calls c JOIN items i ON i.id = c.item_id " +
                "WHERE c.started_at >= ? AND i.state != 'archived'",
            listOf(now - CallRules.CALL_BACK_WINDOW_MS),
        ) { r ->
            val type = CallType.parse(r.getString(3)) ?: CallType.INCOMING
            // marked done: as good as a call back, so it and the missed calls before it are answered
            val seen = if (r.getString(9) == "done" && type.missed) CallType.OUTGOING else type
            Triple(r.getString(0), CallDetails(r.getString(1), r.getStringOrNull(2), seen, r.getLong(4), r.getLong(5), nameByUser = r.getLong(7) == 1L), Sensitivity.parse(r.getString(8)))
        }
        val out = ArrayList<OpenLoop>()
        for (cb in CallRules.callBacks(rows, now)) {
            val name = cb.name?.let(Text::normName)?.takeIf { it.isNotEmpty() }
            // called back or answered on another number under the same name
            val returned = name != null && rows.any { (_, c, _) ->
                c.startedAt > cb.at && (c.type == CallType.OUTGOING || (c.type == CallType.INCOMING && c.durationS > 0)) && c.name?.let(Text::normName) == name
            }
            if (returned) continue
            val sensitivity = rows.firstOrNull { it.first == cb.itemId }?.third ?: Sensitivity.PERSONAL
            val personId = match.personOf(cb.name, cb.number)
            val personName = personId?.let { pid -> db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(pid)) { it.getString(0) } } ?: cb.name
            out += OpenLoop(
                "${LoopKind.MISSED_CALL.wire}:${cb.itemId}", LoopKind.MISSED_CALL, personId, personName, cb.itemId, cb.name ?: cb.number, cb.at,
                count = cb.missedCount, sensitivity = sensitivity, localOnly = true, number = cb.number, source = CaptureSource.CALL_LOG,
            )
        }
        return out
    }

    private fun attrs(s: String): Map<String, String> = runCatching {
        (Json.parseToJsonElement(s) as JsonObject).mapValues { (it.value as? JsonPrimitive)?.content.orEmpty() }
    }.getOrDefault(emptyMap())

    companion object {
        /** A loop with no evidence either way is "probably done?" after two weeks. */
        const val PROBABLY_DONE_MS = 14 * OpenLoop.DAY
        /** ...and closes a week after that, unless the person said "still open" (D183). */
        const val AGE_OUT_MS = 21 * OpenLoop.DAY
        /** A promise with a date is "probably done?" a week after the date. */
        const val OVERDUE_PROBABLY_MS = 7 * OpenLoop.DAY
        internal const val MARK_PREFIX = "loop:"
    }
}
