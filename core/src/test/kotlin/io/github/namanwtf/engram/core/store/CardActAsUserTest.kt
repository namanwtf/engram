package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [CardEngine.actAsUser] is what the confirm button of the app calls. It must run an action that needs a confirmation (and leave no
 * waiting request behind), and behave like [CardEngine.act] for everything else.
 */
class CardActAsUserTest {
    private lateinit var f: StoreFixture

    private fun fixture(): StoreFixture {
        f = StoreFixture(extractor = StubExtractor { text, ctx ->
            buildList {
                if ("?" in text && ctx.direction == Direction.INCOMING) add(Extraction(ExtractionKind.QUESTION, "can you send the deck?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
                if ("Flight" in text) add(Extraction(ExtractionKind.BOOKING, "Flight 6E-512 DEL to BOM", 0, text.length, 0.9f, "stub", epochMs = f.clock + 20 * 3_600_000L,
                    attrs = mapOf(BookingAttrs.TYPE to "flight", BookingAttrs.REF to "ABC123", BookingAttrs.START to (f.clock + 20 * 3_600_000L).toString())))
            }
        })
        return f
    }

    private fun pendingRows() = f.db.count("SELECT COUNT(*) FROM pending_confirmations")

    @Test fun anActionThatNeedsAConfirmationRunsWhenTheUserConfirmsAndLeavesNothingWaiting() {
        val f = fixture()
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        val card = f.store.cards.list().single { it.kind == CardKind.TRAVEL }
        assertTrue(card.actions.single { it.id == "add_to_calendar" }.needsConfirm)

        val done = f.store.cards.actAsUser(card.id, "add_to_calendar")
        assertTrue(done is ActResult.Done, "confirmed by the person: it runs, got $done")
        assertEquals("engram://calendar-insert/${card.sourceRef}", (done as ActResult.Done).deepLink)
        assertEquals(0L, pendingRows(), "a confirmed action leaves no request behind")
    }

    @Test fun withoutTheUsersTapTheSameActionOnlyWaits() {
        val f = fixture()
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        val card = f.store.cards.list().single()
        assertTrue(f.store.cards.act(card.id, "add_to_calendar") is ActResult.NeedsConfirmation)
        assertEquals(1L, pendingRows())
    }

    @Test fun anOrdinaryActionBehavesTheSameAsAct() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        assertTrue(f.store.cards.actAsUser(card.id, "dismiss") is ActResult.Done)
        assertTrue(f.store.cards.list().isEmpty(), "a dismissed card is gone")
        assertEquals(1L, f.store.metrics.total(Metrics.CARD_DISMISSED))
    }

    @Test fun doneOnAReplyCardEndsTheOwedReply() {
        val f = fixture()
        val item = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        assertTrue(f.store.cards.actAsUser(card.id, "done") is ActResult.Done)
        assertEquals("done", f.store.getItem(item)!!.state)
        assertTrue(f.store.cards.list().isEmpty())
    }

    @Test fun unknownCardsAndActionsFailInsteadOfDoingAnything() {
        val f = fixture()
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        val card = f.store.cards.list().single()
        assertTrue(f.store.cards.actAsUser("no-such-card", "dismiss") is ActResult.Failed)
        assertTrue(f.store.cards.actAsUser(card.id, "send_money") is ActResult.Failed)
        assertEquals(1, f.store.cards.list().size)
    }
}
