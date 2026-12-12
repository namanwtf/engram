package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CardsGraphTest {
    private val day = 86_400_000L

    private fun stub(f: () -> Long) = StubExtractor { text, ctx ->
        buildList {
            if ("Asha" in text && "Asha Sharma" !in text) add(Extraction(ExtractionKind.PERSON, "Asha", text.indexOf("Asha"), text.indexOf("Asha") + 4, 0.9f, "stub"))
            if ("Asha Sharma" in text) add(Extraction(ExtractionKind.PERSON, "Asha Sharma", text.indexOf("Asha Sharma"), text.indexOf("Asha Sharma") + 11, 0.9f, "stub"))
            if ("?" in text && ctx.direction == Direction.INCOMING) add(Extraction(ExtractionKind.QUESTION, text.substringBefore("?").substringAfterLast(". ").trim() + "?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
            if ("I will send" in text) {
                val due = if ("tomorrow" in text) f() + day else if ("yesterday" in text) f() - day else null
                add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, text.length, 0.9f, "stub", attrs = buildMap {
                    put(PromiseAttrs.WHO, if (ctx.direction == Direction.INCOMING) "them" else "me"); put(PromiseAttrs.WHAT, "send the deck"); if (due != null) put(PromiseAttrs.DUE, due.toString())
                }))
            }
            if ("Flight" in text) add(Extraction(ExtractionKind.BOOKING, "Flight 6E-512 DEL→BOM", 0, text.length, 0.9f, "stub", epochMs = f() + 20 * 3_600_000L,
                attrs = mapOf(BookingAttrs.TYPE to "flight", BookingAttrs.REF to "ABC123", BookingAttrs.START to (f() + 20 * 3_600_000L).toString())))
        }
    }

    private lateinit var f: StoreFixture
    private fun fixture(): StoreFixture { f = StoreFixture(extractor = stub { f.clock }); return f }

    @Test fun replyOwedCardWithReasonThenResolvedByReply() {
        val f = fixture()
        val q = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "chat-1", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        assertEquals(CardKind.REPLY_OWED, card.kind)
        assertEquals(q, card.sourceRef)
        assertEquals("Reply to Asha", card.title)
        assertTrue(card.reason.contains("Asha asked") && card.reason.contains("you have not replied"), card.reason)
        assertTrue(card.actions.any { it.id == "draft" } && card.actions.none { it.needsConfirm })
        // the user answers in the same thread: the card is resolved on its own
        f.clock += 3_600_000
        f.note("Sure, sending now", direction = Direction.OUTGOING, thread = "chat-1", kind = ItemKind.MESSAGE)
        assertTrue(f.store.cards.list().isEmpty())
    }

    @Test fun replyOwedAgesIntoHigherPriority() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val p0 = f.store.cards.list().single().priority
        f.clock += 5 * day
        assertTrue(f.store.cards.list().single().priority > p0)
    }

    @Test fun dismissedCardStaysDismissedAndCountsLocally() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val c = f.store.cards.list(markShown = true).single()
        assertEquals(1, f.store.metrics.total(Metrics.CARD_SHOWN))
        f.store.cards.list(markShown = true)
        assertEquals(1, f.store.metrics.total(Metrics.CARD_SHOWN), "a card is counted once")
        f.store.cards.act(c.id, "dismiss")
        assertTrue(f.store.cards.list().isEmpty())
        f.clock += day
        assertTrue(f.store.cards.list().isEmpty())
        assertEquals(1, f.store.metrics.total(Metrics.CARD_DISMISSED))
    }

    @Test fun snoozeComesBackTomorrow() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val c = f.store.cards.list().single()
        f.store.cards.act(c.id, "snooze")
        assertTrue(f.store.cards.list().isEmpty())
        f.clock += day + 1000
        assertEquals(1, f.store.cards.list().size)
    }

    @Test fun followUpForMyPromiseDueTomorrowThenOverdueThenDone() {
        val f = fixture()
        val id = f.note("I will send the deck to Asha tomorrow")
        val c = f.store.cards.list().single()
        assertEquals(CardKind.FOLLOW_UP, c.kind)
        assertEquals("Follow up with Asha", c.title)
        assertTrue(c.reason.startsWith("You said you would send the deck"), c.reason)
        assertEquals(70, c.priority)
        f.clock += 2 * day
        assertEquals(85, f.store.cards.list().single().priority) // overdue
        assertTrue(f.store.cards.list().single().subtitle.startsWith("was due"))
        f.store.cards.act(f.store.cards.list().single().id, "done")
        assertTrue(f.store.cards.list().isEmpty())
        assertEquals("done", f.store.graph.commitments(false, id).single().state)
        assertEquals(1, f.store.metrics.total(Metrics.CARD_ACTED))
    }

    @Test fun undatedPromiseWaitsInTheLaterList() {
        val f = fixture()
        f.note("I will send the deck to Asha")
        assertTrue(f.store.cards.list(minPriority = 40).isEmpty(), "quiet by default: nothing on Home yet")
        f.clock += 3 * day
        assertEquals(1, f.store.cards.list(minPriority = 0).size)
        assertTrue(f.store.cards.list(minPriority = 40).isEmpty(), "an undated promise stays in the later list")
    }

    @Test fun theirPromiseOverdueIsACheckIn() {
        val f = fixture()
        f.note("I will send the deck yesterday", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val c = f.store.cards.list().single()
        assertEquals("Check in with Asha", c.title)
        assertTrue(c.reason.startsWith("Asha said they would"), c.reason)
    }

    @Test fun travelCardAndActionsNeedConfirmation() {
        val f = fixture()
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123 (reminder)", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        val c = f.store.cards.list().single() // two messages about the same booking are one card
        assertEquals(CardKind.TRAVEL, c.kind)
        assertEquals(85, c.priority)
        assertTrue(c.reason.contains("ABC123"))
        val cal = c.actions.single { it.id == "add_to_calendar" }
        assertTrue(cal.needsConfirm)
        val r = f.store.cards.act(c.id, "add_to_calendar")
        assertTrue(r is ActResult.NeedsConfirmation, "an action that leaves Engram waits for a tap")
        assertTrue(f.store.cards.actInternal(c.id, "add_to_calendar", confirmed = true) is ActResult.Done)
        f.clock += 3 * day
        assertTrue(f.store.cards.list().none { it.kind == CardKind.TRAVEL }, "a past trip expires")
    }

    @Test fun draftsAreTemplatesNotSentMessages() {
        val f = fixture()
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha Sharma", kind = ItemKind.MESSAGE)
        val c = f.store.cards.list().single()
        val d = (f.store.cards.act(c.id, "draft") as ActResult.Done).text!!
        assertTrue(d.startsWith("Hi Asha,") && d.contains("send the deck"), d)
    }

    @Test fun graphResolvesFirstNamesAndKeepsCorrections() {
        val f = fixture()
        f.note("Asha Sharma sent the notes")
        val b = f.note("Asha called")
        val people = f.store.graph.entities(EntityType.PERSON)
        assertEquals(1, people.size, "a bare first name joins the one known full name")
        assertEquals("Asha Sharma", people.single().name)
        assertEquals(2, people.single().itemCount)
        // the user rejects the link on item b: re-analysing must not bring it back
        val link = f.store.graph.linksOf(b).single { it.rel == "mentions" }
        f.store.graph.setLinkState(link.id, UserState.REJECTED)
        f.store.analyze(b)
        assertTrue(f.store.graph.peopleOf(b).isEmpty())
        // rename and merge
        val e = people.single()
        f.store.graph.renameEntity(e.id, "Asha S")
        assertEquals("Asha S", f.store.graph.entity(e.id)!!.name)
        assertEquals(UserState.CORRECTED, f.store.graph.entity(e.id)!!.userState)
        // rejecting the entity hides it and stops it being recreated
        f.store.graph.rejectEntity(e.id)
        f.note("Asha S again")
        assertTrue(f.store.graph.entities().none { it.id == e.id })
    }

    @Test fun mergeEntities() {
        val f = fixture()
        val a = f.store.graph.resolve("person", "Asha")!!
        val b = f.store.graph.resolve("person", "Ashaa K")!!
        f.store.graph.mergeEntities(a, b)
        assertNotNull(f.store.graph.entity(a))
        assertEquals(null, f.store.graph.entity(b))
        assertEquals(a, f.store.graph.resolve("person", "ashaa k"), "the old name is now an alias")
    }
}
