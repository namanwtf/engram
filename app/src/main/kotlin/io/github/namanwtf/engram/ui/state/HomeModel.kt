package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.matters.Due
import io.github.namanwtf.engram.core.matters.Ranker
import io.github.namanwtf.engram.core.matters.Score
import io.github.namanwtf.engram.core.matters.Shown
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.ActResult
import io.github.namanwtf.engram.core.brief.OLD_SHOTS_CAP
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.store.DoneUndo
import io.github.namanwtf.engram.shots.Shots
import io.github.namanwtf.engram.ui.common.previewId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** The two tabs of Home (D102): For you and Captures (D330, was "Everything"). */
enum class HomeTab { FOR_YOU, CAPTURES }

/** What the Captures tab shows (D330): everything, or the captures of one kind tile. */
enum class FeedFilter(val kind: CaptureKind?) {
    ALL(null), SCREENSHOTS(CaptureKind.SCREENSHOTS), PICTURES(CaptureKind.PICTURES), VOICE(CaptureKind.VOICE), NOTES(CaptureKind.NOTES),
    SHARED(CaptureKind.SHARED),
}

/**
 * One kind tile over the Captures tab (D330): how many captures of that kind there are, and the preview of the newest one when it has a
 * picture ([thumbId], an attachment id); without one the tile shows the kind's glyph.
 */
data class KindTile(val filter: FeedFilter, val count: Long, val thumbId: String?)

/** A date found in something the person kept, coming up soon. [savedAt]: when that thing was kept (the one-line reason). */
data class DateEntry(val item: Item, val at: Long, val savedAt: Long)

/** A promise of the person's that is still open. [toName]: who it was made to, when known. */
data class PromiseEntry(val commitment: Commitment, val item: Item?, val toName: String?)

/** A thing on For you as the ranking saw it (D170): what a tap of feedback is about, and why it is shown. */
data class Ranked(val candidate: Candidate, val score: Score)

/** The keys of [HomeState.ranked]. */
object RankKey {
    fun card(c: Card) = "card:" + c.id
    fun date(d: DateEntry) = "date:" + d.item.id
    fun promise(p: PromiseEntry) = "promise:" + p.commitment.id
}

data class HomeState(
    val loaded: Boolean = false,
    /** Reading failed (not because Engram is locked). */
    val failed: Boolean = false,
    /** Cards worth a look now (a reply owed, a follow-up, a trip). */
    val cards: List<Card> = emptyList(),
    /** Cards below the priority line: still there, out of the way. */
    val later: List<Card> = emptyList(),
    val dates: List<DateEntry> = emptyList(),
    val promises: List<PromiseEntry> = emptyList(),
    /**
     * The loops no card stands for (D340): a missed call not returned, a question the person asked. TASKS lists them with the cards and
     * the promises; they are the person's own and never become a card or reach another app (D142).
     */
    val loops: List<OpenLoop> = emptyList(),
    /** The Captures tab, newest first, for the kind tile that is on (all of them when none is). */
    val feed: List<Item> = emptyList(),
    val feedEnd: Boolean = true,
    /** The kind tiles that have something in them, in their fixed order (D330). */
    val tiles: List<KindTile> = emptyList(),
    /** The memory holds nothing at all yet. */
    val empty: Boolean = false,
    /** Each card, date and promise as ranked, by [RankKey]: its why line and what "Not important" and "More like this" are about. */
    val ranked: Map<String, Ranked> = emptyMap(),
    /** The gentle "What matters to you?" card (D170): after a few days of use, while nothing is set and "Not now" does not hold. */
    val mattersCard: Boolean = false,
    /** What matters to me is on (D301): only then do the rows offer "Not important" and "More like this", and the card shows. */
    val mattersOn: Boolean = true,
    /** The newest captures, whatever kind tile is on over Captures: the CAPTURES section of For you (D271). */
    val latest: List<Item> = emptyList(),
    /** The item each trip card in [cards] is about, by id: its picture goes on the card's right half (D272). */
    val sources: Map<String, Item> = emptyMap(),
    /** Old screenshots the person may not need, when there are enough to be worth a suggestion and "Not now" does not hold (D273). */
    val oldShots: OldShotsHint? = null,
) {
    val forYouEmpty: Boolean get() = cards.isEmpty() && later.isEmpty() && dates.isEmpty() && promises.isEmpty() && loops.isEmpty()
}

/**
 * "23 old screenshots you may not need" (D273): [count] counted no further than [OLD_SHOTS_CAP] (a count equal to it means that many or
 * more), and the previews of the newest few ([thumbs], attachment ids), drawn overlapping on the card.
 */
