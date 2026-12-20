package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.brief.PromiseFixes
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rules' to-dos on a capture after D418: no rule writes one any more (Atom does), the facts they came from are still found for the
 * features built on them, a promise is still stored from its fact, and what was stored before is treated as D418 says: an open one
 * nobody touched goes when the capture is analysed again; one the person ticked off, reworded or deleted stays as it is, and so does a
 * hand-written one. Rows stored before D418 are written here as the store wrote them then ([oldRuleTodo]). The clock is Friday
 * 11 December 2026, 10:00 IST.
 */
class RuleTodosTest {
    private val bill = "Your electricity bill of Rs. 1,240 is due on 18 Dec. Pay by 18 Dec to avoid late fee."

    private fun StoreFixture.todos(item: String) = store.graph.commitments(false, item).filter { it.direction == "mine" }
    private fun StoreFixture.factKind(commitmentId: String) =
        db.queryOne("SELECT e.kind FROM commitments c JOIN extractions e ON e.id = c.extraction_id WHERE c.id = ?", listOf(commitmentId)) { it.getString(0) }
    private fun StoreFixture.factOf(item: String, kind: String) =
        db.queryOne("SELECT id FROM extractions WHERE item_id = ? AND kind = ? ORDER BY span_start", listOf(item, kind)) { it.getString(0) }!!

    /** A to-do as the rules stored it before D418: of the person's own, untouched, tied to the item's first fact of [kind]. */
    private fun StoreFixture.oldRuleTodo(item: String, what: String, kind: String = "date", dueAt: Long? = at(2026, 12, 18, 0)): String {
        val id = "old-" + what.hashCode().toUInt()
        db.execute(
            "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at) VALUES(?,?,?,'mine',NULL,?,?,0.7,?)",
            listOf(id, item, factOf(item, kind), what, dueAt, clock),
        )
        return id
    }

