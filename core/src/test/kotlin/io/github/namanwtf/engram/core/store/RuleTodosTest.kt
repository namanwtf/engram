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
 * The rules' to-dos stored on a capture (D314): tied to the fact they came from, kept by id and tick when the text is read again, and
 * never written over the person's own words, deletions or hand-written to-dos. The clock is Friday 11 December 2026, 10:00 IST.
 */
class RuleTodosTest {
    private val bill = "Your electricity bill of Rs. 1,240 is due on 18 Dec. Pay by 18 Dec to avoid late fee."

    private fun StoreFixture.todos(item: String) = store.graph.commitments(false, item).filter { it.direction == "mine" }
    private fun StoreFixture.factKind(commitmentId: String) =
        db.queryOne("SELECT e.kind FROM commitments c JOIN extractions e ON e.id = c.extraction_id WHERE c.id = ?", listOf(commitmentId)) { it.getString(0) }

    @Test fun aBillGetsItsToDoTiedToItsDate() {
        val f = StoreFixture()
        val item = f.note(bill)
        val t = f.todos(item).single()
        assertEquals("Pay ₹1,240", t.what)
        assertEquals("open", t.state)
        assertEquals(UserState.AUTO, t.userState)
        assertEquals(f.at(2026, 12, 18, 0), t.dueAt)
        assertEquals("date", f.factKind(t.id))
    }

    @Test fun readingTheTextAgainKeepsItsIdAndItsTick() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.todos(item).single().id
        assertTrue(PromiseFixes.done(f.store, id))
        f.store.analyze(item)
        val t = f.todos(item).single()
        assertEquals(id, t.id)
        assertEquals("done", t.state)
    }

    @Test fun theirOwnWordsAreNotWrittenOver() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.todos(item).single().id
        assertTrue(Todos.edit(f.store, id, "Pay the electricity bill"))
        f.store.analyze(item)
        val t = f.todos(item).single()
        assertEquals("Pay the electricity bill", t.what)
        assertEquals(UserState.CORRECTED, t.userState)
    }

    @Test fun aDeletedOneDoesNotComeBackAndTheDateStays() {
        val f = StoreFixture()
        val item = f.note(bill)
        val id = f.todos(item).single().id
        assertTrue(Todos.delete(f.store, id))
        f.store.analyze(item)
        assertTrue(f.todos(item).none { it.state == "open" }, f.todos(item).toString())
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ? AND user_state = 'rejected' AND state = 'dropped'", listOf(id)))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND user_state = 'rejected'", listOf(item)), "the bill is still due that day")
        assertTrue("due by" in f.store.getItem(item)!!.autoSummary, f.store.getItem(item)!!.autoSummary)
    }

    @Test fun aHandWrittenToDoStaysBesideThem() {
        val f = StoreFixture()
        val item = f.note(bill)
        Todos.add(f.store, item, "Ask for the meter reading")
        f.store.analyze(item)
        assertEquals(setOf("Pay ₹1,240", "Ask for the meter reading"), f.todos(item).map { it.what }.toSet())
    }

    @Test fun aPromiseIsStoredOnceAndAReplyOwedIsLeftToItsCard() {
        val f = StoreFixture()
        val promise = f.note("I'll send the deck to Riya tomorrow", direction = Direction.OUTGOING)
        assertEquals(listOf("send the deck to Riya"), f.todos(promise).map { it.what })
        assertEquals("promise", f.factKind(f.todos(promise).single().id))
        val question = f.note("Are we still on for dinner on Friday?", direction = Direction.INCOMING, sender = "Riya")
        assertTrue(f.todos(question).isEmpty())
    }

    @Test fun aFlightGetsItsWebCheckInAndAPastBillNothing() {
        val f = StoreFixture()
        val flight = f.note("Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.")
        val t = f.todos(flight).single()
        assertEquals("Web check-in for 6E 2134", t.what)
        assertEquals(f.at(2026, 12, 16, 9, 40), t.dueAt)
        assertEquals("booking", f.factKind(t.id))
        assertTrue(f.todos(f.note("Your electricity bill of Rs. 900 was due on 2 Dec 2026.")).isEmpty(), "a day already over")
    }

    @Test fun aDueThatNamesADayIsKnownAsOneAndATimedOneIsNot() {
        val f = StoreFixture()
        assertTrue(f.todos(f.note(bill)).single().dueDayOnly, "a bill's day")
        val flight = f.note("Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.")
        assertFalse(f.todos(flight).single().dueDayOnly, "web check-in has its time")
        val tomorrow = f.note("I'll send the deck to Riya tomorrow", direction = Direction.OUTGOING)
        assertTrue(f.todos(tomorrow).single().dueDayOnly, "a promise said with a day")
        val atFive = f.note("I'll send the deck to Riya tomorrow at 5pm", direction = Direction.OUTGOING)
        assertFalse(f.todos(atFive).single().dueDayOnly, "a promise said with a time")
        val byHand = f.note("Note")
        Todos.add(f.store, byHand, "Call the plumber")
        assertFalse(f.todos(byHand).single().dueDayOnly)
    }

    @Test fun aDueOnADayIsNotOverdueUntilThatDayIsOver() {
        val f = StoreFixture()
        val item = f.note("Your electricity bill of Rs. 1,240 is due on 12 Dec. Pay by 12 Dec to avoid late fee.")
        assertEquals(1, f.todos(item).size)
        f.clock = f.at(2026, 12, 12, 15)
        assertEquals("due today", f.store.cards.list().single { it.kind == CardKind.FOLLOW_UP }.subtitle)
        f.clock = f.at(2026, 12, 13, 9)
        assertEquals("was due yesterday", f.store.cards.list().single { it.kind == CardKind.FOLLOW_UP }.subtitle)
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
        assertEquals(1, f.todos(item).size)
        f.store.forgetter.forgetItem(item)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments"))
    }
}