data class OldShotsHint(val count: Int, val thumbs: List<String>)

/** The one card under SUGGESTED on For you (D270): only the most useful is shown, in this order. */
enum class Suggestion { PROBLEM, BACKUP, SETUP, OLD_SHOTS, NAME_PLACE, MATTERS }

/**
 * Which suggestion For you shows, if any (D270): a source that stopped (the health line) before the backup words, before the setup
 * guide, before old screenshots to clear; naming a place and "What matters to you?" come last, so they are still offered.
 */
fun pickSuggestion(problem: Boolean, backup: Boolean, setup: Boolean, oldShots: Boolean, namePlace: Boolean, matters: Boolean): Suggestion? = when {
    problem -> Suggestion.PROBLEM
    backup -> Suggestion.BACKUP
    setup -> Suggestion.SETUP
    oldShots -> Suggestion.OLD_SHOTS
    namePlace -> Suggestion.NAME_PLACE
    matters -> Suggestion.MATTERS
    else -> null
}

class HomeModel(private val c: AppController, private val scope: CoroutineScope) {
    /** The same answer to "which screenshots matter" as the review the suggestion opens, so the number said is the number of tiles. */
    private val importance by lazy { Shots.importance(c.app) }
    private val gate = CardActionGate(::perform)
    val pendingConfirm: StateFlow<PendingCardAction?> = gate.pending

    val tab = MutableStateFlow(HomeTab.FOR_YOU)
    val filter = MutableStateFlow(FeedFilter.ALL)
    private val limit = MutableStateFlow(PAGE)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<HomeState> = combine(c.version, filter, limit) { _, f, n -> f to n }
        .mapLatest { (f, n) -> load(f, n) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeState())

    fun setFilter(f: FeedFilter) { limit.value = PAGE; filter.value = f }

    fun loadMore() { if (!state.value.feedEnd) limit.value = limit.value + PAGE }

