package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.ActResult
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

/** The two tabs of Home (D102). */
enum class HomeTab { FOR_YOU, EVERYTHING }

/** The chips over "Everything"; only those with something in them are shown. */
enum class FeedFilter { ALL, SCREENSHOTS, PICTURES, VOICE, NOTES, NOTIFICATIONS, PEOPLE }

/** A date found in something the person kept, coming up soon. [savedAt]: when that thing was kept (the one-line reason). */
data class DateEntry(val item: Item, val at: Long, val savedAt: Long)

/** A promise of the person's that is still open. [toName]: who it was made to, when known. */
data class PromiseEntry(val commitment: Commitment, val item: Item?, val toName: String?)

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
    /** "Everything", newest first, for the chip that is on. */
    val feed: List<Item> = emptyList(),
    val feedEnd: Boolean = true,
    /** The chips that have something in them ("All" always). */
    val filters: List<FeedFilter> = listOf(FeedFilter.ALL),
    /** For the "People" chip. */
    val people: List<Entity> = emptyList(),
    /** The memory holds nothing at all yet. */
    val empty: Boolean = false,
) {
    val forYouEmpty: Boolean get() = cards.isEmpty() && later.isEmpty() && dates.isEmpty() && promises.isEmpty()
}

class HomeModel(private val c: AppController, private val scope: CoroutineScope) {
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
        val r = c.attempt {
            val all = cards.list(limit = 100, markShown = true)
            val cardItems = all.map { it.sourceRef }.toSet() // the item a card is about (a trip card already says its date)
            val cardPromises = all.map { it.id }.filter { it.startsWith("follow_up:") }.map { it.removePrefix("follow_up:") }.toSet()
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
            val dateIds = firstPerItem.keys.take(MAX_DATES)
            val dateItems = itemsByIds(dateIds).associateBy { it.id }
            val dates = dateIds.mapNotNull { id -> dateItems[id]?.let { DateEntry(it, firstPerItem.getValue(id), it.createdAt) } }
            // open promises of the person's own, with who they were made to
            val open = graph.commitments(openOnly = true).filter { it.direction == "mine" && it.id !in cardPromises }.take(MAX_PROMISES)
            val names = open.mapNotNull { it.entityId }.distinct().associateWith { graph.entity(it)?.name }
            val promiseItems = itemsByIds(open.map { it.itemId }.distinct()).associateBy { it.id }
            val promises = open.map { PromiseEntry(it, promiseItems[it.itemId], it.entityId?.let { e -> names[e] }) }
            // which chips have something
            val counts = db.query("SELECT kind, source, COUNT(*) FROM items WHERE state != 'archived' GROUP BY kind, source") {
                Triple(it.getString(0), it.getString(1), it.getLong(2))
            }
            val people = graph.entities(EntityType.PERSON, 1000)
            fun has(p: (String, String) -> Boolean) = counts.any { (k, s, _) -> p(k, s) }
            val filters = buildList {
                add(FeedFilter.ALL)
                if (has { k, _ -> k == ItemKind.SCREENSHOT.wire }) add(FeedFilter.SCREENSHOTS)
                if (has { k, _ -> k == ItemKind.PHOTO.wire }) add(FeedFilter.PICTURES)
                if (has { k, _ -> k == ItemKind.VOICE.wire }) add(FeedFilter.VOICE)
                if (has { k, s -> (k == ItemKind.NOTE.wire || k == ItemKind.WEB.wire) && s != CaptureSource.NOTIFICATION.wire }) add(FeedFilter.NOTES)
                if (has { _, s -> s == CaptureSource.NOTIFICATION.wire }) add(FeedFilter.NOTIFICATIONS)
                if (people.isNotEmpty()) add(FeedFilter.PEOPLE)
            }
            val active = if (f in filters) f else FeedFilter.ALL
            val where = when (active) {
                FeedFilter.ALL, FeedFilter.PEOPLE -> "1 = 1"
                FeedFilter.SCREENSHOTS -> "kind = 'screenshot'"
                FeedFilter.PICTURES -> "kind = 'photo'"
                FeedFilter.VOICE -> "kind = 'voice'"
                FeedFilter.NOTES -> "kind IN ('note','web') AND source != 'notification'"
                FeedFilter.NOTIFICATIONS -> "source = 'notification'"
            }
            val feedIds = if (active == FeedFilter.PEOPLE) emptyList() else db.query(
                "SELECT id FROM items WHERE state != 'archived' AND $where ORDER BY created_at DESC LIMIT ?", listOf(n),
            ) { it.getString(0) }
            HomeState(
                loaded = true,
                cards = all.filter { it.priority >= LATER_BELOW },
                later = all.filter { it.priority < LATER_BELOW },
                dates = dates,
                promises = promises,
                feed = itemsByIds(feedIds),
                feedEnd = feedIds.size < n,
                filters = filters,
                people = people,
                empty = counts.isEmpty(),
            )
        }
        return when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> HomeState(failed = true)
            Outcome.Locked -> HomeState()
        }
    }

    /** Ticks off a promise from "For you". */
    fun promiseDone(p: PromiseEntry) { scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_action_failed) { graph.setCommitmentState(p.commitment.id, "done") } } }

    /** "Save your backup words" (D100): gone for good after "I saved them"; "Not now" puts it away for [BACKUP_CARD_SNOOZE_MS]. */
    val backupCard: StateFlow<Boolean> = c.version.map { cardShown() }.stateIn(scope, SharingStarted.Eagerly, cardShown())

    private fun cardShown() = backupCardShown(c.prefs.backupCardGone, c.prefs.backupCardSnoozedUntil, System.currentTimeMillis())

    fun dismissBackupCard() { c.prefs.backupCardSnoozedUntil = System.currentTimeMillis() + BACKUP_CARD_SNOOZE_MS; c.changed() }

    fun retry() { c.changed() }

    // ---- card actions -----------------------------------------------------------------------------------------------------

    fun onCardAction(card: Card, action: CardAction) = gate.onAction(card, action)

    fun confirmPending() = gate.confirm()

    fun cancelPending() = gate.cancel()

    private fun perform(card: Card, action: CardAction, confirmed: Boolean) {
        scope.launch {
            when (val r = c.change { if (confirmed) cards.actAsUser(card.id, action.id) else cards.act(card.id, action.id) }) {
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
        const val PAGE = 60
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

/** "Not now" on the backup card puts it away for 30 days (D100). */
const val BACKUP_CARD_SNOOZE_MS = 30L * 24 * 3_600_000

/** Whether Home shows "Save your backup words": not after "I saved them", and not while "Not now" holds. */
fun backupCardShown(gone: Boolean, snoozedUntil: Long, now: Long): Boolean = !gone && now >= snoozedUntil
