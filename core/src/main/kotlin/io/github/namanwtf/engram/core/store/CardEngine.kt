package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.DateAttrs
import io.github.namanwtf.engram.core.extract.EventAttrs
import io.github.namanwtf.engram.core.extract.Precision
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed interface ActResult {
    /** [undo]: for "done", what it changed, for the Undo right after it ([CardEngine.undoDone]); null for every other action. */
    data class Done(val status: String = "done", val deepLink: String? = null, val text: String? = null, val undo: DoneUndo? = null) : ActResult
    data class NeedsConfirmation(val requestId: String) : ActResult
    data class Failed(val reason: String) : ActResult
}

/**
 * What a "done" changed (the circle of a card or of a promise on Home, D202), so that the Undo right after it puts back exactly that
 * ([CardEngine.undoDone]): each card's state, when it was acted on and its snooze; the promise's state; the owed message's state; and
 * the day whose "acted" count went up ([countedDay], null when none did). Kept in memory only, for the few seconds the Undo is offered.
 */
class DoneUndo internal constructor(
    internal val cards: List<CardBefore>,
    internal val commitment: Pair<String, String>?,
    internal val item: Pair<String, String>?,
    internal val countedDay: String?,
    /** A loop's mark in meta (key, value) that "done" cleared, for a loop ticked off on Home (D340): put back with the rest. */
    internal val meta: Pair<String, String>? = null,
)

internal data class CardBefore(val id: String, val state: String, val actedAt: Long?, val snoozeUntil: Long?)

@Serializable
private data class StoredAction(val id: String, val label: String, val needsConfirm: Boolean)

/**
 * Engram's own cards, built from the user's memory alone (no Atom needed): reply owed, follow up, travel. Each card carries a plain
 * `reason`. Cards are recomputed from the data on demand; dedupe keys keep a dismissed or finished card from coming back.
 * Nothing here posts a notification: cards wait on Home and in Cosmos Link `cards.list`.
 */
class CardEngine(private val store: MemoryStore) {
    private val db get() = store.db
    private val json = Json

    private companion object {
        /** Over `cards` columns: the card is not about a call or a stay (see [LocalOnly]). */
        val NOT_LOCAL = "item_id NOT IN (SELECT id FROM items WHERE NOT ${LocalOnly.SQL_SHAREABLE})"
        const val CARD_COLS = "SELECT id, kind, item_id, title, subtitle, reason, priority, sensitivity, expires_at, actions, state, created_at, shown_at FROM cards"
    }

    private val openAction = CardAction("open", "Open", false)
    private val draftAction = CardAction("draft", "Draft a reply", false)
    private val doneReply = CardAction("done", "I replied", false)
    private val doneFollow = CardAction("done", "Done", false)
    private val snooze = CardAction("snooze", "Tomorrow", false)
    private val dismiss = CardAction("dismiss", "Dismiss", false)
    private val calendar = CardAction("add_to_calendar", "Add to calendar", true)

    fun refreshForItem(@Suppress("UNUSED_PARAMETER") itemId: String) = refresh()

    /** Recomputes the candidate cards from the data. Cheap: it only looks at items with a question, a promise or a booking. */
    fun refresh() = synchronized(store.lock) {
        val now = store.now()
        val wanted = LinkedHashMap<String, Card>()
        replyOwed(now).forEach { wanted[key(it)] = it }
        followUps(now).forEach { wanted[key(it)] = it }
        travel(now).forEach { wanted[key(it)] = it }
        db.transaction {
            val existing = db.query("SELECT dedupe_key, state FROM cards") { it.getString(0) to it.getString(1) }.toMap()
            for ((k, c) in wanted) {
                val state = existing[k]
                val actions = json.encodeToString(c.actions.map { StoredAction(it.id, it.label, it.needsConfirm) })
                if (state == null) {
                    db.execute(
                        "INSERT INTO cards(id, kind, dedupe_key, item_id, title, subtitle, reason, priority, sensitivity, expires_at, created_at, actions) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                        listOf(c.id, c.kind.wire, k, c.sourceRef, c.title, c.subtitle, c.reason, c.priority, c.sensitivity.wire, c.expiresAt, now, actions),
                    )
                } else if (state == "open" || state == "snoozed") {
                    db.execute("UPDATE cards SET title = ?, subtitle = ?, reason = ?, priority = ?, sensitivity = ?, expires_at = ?, actions = ? WHERE dedupe_key = ?", listOf(c.title, c.subtitle, c.reason, c.priority, c.sensitivity.wire, c.expiresAt, actions, k))
                }
            }
            // a card whose cause is gone (replied, done, forgotten) is resolved, so it never shows again
            for ((k, state) in existing) if (k !in wanted && (state == "open" || state == "snoozed")) db.execute("UPDATE cards SET state = 'resolved' WHERE dedupe_key = ?", listOf(k))
            db.execute("UPDATE cards SET state = 'open', snooze_until = NULL WHERE state = 'snoozed' AND snooze_until IS NOT NULL AND snooze_until <= ?", listOf(now))
            db.execute("UPDATE cards SET state = 'expired' WHERE state = 'open' AND expires_at IS NOT NULL AND expires_at <= ?", listOf(now))
        }
    }

