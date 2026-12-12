package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.core.model.CaptureSource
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
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

data class HomeState(
    val loaded: Boolean = false,
    /** Reading failed (not because Engram is locked). */
    val failed: Boolean = false,
    /** Cards worth a look now. */
    val cards: List<Card> = emptyList(),
    /** Cards below the priority line: still there, out of the way. */
    val later: List<Card> = emptyList(),
    val upcoming: List<Item> = emptyList(),
)

/** A card action waiting for the person to confirm it (anything that leaves Engram needs a tap). */
data class PendingCardAction(val card: Card, val action: CardAction)

class HomeModel(private val c: AppController, private val scope: CoroutineScope) {
    val pendingConfirm = MutableStateFlow<PendingCardAction?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<HomeState> = c.version.mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeState())

    private suspend fun load(): HomeState {
        val now = System.currentTimeMillis()
        val startOfToday = java.time.LocalDate.now(ZoneId.systemDefault()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val r = c.attempt {
            val all = cards.list(limit = 100, markShown = true)
            // items that are due in the next week, soonest first (a query on the due date, then the ordinary item loader)
            val ids = db.query(
                "SELECT id FROM items WHERE due_at IS NOT NULL AND due_at >= ? AND due_at < ? AND state != 'archived' ORDER BY due_at LIMIT 30",
                listOf(startOfToday, now + UPCOMING_DAYS * DAY),
            ) { it.getString(0) }
            HomeState(
                loaded = true,
                cards = all.filter { it.priority >= LATER_BELOW },
                later = all.filter { it.priority < LATER_BELOW },
                upcoming = itemsByIds(ids),
            )
        }
        return when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> HomeState(failed = true)
            Outcome.Locked -> HomeState()
        }
    }

    fun retry() { c.changed() }

    // ---- card actions -----------------------------------------------------------------------------------------------------

    fun onCardAction(card: Card, action: CardAction) {
        if (action.needsConfirm) pendingConfirm.value = PendingCardAction(card, action) else perform(card, action, confirmed = false)
    }

    fun confirmPending() {
        val p = pendingConfirm.value ?: return
        pendingConfirm.value = null
        perform(p.card, p.action, confirmed = true)
    }

    fun cancelPending() { pendingConfirm.value = null }

    private fun perform(card: Card, action: CardAction, confirmed: Boolean) {
        scope.launch {
            val result = c.mutate { if (confirmed) cards.actAsUser(card.id, action.id) else cards.act(card.id, action.id) } ?: return@launch
            when (result) {
                is ActResult.Done -> afterDone(card, result)
                is ActResult.NeedsConfirmation -> pendingConfirm.value = PendingCardAction(card, action)
                is ActResult.Failed -> c.message(R.string.msg_action_failed)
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
        const val UPCOMING_DAYS = 7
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
