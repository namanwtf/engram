package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.Timing
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.Graph
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The person pages (D184): header, timeline with calls, and the person's corrections with their provenance. */
class PeopleTest {
    private val h = 3_600_000L
    private val day = 24 * h

    private fun fixture() = StoreFixture().also { it.store.consents.set(CallRules.CONSENT, true, "test") }

    private fun StoreFixture.message(text: String, from: String, at: Long = clock) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = "chat-$from", createdAt = at)

    private fun StoreFixture.call(id: Long, number: String, name: String?, type: Int, at: Long, dur: Long = 60): String =
        (store.capture(CallRules.capture(CallLogRow(id, number, name, type, at, dur))!!) as CaptureResult.Stored).itemId

    private fun StoreFixture.person(name: String) = store.graph.find("person", name, firstName = false)!!

    @Test fun theHeaderCountsMemoriesAndCallsAndKnowsTheLastContact() {
        val f = fixture()
        f.message("Lunch on Friday?", from = "Asha Sharma", at = f.clock - 40 * day)
        f.message("Running late", from = "Asha Sharma", at = f.clock - 3 * day)
        val call = f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_OUTGOING, f.clock - h)
        f.call(2, "098765 43210", null, CallRules.TYPE_MISSED, f.clock - 10 * day, 0) // her number, no name
        f.call(3, "+91 90000 00000", "Ravi", CallRules.TYPE_INCOMING, f.clock - 2 * h)
        val s = f.store.people.summary(f.person("Asha Sharma"))!!
        assertEquals(2, s.mentions)
        assertEquals(2, s.calls)
        assertEquals(3, s.recent, "one message and two calls in the last 30 days")
        assertEquals(f.clock - h, s.lastContact)
        assertEquals(call, s.lastContactItemId)
        assertNull(f.store.people.summary("nobody"))
    }

    @Test fun theTimelineIsNewestFirstWithCallsAndPagedWithoutGapsOrRepeats() {
        val f = fixture()
        val ids = ArrayList<String>()
        for (i in 0 until 25) {
            ids += f.message("Note $i about the flat", from = "Asha Sharma", at = f.clock - (100 - i * 3) * h)
            if (i % 3 == 0) ids += f.call(i.toLong(), "+91 98765 43210", "Asha Sharma", CallRules.TYPE_INCOMING, f.clock - (100 - i * 3) * h + 60_000)
        }
        f.message("Unrelated", from = "Ravi")
        val asha = f.person("Asha Sharma")
        val seen = ArrayList<String>()
        var cursor: TimelineCursor? = null
        var pages = 0
        do {
            val page = f.store.people.timeline(asha, cursor, limit = 7)
            seen += page.items.map { it.id }
            cursor = page.next
            pages++
        } while (cursor != null)
        assertEquals(ids.reversed(), seen, "every memory and call once, newest first")
        assertEquals(5, pages)
        assertTrue(f.store.itemsByIds(seen).any { it.kind == ItemKind.CALL })
    }

    @Test fun renameKeepsTheOldNameAsAnAlias() {
        val f = fixture()
        val m = f.message("See you", from = "Asha")
        val asha = f.person("Asha")
        assertTrue(f.store.people.rename(asha, "Asha Sharma"))
        assertEquals("Asha Sharma", f.store.graph.entity(asha)!!.name)
        assertTrue("asha" in f.store.graph.aliases(asha))
        assertEquals(UserState.CORRECTED, f.store.graph.entity(asha)!!.userState)
        // a memory that writes the old name still finds her
        f.clock += h
        val later = f.message("Hi again", from = "Asha")
        assertEquals(listOf(later, m), f.store.people.timeline(asha).items.map { it.id })
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM audit WHERE action = 'person_renamed'"))
    }

    @Test fun mergeMovesEveryLinkWithItsProvenanceAndThePromises() {
        val f = fixture()
        val a = f.message("I will send the invoice tomorrow.", from = "Asha")
        val b = f.message("Running late", from = "Asha R")
        val keep = f.person("Asha")
        val drop = f.person("Asha R")
        val before = f.db.query("SELECT item_id, how, extraction_id FROM links WHERE dst_id = ?", listOf(drop)) { Triple(it.getString(0), it.getString(1), it.getStringOrNull(2)) }
        assertTrue(f.store.people.merge(keep, drop))
        assertNull(f.store.graph.entity(drop))
        val after = f.db.query("SELECT item_id, how, extraction_id FROM links WHERE dst_id = ? AND item_id = ?", listOf(keep, b)) { Triple(it.getString(0), it.getString(1), it.getStringOrNull(2)) }
        assertEquals(before, after, "the moved link still says where it came from")
        assertTrue("asha r" in f.store.graph.aliases(keep))
        assertEquals(setOf(a, b), f.store.people.timeline(keep).items.map { it.id }.toSet())
        assertEquals(keep, f.store.loops.list(f.clock).loops.single { it.kind == LoopKind.THEIR_PROMISE }.personId)
    }

    @Test fun splitMovesOneMemoryToAnotherPersonAndStaysSplitWhenReadAgain() {
        val f = fixture()
        val ours = f.message("Lunch on Friday? I will send the menu tomorrow.", from = "Asha Sharma")
        // a note that names a bare "Asha": the rules give it to the only Asha they know
        val other = f.note("Meeting Asha from the bank at 4 about the loan.")
        val asha = f.person("Asha Sharma")
        assertEquals(setOf(ours, other), f.store.people.timeline(asha).items.map { it.id }.toSet())
        val moved = f.store.people.split(asha, other, "Asha Bank")
        assertNotNull(moved)
        assertEquals(listOf(ours), f.store.people.timeline(asha).items.map { it.id })
        assertEquals(listOf(other), f.store.people.timeline(moved).items.map { it.id })
        // provenance: the old link is kept, rejected; the new one says the person moved it and keeps the extraction it came from
        val oldLink = f.db.query("SELECT user_state, extraction_id FROM links WHERE src_id = ? AND dst_id = ?", listOf(other, asha)) { it.getString(0) to it.getStringOrNull(1) }.single()
        assertEquals("rejected", oldLink.first)
        val newLink = f.db.query("SELECT user_state, how, extraction_id FROM links WHERE src_id = ? AND dst_id = ?", listOf(other, moved)) { Triple(it.getString(0), it.getString(1), it.getStringOrNull(2)) }.single()
        assertEquals("corrected", newLink.first)
        assertEquals(Graph.HOW_SPLIT, newLink.second)
        assertEquals(oldLink.second, newLink.third)
        // read again: the rules find "Asha" again, and the split holds
        f.store.analyze(other)
        f.store.analyze(ours)
        assertEquals(listOf(ours), f.store.people.timeline(asha).items.map { it.id })
        assertEquals(listOf(other), f.store.people.timeline(moved).items.map { it.id })
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM audit WHERE action = 'person_split'"))
        assertNull(f.store.people.split(asha, other, "Anyone"), "nothing left to move")
    }

    @Test fun splittingAPromiseMovesItAndItIsNotMadeTwice() {
        val f = fixture()
        val m = f.message("I will send the invoice tomorrow.", from = "Asha")
        val asha = f.person("Asha")
        val ravi = f.store.people.split(asha, m, "Ravi")!!
        f.store.analyze(m)
        val promises = f.store.loops.list(f.clock).loops.filter { it.kind == LoopKind.THEIR_PROMISE }
        assertEquals(1, promises.size, promises.toString())
        assertEquals(ravi, promises.single().personId)
    }

    @Test fun notAPersonHidesThemForGood() {
        val f = fixture()
        f.message("Your OTP is 1234", from = "HDFC Bank")
        val bank = f.person("HDFC Bank")
        assertTrue(f.store.people.notAPerson(bank))
        assertTrue(f.store.graph.entities(EntityType.PERSON).none { it.id == bank })
        f.message("Another one", from = "HDFC Bank")
        assertTrue(f.store.graph.entities(EntityType.PERSON).isEmpty())
    }

    @Test fun forgettingAPersonLeavesNoPageAndKeepsCallsWithoutTheName() {
        val f = fixture()
        f.message("Can you send me the deck?", from = "Asha Sharma")
        val call = f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - h, 0)
        val asha = f.person("Asha Sharma")
        f.store.forgetter.forgetEntity(asha)
        assertNull(f.store.people.summary(asha))
        assertTrue(f.store.people.timeline(asha).items.isEmpty())
        assertNull(f.store.getItem(call)!!.call!!.name, "the name goes from her calls too (D144)")
        assertTrue(f.store.loops.list(f.clock).loops.none { it.personId == asha || it.personName == "Asha Sharma" })
    }

    /** A person who comes up in thousands of memories over two years, among tens of thousands of others: a page stays fast. */
    @Test fun aPageOfALongHistoryIsFast() {
        val f = fixture()
        val start = f.clock - 730 * day
        f.db.transaction {
            for (i in 0 until 20_000) {
                val id = "I%025d".format(i)
                val at = start + i * (730 * day / 20_000)
                f.db.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, direction, sender, event_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    listOf(id, "message", "manual", at, at, "", "m$i", "personal", "incoming", if (i % 5 == 0) "Asha" else "Other ${i % 50}", "E$i"),
                )
            }
        }
        f.message("Hello", from = "Asha")
        val asha = f.person("Asha")
        f.db.transaction {
            for (i in 0 until 20_000 step 5) {
                f.db.execute(
                    "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, how, created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    listOf("L%025d".format(i), "item", "I%025d".format(i), "mentions", "entity", asha, 0.95, "I%025d".format(i), "sender", start),
                )
            }
            for (i in 0 until 10_000) {
                val id = "C%025d".format(i)
                val at = start + i * (730 * day / 10_000)
                f.db.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, direction, event_id) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    listOf(id, "call", "call_log", at, at, "", "x", "personal", "incoming", "EC$i"),
                )
                f.db.execute(
                    "INSERT INTO calls(item_id, number, name, type, started_at, duration_s) VALUES(?,?,?,?,?,?)",
                    listOf(id, "+91 9876${"%06d".format(i % 300)}", if (i % 10 == 0) "Asha" else "Caller ${i % 300}", "incoming", at, 30),
                )
            }
        }
        repeat(3) { f.store.people.timeline(asha) } // warm up
        // the thread's CPU time, the median page and the best of three headers (D187): a busy build machine does not fail it
        var cursor: TimelineCursor? = null
        val pages = (1..10).map { Timing.ms { cursor = f.store.people.timeline(asha, cursor).next }.second }
        val perPage = Timing.median(pages)
        assertNotNull(cursor)
        assertTrue(perPage < 250, "a page took $perPage ms ${Timing.kind}: $pages")
        val header = Timing.best { f.store.people.summary(asha) }.second
        println("person page (${Timing.kind}): $perPage ms a page, $header ms the header")
        assertTrue(header < 500, "the header took $header ms ${Timing.kind}")
    }
}