    private fun key(c: Card): String = c.id // candidates carry their dedupe key as id until stored

    /**
     * Open cards, most important first. [markShown] counts each card once as shown (for the local statistics).
     * Cards below [minPriority] are the "later" list: still returned when [minPriority] is 0.
     */
    fun list(
        kinds: Set<CardKind>? = null, limit: Int = 50, offset: Int = 0, minPriority: Int = 0, allowed: Set<Sensitivity> = Sensitivity.entries.toSet(), markShown: Boolean = false,
        shareableOnly: Boolean = false,
    ): List<Card> = synchronized(store.lock) {
        if (allowed.isEmpty()) return emptyList()
        refresh()
        // for another app: no card about a call or a stay (D142)
        val local = if (shareableOnly) " AND $NOT_LOCAL" else ""
        val all = db.query("$CARD_COLS WHERE state = 'open' AND priority >= ? AND sensitivity IN (${allowed.joinToString(",") { "'${it.wire}'" }})$local ORDER BY priority DESC, created_at DESC", listOf(minPriority)) { cardOf(it) to it.getLongOrNull(12) }
            .filter { kinds == null || it.first.kind in kinds }
        val page = all.drop(offset).take(limit)
        if (markShown) for ((c, shownAt) in page) if (shownAt == null) {
            db.execute("UPDATE cards SET shown_at = ? WHERE id = ?", listOf(store.now(), c.id))
            store.metrics.bump(Metrics.CARD_SHOWN)
        }
        page.map { it.first }
    }

    /** One open card by id, read directly (no recomputing of all cards). */
    fun get(id: String, shareableOnly: Boolean = false): Card? = synchronized(store.lock) {
        db.query("$CARD_COLS WHERE id = ? AND state = 'open'" + (if (shareableOnly) " AND $NOT_LOCAL" else ""), listOf(id)) { cardOf(it) }.firstOrNull()
    }

    private fun cardOf(it: io.github.namanwtf.engram.core.db.Row) = Card(
        id = it.getString(0), kind = CardKind.parse(it.getString(1)), sourceRef = it.getString(2), title = it.getString(3), subtitle = it.getString(4),
        reason = it.getString(5), priority = it.getInt(6), sensitivity = Sensitivity.parse(it.getString(7)), expiresAt = it.getLongOrNull(8),
        actions = json.decodeFromString<List<StoredAction>>(it.getString(9)).map { a -> CardAction(a.id, a.label, a.needsConfirm) },
        state = it.getString(10), createdAt = it.getLong(11),
    )

    /** Performs an action. Anything that leaves Engram (calendar insert, sending a draft) is `needsConfirm` and is only ever prepared here. */
    fun act(cardId: String, actionId: String, caller: String = "user"): ActResult = actInternal(cardId, actionId, confirmed = false, caller = caller)

    /** For a screen where the user has just tapped "confirm" themselves. Never call this on behalf of another app. */
    fun actAsUser(cardId: String, actionId: String): ActResult = actInternal(cardId, actionId, confirmed = true)

