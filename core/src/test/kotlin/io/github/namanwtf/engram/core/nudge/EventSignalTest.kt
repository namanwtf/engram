package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one event-to-signal builder (spec 2.4), shared by `memory.upcoming` and the nudge worker so the two never drift. */
class EventSignalTest {

    private fun event(
        id: String = "i1", title: String = "Dinner with Asha", autoTitle: String = "", at: Long? = 1_765_000_000_000,
        source: CaptureSource = CaptureSource.CALENDAR, people: List<String> = emptyList(),
    ) = Item(
        id = id, kind = ItemKind.EVENT, source = source, createdAt = 1L, updatedAt = 1L, title = title, text = "", dueAt = at,
        sensitivity = Sensitivity.PERSONAL, direction = Direction.SELF, sender = null, app = null, thread = null, state = "active",
        people = people, autoTitle = autoTitle,
    )

    private fun str(o: JsonObject, k: String) = o[k]!!.jsonPrimitive.content

    @Test fun itCarriesTheTwoPointFourFields() {
        val b = EventSignal.of(event(people = listOf("Asha")))
        val j = b.json()
        assertEquals(b.id, str(j, "id"))
        assertTrue("the id is the stable signal id", b.id.startsWith("sg_"))
        assertEquals(Signals.id("i1", "event", Signals.dayOf(1_765_000_000_000)), b.id)
        assertEquals("event", str(j, "kind"))
        assertEquals("Dinner with Asha", str(j, "title"))
        assertEquals(1_765_000_000_000L, j["at"]!!.jsonPrimitive.long)
        assertEquals("calendar", str(j, "source"))
        assertEquals("i1", str(j, "noteId"))
        val people = j["people"]!!.jsonArray
        assertEquals(1, people.size)
        assertEquals("Asha", str(people[0].let { it as JsonObject }, "name"))
    }

    @Test fun aNoteSourceReadsAsNote() {
        assertEquals("note", str(EventSignal.of(event(source = CaptureSource.MANUAL)).json(), "source"))
    }

    @Test fun anEmptyTitleFallsBackToTheAutoTitle() {
        assertEquals("Flight to Pune", str(EventSignal.of(event(title = "", autoTitle = "Flight to Pune")).json(), "title"))
    }

    @Test fun theTitleIsCappedAtTheWireLimit() {
        val long = "x".repeat(500)
        assertTrue(str(EventSignal.of(event(title = long)).json(), "title").length <= EventSignal.MAX_TITLE)
    }

    @Test fun peopleAreCappedInCountAndNameLength() {
        // the overlong name is first, so it survives the count cap and actually exercises the per-name length cap
        val many = listOf("Z".repeat(200)) + (1..20).map { "Person-$it" }
        val people = EventSignal.of(event(people = many)).json()["people"]!!.jsonArray
        assertTrue("at most MAX_PEOPLE people", people.size <= EventSignal.MAX_PEOPLE)
        assertEquals("the long name survived the count cap", EventSignal.MAX_NAME, str(people[0] as JsonObject, "name").length)
        for (p in people) assertTrue(str(p as JsonObject, "name").length <= EventSignal.MAX_NAME)
    }

    @Test fun aMissingStartReadsAsZero() {
        assertEquals(0L, EventSignal.of(event(at = null)).at)
    }
}
