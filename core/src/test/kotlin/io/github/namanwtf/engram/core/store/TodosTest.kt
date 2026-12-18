package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.export.Phrase
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.export.exportOf
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.model.UserState
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The to-dos of a capture's page (D281, D282): written by hand, ticked off with Undo, put in other words and deleted, and what the rules
 * do with each when the text is read again; forgotten with the capture; kept by a backup.
 */
class TodosTest {
    private fun fixture(): StoreFixture = StoreFixture(extractor = StubExtractor { text, _ ->
        buildList {
            if ("I will send" in text) add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, text.length, 0.9f, "stub", attrs = mapOf(
                PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send the deck",
            )))
        }
    })

    private fun StoreFixture.todos(item: String) = store.graph.commitments(false, item).filter { it.direction == "mine" }

    @Test fun aToDoWrittenByHandIsTheirsWithNoFactBehindIt() {
        val f = fixture()
        val item = f.note("Screenshot of the plumber's number")
        val id = assertNotNull(Todos.add(f.store, item, "  Call the\nplumber  "))
        val c = f.todos(item).single()
        assertEquals(id, c.id)
        assertEquals("Call the plumber", c.what, "one line, trimmed")
        assertEquals("open", c.state)
        assertEquals(UserState.KEPT, c.userState)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ? AND extraction_id IS NULL AND user_state = 'kept'", listOf(id)))
        assertNull(Todos.add(f.store, item, "   "), "nothing to write: nothing written")
        assertNull(Todos.add(f.store, "no-such-item", "Call"), "not on an item that is gone")
        assertEquals(Todos.MAX_CHARS, f.todos(item).let { Todos.add(f.store, item, "x".repeat(1000)); f.todos(item) }.maxOf { it.what.length })
    }

    @Test fun readingTheTextAgainKeepsAHandWrittenToDo() {
        val f = fixture()
        val item = f.note("I will send the deck")
        Todos.add(f.store, item, "Book the room")
        f.store.analyze(item)
        assertEquals(setOf("send the deck", "Book the room"), f.todos(item).map { it.what }.toSet())
    }

    @Test fun tickingOffThenUndoPutsItBackAndATickedOneCanBeOpenedAgain() {
        val f = fixture()
        val item = f.note("Note")
        val id = Todos.add(f.store, item, "Call the plumber")!!
        val undo = assertNotNull(f.store.cards.promiseDone(id), "ticked off, with its Undo")
        assertEquals("done", f.todos(item).single().state)
        assertNull(f.store.cards.promiseDone(id), "a second tap changes nothing")
        f.store.cards.undoDone(undo)
        assertEquals("open", f.todos(item).single().state)

        f.store.cards.promiseDone(id)
        assertTrue(Todos.reopen(f.store, id))
        assertEquals("open", f.todos(item).single().state)
        assertFalse(Todos.reopen(f.store, id), "only a ticked one is opened again")
    }

    @Test fun newWordsForAFoundToDoAreTheirsAndTheOldWordsDoNotComeBack() {
        val f = fixture()
        val item = f.note("I will send the deck")
        val found = f.todos(item).single()
        assertEquals(UserState.AUTO, found.userState)
        assertTrue(Todos.edit(f.store, found.id, "Send the deck to Riya"))
        f.store.analyze(item)
        val after = f.todos(item).single()
        assertEquals(found.id, after.id)
        assertEquals("Send the deck to Riya", after.what)
        assertEquals(UserState.CORRECTED, after.userState)

        val mine = Todos.add(f.store, item, "Book the room")!!
        assertTrue(Todos.edit(f.store, mine, "Book the big room"))
        assertEquals(UserState.KEPT, f.todos(item).first { it.id == mine }.userState, "a hand-written one stays hand-written")
        assertFalse(Todos.edit(f.store, mine, " "), "blank words are not saved")
        assertFalse(Todos.edit(f.store, "gone", "x"))
    }

    @Test fun deletingAHandWrittenToDoRemovesItAndAFoundOneStaysAway() {
        val f = fixture()
        val item = f.note("I will send the deck")
        val mine = Todos.add(f.store, item, "Book the room")!!
        // an undated promise of the person's gets a follow-up card after two days, a hand-written to-do too
        f.clock += 3 * 86_400_000L
        assertTrue(f.store.cards.list().any { it.kind == io.github.namanwtf.engram.core.model.CardKind.FOLLOW_UP && it.title.contains("Book the room") })
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM cards WHERE dedupe_key = ?", listOf("follow_up:$mine")))
        assertTrue(Todos.delete(f.store, mine))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ?", listOf(mine)))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM cards WHERE dedupe_key = ?", listOf("follow_up:$mine")), "its follow-up card goes with it")

        val found = f.todos(item).single()
        assertTrue(Todos.delete(f.store, found.id))
        f.store.analyze(item)
        assertTrue(f.todos(item).none { it.state == "open" }, "not a to-do: the rules do not bring it back")
        assertFalse(Todos.delete(f.store, "gone"))
    }

    @Test fun forgettingTheCaptureForgetsItsToDos() {
        val f = fixture()
        val item = f.note("Note")
        val id = Todos.add(f.store, item, "Call the plumber")!!
        f.clock += 3 * 86_400_000L
        f.store.cards.list() // the follow-up card of the undated to-do is made
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM cards WHERE dedupe_key = ?", listOf("follow_up:$id")))
        f.store.forgetter.forgetItem(item)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM cards WHERE dedupe_key = ?", listOf("follow_up:$id")), "its follow-up card goes too")
    }

    @Test fun aHandWrittenToDoIsNeverDroppedWhenACallIsReadAgain() {
        // D284: the page offers no to-dos on a call or a stay, but whatever the person wrote is never deleted by reading it again
        val f = StoreFixture().also { it.store.consents.set(io.github.namanwtf.engram.core.calls.CallRules.CONSENT, true, "test") }
        val call = (f.store.capture(io.github.namanwtf.engram.core.calls.CallRules.capture(
            io.github.namanwtf.engram.core.calls.CallLogRow(7, "+91 98765 43210", "Asha Rao", io.github.namanwtf.engram.core.calls.CallRules.TYPE_OUTGOING, f.clock, 60),
        )!!) as CaptureResult.Stored).itemId
        val id = Todos.add(f.store, call, "Call Asha back")!!
        f.store.refreshGist(call)
        f.store.refreshFts(call)
        f.store.backfillGists()
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ? AND user_state = 'kept'", listOf(id)))
        assertTrue(Todos.delete(f.store, id), "deleted only when the person deletes it")
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(call)))
    }

    @Test fun aHandWrittenToDoIsKnownByItsStateNotByAMissingFact() {
        // D284: "hand-written" is the user state 'kept'; a found one whose fact is gone is still the rules', so it is "not a to-do"
        val f = fixture()
        val item = f.note("I will send the deck")
        val found = f.todos(item).single()
        f.db.execute("UPDATE commitments SET extraction_id = NULL WHERE id = ?", listOf(found.id))
        assertTrue(Todos.delete(f.store, found.id))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ? AND state = 'dropped'", listOf(found.id)), "dropped as not a to-do, not deleted")
    }

    @Test fun aBackupKeepsAHandWrittenToDo() {
        lateinit var a: StoreFixture
        a = io.github.namanwtf.engram.core.export.fixture()
        val item = a.note("Note")
        val id = Todos.add(a.store, item, "Call the plumber")!!
        val p = Phrase()
        val b = io.github.namanwtf.engram.core.export.fixture()
        Restorer(b.store).restore(ByteArrayInputStream(exportOf(a, p)), p.words)
        val back = b.store.graph.commitments(false, item).single()
        assertEquals(id, back.id)
        assertEquals("Call the plumber", back.what)
        assertEquals(UserState.KEPT, back.userState)
    }
}