    private suspend fun load(f: FeedFilter, n: Int): HomeState {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val startOfToday = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val mattersSnoozedUntil = c.prefs.mattersCardSnoozedUntil
        val oldShotsWanted = !snoozeHolds(c.prefs.oldShotsCardSnoozedUntil, now, OLD_SHOTS_CARD_SNOOZE_MS)
        val r = c.attempt {
            // what matters to the person and what their taps taught, read once (D170 to D173)
            val ctx = matters.context(now)
            val ranked = HashMap<String, Ranked>()
            val listed = cards.list(limit = 100, markShown = true)
            val all = listed.zip(matters.candidatesOf(listed))
                .map { (card, cand) -> Triple(card, cand, Ranker.score(cand, ctx)) }
                .filter { (_, cand, _) -> !ctx.learned.isHidden(cand.itemId, cand.kind) } // "Not important" on this very card
                .sortedByDescending { it.third.value }
            for ((card, cand, score) in all) ranked[RankKey.card(card)] = Ranked(cand, score)
            // in front: what the engine put there unless taps lowered it, and what the ranking raised (an important person, a goal)
            val front = all.filter { (card, _, s) -> (card.priority >= LATER_BELOW && !s.demoted) || s.value >= RAISE_AT }.map { it.first }
            val cardItems = listed.map { it.sourceRef }.toSet() // the item a card is about (a trip card already says its date)
            val cardPromises = listed.map { it.id }.filter { it.startsWith("follow_up:") }.map { it.removePrefix("follow_up:") }.toSet()
            // dates written in what was kept (and due dates), from today to two weeks on, soonest first; one line per item
            val found = db.query(
                "SELECT e.item_id, e.epoch_ms FROM extractions e JOIN items i ON i.id = e.item_id WHERE e.kind IN ('date','booking') " +
                    "AND e.user_state != 'rejected' AND e.epoch_ms >= ? AND e.epoch_ms < ? AND i.state != 'archived' " +
                    "UNION ALL SELECT id, due_at FROM items WHERE due_at IS NOT NULL AND due_at >= ? AND due_at < ? AND state != 'archived' " +
                    "ORDER BY 2 LIMIT 60",
                listOf(startOfToday, now + DATE_DAYS * DAY, startOfToday, now + DATE_DAYS * DAY),
            ) { it.getString(0) to it.getLong(1) }
            val firstPerItem = LinkedHashMap<String, Long>()
            for ((id, at) in found) if (id !in firstPerItem && id !in cardItems) firstPerItem[id] = at
            val dateItems = itemsByIds(firstPerItem.keys.toList()).associateBy { it.id }
            val dates = firstPerItem.mapNotNull { (id, at) -> dateItems[id]?.let { DateEntry(it, at, it.createdAt) } }
                .map { d -> d to Candidates.ofItem(d.item, Shown.DATE, due = Due(d.at, event = true)) }
                .filter { (_, cand) -> !ctx.learned.isHidden(cand.itemId, cand.kind) }
                .map { (d, cand) -> Triple(d, cand, Ranker.score(cand, ctx)) }
                .sortedWith(compareByDescending<Triple<DateEntry, Candidate, Score>> { it.third.value }.thenBy { it.first.at })
                .take(MAX_DATES)
                .map { (d, cand, score) -> d.also { ranked[RankKey.date(it)] = Ranked(cand, score) } }
            // open promises of the person's own, with who they were made to
            val open = graph.commitments(openOnly = true).filter { it.direction == "mine" && it.id !in cardPromises }.take(MAX_OPEN)
            val names = open.mapNotNull { it.entityId }.distinct().associateWith { graph.entity(it)?.name }
            val promiseItems = itemsByIds(open.map { it.itemId }.distinct()).associateBy { it.id }
            // a promise's words without a code (stored so since D411; one stored before is shown so too)
            val promises = open.map { c -> promiseItems[c.itemId].let { i -> c.copy(what = SecretWords.shown(c.what, i?.sensitivity == Sensitivity.SENSITIVE)) } }
                .map { PromiseEntry(it, promiseItems[it.itemId], it.entityId?.let { e -> names[e] }) }
                .map { p -> p to Candidates.ofPromise(p.commitment, p.item, p.toName) }
                .filter { (_, cand) -> !ctx.learned.isHidden(cand.itemId, cand.kind) }
                .map { (p, cand) -> Triple(p, cand, Ranker.score(cand, ctx)) }
                .sortedByDescending { it.third.value }
                .take(MAX_PROMISES)
                .map { (p, cand, score) -> p.also { ranked[RankKey.promise(it)] = Ranked(cand, score) } }
            // a missed call and a question asked, which no card stands for (D340); what a card on Home is about is left to the card
            val taskLoops = loops.forTasks(now, listed.filter { it.kind != CardKind.TRAVEL }.map { it.sourceRef }.toSet()).take(MAX_LOOPS)
            // the gentle card: after a few days of use, while nothing is set
            val firstKept = db.queryOne("SELECT MIN(created_at) FROM items") { it.getLongOrNull(0) }
            val mattersCard = matters.enabled && firstKept != null && firstKept <= now - MATTERS_CARD_AFTER_MS && !snoozeHolds(mattersSnoozedUntil, now, MATTERS_CARD_SNOOZE_MS) && matters.isEmpty()
            // the kind tiles (D330): one grouped count over the whole memory, each group summed into the tile it belongs to
            val counts = db.query("SELECT kind, source, COUNT(*) FROM items WHERE state != 'archived' GROUP BY kind, source") {
                Triple(it.getString(0), it.getString(1), it.getLong(2))
            }
            val perKind = CaptureKind.tally(counts)
            // the newest of each kind that has any, for its picture: one row each
            val newest = FeedFilter.entries.mapNotNull { filter ->
                val kind = filter.kind?.takeIf { it in perKind } ?: return@mapNotNull null
                db.queryOne("SELECT id FROM items WHERE state != 'archived' AND ${kind.where} ORDER BY created_at DESC LIMIT 1") {
                    it.getString(0)
                }?.let { filter to it }
            }.toMap()
            val newestItems = itemsByIds(newest.values.distinct()).associateBy { it.id }
            val tiles = FeedFilter.entries.mapNotNull { filter ->
                val count = filter.kind?.let { perKind[it] } ?: return@mapNotNull null
                KindTile(filter, count, newest[filter]?.let { newestItems[it]?.previewId() })
            }
            val active = if (tiles.any { it.filter == f }) f else FeedFilter.ALL
            val where = active.kind?.where ?: "1 = 1"
            val feedIds = db.query(
                "SELECT id FROM items WHERE state != 'archived' AND $where ORDER BY created_at DESC LIMIT ?", listOf(n),
            ) { it.getString(0) }
            // For you's CAPTURES: the newest few, whatever the chip says
            val latestIds = db.query(
                "SELECT id FROM items WHERE state != 'archived' ORDER BY created_at DESC LIMIT ?", listOf(LATEST),
            ) { it.getString(0) }
            val sources = itemsByIds(front.filter { it.kind == CardKind.TRAVEL }.map { it.sourceRef }.distinct()).associateBy { it.id }
            // counted only while "Not now" does not hold, and only shown from a handful up (D273)
            val oldShots = if (!oldShotsWanted) null else {
                val candidates = ExpiryCandidates(this, importance)
                val n = candidates.count(now, OLD_SHOTS_CAP)
                if (n < OLD_SHOTS_AT) null else OldShotsHint(n, candidates.list(now, OLD_SHOTS_THUMBS).map { it.thumbId })
            }
            HomeState(
                loaded = true,
                cards = front,
                later = all.map { it.first }.filter { it !in front },
                dates = dates,
                promises = promises,
                loops = taskLoops,
                feed = itemsByIds(feedIds),
                feedEnd = feedIds.size < n,
                tiles = tiles,
                empty = counts.isEmpty(),
                ranked = ranked,
                mattersCard = mattersCard,
                mattersOn = matters.enabled,
                latest = itemsByIds(latestIds),
                sources = sources,
                oldShots = oldShots,
            )
        }
        return when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> HomeState(failed = true)
            Outcome.Locked -> HomeState()
        }
    }

    /** Ticks off a promise from "For you". */
    /** The circle of a promise on Home: done, with Undo on the message right after (D202). */
    fun promiseDone(p: PromiseEntry) {
        // a second tap while the first is still being written is ignored
        if (!inFlight.add("promise:" + p.commitment.id)) return
        scope.launch {
            val o = try { c.change { cards.promiseDone(p.commitment.id) } } finally { inFlight.remove("promise:" + p.commitment.id) }
            when (o) {
                is Outcome.Ok -> o.value?.let { offerUndo(it) }
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** The circle of a missed call or a question asked on Home (D340): done, through the loop's own "done", with Undo. */
    fun loopDone(l: OpenLoop) {
        if (!inFlight.add("loop:" + l.id)) return
        scope.launch {
            val o = try { c.change { loops.doneWithUndo(l.id) } } finally { inFlight.remove("loop:" + l.id) }
            when (o) {
                is Outcome.Ok -> o.value?.let { offerUndo(it) }
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** "Marked as done", with Undo for a few seconds: the Undo puts back exactly what the tap changed ([DoneUndo]). */
    private fun offerUndo(undo: DoneUndo) {
        c.emit(UiEvent.Undoable(R.string.msg_marked_done) {
            scope.launch { c.changeAndSay(R.string.msg_done_undone, R.string.msg_action_failed) { cards.undoDone(undo) } }
        })
    }

    /** "Save your backup words" (D100): gone for good after "I saved them"; "Not now" puts it away for [BACKUP_CARD_SNOOZE_MS]. */
    val backupCard: StateFlow<Boolean> = c.version.map { cardShown() }.stateIn(scope, SharingStarted.Eagerly, cardShown())

    private fun cardShown() = backupCardShown(c.prefs.backupCardGone, c.prefs.backupCardSnoozedUntil, System.currentTimeMillis())

    fun dismissBackupCard() { c.prefs.backupCardSnoozedUntil = System.currentTimeMillis() + BACKUP_CARD_SNOOZE_MS; c.changed() }

    fun retry() { c.changed() }

    // ---- what matters (D170 to D173) ----------------------------------------------------------------------------------------

    /** "Not important" or "More like this" on a thing of For you: kept, with Undo on the message right after. */
    fun feedback(r: Ranked, signal: Signal) {
        scope.launch {
            when (val o = c.change { matters.record(r.candidate, signal) }) {
                is Outcome.Ok -> {
                    val id = o.value ?: return@launch c.message(R.string.msg_action_failed)
                    c.emit(UiEvent.Undoable(if (signal == Signal.LESS) R.string.msg_feedback_less else R.string.msg_feedback_more) { undoFeedback(id) })
                }
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    private fun undoFeedback(id: String) {
        scope.launch { c.changeAndSay(R.string.msg_feedback_undone, R.string.msg_action_failed) { matters.undoEvent(id) } }
    }

    /** "Not now" on "23 old screenshots you may not need": put away for [OLD_SHOTS_CARD_SNOOZE_MS] (D273). */
    fun dismissOldShots() { c.prefs.oldShotsCardSnoozedUntil = System.currentTimeMillis() + OLD_SHOTS_CARD_SNOOZE_MS; c.changed() }

    /** "Not now" on "What matters to you?": put away for [MATTERS_CARD_SNOOZE_MS]. */
    fun dismissMattersCard() { c.prefs.mattersCardSnoozedUntil = System.currentTimeMillis() + MATTERS_CARD_SNOOZE_MS; c.changed() }

    // ---- card actions -----------------------------------------------------------------------------------------------------

    fun onCardAction(card: Card, action: CardAction) = gate.onAction(card, action)

    fun confirmPending() = gate.confirm()

    fun cancelPending() = gate.cancel()

    /** The circles being written now ("card:", "promise:" or "loop:" and its id): a second tap on one of them is ignored. */
    private val inFlight: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    private fun perform(card: Card, action: CardAction, confirmed: Boolean) {
        val key = "card:" + card.id
        if (action.id == "done" && !inFlight.add(key)) return
        scope.launch {
            val outcome = try {
                c.change { if (confirmed) cards.actAsUser(card.id, action.id) else cards.act(card.id, action.id) }
            } finally {
                if (action.id == "done") inFlight.remove(key)
            }
            when (val r = outcome) {
                is Outcome.Ok -> when (val result = r.value) {
                    is ActResult.Done -> afterDone(card, result)
                    is ActResult.NeedsConfirmation -> gate.ask(card, action)
                    is ActResult.Failed -> c.message(R.string.msg_action_failed)
                }
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    private suspend fun afterDone(card: Card, r: ActResult.Done) {
        r.undo?.let { offerUndo(it) }
        r.text?.let { c.draft.value = it }
        val link = r.deepLink ?: return
        when {
            link.startsWith(ITEM_LINK) -> c.emit(UiEvent.OpenItem(link.removePrefix(ITEM_LINK)))
            link.startsWith(CALENDAR_LINK) -> {
                val itemId = link.removePrefix(CALENDAR_LINK)
                val (title, start) = c.store {
                    val item = getItem(itemId)
                    val booking = graph.extractionsOf(itemId).firstOrNull { it.kind == "booking" }
                    val startMs = booking?.attrs?.get(BookingAttrs.START)?.toLongOrNull()
                        ?: booking?.epochMs
                        ?: item?.dueAt
                        ?: graph.extractionsOf(itemId).firstOrNull { it.kind == "date" }?.epochMs
                    (card.title) to startMs
                } ?: return
                c.emit(UiEvent.CalendarInsert(title, start))
            }
        }
    }

    // ---- quick capture ----------------------------------------------------------------------------------------------------

    fun cancelDraft() { c.draft.value = null }

    private companion object {
        const val DAY = 86_400_000L
        const val DATE_DAYS = 14
        const val MAX_DATES = 12
        const val MAX_PROMISES = 12
        /** Missed calls and questions asked, read for TASKS (D340). */
        const val MAX_LOOPS = 30
        /** Open promises read for the ranking; the best [MAX_PROMISES] are shown. */
        const val MAX_OPEN = 100
        /** A card below [LATER_BELOW] comes forward when the ranking puts it at least this high (an important person, a goal). */
        const val RAISE_AT = 0.45
        const val PAGE = 60
        /** For you's CAPTURES shows this many of the newest captures (D271). */
        const val LATEST = 8
        /** The old-screenshots suggestion waits until there are this many (D273). */
        const val OLD_SHOTS_AT = 10
        const val OLD_SHOTS_THUMBS = 3
        /** Cards under this priority wait in "later". */
        const val LATER_BELOW = 50
        const val ITEM_LINK = "engram://item/"
        const val CALENDAR_LINK = "engram://calendar-insert/"
    }
}

/** Saves typed text as a note. Works through the sealed inbox, the same door every capture uses. */
suspend fun AppController.captureNote(text: String): Boolean {
    val clean = text.trim()
    if (clean.isEmpty()) return false
    val ok = withContext(Dispatchers.IO) {
        try {
            vault.enqueue(NewCapture(source = CaptureSource.MANUAL, kind = ItemKind.NOTE, text = clean, createdAt = System.currentTimeMillis()))
            true
        } catch (e: Exception) { false }
    }
    message(if (ok) R.string.msg_saved else R.string.msg_save_failed)
    return ok
}

/** The card "What matters to you?" waits until the first thing kept is this old (D170). */
const val MATTERS_CARD_AFTER_MS = 3L * 24 * 3_600_000

/** "Not now" on "What matters to you?" puts it away for 30 days. */
const val MATTERS_CARD_SNOOZE_MS = 30L * 24 * 3_600_000

/** "Not now" on the old-screenshots suggestion puts it away for 14 days (D273). */
const val OLD_SHOTS_CARD_SNOOZE_MS = 14L * 24 * 3_600_000

/** "Not now" on the backup card puts it away for 30 days (D100). */
const val BACKUP_CARD_SNOOZE_MS = 30L * 24 * 3_600_000

/** Whether Home shows "Save your backup words": not after "I saved them", and not while "Not now" holds. */
fun backupCardShown(gone: Boolean, snoozedUntil: Long, now: Long): Boolean = !gone && !snoozeHolds(snoozedUntil, now, BACKUP_CARD_SNOOZE_MS)