    /** Only [io.github.namanwtf.engram.core.link.Confirmations] (the user's tap in Engram) may run an action that needs one. */
    internal fun actInternal(cardId: String, actionId: String, confirmed: Boolean, caller: String = "user"): ActResult = synchronized(store.lock) {
        val row = db.query("SELECT kind, item_id, state, actions FROM cards WHERE id = ?", listOf(cardId)) { arrayOf(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) }.firstOrNull()
            ?: return ActResult.Failed("unknown card")
        val actions = json.decodeFromString<List<StoredAction>>(row[3])
        val action = actions.firstOrNull { it.id == actionId } ?: return ActResult.Failed("unknown action")
        if (action.needsConfirm && !confirmed) {
            // made and attributed to [caller] in this one locked step; a request that is already waiting is returned as it is
            return ActResult.NeedsConfirmation(io.github.namanwtf.engram.core.link.Confirmations(store).request("card_action", "$cardId|$actionId|${row[1]}", caller, audit = false))
        }
        when (actionId) {
            "open" -> ActResult.Done(deepLink = "engram://item/${row[1]}")
            "draft" -> ActResult.Done(text = draft(cardId))
            "done" -> {
                // a second "done" (a double tap, a tap from another app) on a card already acted on changes nothing and offers no Undo,
                // so the Undo of the first tap still puts everything back
                if (row[2] != "open" && row[2] != "snoozed") return ActResult.Done()
                val undo = beforeDone(cardId)
                setState(cardId, "acted"); store.metrics.bump(Metrics.CARD_ACTED); markReplied(cardId)
                ActResult.Done(undo = undo)
            }
            "dismiss" -> { setState(cardId, "dismissed"); store.metrics.bump(Metrics.CARD_DISMISSED); ActResult.Done() }
            "snooze" -> { db.execute("UPDATE cards SET state = 'snoozed', snooze_until = ? WHERE id = ?", listOf(store.now() + 86_400_000L, cardId)); ActResult.Done() }
            "add_to_calendar" -> { store.metrics.bump(Metrics.CARD_ACTED); ActResult.Done(deepLink = "engram://calendar-insert/${row[1]}") }
            else -> ActResult.Failed("unsupported action")
        }
    }

    private fun setState(cardId: String, state: String) { db.execute("UPDATE cards SET state = ?, acted_at = ? WHERE id = ?", listOf(state, store.now(), cardId)) }

    /** "I replied" ends the commitment or the owed reply behind the card. */
    private fun markReplied(cardId: String) {
        val r = db.query("SELECT kind, item_id FROM cards WHERE id = ?", listOf(cardId)) { it.getString(0) to it.getString(1) }.firstOrNull() ?: return
        if (r.first == "follow_up") db.execute("UPDATE commitments SET state = 'done' WHERE id = ? AND state = 'open'", listOf(cardId.removePrefix("follow_up:")))
        if (r.first == "reply_owed") db.execute("UPDATE items SET state = 'done' WHERE id = ?", listOf(r.second))
    }

    /** What "done" on [cardId] is about to change: the card, and the promise or the owed message behind it ([markReplied]). */
    private fun beforeDone(cardId: String): DoneUndo {
        val r = db.query("SELECT kind, item_id FROM cards WHERE id = ?", listOf(cardId)) { it.getString(0) to it.getString(1) }.firstOrNull()
        val commitment = if (r?.first == "follow_up") commitmentBefore(cardId.removePrefix("follow_up:")) else null
        val item = if (r?.first == "reply_owed") db.query("SELECT state FROM items WHERE id = ?", listOf(r.second)) { it.getString(0) }.firstOrNull()?.let { r.second to it } else null
        return DoneUndo(cardsBefore(cardId), commitment, item, countedDay = store.metrics.today())
    }

    private fun cardsBefore(vararg ids: String): List<CardBefore> = ids.flatMap { id ->
        db.query("SELECT state, acted_at, snooze_until FROM cards WHERE id = ?", listOf(id)) { CardBefore(id, it.getString(0), it.getLongOrNull(1), it.getLongOrNull(2)) }
    }

    private fun commitmentBefore(id: String): Pair<String, String>? =
        db.query("SELECT state FROM commitments WHERE id = ?", listOf(id)) { it.getString(0) }.firstOrNull()?.let { id to it }

