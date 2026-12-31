package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D476, spec 3.7: `memory.patterns` over the Link. Routines by plain counting, under the personal read class, never sensitive. */
class PatternsLinkTest {
    private val atomCert = "ab".repeat(32)
    private val generalCert = "cd".repeat(32)
    private val trust = TrustPolicy(
        listOf(
            PinnedApp("atom", "io.github.namanwtf.atom", setOf(atomCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL, DataClass.WRITE, DataClass.CARDS)),
            PinnedApp("general", "io.github.namanwtf.general", setOf(generalCert), setOf(DataClass.READ_GENERAL)), // may read general, not personal
        ),
    )
    private val atom = Caller(10001, listOf(CallerPackage("io.github.namanwtf.atom", setOf(atomCert))))
    private val general = Caller(10002, listOf(CallerPackage("io.github.namanwtf.general", setOf(generalCert))))

    private class Host(var store: MemoryStore?, val f: StoreFixture) : LinkHost {
        override fun store() = store
        override fun enqueue(capture: NewCapture) {}
        override fun now() = f.clock
    }

    private val f = StoreFixture()
    private val host = Host(f.store, f)
    private val handler = LinkHandler(host, trust, "0.1.0")
    private fun client(c: Caller = atom) = SampleClient("t") { handler.handle(it, c) }
    private fun patterns(c: Caller = atom, vararg args: Pair<String, JsonElement>) = client(c).call("memory.patterns", args.toMap())
    private fun routines(r: JsonObject) = r["routines"]!!.jsonArray.map { it.jsonObject }
    private fun titles(r: JsonObject) = routines(r).map { it["title"]!!.jsonPrimitive.content }
    private fun code(name: String, args: String, c: Caller = atom): Int =
        Json.parseToJsonElement(handler.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"v":1,"name":"$name","arguments":$args}}""", c))
            .jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    // three Fridays before the clock (2026-12-11), a week apart, well inside the default 90-day window
    private fun threeWeekly(title: String) {
        f.note("", title, createdAt = f.at(2026, 11, 20, 9))
        f.note("", title, createdAt = f.at(2026, 11, 27, 9))
        f.note("", title, createdAt = f.at(2026, 12, 4, 9))
    }

    @Test fun findsAWeeklyRoutineFromNotesOfTheSameTitle() {
        threeWeekly("Weekly review")
        val r = routines(patterns()).single()
        assertEquals("Weekly review", r["title"]!!.jsonPrimitive.content)
        assertEquals("weekly", r["cadence"]!!.jsonPrimitive.content)
        assertEquals(3, r["count"]!!.jsonPrimitive.int)
        assertTrue(r["id"]!!.jsonPrimitive.content.startsWith("r_"))
        assertEquals(3, r["examples"]!!.jsonArray.size)
    }

    @Test fun neverServesASensitiveRoutine() {
        threeWeekly("Open thing")
        val ids = listOf(f.at(2026, 11, 20, 9), f.at(2026, 11, 27, 9), f.at(2026, 12, 4, 9)).map { f.note("", "Private ritual", createdAt = it) }
        ids.forEach { f.store.updateItem(it, sensitivity = Sensitivity.SENSITIVE) }
        assertEquals(listOf("Open thing"), titles(patterns()), "the sensitive routine is not served")
    }

    @Test fun neverServesACallOrPlaceRoutine() {
        // calls and places stay on the phone and never leave over the Link (D142): the store filters them out before the finder sees them,
        // by kind (CALL/STAY) and by source (CALL_LOG/PLACES), so even a perfectly regular one never becomes a routine. Calls and places
        // are captured on their own paths, not by hand, so make ordinary notes and flip them to those local-only kinds/sources
        threeWeekly("Weekly review")
        listOf(f.at(2026, 11, 20, 18), f.at(2026, 11, 27, 18), f.at(2026, 12, 4, 18)).map { f.note("", "Call with Mum", createdAt = it) }
            .forEach { f.db.execute("UPDATE items SET kind = 'call', source = 'call_log' WHERE id = ?", listOf(it)) }
        listOf(f.at(2026, 11, 21, 8), f.at(2026, 11, 28, 8), f.at(2026, 12, 5, 8)).map { f.note("", "Morning at the gym", createdAt = it) }
            .forEach { f.db.execute("UPDATE items SET kind = 'stay', source = 'places' WHERE id = ?", listOf(it)) }
        assertEquals(listOf("Weekly review"), titles(patterns()), "a call or a place is never served as a routine")
    }

    @Test fun neverServesARoutineWhoseTitleIsSensitiveByItsWords() {
        // the word-level filter is the backstop when nothing was marked sensitive by hand: a title whose own words carry a sensitive class
        // (here health) is dropped even if the record was never flagged, so a regular health errand never becomes a shared routine
        threeWeekly("Weekly review")
        f.note("", "Therapy appointment", createdAt = f.at(2026, 11, 20, 17))
        f.note("", "Therapy appointment", createdAt = f.at(2026, 11, 27, 17))
        f.note("", "Therapy appointment", createdAt = f.at(2026, 12, 4, 17))
        assertEquals(listOf("Weekly review"), titles(patterns()), "a routine whose title reads as sensitive is not served")
    }

    @Test fun servesADoneTodoRoutineButNeverASensitiveOne() {
        // the same guarantees cover to-dos ticked off again and again: a plain repeated to-do is a routine, a sensitively-worded one is not.
        // done_at is the moment a to-do is ticked off; add each to-do and stamp it done on a past Monday, so the three land on three
        // distinct days inside the window (a re-add while one is still open would be the same to-do, so each is stamped done before the next)
        val mondays = listOf(f.at(2026, 11, 23, 9), f.at(2026, 11, 30, 9), f.at(2026, 12, 7, 9))
        for (text in listOf("Water the plants", "Refill my prescription")) {
            for (day in mondays) {
                val id = client().call("memory.todo.add", mapOf("text" to JsonPrimitive(text), "from" to JsonPrimitive("Atom")))["id"]!!.jsonPrimitive.content
                f.db.execute("UPDATE commitments SET state = 'done', done_at = ? WHERE id = ?", listOf(day, id.removePrefix("t_")))
            }
        }
        assertEquals(listOf("Water the plants"), titles(patterns()), "a plain repeated to-do is a routine; a sensitively-worded one is dropped")
    }

    @Test fun onlyCountsOccurrencesInTheWindow() {
        threeWeekly("Weekly review")
        // one more of the same title, long before the window: it must not join the group
        f.note("", "Weekly review", createdAt = f.at(2025, 1, 1, 9))
        val r = routines(patterns()).single()
        assertEquals(3, r["count"]!!.jsonPrimitive.int, "the out-of-window occurrence is not counted")
    }

    @Test fun clampsSinceToAtMostFourHundredDays() {
        threeWeekly("Weekly review")
        f.note("", "Weekly review", createdAt = f.at(2025, 8, 1, 9)) // ~497 days before the clock
        // ask for a far wider window; `since` is clamped to 400 days, so the 2025-08 note stays out and the routine is still the steady three
        val r = routines(patterns(atom, "since" to JsonPrimitive(f.clock - 1000L * 86_400_000L))).single()
        assertEquals(3, r["count"]!!.jsonPrimitive.int)
        assertEquals("weekly", r["cadence"]!!.jsonPrimitive.content)
    }

    @Test fun needsThePersonalReadGrant() {
        threeWeekly("Weekly review")
        assertEquals(-32003, code("memory.patterns", "{}", general))
    }

    @Test fun refusesWhenLocked() {
        host.store = null
        assertEquals(-32001, code("memory.patterns", "{}"))
    }
}
