package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Undo of the circle on Home (D202): "done" on a card or a promise, then Undo, leaves the card, the promise, the owed message and
 * the day's counts exactly as they were before the tap.
 */
class CardDoneUndoTest {
    private val day = 86_400_000L
    private lateinit var f: StoreFixture

    private fun fixture(): StoreFixture {
        f = StoreFixture(extractor = StubExtractor { text, ctx ->
            buildList {
                if ("Asha" in text) add(Extraction(ExtractionKind.PERSON, "Asha", text.indexOf("Asha"), text.indexOf("Asha") + 4, 0.9f, "stub"))
                if ("?" in text && ctx.direction == Direction.INCOMING) add(Extraction(ExtractionKind.QUESTION, "can you send the deck?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
                if ("I will send" in text) add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, text.length, 0.9f, "stub", attrs = mapOf(
                    PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send the deck", PromiseAttrs.DUE to (f.clock + day).toString(),
                )))
            }
        })
        return f
    }

    /** Everything "done" can touch, as rows: compared before the tap and after its Undo. */
    private fun snapshot(): List<String> =
        f.db.query("SELECT id, state, acted_at, snooze_until FROM cards ORDER BY id") { "card ${it.getString(0)} ${it.getString(1)} ${it.getLongOrNull(2)} ${it.getLongOrNull(3)}" } +
            f.db.query("SELECT id, state FROM commitments ORDER BY id") { "commitment ${it.getString(0)} ${it.getString(1)}" } +
            f.db.query("SELECT id, state FROM items ORDER BY id") { "item ${it.getString(0)} ${it.getString(1)}" } +
            f.db.query("SELECT day, key, n FROM metrics WHERE key != '${Metrics.CARD_SHOWN}' ORDER BY day, key") { "metric ${it.getString(0)} ${it.getString(1)} ${it.getLong(2)}" }

    @Test fun doneOnAReplyCardThenUndoPutsBackTheCardTheMessageAndTheCount() {
        val f = fixture()
        val item = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        val before = snapshot()

        val done = f.store.cards.act(card.id, "done") as ActResult.Done
        assertEquals("done", f.store.getItem(item)!!.state)
        assertTrue(f.store.cards.list().isEmpty(), "done: the card is gone")
        assertEquals(1, f.store.metrics.total(Metrics.CARD_ACTED))

        f.store.cards.undoDone(assertNotNull(done.undo, "done carries its Undo"))
        assertEquals(before, snapshot(), "after Undo every row is as it was")
        assertEquals(card.id, f.store.cards.list().single().id, "the same card is back on Home")
        assertEquals(0, f.store.metrics.total(Metrics.CARD_ACTED))
    }

    @Test fun doneOnAFollowUpCardThenUndoReopensThePromise() {
        val f = fixture()
        val id = f.note("I will send the deck to Asha tomorrow")
        val card = f.store.cards.list().single()
        assertEquals(CardKind.FOLLOW_UP, card.kind)
        val before = snapshot()

        val done = f.store.cards.act(card.id, "done") as ActResult.Done
        assertEquals("done", f.store.graph.commitments(false, id).single().state)
        f.store.cards.list() // a refresh in between changes nothing the Undo needs
        f.store.cards.undoDone(done.undo!!)

        assertEquals(before, snapshot())
        assertEquals("open", f.store.graph.commitments(false, id).single().state)
        assertEquals(card.id, f.store.cards.list().single().id)
    }

    @Test fun doneOnAPromiseThenUndoAlsoBringsBackItsFollowUpCard() {
        val f = fixture()
        val id = f.note("I will send the deck to Asha tomorrow")
        val card = f.store.cards.list().single()
        val promise = f.store.graph.commitments(false, id).single()
        val before = snapshot()

        val undo = f.store.cards.promiseDone(promise.id)
        assertEquals("done", f.store.graph.commitments(false, id).single().state)
        assertTrue(f.store.cards.list().isEmpty(), "the refresh resolved the follow-up card of a done promise")
        f.store.cards.undoDone(assertNotNull(undo))

        assertEquals(before, snapshot())
        assertEquals(card.id, f.store.cards.list().single().id, "the follow-up card is open again")
        assertEquals(0, f.store.metrics.total(Metrics.CARD_ACTED), "a promise's circle never counted as a card acted on")
    }

    @Test fun aDoubleTapOnTheCircleChangesNothingMoreAndTheFirstUndoStillPutsEverythingBack() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        val before = snapshot()

        val first = f.store.cards.act(card.id, "done") as ActResult.Done
        val second = f.store.cards.act(card.id, "done") as ActResult.Done
        assertNull(second.undo, "the second tap did nothing, so it has nothing to undo")
        assertEquals(1, f.store.metrics.total(Metrics.CARD_ACTED), "counted once")

        f.store.cards.undoDone(first.undo!!)
        assertEquals(before, snapshot())
        assertEquals(0, f.store.metrics.total(Metrics.CARD_ACTED))
        assertEquals(card.id, f.store.cards.list().single().id)
    }

    @Test fun aDoubleTapOnAPromiseIsTheSame() {
        val f = fixture()
        val id = f.note("I will send the deck to Asha tomorrow")
        f.store.cards.list()
        val promise = f.store.graph.commitments(false, id).single()
        val before = snapshot()

        val first = assertNotNull(f.store.cards.promiseDone(promise.id))
        assertNull(f.store.cards.promiseDone(promise.id), "already done: nothing changes, no Undo")
        f.store.cards.list()
        f.store.cards.undoDone(first)
        assertEquals(before, snapshot())
    }

    @Test fun theUndoTakesBackTheCountOfTheDayTheTapWasCountedOn() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        // a tap a minute before midnight (UTC), its Undo a minute after
        val midnight = f.clock / day * day
        f.clock = midnight + day - 60_000L
        val done = f.store.cards.act(card.id, "done") as ActResult.Done
        f.clock = midnight + day + 60_000L
        f.store.cards.undoDone(done.undo!!)
        assertEquals(0, f.store.metrics.total(Metrics.CARD_ACTED))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM metrics WHERE key = '${Metrics.CARD_ACTED}'"), "no row left behind on either day")
    }

    @Test fun undoDoesNotOverwriteWhatChangedMeanwhile() {
        val f = fixture()
        val item = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        val done = f.store.cards.act(card.id, "done") as ActResult.Done
        // the message was archived in between: the Undo leaves it archived
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(item))
        f.store.cards.undoDone(done.undo!!)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM items WHERE id = '$item' AND state = 'archived'"))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM cards WHERE id = '${card.id}' AND state = 'open'"))
    }
}