    @Test fun aBillGetsNoRuleToDoButItsDateIsStillFound() {
        val f = StoreFixture()
        val item = f.note(bill)
        assertTrue(f.todos(item).isEmpty(), f.todos(item).toString())
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(item)))
        // the fact stays, for the reminders and cards built on it
        assertEquals(f.at(2026, 12, 18, 0), f.db.queryOne("SELECT epoch_ms FROM extractions WHERE id = ?", listOf(f.factOf(item, "date"))) { it.getLong(0) })
    }

    @Test fun anOpenOneStoredBeforeGoesWhenTheCaptureIsAnalysedAgain() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.oldRuleTodo(item, "Pay ₹1,240")
        assertEquals(listOf(id), f.todos(item).map { it.id })
        f.store.analyze(item)
        assertTrue(f.todos(item).isEmpty(), f.todos(item).toString())
    }

    @Test fun readingTheTextAgainKeepsItsIdAndItsTick() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.oldRuleTodo(item, "Pay ₹1,240")
        assertTrue(PromiseFixes.done(f.store, id))
        f.store.analyze(item)
        val t = f.todos(item).single()
        assertEquals(id, t.id)
        assertEquals("done", t.state)
        assertEquals("Pay ₹1,240", t.what)
    }

    @Test fun theirOwnWordsAreNotWrittenOver() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.oldRuleTodo(item, "Pay ₹1,240")
        assertTrue(Todos.edit(f.store, id, "Pay the electricity bill"))
        f.store.analyze(item)
        val t = f.todos(item).single()
        assertEquals("Pay the electricity bill", t.what)
        assertEquals(UserState.CORRECTED, t.userState)
    }

    @Test fun aDeletedOneDoesNotComeBackAndTheDateStays() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.oldRuleTodo(item, "Pay ₹1,240")
        assertTrue(Todos.delete(f.store, id))
        f.store.analyze(item)
        assertTrue(f.todos(item).none { it.state == "open" }, f.todos(item).toString())
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ? AND user_state = 'rejected' AND state = 'dropped'", listOf(id)))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND user_state = 'rejected'", listOf(item)), "the bill is still due that day")
        // no rule writes a summary (D418): the bill's own text says when it is due, and Atom's summary will
        assertEquals("", f.store.getItem(item)!!.autoSummary)
    }

    @Test fun aHandWrittenToDoStaysBesideThem() {
        val f = StoreFixture()
        val item = f.note(bill)
        f.oldRuleTodo(item, "Pay ₹1,240")
        Todos.add(f.store, item, "Ask for the meter reading")
        f.store.analyze(item)
        // the rules' open one, untouched, is gone; the hand-written one stays
        assertEquals(setOf("Ask for the meter reading"), f.todos(item).map { it.what }.toSet())
    }

    @Test fun aPromiseIsStoredOnceAndAReplyOwedIsLeftToItsCard() {
        val f = StoreFixture()
        val promise = f.note("I'll send the deck to Riya tomorrow", direction = Direction.OUTGOING)
        assertEquals(listOf("send the deck to Riya"), f.todos(promise).map { it.what })
        assertEquals("promise", f.factKind(f.todos(promise).single().id))
        val question = f.note("Are we still on for dinner on Friday?", direction = Direction.INCOMING, sender = "Riya")
        assertTrue(f.todos(question).isEmpty())
    }

    @Test fun aFlightGetsNoWebCheckInButItsBookingIsStillFoundAndAPastBillNothing() {
        val f = StoreFixture()
        val flight = f.note("Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.")
        assertTrue(f.todos(flight).isEmpty(), f.todos(flight).toString())
        f.factOf(flight, "booking") // still found, for the trip card
        assertTrue(f.todos(f.note("Your electricity bill of Rs. 900 was due on 2 Dec 2026.")).isEmpty(), "a day already over")
    }

    @Test fun aDueThatNamesADayIsKnownAsOneAndATimedOneIsNot() {
        val f = StoreFixture()
        val bill = f.note(bill)
        f.oldRuleTodo(bill, "Pay ₹1,240")
        assertTrue(f.todos(bill).single().dueDayOnly, "a bill's day, on a to-do stored before")
        val flight = f.note("Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.")
        f.oldRuleTodo(flight, "Web check-in for 6E 2134", kind = "booking", dueAt = f.at(2026, 12, 16, 9, 40))
        assertFalse(f.todos(flight).single().dueDayOnly, "web check-in has its time")
        val tomorrow = f.note("I'll send the deck to Riya tomorrow", direction = Direction.OUTGOING)
        assertTrue(f.todos(tomorrow).single().dueDayOnly, "a promise said with a day")
        val atFive = f.note("I'll send the deck to Riya tomorrow at 5pm", direction = Direction.OUTGOING)
        assertFalse(f.todos(atFive).single().dueDayOnly, "a promise said with a time")
        val byHand = f.note("Note")
        Todos.add(f.store, byHand, "Call the plumber")
        assertFalse(f.todos(byHand).single().dueDayOnly)
    }

    @Test fun aPromiseDueOnADayIsNotOverdueUntilThatDayIsOver() {
        val f = StoreFixture()
        val item = f.note("I will pay the electricity bill by 12 Dec")
        assertTrue(f.todos(item).single().dueDayOnly)
        f.clock = f.at(2026, 12, 12, 15)
        assertEquals("due today", f.store.cards.list().single { it.kind == CardKind.FOLLOW_UP }.subtitle)
        f.clock = f.at(2026, 12, 13, 9)
        assertEquals("was due yesterday", f.store.cards.list().single { it.kind == CardKind.FOLLOW_UP }.subtitle)
    }

    @Test fun theRulesToDosMakeNoFollowUpCardAndNoOpenLoop() {
        val f = StoreFixture()
        val item = f.note(bill)
        f.oldRuleTodo(item, "Pay ₹1,240")
        assertEquals(1, f.todos(item).size)
        for (day in listOf(f.at(2026, 12, 16), f.at(2026, 12, 18, 15), f.at(2026, 12, 20))) {
            f.clock = day
            assertTrue(f.store.cards.list().none { it.kind == CardKind.FOLLOW_UP }, "a task only: no card, so nothing of it reaches Link")
            assertTrue(f.store.loops.list().loops.none { it.itemId == item }, "not a promise: no open loop")
        }
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM cards WHERE dedupe_key LIKE 'follow_up:%'"))
    }

    @Test fun aTickHoldsWhenItsWordsChange() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.oldRuleTodo(item, "Pay ₹1,240")
        assertTrue(PromiseFixes.done(f.store, id))
        // the amount changes in an edit: no rule rewrites the to-do any more, and the person's tick stays where it was
        f.store.updateItem(item, text = bill.replace("1,240", "1,300"))
        val t = f.todos(item).single()
        assertEquals("Pay ₹1,240", t.what)
        assertEquals(id, t.id, "the same to-do")
        assertEquals("done", t.state)
    }

    @Test fun aDeletedOneStaysGoneWhenAnEditMovesItsDateAndChangesItsWords() {
        val f = StoreFixture()
        val item = f.note(bill)
        assertTrue(Todos.delete(f.store, f.oldRuleTodo(item, "Pay ₹1,240")))
        f.store.updateItem(item, text = "Hi. " + bill.replace("1,240", "1,300"))
        assertTrue(f.todos(item).none { it.state == "open" }, f.todos(item).toString())
    }

    @Test fun aBillThatWasDueIsNoToDoAndNotTitledAsOne() {
        val f = StoreFixture(); f.clock = f.at(2026, 12, 12)
        val item = f.note("Your bill was due on 2 Dec. Please pay Rs 500 immediately.")
        assertTrue(f.todos(item).isEmpty(), f.todos(item).toString())
        val title = f.store.getItem(item)!!.autoTitle
        // a day gone names nothing: the first line, not "Your bill was due on · Wed 2 Dec", nor something to do
        assertTrue(title.startsWith("Your bill was due on 2 Dec") && "·" !in title, title)
        // and no rule summary says it either (D418): the summary is Atom's to write
        assertEquals("", f.store.getItem(item)!!.autoSummary)
        // months back, the same: no to-do due next year
        val rent = f.note("Rent of Rs 15,000 was due on 5 Sep. Pay now to avoid a late fee.")
        assertTrue(f.todos(rent).isEmpty(), f.todos(rent).toString())
    }

    @Test fun aCallGetsNone() {
        val f = StoreFixture().also { it.store.consents.set(io.github.namanwtf.engram.core.calls.CallRules.CONSENT, true, "test") }
        val call = (f.store.capture(io.github.namanwtf.engram.core.calls.CallRules.capture(
            io.github.namanwtf.engram.core.calls.CallLogRow(7, "+91 98765 43210", "Asha Rao", io.github.namanwtf.engram.core.calls.CallRules.TYPE_OUTGOING, f.clock, 60),
        )!!) as CaptureResult.Stored).itemId
        f.store.analyze(call)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(call)))
    }

    @Test fun forgettingTheCaptureForgetsThem() {
        val f = StoreFixture()
        val item = f.note(bill)
        f.oldRuleTodo(item, "Pay ₹1,240")
        Todos.add(f.store, item, "Ask for the meter reading")
        assertEquals(2, f.todos(item).size)
        f.store.forgetter.forgetItem(item)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments"))
    }
}
