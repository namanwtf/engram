package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaSixteen
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewSession
import io.github.namanwtf.engram.core.model.NewTodo
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.model.TypeBy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D441: to-dos and sessions from other apps, kept in the one to-do table (spec/cosmos-link-v1-memory.md sections 2.2, 3.4, 3.10). */
class LinkTodosTest {
    private val f = StoreFixture()
    private val todos get() = f.store.linkTodos
    private val readable = setOf(Sensitivity.GENERAL, Sensitivity.PERSONAL)

    private fun todo(text: String, author: String = "atom", label: String = "Atom", noteId: String? = null, people: List<String> = emptyList(),
                     due: Long? = null, remindAt: Long? = null, readable: Set<Sensitivity> = this.readable) =
        todos.add(NewTodo(text, due, remindAt, label, noteId, people, author, readable, f.clock))

    private fun id(r: TodoResult) = (r as TodoResult.Stored).id
    private fun raw(id: String) = id.removePrefix(LinkTodos.PREFIX)
    private fun itemOf(todoId: String) = f.db.queryOne("SELECT item_id FROM commitments WHERE id = ?", listOf(raw(todoId))) { it.getString(0) }!!
    private fun col(todoId: String, c: String) = f.db.queryOne("SELECT $c FROM commitments WHERE id = ?", listOf(raw(todoId))) { if (it.isNull(0)) null else it.getString(0) }
    private fun listed(open: Boolean = true) = todos.list(open, 200, 0).todos.map { it.text }

    private fun session(task: String = "Book a cab to the airport", outcome: String = "Booked Uber for 7:10", workId: String? = "n_1", author: String = "atom",
                        decided: List<String> = listOf("Leave at 7:10"), learned: List<String> = listOf("Prefers Uber over Ola"), todo: List<String> = listOf("Pack charger"),
                        at: Long = f.clock, label: String = "Atom") =
        todos.session(NewSession(label, task, outcome, decided, learned, todo, at, workId, author))

