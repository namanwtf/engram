package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.link.Caller
import io.github.namanwtf.engram.core.link.CallerPackage
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.LinkHandler
import io.github.namanwtf.engram.core.link.LinkHost
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.link.SampleClient
import io.github.namanwtf.engram.core.link.TrustPolicy
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The loops TASKS on Home lists itself (D340): a missed call not returned and a question the owner asked. They are the owner's alone:
 * no card is made of them and nothing of them reaches Cosmos Link (D142).
 */
class TaskLoopsTest {
    private val h = 3_600_000L

    private fun fixture() = StoreFixture().also { it.store.consents.set(CallRules.CONSENT, true, "test") }

    private fun StoreFixture.message(text: String, from: String) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = "chat-$from", app = "com.whatsapp")

    private fun StoreFixture.call(id: Long, number: String, name: String?, type: Int, at: Long): String =
        (store.capture(CallRules.capture(CallLogRow(id, number, name, type, at, 0))!!) as CaptureResult.Stored).itemId

    /** A missed call from Asha, a question the owner asked her, and a question she put to the owner (a reply owed, which has a card). */
    private class Three(val f: StoreFixture, val call: String, val ask: String, val reply: String)

    private fun three(): Three {
        val f = fixture()
        val reply = f.message("Hi! Can you send me the deck by Friday?", from = "Asha Sharma")
        f.clock += h
        val ask = f.note("Asked Asha to send the signed lease by Friday.")
        val call = f.call(1, "+91 98765 43210", "Asha Sharma", CallRules.TYPE_MISSED, f.clock - 10 * 60_000)
        return Three(f, call, ask, reply)
    }

    @Test fun tasksGetTheMissedCallAndTheAskButNotWhatACardStandsFor() {
        val t = three()
        val cardItems = t.f.store.cards.list().map { it.sourceRef }.toSet()
        assertTrue(t.reply in cardItems, "the reply owed has its card")
        val loops = t.f.store.loops.forTasks(t.f.clock, cardItems)
        assertEquals(setOf(LoopKind.MISSED_CALL, LoopKind.I_ASKED), loops.map { it.kind }.toSet())
        assertEquals(setOf(t.call, t.ask), loops.map { it.itemId }.toSet())
        // a loop whose memory already has a card is left to the card
        assertTrue(t.f.store.loops.forTasks(t.f.clock, cardItems + t.ask).none { it.itemId == t.ask })
    }

    @Test fun neitherIsACardNorAnythingCosmosLinkCanRead() {
        val t = three()
        val f = t.f
        val loops = f.store.loops.forTasks(f.clock, f.store.cards.list().map { it.sourceRef }.toSet())
        assertEquals(2, loops.size)
        assertTrue(f.store.cards.list().none { it.sourceRef == t.call || it.sourceRef == t.ask }, "no card is made of either")
        assertTrue(f.store.cards.list(shareableOnly = true).none { it.sourceRef == t.call || it.sourceRef == t.ask })
        // another app with every data class: cards.list and a search see neither loop, and never the call
        val cert = "ab".repeat(32)
        val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
        val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
        val handler = LinkHandler(object : LinkHost {
            override fun store(): MemoryStore = f.store
            override fun enqueue(capture: NewCapture) = Unit
            override fun now() = f.clock
        }, trust, "0.1.0")
        val client = SampleClient("t") { handler.handle(it, app) }
        val seen = (client.cardsAll() + client.searchAll("") + client.searchAll("Asha")).joinToString("\n") { it.toString() }
        for (l in loops) assertTrue(!seen.contains(l.id), "loop ${l.kind} reached Link: $seen")
        assertTrue(!seen.contains(t.call) && !seen.contains("43210"), "the call reached Link")
        assertTrue(!seen.contains("Call back") && !seen.contains("You asked"), seen)
        val get = runCatching { client.call("memory.get", mapOf("id" to JsonPrimitive(t.call))) }
        assertTrue(get.isFailure || !get.getOrThrow().toString().contains("43210"), "memory.get of the call")
    }

    @Test fun doneOnHomeClosesTheLoopAndUndoBringsItBackWithItsMark() {
        val t = three()
        val f = t.f
        val call = f.store.loops.forTasks(f.clock).single { it.kind == LoopKind.MISSED_CALL }
        val undoCall = assertNotNull(f.store.loops.doneWithUndo(call.id))
        assertTrue(f.store.loops.forTasks(f.clock).none { it.id == call.id })
        f.store.cards.undoDone(undoCall)
        assertTrue(f.store.loops.forTasks(f.clock).any { it.id == call.id }, "Undo puts the missed call back")

        val ask = f.store.loops.forTasks(f.clock).single { it.kind == LoopKind.I_ASKED }
        assertTrue(f.store.loops.stillOpen(ask.id))
        fun marks() = f.db.count("SELECT COUNT(*) FROM meta WHERE key = 'loop:${ask.id}'")
        assertEquals(1L, marks())
        val undoAsk = assertNotNull(f.store.loops.doneWithUndo(ask.id))
        assertTrue(f.store.loops.forTasks(f.clock).none { it.id == ask.id })
        assertEquals(0L, marks(), "done clears the mark")
        f.store.cards.undoDone(undoAsk)
        assertTrue(f.store.loops.forTasks(f.clock).any { it.id == ask.id }, "Undo puts the ask back")
        assertEquals(1L, marks(), "and its \"still open\"")
        assertNull(f.store.loops.doneWithUndo("asked:nothing:here"), "nothing to do for a loop that is not open")
    }

    @Test fun theForgetSwitchCountsWhatItForgets() {
        val f = fixture()
        f.message("Hi! Can you send me the deck by Friday?", from = "Asha Sharma")
        f.clock += h
        f.note("Asked Asha Sharma to send the signed lease by Friday.")
        f.note("Lunch with Asha Sharma on Sunday.")
        f.note("Nothing about anyone.")
        val asha = assertNotNull(f.store.graph.find("person", "Asha Sharma"))
        val n = f.store.forgetter.countItemsOf(asha).toLong()
        assertTrue(n in 2L..3L, "the captures that mention her: $n")
        val before = f.db.count("SELECT COUNT(*) FROM items")
        f.store.forgetter.forgetEntity(asha, withItems = true)
        assertEquals(before - n, f.db.count("SELECT COUNT(*) FROM items"), "the number said is the number forgotten")
    }
}
