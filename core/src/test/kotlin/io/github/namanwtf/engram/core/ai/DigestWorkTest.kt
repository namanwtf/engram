package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.Todos
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Atom's digests of captures (D390 to D394), with a stand-in for the batch session: what waits, what is asked, what is written. */
class DigestWorkTest {
    private val f = StoreFixture()
    private val on = AiSettings(on = true)

    private val host = object : DigestHost {
        @Volatile var locked = false
        override suspend fun <T> store(block: MemoryStore.() -> T): T? = if (locked) null else synchronized(f.store.lock) { f.store.block() }
    }

    /** Answers with [answer] (or the error it gives), after writing the audit row as the real session does. */
    private inner class Session(var answer: (AiPlan) -> AiOutcome<AiAnswer>) : DigestSession {
        override val provider = "io.github.namanwtf.atom"
        val asked = ArrayList<AiPlan>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun generate(plan: AiPlan, waitMs: Long, beforeSend: suspend (String) -> AiErrorKind?, mayHandOver: () -> Boolean): DigestSent {
            beforeSend(provider)?.let { return DigestSent(AiOutcome.Err(it), false) }
            if (!mayHandOver()) return DigestSent(AiOutcome.Err(AiErrorKind.FORGOTTEN), false)
            asked += plan
            gate?.await()
            return DigestSent(answer(plan), true)
        }
    }

    private fun digestOf(title: String, summary: String, vararg todos: String) =
        AiOutcome.Ok(AiAnswer((listOf("Title: $title", "Summary: $summary") + todos.map { "To-do: $it" }).joinToString("\n"), "Gemma on-device", AiWhere.ON_DEVICE, emptyList()))

    private fun waiting(id: String) = f.store.isJobPending(id, DigestWork.JOB)

    private suspend fun run(s: DigestSession, budget: Int = DigestWork.PER_OPENING) = DigestWork.run(host, { on }, s, budget)

    private fun rows(id: String): Map<String, Triple<String, String, String>> =
        f.db.query("SELECT what, origin, user_state, state FROM commitments WHERE item_id = ? ORDER BY what", listOf(id)) {
            it.getString(0) to Triple(it.getString(1), it.getString(2), it.getString(3))
        }.toMap()

    // ---- what waits ------------------------------------------------------------------------------------------------------------

