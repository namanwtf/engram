package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.link.CallerPackage
import io.github.namanwtf.engram.core.link.Caller
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.LinkHandler
import io.github.namanwtf.engram.core.link.LinkHost
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.link.SampleClient
import io.github.namanwtf.engram.core.link.TrustPolicy
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The open loop rules (D180 to D186), with the real rules extractor. */
class OpenLoopsTest {
    private val h = 3_600_000L
    private val day = 24 * h

    private fun fixture() = StoreFixture().also { it.store.consents.set(CallRules.CONSENT, true, "test") }

    private fun StoreFixture.message(text: String, from: String, thread: String = "chat-$from", at: Long = clock) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = thread, createdAt = at, app = "com.whatsapp")

    private fun StoreFixture.call(id: Long, number: String, name: String?, type: Int, at: Long, dur: Long = 0): String =
        (store.capture(CallRules.capture(CallLogRow(id, number, name, type, at, dur))!!) as CaptureResult.Stored).itemId

    /** As Engram's own screens ask: missed calls included. */
    private fun StoreFixture.loops(filter: LoopFilter = LoopFilter(includeLocal = true)) = store.loops.list(clock, filter).loops

    // ---- replies owed ----------------------------------------------------------------------------------------------------------

    @Test fun aQuestionPutToTheOwnerIsAReplyOwedToThatPerson() {
        val f = fixture()
        val msg = f.message("Hi! Can you send me the deck by Friday?", from = "Asha Sharma")
        val loop = f.loops().single()
        assertEquals(LoopKind.REPLY_OWED, loop.kind)
        assertEquals(LoopSide.I_OWE, loop.side)
        assertEquals(msg, loop.itemId)
        assertEquals("Asha Sharma", loop.personName)
        assertEquals(f.store.graph.find("person", "Asha Sharma"), loop.personId)
        assertEquals("com.whatsapp", loop.app)
        assertTrue(loop.what.contains("send me the deck"), loop.what)
        assertTrue(loop.describe(f.clock).startsWith("Reply to Asha Sharma"), loop.describe(f.clock))
        assertEquals(1, f.store.loops.list(f.clock).iOwe)
        assertEquals(0, f.store.loops.list(f.clock).owedToMe)
    }

    @Test fun aLaterMessageOfTheOwnersInTheSameConversationClosesIt() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha", thread = "t1")
        f.clock += h
        f.note("Sending it now", kind = ItemKind.MESSAGE, direction = Direction.OUTGOING, thread = "t1")
        assertTrue(f.loops().isEmpty())
    }

    @Test fun withoutEvidenceItIsProbablyDoneAfterTwoWeeksAndClosesAWeekLaterUnlessStillOpen() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha")
        f.clock += 13 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock += 2 * day
        val loop = f.loops().single()
        assertTrue(loop.probablyDone, "shown as probably done first, never closed silently")
        assertTrue(loop.describe(f.clock).endsWith("probably done?"))
        // "still open": it counts again from now
        assertTrue(f.store.loops.stillOpen(loop.id))
        assertFalse(f.loops().single().probablyDone)
        f.clock += 20 * day
        assertTrue(f.loops().single().probablyDone)
        f.clock += 2 * day
        assertTrue(f.loops().isEmpty(), "aged out three weeks after the last 'still open'")
    }

    @Test fun anUnansweredQuestionAgesOutAfterThreeWeeks() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha")
        f.clock += 20 * day
        assertEquals(OpenLoops.AGE_OUT_MS + f.clock - 20 * day, f.loops().single().closesAt)
        f.clock += day
        assertTrue(f.loops().isEmpty())
    }

    @Test fun doneAndNotALoopAndTheirEffectOnCardsAndRules() {
        val f = fixture()
        val a = f.message("Can you send me the deck?", from = "Asha")
        val b = f.message("Will you join the call at 5?", from = "Ravi")
        assertEquals(2, f.store.cards.list().size)
        val la = f.loops().first { it.itemId == a }
        assertTrue(f.store.loops.done(la.id))
        assertEquals("done", f.store.getItem(a)!!.state)
        val lb = f.loops().single()
        assertTrue(f.store.loops.notALoop(lb.id))
        assertTrue(f.loops().isEmpty())
        assertTrue(f.store.cards.list().isEmpty(), "the cards behind them close too")
        // "not a loop" is the rules' feedback: the question is rejected and stays rejected when the memory is read again
        assertTrue(f.store.graph.extractionsOf(b).filter { it.kind == "question" }.all { it.userState == UserState.REJECTED })
        f.store.analyze(b)
        assertTrue(f.loops().isEmpty())
        assertFalse(f.store.loops.done(la.id), "nothing open with that id any more")
    }

    @Test fun snoozeHidesItUntilTheDay() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha")
        val id = f.loops().single().id
        assertTrue(f.store.loops.snooze(id, f.clock + 3 * day))
        assertTrue(f.loops().isEmpty())
        assertEquals(id, f.loops(LoopFilter(includeSnoozed = true)).single().id)
        f.clock += 3 * day
        assertEquals(id, f.loops().single().id)
    }

    // ---- promises, both ways ----------------------------------------------------------------------------------------------------

    @Test fun promisesHaveADirection() {
        val f = fixture()
        val theirs = f.message("I will send the invoice tomorrow.", from = "Ravi Kumar")
        val mine = f.note("Told Asha Sharma I'll call her on Monday.")
        val loops = f.loops()
        val t = loops.single { it.kind == LoopKind.THEIR_PROMISE }
        assertEquals(theirs, t.itemId)
        assertEquals(LoopSide.OWED_TO_ME, t.side)
        assertEquals("Ravi Kumar", t.personName)
        assertNotNull(t.dueAt)
        val m = loops.single { it.kind == LoopKind.MY_PROMISE }
        assertEquals(mine, m.itemId)
        assertEquals(LoopSide.I_OWE, m.side)
        assertEquals("Asha Sharma", m.personName)
        assertEquals(listOf(t.id), f.loops(LoopFilter(side = LoopSide.OWED_TO_ME)).map { it.id })
        assertEquals(listOf(m.id), f.loops(LoopFilter(side = LoopSide.I_OWE)).map { it.id })
    }

    @Test fun aPromiseKeepsItsIdAndItsVerdictWhenItsMemoryIsReadAgain() {
        val f = fixture()
        val item = f.note("I'll send the deck to Asha Sharma tomorrow. I'll also book the room.")
        val loops = f.loops().filter { it.kind == LoopKind.MY_PROMISE }
        assertEquals(2, loops.size, loops.toString())
        f.store.analyze(item) // new commitment ids, the same loops
        assertEquals(loops.map { it.id }.toSet(), f.loops().filter { it.kind == LoopKind.MY_PROMISE }.map { it.id }.toSet())
        assertTrue(f.store.loops.done(loops[0].id))
        assertTrue(f.store.loops.notALoop(loops[1].id))
        f.store.analyze(item)
        assertTrue(f.loops().none { it.kind == LoopKind.MY_PROMISE }, f.loops().toString())
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ? AND user_state = 'rejected'", listOf(item)))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND kind = 'promise' AND user_state = 'rejected'", listOf(item)))
    }

    @Test fun anUndatedPromiseIsProbablyDoneAfterTwoWeeksAndGoesAWeekLaterUnlessStillOpen() {
        val f = fixture()
        f.message("I'll send you the photos.", from = "Meera")
        f.clock += 15 * day
        val l = f.loops().single()
        assertTrue(l.probablyDone)
        assertEquals(l.since + 21 * day, l.closesAt)
        f.clock += 7 * day
        assertTrue(f.loops().isEmpty(), "gone a week after \"probably done?\", never for ever")
        // "Still open" before that restarts the clock
        val g = fixture()
        g.message("I'll send you the photos.", from = "Meera")
        g.clock += 15 * day
        assertTrue(g.store.loops.stillOpen(g.loops().single().id))
        assertFalse(g.loops().single().probablyDone)
        g.clock += 14 * day
        assertTrue(g.loops().single().probablyDone)
        g.clock += 7 * day
        assertTrue(g.loops().isEmpty())
    }

    @Test fun stillOpenOnADatedPromiseCountsTwoWeeksFromTheTap() {
        val f = fixture()
        f.message("I will send the invoice tomorrow.", from = "Ravi")
        f.clock += 10 * day
        val l = f.loops().single()
        assertNotNull(l.dueAt)
        assertTrue(l.probablyDone, "a week past its date")
        assertTrue(f.store.loops.stillOpen(l.id))
        assertFalse(f.loops().single().probablyDone, "max(date + 7 days, tap + 14 days)")
        f.clock += 13 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock += 2 * day
        assertTrue(f.loops().single().probablyDone)
        f.clock += 7 * day
        assertTrue(f.loops().isEmpty())
    }

    @Test fun aDatedPromiseIsProbablyDoneAWeekAfterItsDateAndGoesAWeekLater() {
        val f = fixture()
        f.message("I will send the invoice tomorrow.", from = "Ravi")
        val due = f.loops().single().dueAt!!
        f.clock = due + 6 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock = due + 7 * day
        assertTrue(f.loops().single().probablyDone)
        f.clock = due + 14 * day
        assertTrue(f.loops().isEmpty())
    }

    @Test fun aPromiseDatedMoreThanAYearAheadStaysUntilItsDate() {
        val f = fixture()
        val item = f.message("I will send the renewal papers by 15 March 2028.", from = "Ravi")
        // the date set here, 15 months ahead, so the test is about reading old promises and not about the date rules
        val due = f.clock + 460 * day
        f.db.execute("UPDATE commitments SET due_at = ? WHERE item_id = ?", listOf(due, item))
        assertEquals(due, f.loops().single().dueAt)
        f.clock += 367 * day
        val l = f.loops().single()
        assertEquals(item, l.itemId, "a year after it was made, still before its date")
        assertFalse(l.probablyDone)
        f.clock = due + 6 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock = due + 7 * day
        assertTrue(f.loops().single().probablyDone)
        f.clock = due + 14 * day
        assertTrue(f.loops().isEmpty())
    }

    @Test fun aPromiseDatedYearsAheadAgesAsIfItHadNoDate() {
        val f = fixture()
        val item = f.message("I will pay you back by 1 January 2099.", from = "Ravi")
        // set here, so the test is about ageing and not about how the date rules read a year
        val due = java.time.ZonedDateTime.of(2099, 1, 1, 9, 0, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        f.db.execute("UPDATE commitments SET due_at = ? WHERE item_id = ?", listOf(due, item))
        val made = f.clock
        assertEquals(due, f.loops().single().dueAt, "the date is still shown")
        f.clock = made + 13 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock = made + 14 * day
        val l = f.loops().single()
        assertTrue(l.probablyDone, "probably done two weeks after it was made")
        // "Still open" restarts the clock from the tap, as for a promise with no date
        assertTrue(f.store.loops.stillOpen(l.id))
        f.clock += 13 * day
        assertFalse(f.loops().single().probablyDone)
        f.clock += 1 * day
        assertTrue(f.loops().single().probablyDone)
        f.clock += 7 * day
        assertTrue(f.loops().isEmpty(), "gone a week later, not in 2099")
        // and without a tap: gone 21 days after it was made
        val g = fixture()
        val other = g.message("I will pay you back by 1 January 2099.", from = "Ravi")
        g.db.execute("UPDATE commitments SET due_at = ? WHERE item_id = ?", listOf(due, other))
        g.clock += 20 * day
        assertTrue(g.loops().single().probablyDone)
        g.clock += 1 * day
        assertTrue(g.loops().isEmpty())
    }

    @Test fun aMemoryDatedAfterNowIsNoLoopUntilThen() {
        val f = fixture()
        val ask = f.message("Can you send me the deck?", from = "Asha")
        val promise = f.message("I will send the invoice soon.", from = "Ravi")
        assertEquals(2, f.loops().size)
        // written while the phone's clock was a year ahead, then the clock was put right: never left open for a year
        val ahead = f.clock + 365 * day
        f.db.execute("UPDATE items SET created_at = ? WHERE id IN (?, ?)", listOf(ahead, ask, promise))
        assertTrue(f.loops().isEmpty(), f.loops().toString())
        f.clock = ahead + h
        assertEquals(setOf(ask, promise), f.loops().map { it.itemId }.toSet())
    }

    @Test fun aSnoozePastTheAgeOutBringsTheLoopBackCountingFromItsEnd() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha")
        f.clock += 10 * day
        val id = f.loops().single().id
        assertTrue(f.store.loops.snooze(id, f.clock + 14 * day))
        f.clock += 13 * day
        assertTrue(f.loops().isEmpty(), "still snoozed")
        assertEquals(id, f.loops(LoopFilter(includeLocal = true, includeSnoozed = true)).single().id, "not closed while snoozed")
        f.clock += 1 * day
        val back = f.loops().single()
        assertEquals(id, back.id)
        assertFalse(back.probablyDone, "it counts again from the end of the snooze")
        // the ended snooze became a "still open" at its end; it goes once it no longer changes anything
        assertEquals(listOf("keep:${f.clock}"), f.db.query("SELECT value FROM meta WHERE key = ?", listOf("loop:$id")) { it.getString(0) })
        f.clock += 21 * day
        assertTrue(f.loops().isEmpty())
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM meta WHERE key LIKE 'loop:%'"))
    }

    // ---- "I asked" -------------------------------------------------------------------------------------------------------------------

    @Test fun whatTheOwnerAskedWaitsForAnAnswerFromThatPerson() {
        val f = fixture()
        f.message("Hello", from = "Asha Sharma") // Asha is someone Engram knows
        f.clock += h
        val ask = f.note("Asked Asha to send the signed lease by Friday.")
        val loop = f.loops().single { it.kind == LoopKind.I_ASKED }
        assertEquals(ask, loop.itemId)
        assertEquals(LoopSide.OWED_TO_ME, loop.side)
        assertEquals(f.store.graph.find("person", "Asha Sharma"), loop.personId)
        assertEquals("Asha Sharma", loop.personName)
        // her next message is the answer (or close enough to ask her on the page)
        f.clock += h
        f.message("Sent!", from = "Asha Sharma")
        assertTrue(f.loops().none { it.kind == LoopKind.I_ASKED })
    }

    @Test fun anAskInLowerCaseOrDevanagariCountsOnlyForSomeoneKnown() {
        val f = fixture()
        f.note("ravi se pucha bill ke baare mein")
        assertTrue(f.loops().none { it.kind == LoopKind.I_ASKED }, "ravi is no one Engram knows yet")
        f.message("Hi", from = "Asha")
        val ask = f.note("asha se pucha kal ka plan")
        assertEquals(ask, f.loops().single { it.kind == LoopKind.I_ASKED }.itemId)
    }

    @Test fun anAskIsNeverMadeFromWhatSomeoneElseSent() {
        val f = fixture()
        f.message("Asked Asha to send the deck by Friday.", from = "Ravi")
        f.store.consents.set("share", true, "test")
        f.note("Asked Asha to send the deck by Friday.", source = CaptureSource.SHARE)
        assertTrue(f.loops().none { it.kind == LoopKind.I_ASKED })
    }

    // ---- missed calls ---------------------------------------------------------------------------------------------------------------

    @Test fun aMissedCallNotReturnedIsALoopUntilItIs() {
        val f = fixture()
        val missed = f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - 2 * h)
        f.call(2, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        val loop = f.loops().single()
        assertEquals(LoopKind.MISSED_CALL, loop.kind)
        assertTrue(loop.localOnly)
        assertEquals(2, loop.count)
        assertTrue(loop.itemId != missed, "the newest missed call")
        assertTrue(loop.describe(f.clock).contains("2 missed calls"))
        // called back: closed
        f.clock += h
        f.call(3, "098765 43210", null, CallRules.TYPE_OUTGOING, f.clock, 40)
        assertTrue(f.loops().isEmpty())
    }

    @Test fun anAnsweredCallOrACallBackUnderTheSameNameClosesIt() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Ravi", CallRules.TYPE_MISSED, f.clock - 3 * h)
        f.call(2, "+91 98765 43210", "Ravi", CallRules.TYPE_INCOMING, f.clock - 2 * h, 0) // rang, not answered
        assertEquals(1, f.loops().size)
        f.call(3, "+91 98765 43210", "Ravi", CallRules.TYPE_INCOMING, f.clock - h, 120)
        assertTrue(f.loops().isEmpty(), "they called again and the owner answered")
        f.call(4, "+91 90000 00001", "Meera", CallRules.TYPE_MISSED, f.clock - 50 * 60_000)
        f.call(5, "+91 90000 00002", "Meera", CallRules.TYPE_OUTGOING, f.clock - 10 * 60_000, 30) // her other number
        assertTrue(f.loops().isEmpty())
    }

    @Test fun aMissedCallIsALoopForAWeekAndCanBeMarkedDone() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, f.clock - h)
        val loop = f.loops().single()
        assertTrue(f.store.loops.done(loop.id))
        assertTrue(f.loops().isEmpty())
        // a new missed call after it opens a new loop
        f.call(2, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, f.clock + h)
        f.clock += 2 * h
        assertEquals(1, f.loops().single().count)
        f.clock += 7 * day
        assertTrue(f.loops().isEmpty(), "part 3's rule: a week")
    }

    @Test fun aMissedCallFindsItsPersonByNameOrByANumberTheirNamedCallsHad() {
        val f = fixture()
        f.message("Hi", from = "Asha Sharma")
        val asha = f.store.graph.find("person", "Asha Sharma")!!
        f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_INCOMING, f.clock - 3 * day, 60)
        f.call(2, "098765 43210", null, CallRules.TYPE_MISSED, f.clock - h) // the dialer gave no name this time
        val loop = f.loops().single()
        assertEquals(asha, loop.personId)
        assertEquals("Asha Sharma", loop.personName)
        assertEquals(listOf(loop.id), f.loops(LoopFilter(personId = asha, includeLocal = true)).map { it.id })
        // a bare first name on a call is not enough to say it is her
        f.call(3, "+91 91111 22222", "Asha", CallRules.TYPE_MISSED, f.clock - 30 * 60_000)
        assertNull(f.loops().single { it.number == "+91 91111 22222" }.personId)
        // and calls never join the graph (D142)
        assertEquals(1, f.store.graph.entities(EntityType.PERSON).size)
    }

    // ---- local only (D142) -----------------------------------------------------------------------------------------------------

    @Test fun aMissedCallLoopIsTheOwnersAndNeverInCardsForAnotherApp() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        f.message("Can you send me the deck?", from = "Asha Sharma")
        val loops = f.loops()
        assertTrue(loops.any { it.kind == LoopKind.MISSED_CALL && it.localOnly }, "the owner sees it")
        assertTrue(f.loops(LoopFilter(includeLocal = false)).none { it.localOnly || it.kind == LoopKind.MISSED_CALL })
        // cards for another app: the reply owed, never the call
        val cert = "ab".repeat(32)
        val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
        val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
        val handler = LinkHandler(object : LinkHost {
            override fun store(): MemoryStore = f.store
            override fun enqueue(capture: NewCapture) = Unit
            override fun now() = f.clock
        }, trust, "0.1.0")
        val client = SampleClient("t") { handler.handle(it, app) }
        val callItem = loops.single { it.kind == LoopKind.MISSED_CALL }.itemId
        val cards = client.cardsAll()
        assertEquals(1, cards.size)
        assertTrue(cards.none { it.toString().contains(callItem) || it.toString().contains("43210") }, cards.toString())
        assertTrue(f.store.cards.list(shareableOnly = true).none { it.sourceRef == callItem })
        assertTrue(f.store.cards.list().none { it.sourceRef == callItem }, "no card is ever made from a call")
    }

    // ---- order and people --------------------------------------------------------------------------------------------------------

    @Test fun orderedByDueAndAgeAndGroupedByPerson() {
        val f = fixture()
        val old = f.message("Can you check the lease?", from = "Asha", at = f.clock - 5 * day)
        val dueSoon = f.message("I will send the invoice tomorrow.", from = "Ravi", at = f.clock - h)
        val fresh = f.message("Can you call me?", from = "Asha", at = f.clock - 2 * h)
        f.store.loops.ranker = DueAndAge
        val order = f.loops().map { it.itemId }
        assertEquals(listOf(old, dueSoon, fresh), order)
        val groups = f.store.loops.list(f.clock).byPerson()
        assertEquals(listOf("Asha", "Ravi"), groups.map { it.name })
        assertEquals(listOf(old, fresh), groups[0].loops.map { it.itemId })
        // a ranking hook replaces the order (part 6)
        f.store.loops.ranker = LoopRanker { loops, _ -> loops.sortedByDescending { it.since } }
        assertEquals(listOf(dueSoon, fresh, old), f.loops().map { it.itemId })
    }

    @Test fun aVerdictIsToldToTheFeedbackHookAndAudited() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha")
        val heard = ArrayList<Pair<String, LoopVerdict>>()
        f.store.loops.onVerdict = { l, v -> heard += l.id to v }
        val id = f.loops().single().id
        f.store.loops.notALoop(id)
        assertEquals(listOf(id to LoopVerdict.NOT_A_LOOP), heard)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM audit WHERE action = 'loop_not_a_loop' AND detail = 'reply'"))
    }

    // ---- forget ----------------------------------------------------------------------------------------------------------------

    @Test fun forgettingCascadesToTheMarks() {
        val f = fixture()
        val a = f.message("Can you send me the deck?", from = "Asha")
        f.message("Can you call me?", from = "Ravi")
        val p = f.message("I will send the invoice tomorrow.", from = "Meera")
        val call = f.call(1, "+91 98765 43210", "Dev", CallRules.TYPE_MISSED, f.clock - h)
        for (l in f.loops()) assertTrue(f.store.loops.snooze(l.id, f.clock + 5 * day), l.id)
        fun marks() = f.db.count("SELECT COUNT(*) FROM meta WHERE key LIKE 'loop:%'")
        assertEquals(4, marks())
        f.store.forgetter.forgetItem(a)
        assertEquals(3, marks())
        f.store.forgetter.forgetItem(call)
        assertEquals(2, marks())
        // forgetting a person takes the marks of their promises
        f.store.forgetter.forgetEntity(f.store.graph.find("person", "Meera")!!)
        assertEquals(1, marks())
        assertTrue(f.db.count("SELECT COUNT(*) FROM meta WHERE key LIKE ?", listOf("%$p%")) == 0L)
        f.store.forgetter.forgetAll()
        assertEquals(0, marks())
    }
}