    /**
     * "Done" on a promise of the person's (its circle on Home): the promise is marked done, as before. The follow-up card made from it,
     * if any, is resolved by the next [refresh]; the returned [DoneUndo] puts both back. A promise that is not open (a second tap, one
     * already done) is left as it is, and null is returned: there is nothing to undo.
     */
    fun promiseDone(commitmentId: String): DoneUndo? = synchronized(store.lock) {
        val before = commitmentBefore(commitmentId)
        if (before?.second != "open") return null
        val undo = DoneUndo(cardsBefore("follow_up:$commitmentId"), before, item = null, countedDay = null)
        store.graph.setCommitmentState(commitmentId, "done")
        undo
    }

    /**
     * The Undo right after a "done" ([act] on "done", or [promiseDone]): puts back what [u] says it changed, and only where it is still
     * as "done" left it (a card acted on or resolved since, a promise or a message still done), so nothing done meanwhile is overwritten.
     * The "acted" count of the day the tap was counted on goes back down, so the local statistics show the tap as never made.
     */
    fun undoDone(u: DoneUndo) = synchronized(store.lock) {
        db.transaction {
            for (c in u.cards) {
                db.execute("UPDATE cards SET state = ?, acted_at = ?, snooze_until = ? WHERE id = ? AND state IN ('acted', 'resolved')", listOf(c.state, c.actedAt, c.snoozeUntil, c.id))
            }
            u.commitment?.let { (id, state) -> if (state != "done") db.execute("UPDATE commitments SET state = ? WHERE id = ? AND state = 'done'", listOf(state, id)) }
            u.item?.let { (id, state) -> if (state != "done") db.execute("UPDATE items SET state = ? WHERE id = ? AND state = 'done'", listOf(state, id)) }
            u.countedDay?.let { store.metrics.unbump(Metrics.CARD_ACTED, it) }
            u.meta?.let { (key, value) -> db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO NOTHING", listOf(key, value)) }
        }
    }

    /**
     * What marking the memory [itemId] done is about to change (a loop's "done" on Home, D340): the memory's state and every card made
     * from it, which the next [refresh] may resolve. [meta]: the loop's mark that "done" clears.
     */
    internal fun beforeItemDone(itemId: String, meta: Pair<String, String>?): DoneUndo? {
        val state = db.query("SELECT state FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) }.firstOrNull() ?: return null
        val cards = db.query("SELECT id FROM cards WHERE item_id = ?", listOf(itemId)) { it.getString(0) }
        return DoneUndo(cardsBefore(*cards.toTypedArray()), commitment = null, item = itemId to state, countedDay = null, meta = meta)
    }

    /** A starting point for a message, never sent by Engram: the user edits it and sends it from the app they choose. */
    fun draft(cardId: String): String? {
        val r = db.query("SELECT kind, item_id FROM cards WHERE id = ?", listOf(cardId)) { it.getString(0) to it.getString(1) }.firstOrNull() ?: return null
        val item = store.getItemInternal(r.second) ?: return null
        val who = item.sender ?: item.people.firstOrNull()
        val hello = if (who != null) "Hi ${who.substringBefore(' ')}, " else "Hi, "
        return when (r.first) {
            "reply_owed" -> {
                val q = store.graph.extractionsOf(item.id).firstOrNull { it.kind == "question" }?.value
                hello + (if (q != null) "sorry for the late reply. About \"${q.take(120)}\": " else "sorry for the late reply. ")
            }
            "follow_up" -> {
                val c = store.graph.commitments(false, item.id).firstOrNull()
                if (c == null) hello + "following up." else if (c.direction == "mine") hello + "as promised: ${c.what}." else hello + "checking in on ${c.what}. Any update?"
            }
            else -> null
        }
    }

    // ---- candidate rules ------------------------------------------------------------------------------------------------

    private fun replyOwed(now: Long): List<Card> {
        val out = ArrayList<Card>()
        val rows = db.query(
            "SELECT i.id, i.created_at, i.sender, i.thread, i.sensitivity, e.id, e.value, e.confidence FROM items i JOIN extractions e ON e.item_id = i.id " +
                "WHERE i.direction = 'incoming' AND i.state = 'active' AND e.kind = 'question' AND e.user_state != 'rejected' AND e.confidence >= 0.6 " +
                "AND (e.attrs LIKE '%\"${QuestionAttrs.ASKED_OF}\":\"me\"%') ORDER BY i.created_at DESC LIMIT 200",
        ) { arrayOf<Any?>(it.getString(0), it.getLong(1), it.getStringOrNull(2), it.getStringOrNull(3), it.getString(4), it.getString(5), it.getString(6), it.getDouble(7)) }
        val seen = HashSet<String>()
        for (r in rows) {
            val itemId = r[0] as String; val created = r[1] as Long; val sender = r[2] as String?; val thread = r[3] as String?
            if (!seen.add(itemId)) continue // one card per message
            // answered when the user wrote something later in the same thread, or to the same person
            val answered = db.query(
                "SELECT 1 FROM items WHERE direction = 'outgoing' AND created_at > ? AND ((? IS NOT NULL AND thread = ?) OR (? IS NOT NULL AND sender = ?)) LIMIT 1",
                listOf(created, thread, thread, sender, sender),
            ) { 1 }.isNotEmpty()
            if (answered) continue
            val ageDays = ((now - created) / 86_400_000L).toInt().coerceAtLeast(0)
            val name = sender ?: "them"
            out += Card(
                id = "reply_owed:$itemId", kind = CardKind.REPLY_OWED, title = "Reply to $name",
                subtitle = "asked " + ago(now - created), reason = "$name asked \"${(r[6] as String).take(100)}\" ${ago(now - created)} and you have not replied.",
                sourceRef = itemId, priority = (55 + minOf(ageDays, 10) * 3 + if (ageDays == 0) 5 else 0).coerceIn(0, 95),
                sensitivity = Sensitivity.parse(r[4] as String), expiresAt = created + 30L * 86_400_000L,
                actions = listOf(openAction, draftAction, doneReply, snooze, dismiss),
            )
        }
        return out
    }

    private fun followUps(now: Long): List<Card> {
        val out = ArrayList<Card>()
        val rows = db.query(
            "SELECT c.id, c.item_id, c.direction, c.what, c.due_at, c.confidence, i.created_at, i.sensitivity, e.name, ${CommitmentFacts.DAY_ONLY} FROM commitments c JOIN items i ON i.id = c.item_id LEFT JOIN entities e ON e.id = c.entity_id ${CommitmentFacts.JOIN} " +
                // the rules' other to-dos (pay, renew, a code, check in, leave) are tasks only: no follow-up card, so none reaches Link (D314)
                "WHERE c.state = 'open' AND c.user_state != 'rejected' AND i.state != 'archived' AND c.confidence >= 0.5 AND ${CommitmentFacts.PROMISE_OR_HAND}",
        ) { arrayOf<Any?>(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLongOrNull(4), it.getDouble(5), it.getLong(6), it.getString(7), it.getStringOrNull(8), it.getInt(9) == 1) }
        for (r in rows) {
            val cid = r[0] as String; val itemId = r[1] as String; val mine = r[2] == "mine"; val what = r[3] as String
            val due = r[4] as Long?; val created = r[6] as Long; val who = r[8] as String?
            val soonMs = 3L * 86_400_000L
            val show = if (due != null) due - now <= soonMs else now - created >= 2L * 86_400_000L
            if (!show) continue
            // a due that names only a day is due until that day is over (D315), not from its midnight
            val dueEnd = if (due != null && r[9] == true) Instant.ofEpochMilli(due).atZone(store.zone).toLocalDate().plusDays(1).atStartOfDay(store.zone).toInstant().toEpochMilli() else due
            val overdue = dueEnd != null && dueEnd <= now
            val title = if (mine) (if (who != null) "Follow up with $who" else "Follow up: $what".take(60)) else (if (who != null) "Check in with $who" else "Waiting on a promise")
            val sub = when {
                due == null -> "noted ${ago(now - created)}"
                overdue -> "was due " + dayLabel(due)
                else -> "due " + dayLabel(due)
            }
            val reasonWho = if (mine) "You said you would" else (who ?: "They") + " said they would"
            val reason = "$reasonWho $what" + (if (due != null) " (${dayLabel(due)})" else "") + (if (overdue) " and it is not marked done." else ".")
            val pr = when {
                overdue -> 85
                due != null -> 70
                else -> 38 // an undated promise waits in the "later" list
            }
            out += Card(
                id = "follow_up:$cid", kind = CardKind.FOLLOW_UP, title = title, subtitle = sub, reason = reason, sourceRef = itemId, priority = pr,
                sensitivity = Sensitivity.parse(r[7] as String), expiresAt = null,
                actions = listOf(openAction, draftAction, doneFollow, snooze, dismiss),
            )
        }
        return out
    }

    private fun travel(now: Long): List<Card> {
        val out = ArrayList<Card>()
        val rows = db.query(
            "SELECT e.id, e.item_id, e.value, e.epoch_ms, e.attrs, e.confidence, i.created_at, i.sensitivity, e.extractor FROM extractions e JOIN items i ON i.id = e.item_id " +
                "WHERE e.kind = 'booking' AND e.user_state != 'rejected' AND e.confidence >= 0.6 AND i.state != 'archived'",
        ) { arrayOf<Any?>(it.getString(0), it.getString(1), it.getString(2), it.getLongOrNull(3), it.getString(4), it.getDouble(5), it.getLong(6), it.getString(7), it.getString(8)) }
        val seenRefs = HashSet<String>()
        for (r in rows) {
            val attrs = runCatching { Json.parseToJsonElement(r[4] as String) as kotlinx.serialization.json.JsonObject }.getOrNull()
            fun attr(k: String) = (attrs?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.content
            val start = attr(BookingAttrs.START)?.toLongOrNull() ?: (r[3] as Long?) ?: continue
            if (start < now - 2 * 3_600_000L || start > now + 7L * 86_400_000L) continue
            val fromCalendar = r[8] == MemoryStore.SOURCE_CALENDAR
            val place = attr(EventAttrs.LOCATION)
            // a calendar event is a trip only when it says where; the rest are on Today through their due time
            if (fromCalendar && place.isNullOrBlank()) continue
            val type = attr(BookingAttrs.TYPE) ?: "event"
            val ref = attr(BookingAttrs.REF)
            // the same booking confirmed by two messages is one card
            if (!seenRefs.add("$type:${ref ?: r[2]}:$start")) continue
            val hours = (start - now) / 3_600_000.0
            val pr = when { hours <= 6 -> 95; hours <= 30 -> 85; hours <= 72 -> 65; else -> 45 }
            val addCal = type != "cab" && !fromCalendar // it is in the calendar already
            val dayOnly = attr(DateAttrs.START_PRECISION) == Precision.DAY
            out += Card(
                id = "travel:${r[0]}", kind = CardKind.TRAVEL, title = r[2] as String,
                subtitle = if (dayOnly) dayLabel(start).replaceFirstChar { it.uppercase() } else whenLabel(start, now),
                reason = if (fromCalendar) "From your calendar: $place."
                    else "From a message you captured ${ago(now - (r[6] as Long))}" + (if (ref != null) " (ref $ref)" else "") + ".",
                sourceRef = r[1] as String, priority = pr, sensitivity = Sensitivity.parse(r[7] as String), expiresAt = start + 2 * 3_600_000L,
                actions = listOfNotNull(openAction, if (addCal) calendar else null, dismiss),
            )
        }
        return out
    }

    // ---- wording --------------------------------------------------------------------------------------------------------

    private fun ago(ms: Long): String {
        val m = ms / 60_000
        return when {
            m < 2 -> "just now"
            m < 60 -> "$m minutes ago"
            m < 36 * 60 -> "${(m / 60).coerceAtLeast(1)} hours ago".let { if (m / 60 == 1L) "an hour ago" else it }
            else -> "${m / (60 * 24)} days ago"
        }
    }

    private fun dayLabel(epochMs: Long): String {
        val z: ZoneId = store.zone
        val d = Instant.ofEpochMilli(epochMs).atZone(z).toLocalDate()
        val today = Instant.ofEpochMilli(store.now()).atZone(z).toLocalDate()
        return when (java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
            0L -> "today"; 1L -> "tomorrow"; -1L -> "yesterday"
            else -> d.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
        }
    }

    private fun whenLabel(start: Long, now: Long): String {
        val z = store.zone
        val t = Instant.ofEpochMilli(start).atZone(z).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
        return dayLabel(start).replaceFirstChar { it.uppercase() } + " " + t
    }
}
