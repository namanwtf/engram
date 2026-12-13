package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.matters.ReasonKind
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.Graph
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The loop rules after review: asks, group chats, splits and merges, local-only defaults, and "What matters" (D180 to D186). */
class LoopRulesTest {
    private val h = 3_600_000L
    private val day = 24 * h

    private fun fixture() = StoreFixture().also { it.store.consents.set(CallRules.CONSENT, true, "test") }
    private fun StoreFixture.message(text: String, from: String, thread: String = "chat-$from", at: Long = clock) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = thread, createdAt = at, app = "com.whatsapp")
    private fun StoreFixture.call(id: Long, number: String, name: String?, type: Int, at: Long, dur: Long = 0): String =
        (store.capture(CallRules.capture(CallLogRow(id, number, name, type, at, dur))!!) as CaptureResult.Stored).itemId
    private fun StoreFixture.loops(filter: LoopFilter = LoopFilter(includeLocal = true)) = store.loops.list(clock, filter).loops
    private fun StoreFixture.asks() = loops().filter { it.kind == LoopKind.I_ASKED }

    // ---- asks ----------------------------------------------------------------------------------------------------------------------

    @Test fun interjectionsAndAssistantsAreNotPeopleAsked() {
        val f = fixture()
        for (t in listOf(
            "Sorry, can you call me back later?", "Thanks, can you remind me?", "Wait, did I pay rent?", "Ok, can we skip gym?",
            "Hey, can you check the lease?", "Please, can you send it?", "Listen, are we going?", "Arre, kal aa rahe ho?", "Acha, can we go?",
            "Haan, can you do it?", "Yaar, can you come?", "Asked Google about the flight.", "Asked Alexa to play music",
            "Note to self, can we skip gym?",
        )) {
            val id = f.note(t)
            assertTrue(f.store.graph.extractionsOf(id).none { it.attrs["to"] != null }, "no name asked in \"$t\": ${f.store.graph.extractionsOf(id)}")
        }
        assertTrue(f.asks().isEmpty(), f.asks().toString())
    }

    @Test fun nameCommaQuestionCountsOnlyForSomeoneKnown() {
        val f = fixture()
        f.note("Tanvi, can you send the deck by Friday?")
        assertTrue(f.asks().isEmpty(), "Tanvi is no one Engram knows yet")
        f.message("Hi", from = "Riya Sharma")
        val ask = f.note("Riya, can you send the plan by Friday?")
        assertEquals(ask, f.asks().single().itemId)
        assertEquals("Riya Sharma", f.asks().single().personName)
    }

    @Test fun twoAsksInOneNoteAreTwoLoops() {
        val f = fixture()
        f.message("Hi", from = "Riya Sharma"); f.message("Hi", from = "Arjun Mehta")
        val note = f.note("Asked Riya to send the plan. Asked Arjun about the deck.")
        val asks = f.asks()
        assertEquals(setOf("Riya Sharma", "Arjun Mehta"), asks.map { it.personName }.toSet())
        assertEquals(2, asks.map { it.id }.toSet().size)
        assertTrue(asks.all { it.itemId == note })
        // "Not a loop" on one leaves the other
        assertTrue(f.store.loops.notALoop(asks.single { it.personName == "Riya Sharma" }.id))
        assertEquals(listOf("Arjun Mehta"), f.asks().map { it.personName })
    }

    /** The rules as they were before asks (nothing found), then as they are. */
    private class Before : Extractor {
        var asks = false
        override val id = RuleExtractor.ID
        override val version get() = if (asks) RuleExtractor.VERSION else 1
        override fun extract(text: String, ctx: ExtractionContext) = RuleExtractor.extract(text, ctx).filter { asks || it.attrs[QuestionAttrs.TO] == null }
    }

    @Test fun ownerNotesWrittenBeforeTheAskRulesAreReadAgainOnceAndCorrectionsStay() {
        val rules = Before()
        val f = StoreFixture(extractor = rules)
        f.message("Hi", from = "Riya Sharma")
        val riya = f.store.graph.find("person", "Riya Sharma")!!
        val note = f.note("Asked Riya to send the plan.")
        val old = f.note("Asked Riya to send the old plan.", createdAt = f.clock - 30 * day)
        f.store.graph.renameEntity(riya, "Riya S") // a correction that must survive
        assertTrue(f.asks().isEmpty())
        rules.asks = true
        assertEquals(1, f.store.loops.reanalyzeOwnerNotes(), "only the owner's notes of the last three weeks")
        assertEquals(0, f.store.loops.reanalyzeOwnerNotes(), "once per version of the rules")
        assertEquals(listOf(note), f.asks().map { it.itemId })
        assertEquals("Riya S", f.store.graph.entity(riya)!!.name)
        assertTrue(f.store.graph.extractionsOf(old).none { it.attrs[QuestionAttrs.TO] != null }, "a note older than three weeks is not read again")
        // what the person rejected is not brought back by a later new analysis
        assertTrue(f.store.loops.notALoop(f.asks().single().id))
        f.store.analyze(note)
        assertTrue(f.asks().isEmpty())
    }

    @Test fun aDismissedCardStaysDismissedWhenTheNotesAreReadAgain() {
        val rules = Before()
        val f = StoreFixture(extractor = rules)
        val note = f.note("I will send the deck to Riya tomorrow.")
        val promise = f.store.graph.commitments(false, note).single()
        val facts = f.store.graph.extractionsOf(note).map { it.id }
        val card = f.store.cards.list().single { it.sourceRef == note }
        assertEquals("follow_up:${promise.id}", card.id)
        f.store.cards.act(card.id, "dismiss")
        rules.asks = true
        assertEquals(1, f.store.loops.reanalyzeOwnerNotes())
        assertEquals(promise.id, f.store.graph.commitments(false, note).single().id, "the promise found again keeps its id")
        assertEquals(facts, f.store.graph.extractionsOf(note).map { it.id }, "and so does each fact found again")
        assertTrue(f.store.cards.list().none { it.sourceRef == note }, "the dismissed card does not come back")
        assertEquals("dismissed", f.db.queryOne("SELECT state FROM cards WHERE id = ?", listOf(card.id)) { it.getString(0) })
    }

    @Test fun readingTheNotesAgainStopsWhenTheVaultLocksAndStartsAgainNextTime() {
        val rules = Before()
        val f = StoreFixture(extractor = rules)
        f.note("Asked Riya to send the plan.")
        f.note("Asked Arjun to share the deck.")
        rules.asks = true
        var asked = 0
        assertEquals(1, f.store.loops.reanalyzeOwnerNotes(cancelled = { ++asked > 1 }), "one note, then locked")
        assertEquals(2, f.store.loops.reanalyzeOwnerNotes(), "the version was not marked done, so it runs again")
        assertEquals(0, f.store.loops.reanalyzeOwnerNotes())
    }

    // ---- group chats ------------------------------------------------------------------------------------------------------------

    @Test fun aQuestionPutToSomeoneElseInAGroupIsNoReplyOwed() {
        val f = fixture()
        f.message("Riya, are you coming tonight?", from = "Mom", thread = "com.whatsapp|Family")
        assertTrue(f.loops().isEmpty(), f.loops().toString())
        // a known person named first, even in a one-to-one chat with someone else
        f.message("Hi", from = "Arjun Mehta")
        f.message("Arjun Mehta, can you bring the charger?", from = "Asha", thread = "com.whatsapp|Asha")
        assertTrue(f.loops().isEmpty(), f.loops().toString())
        // put to the owner, by an interjection or by the sender's own chat: still owed
        val owed = f.message("Hey, are you coming tonight?", from = "Mom", thread = "com.whatsapp|Family")
        val owed2 = f.message("Can you call me?", from = "Asha", thread = "com.whatsapp|Asha")
        assertEquals(setOf(owed, owed2), f.loops().map { it.itemId }.toSet())
    }

    // ---- splits and merges --------------------------------------------------------------------------------------------------------

    @Test fun splittingAMentionNeverMovesTheReplyOwedAwayFromTheSender() {
        val f = fixture()
        f.message("Hi", from = "Ravi Kumar")
        val m = f.message("Can you ask Ravi to call me back today?", from = "Asha")
        val asha = f.store.graph.find("person", "Asha")!!
        val ravi = f.store.graph.find("person", "Ravi Kumar")!!
        assertEquals(asha, f.loops().single { it.itemId == m }.personId)
        // the person says this "Ravi" is someone else: the mention moves, the sender stays
        val other = f.store.people.split(ravi, m, "Ravi Shah")!!
        assertEquals(Graph.HOW_SPLIT, f.db.query("SELECT how FROM links WHERE src_id = ? AND dst_id = ?", listOf(m, other)) { it.getString(0) }.single())
        assertEquals(asha, f.loops().single { it.itemId == m }.personId)
        // moving the sender moves the reply owed
        val rao = f.store.people.split(asha, m, "Asha Rao")!!
        assertEquals(Graph.HOW_SPLIT_SENDER, f.db.query("SELECT how FROM links WHERE src_id = ? AND dst_id = ?", listOf(m, rao)) { it.getString(0) }.single())
        assertEquals(rao, f.loops().single { it.itemId == m }.personId)
        f.store.analyze(m)
        assertEquals(rao, f.loops().single { it.itemId == m }.personId, "and it survives a new analysis")
    }

    @Test fun aMergeAfterASplitKeepsTheMemory() {
        val f = fixture()
        val m = f.message("Lunch tomorrow?", from = "Asha")
        val asha = f.store.graph.find("person", "Asha")!!
        val rao = f.store.people.split(asha, m, "Asha Rao")!!
        assertTrue(f.store.people.timeline(asha).items.isEmpty())
        // they were the same person after all
        assertTrue(f.store.people.merge(asha, rao))
        assertEquals(listOf(m), f.store.people.timeline(asha).items.map { it.id })
        assertEquals(asha, f.loops().single().personId)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE src_id = ? AND user_state = 'rejected'", listOf(m)))
        f.store.analyze(m)
        assertEquals(listOf(m), f.store.people.timeline(asha).items.map { it.id }, "and after a new analysis")
    }

    // ---- local only ------------------------------------------------------------------------------------------------------------

    @Test fun missedCallsComeOnlyWhenAskedFor() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        f.message("Can you send me the deck?", from = "Asha Sharma")
        val brief = f.store.loops.list(f.clock) // the default: what part 5's notifications get
        assertTrue(brief.loops.none { it.localOnly || it.kind == LoopKind.MISSED_CALL })
        assertEquals(1, brief.count)
        assertEquals(2, f.loops().size)
    }

    @Test fun aMissedCallGoesAWeekAfterIt() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        assertEquals(f.clock - h + CallRules.CALL_BACK_WINDOW_MS, f.loops().single().closesAt)
        f.clock += 7 * day
        assertTrue(f.loops().isEmpty())
    }

    @Test fun forgettingAPersonWithTheirMemoriesTakesTheirNameOffCalls() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha Sharma")
        val call = f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        f.store.forgetter.forgetEntity(f.store.graph.find("person", "Asha Sharma")!!, withItems = true)
        assertEquals(listOf<String?>(null), f.db.query("SELECT name FROM calls WHERE item_id = ?", listOf(call)) { it.getStringOrNull(0) })
        assertEquals(listOf("+91 98765 43210"), f.db.query("SELECT number FROM calls WHERE item_id = ?", listOf(call)) { it.getString(0) }, "the number stays")
    }

    // ---- what matters -----------------------------------------------------------------------------------------------------------

    @Test fun whatMattersOrdersTheLoopsAndSaysWhy() {
        val f = fixture()
        val old = f.message("Can you check the lease?", from = "Asha", at = f.clock - 3 * day)
        val riya = f.message("Can you call me?", from = "Riya", at = f.clock - 3 * day + h)
        assertEquals(old, f.loops().first().itemId, "the longer wait first while nobody is important")
        f.store.matters.addPerson("Riya", f.store.graph.find("person", "Riya"))
        val first = f.loops().first()
        assertEquals(riya, first.itemId)
        assertEquals(ReasonKind.FROM_PERSON, first.why.first().kind)
        assertEquals("Riya", first.why.first().subject)
    }

    @Test fun aMissedCallIsNeverGivenToTheRankingOrItsLearning() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h)
        f.store.matters.addPerson("Asha Sharma")
        val call = f.loops().single()
        assertTrue(call.why.isEmpty(), "no reasons: the caller's name never reached the ranking")
        assertTrue(f.store.loops.notALoop(call.id))
        assertTrue(f.store.matters.events().isEmpty(), "and nothing was learned from it")
        assertNull(MattersRanker.candidateOf(f.store, call))
    }

    @Test fun notALoopTeachesWhatMattersLikeNotImportant() {
        val f = fixture()
        val m = f.message("Can you send me the deck?", from = "Asha")
        assertTrue(f.store.loops.notALoop(f.loops().single().id))
        val e = f.store.matters.events().single()
        assertEquals(Signal.LESS, e.signal)
        assertEquals(m, e.itemId)
        assertFalse(e.features.isEmpty())
    }
}
