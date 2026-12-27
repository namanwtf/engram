package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.CalendarInstance
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D456, spec 3.6 and 2.4: `memory.upcoming` over the Link. The first version serves calendar events as signals. */
class UpcomingLinkTest {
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

    private val f = StoreFixture().also { it.store.consents.set("calendar", true); it.store.consents.set("calendar:1", true) }
    private val host = Host(f.store, f)
    private val handler = LinkHandler(host, trust, "0.1.0")
    private fun client(c: Caller = atom) = SampleClient("t") { handler.handle(it, c) }
    private fun n(v: Long) = JsonPrimitive(v)

    private fun event(title: String, y: Int, mo: Int, d: Int, h: Int, id: Long, people: List<String> = emptyList()) =
        CalendarInstance("1", id, f.at(y, mo, d, h), f.at(y, mo, d, h) + 3_600_000L, false, title, attendees = people)

    private fun sync(vararg i: CalendarInstance) =
        CalendarSync(f.store).sync(i.toList(), setOf("1"), f.at(2026, 12, 1, 0, 0), f.at(2026, 12, 1, 0, 0) + 60L * 86_400_000L)

    private fun upcoming(c: Caller = atom, vararg args: Pair<String, JsonElement>) = client(c).call("memory.upcoming", args.toMap())
    private fun signals(r: JsonObject) = r["signals"]!!.jsonArray.map { it.jsonObject }
    private fun names(s: JsonObject) = s["people"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
    private fun titles(r: JsonObject) = signals(r).map { it["title"]!!.jsonPrimitive.content }
    private fun code(name: String, args: String, c: Caller = atom): Int =
        Json.parseToJsonElement(handler.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"v":1,"name":"$name","arguments":$args}}""", c))
            .jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    private val from = f.at(2026, 12, 11, 0, 0)
    private val to = f.at(2026, 12, 18, 0, 0)

    @Test fun returnsEventsInTheWindowAsSignalsEarliestFirst() {
        sync(
            event("Review", 2026, 12, 12, 15, id = 1),
            event("Standup", 2026, 12, 12, 9, id = 2),
            event("Before the window", 2026, 12, 10, 9, id = 3),
            event("After the window", 2026, 12, 20, 9, id = 4),
        )
        val r = upcoming(atom, "from" to n(from), "to" to n(to))
        assertEquals(listOf("Standup", "Review"), titles(r), "only the window's events, earliest first")
        val s = signals(r).first()
        assertEquals("event", s["kind"]!!.jsonPrimitive.content)
        assertEquals("calendar", s["source"]!!.jsonPrimitive.content)
        assertEquals(f.at(2026, 12, 12, 9), s["at"]!!.jsonPrimitive.long)
        assertTrue(s["noteId"]!!.jsonPrimitive.content.isNotEmpty())
        val id = s["id"]!!.jsonPrimitive.content
        assertTrue(id.startsWith("sg_"), id)
        assertEquals(29, id.length, "sg_ + 26 characters")
    }

    @Test fun carriesTheNamedPeopleTheEventHolds() {
        // a named attendee is a person; a bare address is not kept (CalendarSync)
        sync(event("Dinner", 2026, 12, 12, 19, id = 1, people = listOf("Asha Sharma", "ravi@example.org")))
        val s = signals(upcoming(atom, "from" to n(from), "to" to n(to))).single()
        assertTrue("Asha Sharma" in names(s), "the named attendee is carried")
        assertTrue(names(s).none { '@' in it }, "a bare address is not a person")
    }

    @Test fun excludesSensitiveEvents() {
        sync(event("Public", 2026, 12, 12, 9, id = 1), event("Private", 2026, 12, 12, 10, id = 2))
        val priv = f.store.items(source = CaptureSource.CALENDAR).single { it.title == "Private" }
        f.store.updateItem(priv.id, sensitivity = Sensitivity.SENSITIVE)
        assertEquals(listOf("Public"), titles(upcoming(atom, "from" to n(from), "to" to n(to))))
    }

    @Test fun theSignalIdIsStableAcrossCalls() {
        sync(event("Standup", 2026, 12, 12, 9, id = 1))
        val a = signals(upcoming(atom, "from" to n(from), "to" to n(to))).single()["id"]!!.jsonPrimitive.content
        val b = signals(upcoming(atom, "from" to n(from), "to" to n(to))).single()["id"]!!.jsonPrimitive.content
        assertEquals(a, b)
    }

    @Test fun aKindsFilterWithoutEventMatchesNothing() {
        sync(event("Standup", 2026, 12, 12, 9, id = 1))
        val todoOnly = JsonArray(listOf(JsonPrimitive("todo")))
        val eventOnly = JsonArray(listOf(JsonPrimitive("event")))
        assertTrue(signals(upcoming(atom, "from" to n(from), "to" to n(to), "kinds" to todoOnly)).isEmpty())
        assertEquals(1, signals(upcoming(atom, "from" to n(from), "to" to n(to), "kinds" to eventOnly)).size)
    }

    @Test fun pagesWithTheCursor() {
        sync(
            event("One", 2026, 12, 12, 9, id = 1),
            event("Two", 2026, 12, 12, 10, id = 2),
            event("Three", 2026, 12, 12, 11, id = 3),
        )
        val first = upcoming(atom, "from" to n(from), "to" to n(to), "limit" to n(2))
        assertEquals(listOf("One", "Two"), titles(first))
        val cursor = first["nextCursor"]!!.jsonPrimitive.content
        val second = upcoming(atom, "from" to n(from), "to" to n(to), "limit" to n(2), "cursor" to JsonPrimitive(cursor))
        assertEquals(listOf("Three"), titles(second))
        assertNull(second["nextCursor"], "no cursor on the last page")
    }

    @Test fun theWindowIsHalfOpenAtStartIsInAtEndIsOut() {
        sync(
            event("At from", 2026, 12, 11, 0, id = 1), // exactly `from` (local midnight)
            event("At to", 2026, 12, 18, 0, id = 2), // exactly `to`
            event("Inside", 2026, 12, 12, 9, id = 3),
        )
        val got = titles(upcoming(atom, "from" to n(from), "to" to n(to))).toSet()
        assertTrue("At from" in got, "the start of the window is included")
        assertTrue("Inside" in got)
        assertTrue("At to" !in got, "the end of the window is excluded")
    }

    @Test fun eventsAtTheSameInstantOrderByIdDeterministically() {
        sync(
            event("Same time A", 2026, 12, 12, 9, id = 1),
            event("Same time B", 2026, 12, 12, 9, id = 2),
        )
        val ids = signals(upcoming(atom, "from" to n(from), "to" to n(to))).map { it["id"]!!.jsonPrimitive.content }
        assertEquals(2, ids.size)
        assertEquals(ids.sorted(), ids, "ties on `at` break by `id`")
    }

    @Test fun needsThePersonalReadGrant() {
        sync(event("Standup", 2026, 12, 12, 9, id = 1))
        assertEquals(-32003, code("memory.upcoming", """{"from":$from,"to":$to}""", general))
    }

    @Test fun refusesWhenLocked() {
        host.store = null
        assertEquals(-32001, code("memory.upcoming", """{"from":$from,"to":$to}"""))
    }

    @Test fun rejectsAMissingOrTooWideOrNegativeWindow() {
        assertEquals(-32602, code("memory.upcoming", "{}")) // from and to are required
        assertEquals(-32602, code("memory.upcoming", """{"from":$from,"to":${from + 32L * 86_400_000L}}""")) // over 31 days
        assertEquals(-32602, code("memory.upcoming", """{"from":$to,"to":$from}""")) // to before from
        assertEquals(-32602, code("memory.upcoming", """{"from":-1,"to":9223372036854775807}""")) // negative from can't wrap past the cap
    }
}