    @Test fun anAppsToDoIsACommitmentOnItsOwnAiToDosNote() {
        val a = todo("Send Asha the deck")
        val t = id(a)
        assertTrue(t.startsWith("t_"))
        val note = f.store.getItem(itemOf(t))!!
        assertEquals(CaptureSource.LINK, note.source)
        assertEquals(NoteType.AI_SESSION, note.type)
        assertEquals(TypeBy.CAPTURE, note.typeBy)
        assertEquals("Atom", note.title)
        assertEquals(CommitmentOrigin.APP.wire, col(t, "origin"))
        assertEquals("atom", col(t, "author")); assertEquals("Atom", col(t, "label"))
        // a label that cleans to nothing is the app's name
        assertEquals("atom", col(id(todo("Feed the cat", label = " \u200B ")), "label"))
        assertEquals("auto", col(t, "user_state")); assertEquals("mine", col(t, "direction"))
        // Home's TASKS list and the note's page show it, as any to-do
        assertTrue(f.store.graph.commitments().any { it.id == raw(t) && it.origin == CommitmentOrigin.APP })
        // one note per app: the next to-do joins it, another app gets its own
        assertEquals(note.id, itemOf(id(todo("Book the cab"))))
        val other = itemOf(id(todo("Water the plants", author = "valence", label = "Valence")))
        assertNotEquals(note.id, other)
        assertEquals(2L, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'link' AND source_key LIKE 'todos:%'"))
        // an AI wrote it: Atom is never asked to sum it up again
        assertFalse(DigestWork.mayQueue(note))
    }

    @Test fun theSameOpenToDoFromTheSameAppIsNotAddedTwice() {
        val first = id(todo("Send Asha the deck"))
        assertEquals(TodoResult.Stored(first, duplicate = true), todo("send  ASHA the deck"))
        // another app's is its own
        assertNotEquals(first, id(todo("Send Asha the deck", author = "valence")))
        // once ticked off, the same words are a new to-do
        assertTrue(todos.done(first))
        assertNotEquals(first, id(todo("Send Asha the deck")))
    }

    @Test fun oneThePersonDeletedIsNotSentBack() {
        val t = id(todo("Renew the passport photos"))
        assertTrue(Todos.delete(f.store, raw(t)))
        assertEquals(TodoResult.Refused(RememberResult.Reason.REJECTED), todo("Renew the passport photos"))
        // nor is it another app's to see or tick any more
        assertNull(todos.byId(t)); assertFalse(todos.done(t)); assertEquals("dropped", col(t, "state"))
        // another app may still say it
        assertIs<TodoResult.Stored>(todo("Renew the passport photos", author = "valence"))
    }

    @Test fun aSecretIsNeverKept() {
        val before = f.db.count("SELECT COUNT(*) FROM commitments")
        for (r in listOf(todo("Card 4111 1111 1111 1111 for the booking"), todo("Call the bank", label = "OTP 482913"), todo("Call", people = listOf("password hunter2x")))) {
            assertEquals(TodoResult.Refused(RememberResult.Reason.SECRET), r)
        }
        assertEquals(before, f.db.count("SELECT COUNT(*) FROM commitments"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'link'"), "no note is made for a refused to-do")
    }

    @Test fun aNamedNoteIsUsedOnlyWhenTheAppMayReadIt() {
        val note = f.note("Plan the offsite with Asha")
        assertEquals(note, itemOf(id(todo("Book the venue", noteId = note))))
        // one it may not read, an archived one, a call, or one that is not there: its own note instead
        val private = f.note("Plan the offsite")
        f.db.execute("UPDATE items SET sensitivity = 'sensitive' WHERE id = ?", listOf(private))
        val archived = f.note("Old plan")
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(archived))
        val call = f.note("Asha, 2 min").also { f.db.execute("UPDATE items SET kind = 'call', source = 'call_log' WHERE id = ?", listOf(it)) }
        val general = f.note("Public plan").also { f.db.execute("UPDATE items SET sensitivity = 'general' WHERE id = ?", listOf(it)) }
        for ((n, text) in listOf(private to "a", archived to "b", call to "c", "01NOPE" to "d")) {
            assertEquals(null, todos.noteFor(n, readable), n)
            val on = itemOf(id(todo("Do $text", noteId = n)))
            assertTrue(f.store.getItem(on)!!.source == CaptureSource.LINK, n)
        }
        // only the classes the app may read
        assertEquals(general, todos.noteFor(general, setOf(Sensitivity.GENERAL)))
        assertNull(todos.noteFor(note, setOf(Sensitivity.GENERAL)))
        assertNull(todos.noteFor(note, emptySet()))
    }

    @Test fun whoItIsForIsItsPersonAndEveryNameIsOnTheNote() {
        val t = id(todo("Send the deck", people = listOf("Asha", "Ravi", "Asha", " ")))
        val entity = col(t, "entity_id")!!
        assertEquals("Asha", f.db.queryOne("SELECT name FROM entities WHERE id = ?", listOf(entity)) { it.getString(0) })
        assertEquals(listOf("Asha", "Ravi"), f.store.graph.peopleOf(itemOf(t)).sorted())
        assertEquals(listOf("Asha"), todos.byId(t)!!.people)
        // forgetting the person forgets the to-do for them
        f.store.forgetter.forgetEntity(entity)
        assertNull(todos.byId(t))
    }

    @Test fun forgettingTheNoteForgetsItsToDosAndANewOneIsMadeAfter() {
        val t = id(todo("Send Asha the deck"))
        val note = itemOf(t)
        f.store.forgetter.forgetItems(listOf(note))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE id = ?", listOf(raw(t))))
        // the app's next to-do gets a note again: the forgotten key does not stop it
        val again = itemOf(id(todo("Send Asha the deck")))
        assertNotEquals(note, again)
    }

    @Test fun theListIsWhatAnotherAppMaySeeInTheContractOrder() {
        val base = f.clock
        id(todo("No date, older")); f.clock += 1000
        id(todo("No date, newer")); f.clock += 1000
        id(todo("Due later", due = base + 50_000))
        id(todo("Remind sooner", remindAt = base + 10_000))
        id(todo("Due soonest", due = base + 5_000))
        val mine = f.note("I will call the plumber tomorrow")
        val hidden = listOf(
            todo("Book the dentist"), // the words give a sensitive class (health)
        ).map(::id)
        val secretNote = f.note("Plan the surprise").also { f.db.execute("UPDATE items SET sensitivity = 'sensitive' WHERE id = ?", listOf(it)) }
        Todos.add(f.store, secretNote, "Buy the ring")
        // nor one the person wrote with a secret in it, one on an archived note, a call or a stay, nor one marked wrong
        Todos.add(f.store, mine, "Send Ravi the OTP 482913")
        val old = f.note("Last year's trip"); Todos.add(f.store, old, "Pack the old bag")
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(old))
        val call = f.note("Call with Ravi"); Todos.add(f.store, call, "Send Ravi the notes")
        f.db.execute("UPDATE items SET kind = 'call' WHERE id = ?", listOf(call))
        val stay = f.note("At the office"); Todos.add(f.store, stay, "Water the office plant")
        f.db.execute("UPDATE items SET source = 'places' WHERE id = ?", listOf(stay))
        val wrong = id(todo("Marked wrong"))
        f.db.execute("UPDATE commitments SET user_state = 'rejected' WHERE id = ?", listOf(raw(wrong)))
        for (t in listOf("Send Ravi the OTP 482913", "Pack the old bag", "Send Ravi the notes", "Water the office plant", "Marked wrong"))
            assertFalse(t in listed(open = false), t)
        assertEquals(5L, f.db.count("SELECT COUNT(*) FROM commitments WHERE what IN ('Send Ravi the OTP 482913', 'Pack the old bag', 'Send Ravi the notes', 'Water the office plant', 'Marked wrong')"))
        assertNull(todos.byId(wrong))
        assertEquals(listOf("Due soonest", "Remind sooner", "Due later"), listed().take(3))
        assertEquals(listOf("No date, newer", "No date, older"), listed().filter { it.startsWith("No date") })
        assertTrue(listed().any { "plumber" in it }, "the person's own to-dos are there too: ${listed()}")
        assertFalse(listed().contains("Book the dentist")); assertFalse(listed().contains("Buy the ring"))
        assertNull(todos.byId(hidden[0]))
        val plumber = todos.list(true, 200, 0).todos.first { "plumber" in it.text }
        assertEquals(LinkTodos.FROM_ENGRAM, plumber.from); assertEquals(mine, plumber.noteId)
        val app = todos.list(true, 200, 0).todos.first { it.text == "Due later" }
        assertEquals("Atom", app.from); assertEquals(base + 50_000, app.due); assertFalse(app.done); assertNull(app.doneAt)
        // a page and what is left
        val page = todos.list(true, 2, 0)
        assertEquals(2, page.todos.size); assertTrue(page.more)
        assertEquals(listed().drop(2).take(2), todos.list(true, 2, 2).todos.map { it.text })
        assertFalse(todos.list(true, 200, 0).more)
        assertFalse(todos.list(true, listed().size, 0).more, "a page that holds all that is left has no more")
        assertTrue(todos.list(true, listed().size - 1, 0).more)
    }

    @Test fun doneTicksOffAndTheTickedOnesComeLastLatestFirst() {
        val a = id(todo("First")); val b = id(todo("Second")); id(todo("Third"))
        f.clock += 60_000
        assertTrue(todos.done(a))
        f.clock += 60_000
        assertTrue(todos.done(b))
        assertTrue(todos.done(b), "ticking one ticked off already says ok again")
        assertEquals(listOf("Third"), listed())
        assertEquals(listOf("Third", "Second", "First"), listed(open = false))
        // one that is dropped (as the analysis drops a to-do the words call off) is neither seen nor ticked, whoever dropped it
        val off = id(todo("Called off"))
        f.db.execute("UPDATE commitments SET state = 'dropped' WHERE id = ?", listOf(raw(off)))
        assertNull(todos.byId(off)); assertFalse(todos.done(off)); assertEquals("dropped", col(off, "state"))
        assertFalse("Called off" in listed(open = false))
        val second = todos.byId(b)!!
        assertTrue(second.done); assertEquals(f.clock, second.doneAt); assertEquals(f.clock, second.updatedAt)
        assertEquals("done", col(b, "state"))
        // no such to-do, or one no other app may see
        assertFalse(todos.done("t_01NOPE")); assertFalse(todos.done(raw(a))); assertFalse(todos.done("f_" + raw(a)))
        val hidden = id(todo("Book the dentist"))
        assertFalse(todos.done(hidden))
        assertEquals("open", col(hidden, "state"))
    }

    @Test fun theTriggersKeepTheTimesTrueForEveryWriter() {
        val t = id(todo("Pay the rent"))
        assertEquals(f.clock.toString(), col(t, "updated_at"))
        val before = System.currentTimeMillis()
        // the person's tick on Home writes no time: the tick gets one, and the change too
        f.store.cards.promiseDone(raw(t))
        val doneAt = col(t, "done_at")!!.toLong()
        assertTrue(doneAt in before..System.currentTimeMillis() + 1000, "done at $doneAt")
        assertTrue(col(t, "updated_at")!!.toLong() >= before)
        // opened again: no longer ticked off
        assertTrue(Todos.reopen(f.store, raw(t)))
        assertNull(col(t, "done_at"))
        // a rules' to-do has none until it changes
        val mine = f.note("I will call the plumber tomorrow")
        val rule = f.db.queryOne("SELECT id FROM commitments WHERE item_id = ?", listOf(mine)) { it.getString(0) }!!
        assertNull(f.db.queryOne("SELECT updated_at FROM commitments WHERE id = ?", listOf(rule)) { it.getLongOrNull(0) })
        assertEquals(f.clock, todos.list(true, 200, 0).todos.first { it.id == "t_$rule" }.updatedAt, "the time it was written stands for it")
        Todos.edit(f.store, rule, "Call the plumber at 9")
        assertTrue(f.db.queryOne("SELECT updated_at FROM commitments WHERE id = ?", listOf(rule)) { it.getLong(0) }!! >= before)
        // the label and the reminder are changes too: each bumps the time, so memory.changes carries them (reset to 0 first to prove the trigger rewrote it)
        for ((set, why) in listOf("label = 'Valence'" to "a label write", "remind_at = 123" to "a reminder write")) {
            f.db.execute("UPDATE commitments SET updated_at = 0 WHERE id = ?", listOf(rule))
            f.db.execute("UPDATE commitments SET $set WHERE id = ?", listOf(rule))
            assertTrue(f.db.queryOne("SELECT updated_at FROM commitments WHERE id = ?", listOf(rule)) { it.getLong(0) }!! >= before, "$why bumps updated_at")
        }
        // an app's to-do always says which app sent it; edited by the person, it is theirs and still says who sent it
        assertFailsWith<Exception> { f.db.execute("UPDATE commitments SET author = NULL WHERE id = ?", listOf(raw(t))) }
        assertFailsWith<Exception> {
            f.db.execute("INSERT INTO commitments(id, item_id, direction, what, confidence, created_at, origin) VALUES('x', ?, 'mine', 'w', 1.0, 0, 'app')", listOf(itemOf(t)))
        }
        assertTrue(Todos.edit(f.store, raw(t), "Pay the rent today"))
        assertEquals(CommitmentOrigin.PERSON.wire, col(t, "origin")); assertEquals("atom", col(t, "author"))
        assertEquals(LinkTodos.FROM_PERSON, todos.byId(t)!!.from)
    }

    @Test fun aSessionIsAnAiChatNoteWithItsToDosAndLessons() {
        val r = session() as SessionResult.Stored
        assertTrue(r.id.startsWith("s_")); assertFalse(r.updated); assertEquals(1, r.todos); assertEquals(1, r.lessons)
        val note = f.store.getItem(r.id.removePrefix("s_"))!!
        assertEquals(NoteType.AI_SESSION, note.type); assertEquals(CaptureSource.LINK, note.source)
        assertEquals("Book a cab to the airport", note.title)
        assertEquals("Booked Uber for 7:10\n• Leave at 7:10", note.text)
        assertFalse(DigestWork.mayQueue(note))
        val t = todos.list(true, 200, 0).todos.single { it.text == "Pack charger" }
        assertEquals(r.id, t.noteId); assertEquals("Atom", t.from)
        val lesson = f.store.facts.all().single()
        assertEquals(FactType.LESSON, lesson.type); assertEquals(note.id, lesson.noteId); assertEquals("atom", lesson.author)
        assertTrue(f.store.facts.profile().isEmpty(), "a lesson is never in the profile")
        // forgetting the session forgets what was learned and left in it
        f.store.forgetter.forgetItems(listOf(note.id))
        assertTrue(f.store.facts.all().isEmpty())
        assertTrue(listed().isEmpty())
        // a session the person forgot stays forgotten
        assertEquals(SessionResult.Forgotten, session())
    }

    @Test fun theSameSessionSentAgainIsUpdated() {
        val first = session() as SessionResult.Stored
        val noteId = first.id.removePrefix("s_")
        val kept = todos.list(true, 200, 0).todos.single().id
        // the person edits it: it is theirs and stays
        Todos.edit(f.store, raw(kept), "Pack the charger and cable")
        val again = session(outcome = "Booked Ola for 7:20", todo = listOf("Print the ticket")) as SessionResult.Stored
        assertEquals(first.id, again.id); assertTrue(again.updated)
        assertEquals("Booked Ola for 7:20\n• Leave at 7:10", f.store.getItem(noteId)!!.text)
        assertEquals(listOf("Pack the charger and cable", "Print the ticket"), listed().sorted())
        // an untouched one gives way to the new list
        session(outcome = "Booked Ola for 7:20", todo = listOf("Check in online"))
        assertEquals(listOf("Check in online", "Pack the charger and cable"), listed().sorted())
        // one the person touched without rewriting it (they corrected who it is for) is the app's still, and stays too
        f.db.execute("UPDATE commitments SET user_state = 'corrected' WHERE what = 'Check in online'")
        session(outcome = "Booked Ola for 7:20", todo = listOf("Board at gate 4"))
        assertEquals(listOf("Board at gate 4", "Check in online", "Pack the charger and cable"), listed().sorted())
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'link'"))
        // another workId is another session; without one, the same end time and task are the same session
        assertNotEquals(first.id, (session(workId = "n_2") as SessionResult.Stored).id)
        val loose = (session(workId = null) as SessionResult.Stored).id
        assertEquals(loose, (session(workId = null, outcome = "Changed") as SessionResult.Stored).id)
        assertNotEquals(loose, (session(workId = null, at = f.clock + 1) as SessionResult.Stored).id)
        // another app's session with the same workId is its own
        assertNotEquals(first.id, (session(author = "valence") as SessionResult.Stored).id)
    }

    @Test fun aSecretRefusesTheSessionOrLeavesItsLineOut() {
        assertEquals(SessionResult.Refused(RememberResult.Reason.SECRET), session(task = "Log in with password hunter2x"))
        assertEquals(SessionResult.Refused(RememberResult.Reason.SECRET), session(outcome = "The OTP is 482913"))
        // a secret in the app's own label refuses it all too, so it is never stored nor served back as a to-do's `from`
        assertEquals(SessionResult.Refused(RememberResult.Reason.SECRET), session(label = "password hunter2x"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'link'"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE label = 'password hunter2x'"))
        val r = session(decided = listOf("Use card 4111 1111 1111 1111", "Leave early"), learned = listOf("PIN is 4821"), todo = listOf("OTP 482913", "Pack")) as SessionResult.Stored
        assertEquals(1, r.todos); assertEquals(0, r.lessons)
        assertEquals("Booked Uber for 7:10\n• Leave early", f.store.getItem(r.id.removePrefix("s_"))!!.text)
        assertEquals(listOf("Pack"), listed())
    }

    @Test fun schemaSixteenMigratesAnOlderMemory() {
        val db = JdbcSqlDb.migrated()
        db.dropSchemaSixteen()
        db.execute("PRAGMA user_version = 15")
        db.execute("INSERT INTO commitments(id, item_id, direction, what, confidence, created_at, origin) VALUES('c1', 'i1', 'mine', 'Old', 1.0, 5, 'rules')")
        Schema.migrate(db)
        assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
        assertEquals(16, Schema.VERSION)
        assertEquals<List<Any?>?>(listOf(null, null, null, null, null), db.queryOne("SELECT author, label, remind_at, done_at, updated_at FROM commitments WHERE id = 'c1'") { r -> (0..4).map { if (r.isNull(it)) null else r.getString(it) } })
        // the old triggers are the new ones: an app's row needs its author, and the old rules still hold
        assertFailsWith<Exception> { db.execute("UPDATE commitments SET origin = 'app' WHERE id = 'c1'") }
        db.execute("UPDATE commitments SET origin = 'app', author = 'atom' WHERE id = 'c1'")
        assertFailsWith<Exception> { db.execute("UPDATE commitments SET user_state = 'kept' WHERE id = 'c1'") }
        assertFailsWith<Exception> { db.execute("UPDATE commitments SET origin = 'robot' WHERE id = 'c1'") }
    }
}