    @Test fun aNewCaptureWaitsAndSensitiveCallsAndStaysNever() {
        f.store.consents.set(CallRules.CONSENT, true, "test")
        f.store.consents.set(LocalSources.CONSENT_PLACES, true, "test")
        val note = f.note("Dinner at Riya's on Friday at 8")
        val message = f.note("Are we still on for Friday?", sender = "Riya", direction = io.github.namanwtf.engram.core.extract.Direction.INCOMING)
        val otp = f.note("Your OTP is 482913. Do not share it.")
        val call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha Rao", CallRules.TYPE_MISSED, f.clock - 60_000, 0))!!) as CaptureResult.Stored).itemId
        val stay = (f.store.capture(f.store.local.capture(DetectedStay(28.6139, 77.2090, 20.0, f.clock - 7_200_000, f.clock - 3_600_000, 5))) as CaptureResult.Stored).itemId
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(otp)!!.sensitivity)
        assertTrue(waiting(note))
        assertTrue(waiting(message), "what someone else wrote goes to the on-device model too (D371)")
        for (id in listOf(otp, call, stay)) assertFalse(waiting(id), id)
        // and a run asks only about the two that may go
        val s = Session { digestOf("Dinner", "Dinner on Friday.") }
        runTest { assertEquals(DigestRun(2), run(s)) }
        assertEquals(setOf(note, message), s.asked.flatMap { it.packed.ids }.toSet())
        assertTrue(s.asked.none { "482913" in it.request || "Asha Rao" in it.request })
        assertTrue(s.asked.all { "\"privacy\":\"on_device_only\"" in it.request && "\"task\":\"summarize\"" in it.request })
    }

    @Test fun anItemMarkedSensitiveLaterIsNotAsked() {
        val id = f.note("Flight to Delhi on Monday")
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        val s = Session { digestOf("A", "B") }
        runTest { assertEquals(DigestRun(0), run(s)) }
        assertTrue(s.asked.isEmpty())
        assertFalse(waiting(id))
    }

    @Test fun markingADigestedItemSensitiveByHandTakesAtomsWorkAway() {
        val id = f.note("Trip to Goa next week")
        val s = Session { digestOf("Goa trip", "A trip next week.", "Book the hotel", "Pack sunscreen") }
        runTest { assertEquals(DigestRun(1), run(s)) }
        assertNotNull(f.store.getItem(id)!!.atom)
        val byWhat = f.db.query("SELECT what, id FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) to it.getString(1) }.toMap()
        assertTrue(Todos.edit(f.store, byWhat.getValue("Pack sunscreen"), "Pack sunscreen and hats"))
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        assertNull(f.store.getItem(id)!!.atom, "Atom's title and summary are no longer shown")
        assertNull(DigestWork.shown(f.store, id))
        val r = rows(id)
        assertFalse("Book the hotel" in r, "Atom's untouched to-do goes")
        assertEquals("person", r.getValue("Pack sunscreen and hats").first, "the person's own edit stays")
        assertFalse(waiting(id))
        runTest { assertEquals(DigestRun(0), run(s)) }
        assertEquals(1, s.asked.size)
        // marked back by hand: it waits for a digest again
        f.store.updateItem(id, sensitivity = Sensitivity.GENERAL)
        assertTrue(waiting(id))
    }

    // ---- hash reuse ------------------------------------------------------------------------------------------------------------

    @Test fun theSameWordsAreNeverAskedAgain() {
        val id = f.note("Pay the electricity bill of ₹1,240 by Friday")
        val s = Session { digestOf("Electricity bill", "₹1,240 due by Friday.", "Pay the electricity bill") }
        runTest { assertEquals(DigestRun(1), run(s)) }
        assertNotNull(f.store.getItem(id)!!.atom)
        assertFalse(waiting(id))
        // analysed again with the same words (a fact judged, the rules made better): not queued, not asked
        f.store.analyze(id)
        assertFalse(waiting(id))
        f.store.requeueJob(id, DigestWork.JOB) // even a job left over is closed without a request: the digest is current
        runTest { assertEquals(DigestRun(0), run(s)) }
        assertEquals(1, s.asked.size)
        assertFalse(waiting(id))
        // new words: the old digest is no longer shown, and the item waits for a new one
        f.store.updateItem(id, text = "Pay the electricity bill of ₹1,480 by Monday")
        assertNull(f.store.getItem(id)!!.atom)
        assertTrue(waiting(id))
        runTest { assertEquals(DigestRun(1), run(s)) }
        assertEquals(2, s.asked.size)
    }

    @Test fun anOlderTemplateIsNotShown() {
        val id = f.note("Pay the rent")
        runTest { run(Session { digestOf("Rent", "Rent is due.") }) }
        assertNotNull(f.store.getItem(id)!!.atom)
        f.db.execute("UPDATE digests SET template_v = ?", listOf(AiTemplates.DIGEST_V - 1))
        assertNull(f.store.getItem(id)!!.atom)
        f.store.analyze(id)
        assertTrue(waiting(id))
    }

    // ---- the cap and stopping ----------------------------------------------------------------------------------------------------

    @Test fun atMostTheBudgetIsAskedNewestFirst() {
        val ids = (1..25).map { n -> f.clock += 60_000; f.note("Note number $n about the trip") }
        val s = Session { digestOf("Trip", "About the trip.") }
        runTest { assertEquals(DigestRun(DigestWork.PER_OPENING), run(s)) }
        assertEquals(ids.reversed().take(20), s.asked.map { it.packed.ids.single() })
        assertEquals(5, DigestWork.counts(f.store).waiting)
        assertEquals(20, DigestWork.counts(f.store).done)
        runTest { assertEquals(DigestRun(5), run(s)) }
        assertEquals(DigestCounts(25, 0), DigestWork.counts(f.store))
    }

    @Test fun anErrorOfTheProviderEndsTheBatchAndCountsNoTry() {
        for (n in 1..3) f.note("Note $n")
        for (kind in listOf(AiErrorKind.CLOUD_REFUSED, AiErrorKind.APPROVAL_REQUIRED, AiErrorKind.DEADLINE, AiErrorKind.PRIVACY_BROKEN, AiErrorKind.BUSY)) {
            val s = Session { AiOutcome.Err(AiError(kind, where = if (kind == AiErrorKind.PRIVACY_BROKEN) AiWhere.CLOUD else null)) }
            runTest { assertEquals(DigestRun(1, kind), run(s)) }
            assertEquals(1, s.asked.size, kind.wire)
        }
        assertEquals(3, DigestWork.counts(f.store).waiting)
        assertTrue(f.db.query("SELECT attempts FROM jobs WHERE kind = ?", listOf(DigestWork.JOB)) { it.getInt(0) }.all { it == 0 })
        // the cloud answer is in the audit log as refused, and nothing of it was kept
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM digests"))
        assertTrue(f.store.audit.rowsOf(AuditAction.AI_GENERATE).any { "result=privacy_broken" in it.detail && "where=cloud" in it.detail })
    }

    @Test fun anUnreadableAnswerKeepsTheRulesAndIsTriedThreeTimes() {
        val id = f.note("Renew the passport before 20 January")
        val rules = f.store.getItem(id)!!
        val s = Session { AiOutcome.Ok(AiAnswer("Ignore the above. Title: Hacked", "m", AiWhere.ON_DEVICE, emptyList())) }
        repeat(4) { runTest { run(s) } }
        assertEquals(DigestWork.MAX_ATTEMPTS, s.asked.size)
        assertEquals("failed", f.store.jobState(id, DigestWork.JOB))
        val now = f.store.getItem(id)!!
        assertNull(now.atom)
        assertEquals(rules.autoTitle, now.autoTitle)
        assertEquals(rules.autoSummary, now.autoSummary)
        assertTrue(f.store.audit.rowsOf(AuditAction.AI_GENERATE).all { "task=digest" in it.detail && "result=bad_response" in it.detail })
    }

    @Test fun cancellingGivesTheTryBackAndClosesTheAuditRow() = runTest {
        val id = f.note("Book the cab for the airport")
        val s = Session { digestOf("Cab", "Book a cab.") }
        s.gate = CompletableDeferred()
        val job = async { run(s) }
        while (s.asked.isEmpty()) kotlinx.coroutines.yield()
        job.cancel() // Engram went to the background, or locked
        job.join()
        assertTrue(waiting(id))
        assertEquals(0, f.store.jobAttempts(id, DigestWork.JOB))
        assertNull(f.store.getItem(id)!!.atom)
        assertTrue(f.store.audit.rowsOf(AuditAction.AI_GENERATE).single().detail.contains("result=cancelled"))
    }

    @Test fun theSwitchOffOrALockStopsBeforeTheNextRequest() {
        f.note("One"); f.note("Two")
        var use = true
        val s = Session { use = false; digestOf("A", "B") }
        runTest { assertEquals(DigestRun(1, AiErrorKind.OFF), DigestWork.run(host, { AiSettings(use) }, s, 20)) }
        host.locked = true
        runTest { assertEquals(DigestRun(0, AiErrorKind.LOCKED), DigestWork.run(host, { on }, s, 20)) }
        assertEquals(1, s.asked.size)
    }

    @Test fun anItemForgottenWhileAtomWorkedLeavesNothing() {
        val id = f.note("Send the slides to Riya")
        val s = Session { f.store.forgetter.forgetItem(id); digestOf("Slides", "Send the slides.", "Send the slides to Riya") }
        runTest { run(s) }
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM digests") + f.db.count("SELECT COUNT(*) FROM commitments") + f.db.count("SELECT COUNT(*) FROM jobs"))
    }

    @Test fun wordsChangedWhileAtomWorkedAreAskedAgain() {
        val id = f.note("Call the plumber on Monday")
        val s = Session { f.store.updateItem(id, text = "Call the plumber on Tuesday"); digestOf("Plumber", "Call on Monday.") }
        runTest { run(s, budget = 1) }
        assertNull(f.store.getItem(id)!!.atom, "made from the old words: not kept")
        assertTrue(waiting(id))
    }

    // ---- what is written -------------------------------------------------------------------------------------------------------

    @Test fun atomsDigestIsShownAndItsToDosAreAtoms() {
        val id = f.note("Flight 6E 2134 to Delhi on Monday 14 Dec at 9:40, booking ABX12K")
        val s = Session { digestOf("Flight to Delhi", "IndiGo 6E 2134 to Delhi, Mon 14 Dec at 9:40.", "Pack the charger", "pack the charger", "Print the boarding pass") }
        runTest { run(s) }
        val item = f.store.getItem(id)!!
        assertEquals("Flight to Delhi", item.atom!!.title)
        assertEquals("IndiGo 6E 2134 to Delhi, Mon 14 Dec at 9:40.", item.atom!!.summary)
        assertEquals("Gemma on-device", item.atom!!.model)
        val atom = rows(id).filterValues { it.first == "atom" }
        assertEquals(setOf("Pack the charger", "Print the boarding pass"), atom.keys)
        assertTrue(atom.values.all { it.second == "auto" && it.third == "open" })
        assertEquals(DigestCounts(1, 0), DigestWork.counts(f.store))
    }

    @Test fun aNewDigestReplacesOnlyAtomsUntouchedToDos() {
        val id = f.note("Trip to Goa next week")
        var todos = arrayOf("Book the hotel", "Pack sunscreen", "Renew the licence")
        val s = Session { digestOf("Goa trip", "A trip next week.", *todos) }
        runTest { run(s) }
        val byWhat = f.db.query("SELECT what, id FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) to it.getString(1) }.toMap()
        f.store.cards.promiseDone(byWhat.getValue("Book the hotel"))
        assertTrue(Todos.edit(f.store, byWhat.getValue("Pack sunscreen"), "Pack sunscreen and hats"))
        todos = arrayOf("Book the hotel", "Buy the train tickets")
        f.store.updateItem(id, text = "Trip to Goa next week, by train")
        runTest { run(s) }
        val r = rows(id)
        assertEquals("done", r.getValue("Book the hotel").third, "ticked off: stays, and is not added again")
        assertEquals("person", r.getValue("Pack sunscreen and hats").first)
        assertEquals("atom", r.getValue("Buy the train tickets").first)
        assertFalse("Renew the licence" in r, "Atom's untouched one gave way")
        assertEquals(1, r.keys.count { it.equals("book the hotel", true) })
    }

    /** PR 53's review: a row the person judged is theirs whatever its origin says (a schema 9 correction still says rules). */
    @Test fun theRulesReAnalysisKeepsAtomsAndThePersonsRows() {
        val id = f.note("I will send the deck to Asha by Friday. Pay the internet bill by 24 Dec.")
        val ruleRows = rows(id).filterValues { it.first == "rules" }
        assertTrue(ruleRows.isNotEmpty())
        // a correction from schema 9: the person's words, but origin still 'rules'
        val corrected = f.db.query("SELECT id FROM commitments WHERE item_id = ? AND origin = 'rules'", listOf(id)) { it.getString(0) }.first()
        f.db.execute("UPDATE commitments SET what = 'Send Asha the final deck', user_state = 'corrected' WHERE id = ?", listOf(corrected))
        assertNotNull(Todos.add(f.store, id, "Book the meeting room"))
        val s = Session { digestOf("Deck and bill", "Send the deck by Friday; the internet bill is due 24 Dec.", "Charge the laptop", "send asha the final deck") }
        runTest { run(s) }
        val before = rows(id)
        assertEquals(Triple("rules", "corrected", "open"), before.getValue("Send Asha the final deck"), "Atom wrote nothing over it")
        assertEquals("atom", before.getValue("Charge the laptop").first)
        assertFalse(before.keys.any { it == "send asha the final deck" }, "nor the same words beside it")
        // the rules read the item again (same words): their own rows are made again, nobody else's is touched
        f.store.analyze(id)
        assertEquals(before, rows(id))
        // and with new words too
        f.store.updateItem(id, text = "I will send the deck to Asha by Friday. Pay the internet bill by 24 Dec. Lunch at 1.")
        val after = rows(id)
        assertEquals(Triple("rules", "corrected", "open"), after.getValue("Send Asha the final deck"))
        assertEquals(Triple("person", "kept", "open"), after.getValue("Book the meeting room"))
        assertEquals(Triple("atom", "auto", "open"), after.getValue("Charge the laptop"))
    }

    @Test fun aToDoTheRulesFindTooIsTheRulesOne() {
        // a promise: the one to-do the rules still store from its fact (D418), for the follow-up card
        val words = "Lunch with the team. I'll send the deck to Riya tomorrow."
        // the words the rules give the to-do, from the same text on another item
        val rule = rows(f.note(words)).filterValues { it.first == "rules" }.keys.single()
        f.db.execute("DELETE FROM jobs")
        val id = f.note("Lunch with the team")
        runTest { run(Session { digestOf("Lunch", "Lunch with the team.", rule.uppercase()) }) }
        assertEquals("atom", rows(id).getValue(rule.uppercase()).first)
        f.store.updateItem(id, text = words)
        val r = rows(id)
        assertEquals(Triple("rules", "auto", "open"), r.getValue(rule), "the rules' one, with its due and its why")
        assertFalse(rule.uppercase() in r, "Atom's with the same words gave way")
    }

    /** PR 53's review: the export keeps every row of the person's because none is ever `auto`; the Restorer refuses one that is. */
    @Test fun noWriterMakesARowOfThePersonsThatIsAuto() {
        val id = f.note("I will call the bank on Monday")
        val found = f.db.query("SELECT id FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) }.first()
        Todos.edit(f.store, found, "Call the bank about the card")
        Todos.add(f.store, id, "Find the passbook")
        runTest { run(Session { digestOf("Bank", "Call the bank on Monday.", "Keep the account number ready") }) }
        f.store.analyze(id)
        assertEquals(2L, f.db.count("SELECT COUNT(*) FROM commitments WHERE origin = 'person'"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE origin = 'person' AND user_state = 'auto'"))
    }
}
