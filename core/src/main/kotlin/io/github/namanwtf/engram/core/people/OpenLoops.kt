package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.AskRules
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.CommitmentFacts
import io.github.namanwtf.engram.core.store.DoneUndo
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
 * Every loop ages out (D183): nothing stays "probably done?" for ever, and every query reads a bounded window of time (plus the few
 * memories that carry a mark), so the cost does not grow with the years kept.
 *
 * For Engram's own screens (the person pages, the open loops screen) and its two daily briefs (part 5) only: no Cosmos Link tool, no data
 * class and no card exposes them, and a missed-call loop is [OpenLoop.localOnly] (D142), returned only when [LoopFilter.includeLocal].
 */
class OpenLoops internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    /** The order of the loops (D185): "What matters" ([MattersRanker]), set by the store; [DueAndAge] without it. */
    @Volatile var ranker: LoopRanker = DueAndAge

    /** Told what the person said about a loop, after it is saved (besides the feedback to "What matters", which is built in). */
    @Volatile var onVerdict: ((OpenLoop, LoopVerdict) -> Unit)? = null

    /** Every open loop that [filter] lets through, in order. */
    fun list(now: Long = store.now(), filter: LoopFilter = LoopFilter()): LoopList = synchronized(store.lock) {
        if (filter.allowed.isEmpty()) return LoopList(emptyList())
        people.clear()
        val marks = marks(now)
        val out = ArrayList<OpenLoop>()
        val iOwe = filter.side == null || filter.side == LoopSide.I_OWE
        val owed = filter.side == null || filter.side == LoopSide.OWED_TO_ME
        if (iOwe) out += repliesOwed(now, marks)
        if (iOwe || owed) out += promises(now, marks, mine = iOwe, theirs = owed)
        if (iOwe && filter.includeLocal) out += missedCalls(now, CallMatch(store))
        if (owed) out += asked(now, marks)
        val kept = out.filter { l ->
            (filter.personId == null || l.personId == filter.personId) &&
                l.sensitivity in filter.allowed && (filter.includeLocal || !l.localOnly) &&
                (filter.includeSnoozed || (marks[l.id] as? Mark.Snooze)?.let { it.until <= now } != false)
        }
        LoopList(ranker.rank(kept, now))
    }

    /**
     * The loops that TASKS on Home lists themselves (D340): a missed call not returned and a question the owner asked, which no card
     * stands for, so they had no list of their own once the open loops page went. A loop whose memory already has a card on Home
     * ([cardItems], the cards' items) is left to that card. The usual order. Engram's own screen only: missed calls are local (D142),
     * and nothing here is a card or reaches Cosmos Link.
     */
    fun forTasks(now: Long = store.now(), cardItems: Set<String> = emptySet()): List<OpenLoop> =
        list(now, LoopFilter(includeLocal = true)).loops.filter { it.kind in TASK_KINDS && it.itemId !in cardItems }

    /**
     * "Done" on a loop that lives on its memory (a reply owed, a question asked, a missed call), with what puts it back: the memory's
     * state, the cards made from it and the loop's mark ([io.github.namanwtf.engram.core.store.CardEngine.undoDone]). Null when there
     * was no such open loop, or it is a promise (whose circle is [io.github.namanwtf.engram.core.store.CardEngine.promiseDone]).
     */
    fun doneWithUndo(id: String): DoneUndo? = synchronized(store.lock) {
        val loop = get(id) ?: return null
        if (loop.kind == LoopKind.MY_PROMISE || loop.kind == LoopKind.THEIR_PROMISE) return null
        val mark = db.queryOne("SELECT value FROM meta WHERE key = ?", listOf(MARK_PREFIX + id)) { it.getString(0) }?.let { MARK_PREFIX + id to it }
        val undo = store.cards.beforeItemDone(loop.itemId, mark) ?: return null
        if (!done(id)) return null
        undo
    }

    /** One loop by id, snoozed or not; null when it is closed or gone. */
    fun get(id: String, now: Long = store.now()): OpenLoop? =
        list(now, LoopFilter(includeSnoozed = true, includeLocal = id.startsWith(LoopKind.MISSED_CALL.wire + ":"))).loops.firstOrNull { it.id == id }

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
     * as their feedback (a rejected question or promise, like a fact rejected on the item screen), and "What matters" learns it as a
     * "Not important" on that memory (never for a missed call, which is never given to it). A missed call has no rule behind it: it is
     * closed like "Done".
     */
    fun notALoop(id: String): Boolean = verdict(id, LoopVerdict.NOT_A_LOOP) { loop ->
        when (loop.kind) {
            LoopKind.REPLY_OWED -> rejectQuestions(loop.itemId, "me") { _, _ -> true }
            LoopKind.I_ASKED -> rejectQuestions(loop.itemId, "them") { value, attrs -> askId(loop.itemId, attrs[QuestionAttrs.TO], value) == loop.id }
            LoopKind.MISSED_CALL -> markItemDone(loop.itemId)
            LoopKind.MY_PROMISE, LoopKind.THEIR_PROMISE -> for ((cid, extractionId) in promisesOf(loop)) {
                db.execute("UPDATE commitments SET user_state = 'rejected' WHERE id = ?", listOf(cid))
                if (extractionId != null) db.execute("UPDATE extractions SET user_state = 'rejected' WHERE id = ?", listOf(extractionId))
            }
        }
        store.refreshGist(loop.itemId) // the title may have come from what was rejected
    }

    /** "Snooze": hidden until [until] (the start of the day the person picked), then back, counting again from then (D183). */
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
                // "What matters" learns from "Not a loop" as from "Not important"; a loop built from calls is never given to it (D142)
                if (v == LoopVerdict.NOT_A_LOOP && !loop.localOnly) MattersRanker.candidateOf(store, loop)?.let { store.matters.record(it, Signal.LESS) }
            }
            loop
        }
        runCatching { store.cards.refresh() } // a reply or a promise closed here closes its card too
        runCatching { onVerdict?.invoke(loop, v) }
        return true
    }

    private fun markItemDone(itemId: String) { db.execute("UPDATE items SET state = 'done', updated_at = ? WHERE id = ? AND state = 'active'", listOf(store.now(), itemId)) }

    private fun rejectQuestions(itemId: String, askedOf: String, which: (String, Map<String, String>) -> Boolean) {
        val rows = db.query(
            "SELECT id, value, attrs FROM extractions WHERE item_id = ? AND kind = 'question' AND user_state != 'rejected' AND attrs LIKE ?",
            listOf(itemId, "%\"${QuestionAttrs.ASKED_OF}\":\"$askedOf\"%"),
        ) { Triple(it.getString(0), it.getString(1), attrs(it.getString(2))) }
        for ((id, value, attrs) in rows) if (which(value, attrs)) db.execute("UPDATE extractions SET user_state = 'rejected' WHERE id = ?", listOf(id))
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
        /** Hidden until [until]; from then it counts again as from a "still open" at [until]. */
        data class Snooze(val until: Long) : Mark
        data class Keep(val at: Long) : Mark
    }

    /**
     * The marks, tidied as they are read: a snooze that has ended becomes a "still open" at its end (so a long snooze never lets the loop
     * close unseen, D183), and a "still open" older than [AGE_OUT_MS] no longer changes anything and goes.
     */
    private fun marks(now: Long): Map<String, Mark> {
        val raw = db.query("SELECT key, value FROM meta WHERE key LIKE ?", listOf("$MARK_PREFIX%")) { it.getString(0) to it.getString(1) }
        val out = HashMap<String, Mark>()
        val rewrite = ArrayList<Pair<String, String?>>()
        for ((k, v) in raw) {
            val id = k.removePrefix(MARK_PREFIX)
            val mark = when {
                v.startsWith("snooze:") -> v.substringAfter(':').toLongOrNull()?.let { Mark.Snooze(it) }
                v.startsWith("keep:") -> v.substringAfter(':').toLongOrNull()?.let { Mark.Keep(it) }
                else -> null
            }
            when {
                mark == null -> rewrite += id to null
                mark is Mark.Snooze && mark.until <= now -> {
                    if (now - mark.until >= AGE_OUT_MS) rewrite += id to null
                    else { rewrite += id to "keep:${mark.until}"; out[id] = Mark.Keep(mark.until) }
                }
                mark is Mark.Keep && now - mark.at >= AGE_OUT_MS -> rewrite += id to null
                else -> out[id] = mark
            }
        }
        if (rewrite.isNotEmpty()) db.transaction { for ((id, value) in rewrite) setMark(id, value) }
        return out
    }

    private fun setMark(id: String, value: String?) {
        if (value == null) db.execute("DELETE FROM meta WHERE key = ?", listOf(MARK_PREFIX + id))
        else db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(MARK_PREFIX + id, value))
    }

    /** The memories with a mark on a loop of [kinds]: read whatever their age, so a snooze or a "still open" is never lost to the window. */
    private fun markedItems(marks: Map<String, Mark>, vararg kinds: LoopKind): List<String> =
        marks.keys.filter { k -> kinds.any { k.startsWith(it.wire + ":") } }.map { it.split(':')[1] }.distinct()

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

    /**
     * A loop's words as Home, the brief and the ranked list show them: the question or the promise without a code or a secret's value
     * (D411). The loop's id is made from the words as stored, so it does not change with this.
     */
    private fun shownWhat(what: String, sensitivity: Sensitivity): String = SecretWords.shown(what, sensitivity == Sensitivity.SENSITIVE)

    /** For forgetting everything. */
    internal fun forgetAllMarks() { db.execute("DELETE FROM meta WHERE key LIKE ?", listOf("$MARK_PREFIX%")) }

    /** The latest "still open" on a loop (the end of a snooze counts as one, and a snooze still running too); null when there is none. */
    private fun keptAt(id: String, marks: Map<String, Mark>): Long? = when (val m = marks[id]) {
        is Mark.Keep -> m.at
        is Mark.Snooze -> m.until
        null -> null
    }

    /** When a loop with no evidence either way began counting: when it began, or the last "still open" (D183). */
    private fun clock(id: String, since: Long, marks: Map<String, Mark>): Long = maxOf(since, keptAt(id, marks) ?: Long.MIN_VALUE)

    // ---- the rules ------------------------------------------------------------------------------------------------------------------

    /**
     * Someone asked the owner something (an incoming question put to the owner, as the reply-owed card) and the owner has not replied:
     * closed by a later message of the owner's in the same conversation or to the same person, when the source shows the owner's own
     * messages; otherwise by a tap, or by age (D183). A question that opens with someone else's name ("Riya, are you coming?" from Mom in
     * the family chat) was put to them, not to the owner.
     */
    private fun repliesOwed(now: Long, marks: Map<String, Mark>): List<OpenLoop> {
        val rows = questionRows("me", "i.direction = 'incoming'", now - AGE_OUT_MS, now, markedItems(marks, LoopKind.REPLY_OWED)).distinctBy { it.itemId }
        if (rows.isEmpty()) return emptyList()
        val replies = Latest.of(db, "outgoing", rows.minOf { it.created }, now)
        val out = ArrayList<OpenLoop>()
        for (r in rows) {
            if (replies.after(r.thread, r.sender, r.created)) continue
            val person = senderOf(r.itemId, r.sender)
            if (putToSomeoneElse(r, person?.first)) continue
            val id = "${LoopKind.REPLY_OWED.wire}:${r.itemId}"
            loopWithAge(id, r.created, now, marks)?.let { (probably, closes) ->
                out += OpenLoop(
                    id, LoopKind.REPLY_OWED, person?.first, person?.second ?: r.sender, r.itemId, shownWhat(r.value, r.sensitivity), r.created,
                    probablyDone = probably, closesAt = closes, app = r.app, sensitivity = r.sensitivity, source = r.source,
                )
            }
        }
        return out
    }

    /**
     * A question that opens with a name and a comma was put to that person: when the name is someone Engram knows who did not send it, or
     * when the conversation looks like a group (its name is not the sender's). The owner's own name is not known to Engram, so in a chat
     * it cannot tell from a group, "Naman, are you coming?" may be read as put to someone else; it is never read the other way.
     */
    private fun putToSomeoneElse(r: QuestionRow, senderId: String?): Boolean {
        val name = AskRules.vocative(r.value) ?: return false
        val known = people.getOrPut("name:" + name) { store.graph.find("person", name, firstName = false)?.let { it to name } }?.first
        if (known != null) return known != senderId
        val chat = r.thread?.substringAfter('|')?.let(Text::normName)?.takeIf { it.isNotEmpty() } ?: return false
        val sender = r.sender?.let(Text::normName)?.takeIf { it.isNotEmpty() } ?: return false
        return chat != sender
    }

    /**
     * The owner asked someone something (D182: what the owner wrote, or an outgoing message when a source has them) and no answer came:
     * closed by a later message from them (in the same conversation, or sent by the same person), otherwise by a tap, or by age. Each
     * ask of a note is its own loop. The name is matched as written or by a unique first name (the owner writes "Asked Riya" of Riya
     * Sharma), unlike a call's name (D181), which the phone wrote and which must be the person's name or an alias.
     */
    private fun asked(now: Long, marks: Map<String, Mark>): List<OpenLoop> {
        val rows = questionRows("them", "i.direction != 'incoming'", now - AGE_OUT_MS, now, markedItems(marks, LoopKind.I_ASKED), minConfidence = AskConfidence.UNSURE)
        if (rows.isEmpty()) return emptyList()
        val answers = Latest.of(db, "incoming", rows.minOf { it.created }, now)
        val out = ArrayList<OpenLoop>()
        val seen = HashSet<String>()
        for (r in rows) {
            val to = r.attrs[QuestionAttrs.TO]
            val personId = to?.let { store.graph.find("person", it) } ?: firstPersonOf(r.itemId)?.first
            // a name in lower case or in Devanagari, or one that only opens a question ("Asha, can you ...?"), is an ask only when it is
            // someone Engram knows
            if (r.confidence < AskConfidence.SURE && personId == null) continue
            val id = askId(r.itemId, to, r.value)
            if (!seen.add(id)) continue
            val name = personId?.let { pid -> db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(pid)) { it.getString(0) } } ?: to
            val answered = answers.after(r.thread, null, r.created) || (personId != null && (db.queryOne(
                "SELECT MAX(j.created_at) FROM links l JOIN items j ON j.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.src_type = 'item' " +
                    "AND l.rel = 'mentions' AND l.how IN ($SENDER_HOWS) AND l.user_state != 'rejected' AND j.direction = 'incoming'",
                listOf(personId),
            ) { it.getLongOrNull(0) } ?: Long.MIN_VALUE) > r.created)
            if (answered) continue
            loopWithAge(id, r.created, now, marks)?.let { (probably, closes) ->
                out += OpenLoop(
                    id, LoopKind.I_ASKED, personId, name, r.itemId, shownWhat(r.value, r.sensitivity), r.created, probablyDone = probably, closesAt = closes, app = r.app,
                    sensitivity = r.sensitivity, source = r.source,
                )
            }
        }
        return out
    }

    /**
     * The newest message of one direction per conversation and per sender since a time, read once through the time index: "did the owner
     * write in this conversation after the question?" without a query per question.
     */
    private class Latest(private val byThread: Map<String, Long>, private val bySender: Map<String, Long>) {
        fun after(thread: String?, sender: String?, at: Long): Boolean =
            (thread != null && (byThread[thread] ?: Long.MIN_VALUE) > at) || (sender != null && (bySender[sender] ?: Long.MIN_VALUE) > at)

        companion object {
            /** The newest memory in each conversation and from each sender, in ([since], [until]]: never one dated after now (D187). */
            fun of(db: io.github.namanwtf.engram.core.db.SqlDb, direction: String, since: Long, until: Long): Latest {
                val byThread = HashMap<String, Long>()
                val bySender = HashMap<String, Long>()
                db.query(
                    "SELECT thread, sender, MAX(created_at) FROM items INDEXED BY items_created WHERE created_at > ? AND created_at <= ? AND direction = ? GROUP BY thread, sender",
                    listOf(since, until, direction),
                ) { r ->
                    val at = r.getLong(2)
                    r.getStringOrNull(0)?.let { byThread.merge(it, at, ::maxOf) }
                    r.getStringOrNull(1)?.let { bySender.merge(it, at, ::maxOf) }
                }
                return Latest(byThread, bySender)
            }
        }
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

    /**
     * The questions put to [askedOf] in the active memories made since [since] (read through the time index, so only that window is
     * read), and in the memories [alsoItems] (marked ones, by id); newest memory first, in the order of the text.
     */
    private fun questionRows(askedOf: String, direction: String, since: Long, until: Long, alsoItems: List<String>, minConfidence: Double = 0.6): List<QuestionRow> {
        val tail = listOf(minConfidence, "%\"${QuestionAttrs.ASKED_OF}\":\"$askedOf\"%")
        val rows = db.query(questionSql(direction, byIds = 0), listOf<Any?>(since, until) + tail, ::questionRow).toMutableList()
        if (alsoItems.isNotEmpty()) {
            val have = rows.mapTo(HashSet()) { it.itemId }
            for (chunk in alsoItems.filter { it !in have }.chunked(500)) rows += db.query(questionSql(direction, byIds = chunk.size), chunk + tail, ::questionRow)
        }
        // stable: the questions of one memory stay in the order of its text
        return rows.sortedByDescending { it.created }
    }

    private fun questionRow(it: Row) = QuestionRow(
        it.getString(0), it.getLong(1), it.getStringOrNull(2), it.getStringOrNull(3), it.getStringOrNull(4), Sensitivity.parse(it.getString(5)), it.getString(6),
        attrs(it.getString(7)), it.getDouble(8), CaptureSource.parse(it.getString(9)),
    )

    /** The person who sent a memory: the sender's link (or the one the person moved the sender to), else the sender's name if it is a known person. */
    private fun senderOf(itemId: String, sender: String?): Pair<String, String>? {
        db.queryOne(
            "SELECT e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.item_id = ? AND l.src_type = 'item' AND l.src_id = l.item_id AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
                "AND l.how IN ($SENDER_HOWS) AND l.user_state != 'rejected' AND e.user_state != 'rejected' AND e.type = 'person' ORDER BY l.how = 'sender' DESC",
            listOf(itemId),
        ) { it.getString(0) to it.getString(1) }?.let { return it }
        // the person moved the sender away from the person of that name: the name is no longer theirs
        if (db.count("SELECT COUNT(*) FROM links WHERE item_id = ? AND src_type = 'item' AND src_id = item_id AND how = 'sender' AND user_state = 'rejected'", listOf(itemId)) > 0) return null
        return sender?.let { name -> people.getOrPut("sender:" + name) { store.graph.find("person", name, firstName = false)?.let { id -> entityName(id)?.let { id to it } } } }
    }

    /** People found by name during one [list], under the lock (a name asked about many times is looked up once). */
    private val people = HashMap<String, Pair<String, String>?>()

    private fun entityName(id: String): String? = db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(id)) { it.getString(0) }

    private fun firstPersonOf(itemId: String): Pair<String, String>? = db.queryOne(
        "SELECT e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.item_id = ? AND l.src_type = 'item' AND l.src_id = l.item_id AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
            "AND l.user_state != 'rejected' AND e.user_state != 'rejected' AND e.type = 'person' ORDER BY l.confidence DESC, e.name",
        listOf(itemId),
    ) { it.getString(0) to it.getString(1) }

    /**
     * Promises, both ways (the commitments the rules found, with the person they were made to or by). Neither kind closes on a sign, so
     * both age out (D183): one with no date is "probably done?" two weeks after it was made (or after the last "still open") and closes a
     * week later; one with a date is "probably done?" a week after the date, or two weeks after the last "still open" if that is later,
     * and closes a week after that. Read in a bounded window: the memories of the last [AGE_OUT_MS], the older promises whose date is
     * at most [DATED_CLOSE_MS] past or still ahead (by the commitments' due index, however long ago they were made), and the marked ones.
     */
    private fun promises(now: Long, marks: Map<String, Mark>, mine: Boolean, theirs: Boolean): List<OpenLoop> {
        val rows = ArrayList<PromiseRow>()
        rows += db.query(promiseSql(PromiseWindow.RECENT), listOf(now - AGE_OUT_MS, now), ::promiseRow)
        rows += db.query(promiseSql(PromiseWindow.DATED), listOf(now - DATED_CLOSE_MS, now - AGE_OUT_MS), ::promiseRow)
        val marked = markedItems(marks, LoopKind.MY_PROMISE, LoopKind.THEIR_PROMISE)
        for (chunk in marked.chunked(500)) rows += db.query(promiseSql(PromiseWindow.BY_IDS, chunk.size), chunk, ::promiseRow)
        // the person's corrected promise first: the rules' copy of it is the same loop
        rows.sortWith(compareBy<PromiseRow> { it.auto }.thenBy { it.made })
        val out = LinkedHashMap<String, OpenLoop>()
        for (p in rows) {
            val isMine = p.direction == "mine"
            if ((isMine && !mine) || (!isMine && !theirs)) continue
            val id = OpenLoop.promiseId(p.itemId, p.direction, p.what)
            if (id in out) continue
            val kept = keptAt(id, marks)
            // a date far beyond when the promise was made is more often read wrong than meant: aged as if it had none (D183)
            val dated = p.dueAt != null && p.dueAt - p.created <= FAR_DATE_MS
            val probablyAt = if (dated) maxOf(p.dueAt!! + OVERDUE_PROBABLY_MS, kept?.let { it + PROBABLY_DONE_MS } ?: Long.MIN_VALUE)
                else clock(id, p.created, marks) + PROBABLY_DONE_MS
            val closes = probablyAt + (AGE_OUT_MS - PROBABLY_DONE_MS)
            if (now >= closes) continue
            out[id] = OpenLoop(
                id, if (isMine) LoopKind.MY_PROMISE else LoopKind.THEIR_PROMISE, p.entityId, p.name, p.itemId, shownWhat(p.what, p.sensitivity), p.created, p.dueAt,
                probablyDone = now >= probablyAt, closesAt = closes, app = p.app, sensitivity = p.sensitivity, source = p.source,
            )
        }
        return out.values.toList()
    }

    private fun promiseRow(r: Row) = PromiseRow(
        r.getString(0), r.getString(1), r.getStringOrNull(9)?.let { r.getStringOrNull(2) }, r.getString(3), r.getLongOrNull(4), r.getLong(6),
        Sensitivity.parse(r.getString(7)), r.getStringOrNull(8), r.getStringOrNull(9), CaptureSource.parse(r.getString(10)), r.getString(5) == "auto", r.getLong(11),
    )

    private class PromiseRow(
        val itemId: String, val direction: String, val entityId: String?, val what: String, val dueAt: Long?, val created: Long,
        val sensitivity: Sensitivity, val app: String?, val name: String?, val source: CaptureSource, val auto: Boolean, val made: Long,
    )

    /**
     * A missed call not returned (D181): part 3's call-back rule ([CallRules.callBacks]: a missed call from a number with no outgoing
     * call, and no answered call, to or from that number after it, within [CallRules.CALL_BACK_WINDOW_MS]), and also no such call with
     * the same name on another number. A missed call the person marked done counts as answered. Local only (D142). Gone 7 days after the
     * last missed call. Its id names the newest missed call from that number, so a new missed call is a new loop (a snooze on the older
     * one does not hide it).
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
                count = cb.missedCount, closesAt = cb.at + CallRules.CALL_BACK_WINDOW_MS, sensitivity = sensitivity, localOnly = true,
                number = cb.number, source = CaptureSource.CALL_LOG,
            )
        }
        return out
    }

    // ---- the owner's notes made before the ask rules ----------------------------------------------------------------------------------

    /**
     * Runs the rules again, once per version of them, over the owner's own notes of the last [AGE_OUT_MS] (the only ones whose asks could
     * still be open), so asks written before the ask rules ([RuleExtractor.VERSION] 2) are found (D182). A new analysis keeps what the
     * person corrected and does not bring back what they rejected. Bounded: a few weeks of typed notes, tile captures and voice notes,
     * one at a time under the lock. What is found again keeps its id, so a card the person dismissed stays dismissed
     * ([io.github.namanwtf.engram.core.store.Graph.replaceExtractions]). [cancelled] is asked before each note (the vault was locked):
     * then it stops without marking the version done, and the next run starts again. Returns how many were analysed.
     */
    fun reanalyzeOwnerNotes(now: Long = store.now(), cancelled: () -> Boolean = { false }): Int {
        val ids = synchronized(store.lock) {
            if (db.queryOne("SELECT value FROM meta WHERE key = ?", listOf(ASK_RULES_KEY)) { it.getString(0) } == RuleExtractor.VERSION.toString()) return 0
            db.query(
                "SELECT id FROM items INDEXED BY items_created WHERE created_at >= ? AND direction != 'incoming' AND source IN (${OwnerWritten.sources.joinToString(",") { "'${it.wire}'" }})",
                listOf(now - AGE_OUT_MS),
            ) { it.getString(0) }
        }
        var done = 0
        for (id in ids) {
            if (cancelled()) return done
            synchronized(store.lock) {
                // forgotten meanwhile: nothing to analyse
                if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)) == 0L) return@synchronized
                store.analyze(id)
                done++
            }
        }
        synchronized(store.lock) {
            db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(ASK_RULES_KEY, RuleExtractor.VERSION.toString()))
        }
        return done
    }

    private fun attrs(s: String): Map<String, String> = runCatching {
        (Json.parseToJsonElement(s) as JsonObject).mapValues { (it.value as? JsonPrimitive)?.content.orEmpty() }
    }.getOrDefault(emptyMap())

    internal enum class PromiseWindow { RECENT, DATED, BY_IDS }

    companion object {
        /** A loop with no evidence either way is "probably done?" after two weeks. */
        const val PROBABLY_DONE_MS = 14 * OpenLoop.DAY
        /** ...and closes a week after that, unless the person said "still open" (D183). */
        const val AGE_OUT_MS = 21 * OpenLoop.DAY
        /** A promise with a date is "probably done?" a week after the date... */
        const val OVERDUE_PROBABLY_MS = 7 * OpenLoop.DAY
        /** ...and closes two weeks after it. */
        const val DATED_CLOSE_MS = OVERDUE_PROBABLY_MS + AGE_OUT_MS - PROBABLY_DONE_MS
        /** A promise whose date is more than this after it was made ages as if it had no date ("by 1 January 2099"; D183). */
        const val FAR_DATE_MS = 731 * OpenLoop.DAY
        internal const val MARK_PREFIX = "loop:"
        /** The kinds TASKS lists as loops ([forTasks]); the others are there as cards or as promises. */
        val TASK_KINDS: Set<LoopKind> = setOf(LoopKind.MISSED_CALL, LoopKind.I_ASKED)
        /** Meta: the version of the rules the owner's recent notes were last analysed with ([reanalyzeOwnerNotes]). */
        internal const val ASK_RULES_KEY = "ask_rules_v"
        /** The links that say who sent a memory: the rules' own, and one the person moved to someone else (D184). */
        internal const val SENDER_HOWS = "'sender', '${Graph.HOW_SPLIT_SENDER}'"

        /** The id of an ask: one per memory and per (person, question), so two asks in one note are two loops. */
        internal fun askId(itemId: String, to: String?, question: String): String =
            "${LoopKind.I_ASKED.wire}:$itemId:${OpenLoop.hash(Text.normName(to.orEmpty()) + "\n" + question)}"

        /** The query of [questionRows]: through the time index ([byIds] = 0), or for [byIds] memories by id. */
        internal fun questionSql(direction: String, byIds: Int): String {
            val from = if (byIds == 0) "items i INDEXED BY items_created" else "items i"
            // never a memory dated after now (a clock set wrong, then put right): it would never age out (D187)
            val where = if (byIds == 0) "i.created_at >= ? AND i.created_at <= ?" else "i.id IN (${List(byIds) { "?" }.joinToString(",")})"
            // +e.kind: the join goes from the memories in the window to their facts, never through every question ever found
            return "SELECT i.id, i.created_at, i.sender, i.thread, i.app, i.sensitivity, e.value, e.attrs, e.confidence, i.source FROM $from " +
                "JOIN extractions e ON e.item_id = i.id WHERE $where AND $direction AND i.state = 'active' AND +e.kind = 'question' " +
                "AND e.user_state != 'rejected' AND e.confidence >= ? AND e.attrs LIKE ? ORDER BY i.created_at DESC, e.span_start"
        }

        /**
         * The queries of [promises]. RECENT and BY_IDS read a bounded set of memories, then their commitments by the commitments' item
         * index. DATED reads the promises made before that window whose date is recent or still ahead, from the commitments' due index
         * (`commitments_due`, D151; CROSS JOIN keeps that order, and without the index it is one pass over the small commitments table).
         */
        internal fun promiseSql(window: PromiseWindow, ids: Int = 0): String {
            val cols = "SELECT c.item_id, c.direction, c.entity_id, c.what, c.due_at, c.user_state, i.created_at, i.sensitivity, i.app, en.name, i.source, c.created_at "
            val rest = "LEFT JOIN entities en ON en.id = c.entity_id AND en.user_state != 'rejected' ${CommitmentFacts.JOIN} "
            // the rules' other to-dos are not promises: they are Home's tasks, not open loops (D314)
            val kept = "c.state = 'open' AND c.user_state != 'rejected' AND i.state != 'archived' AND c.confidence >= 0.5 AND ${CommitmentFacts.PROMISE_OR_HAND}"
            if (window == PromiseWindow.DATED) {
                return cols + "FROM commitments c CROSS JOIN items i ON i.id = c.item_id " + rest +
                    "WHERE c.due_at IS NOT NULL AND c.due_at >= ? AND i.created_at < ? AND $kept"
            }
            val (from, where) = when (window) {
                PromiseWindow.BY_IDS -> "items i" to "i.id IN (${List(ids) { "?" }.joinToString(",")})"
                else -> "items i INDEXED BY items_created" to "i.created_at >= ? AND i.created_at <= ?"
            }
            return cols + "FROM $from JOIN commitments c ON c.item_id = i.id " + rest + "WHERE $where AND $kept"
        }
    }
}
