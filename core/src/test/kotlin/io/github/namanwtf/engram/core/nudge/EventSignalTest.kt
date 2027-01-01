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

    // ---- section 2.4 enrichment: end, all-day, place, travel details (the caller reads these from the item's booking facts) ----

    @Test fun endAllDayAndPlaceAreEmittedWhenSupplied() {
        val at = 1_765_000_000_000L
        val j = EventSignal.of(
            event(at = at),
            EventSignal.Extra(endAt = at + 3_600_000L, allDay = true, place = "Koregaon Park, Pune"),
        ).json()
        assertEquals(at + 3_600_000L, j["endAt"]!!.jsonPrimitive.long)
        assertEquals("true", j["allDay"]!!.jsonPrimitive.content)
        assertEquals("Koregaon Park, Pune", str(j, "place"))
    }

    @Test fun anEndAtOrBeforeTheStartIsDropped() {
        val at = 1_765_000_000_000L
        assertTrue("endAt == at is not a real end", !EventSignal.of(event(at = at), EventSignal.Extra(endAt = at)).json().containsKey("endAt"))
        assertTrue("endAt before at is dropped", !EventSignal.of(event(at = at), EventSignal.Extra(endAt = at - 1)).json().containsKey("endAt"))
    }

    @Test fun allDayFalseIsNotEmitted() {
        assertTrue(!EventSignal.of(event(), EventSignal.Extra(allDay = false)).json().containsKey("allDay"))
    }

    @Test fun noExtraMeansOnlyTheCoreFields() {
        val j = EventSignal.of(event()).json()
        for (k in listOf("endAt", "allDay", "place", "details")) assertTrue("$k absent without extra", !j.containsKey(k))
    }

    @Test fun aHomeOrStreetAddressPlaceIsNeverSent() {
        // 2.4 / D142: the phone keeps places for its own nudges but never sends a home or street address over the Link
        for (addr in listOf("12 MG Road, Flat 4B", "home is at Baner", "pincode 411045", "House no 22")) {
            assertTrue("dropped: $addr", !EventSignal.of(event(), EventSignal.Extra(place = addr)).json().containsKey("place"))
        }
    }

    @Test fun aCoordinatePlaceIsNeverSent() {
        assertTrue(!EventSignal.of(event(), EventSignal.Extra(place = "18.5204, 73.8567")).json().containsKey("place"))
    }

    @Test fun aBlankPlaceIsDropped() {
        assertTrue(!EventSignal.of(event(), EventSignal.Extra(place = "   ")).json().containsKey("place"))
    }

    @Test fun thePlaceIsCappedAtTheWireLimit() {
        val j = EventSignal.of(event(), EventSignal.Extra(place = "Venue " + "x".repeat(300))).json()
        assertTrue(str(j, "place").length <= EventSignal.MAX_PLACE)
    }

    @Test fun travelDetailsAreEmittedForAFlight() {
        val j = EventSignal.of(
            event(),
            EventSignal.Extra(details = EventSignal.Details(mode = "flight", number = "6E-512", pnr = "ABC123", from = "BLR", to = "PNQ")),
        ).json()
        val d = j["details"]!!.let { it as JsonObject }
        assertEquals("flight", str(d, "mode"))
        assertEquals("6E-512", str(d, "number"))
        assertEquals("ABC123", str(d, "pnr"))
        assertEquals("BLR", str(d, "from"))
        assertEquals("PNQ", str(d, "to"))
    }

    @Test fun aCabReadsAsOtherMode() {
        val d = EventSignal.of(event(), EventSignal.Extra(details = EventSignal.Details(mode = "cab", from = "Home", to = "Airport"))).json()["details"]!!.let { it as JsonObject }
        assertEquals("other", str(d, "mode"))
    }

    @Test fun aPlainEventCarriesNoTravelDetails() {
        // a calendar event's booking fact has type "event"/"appointment": no flight/train/etc, so no details object
        for (mode in listOf("event", "appointment", "")) {
            assertTrue("no details for $mode", !EventSignal.of(event(), EventSignal.Extra(details = EventSignal.Details(mode = mode))).json().containsKey("details"))
        }
    }

    @Test fun detailStringsAreCappedAtTheWireLimit() {
        val d = EventSignal.of(
            event(),
            EventSignal.Extra(details = EventSignal.Details(mode = "train", number = "n".repeat(200), from = "f".repeat(200))),
        ).json()["details"]!!.let { it as JsonObject }
        assertTrue(str(d, "number").length <= EventSignal.MAX_DETAIL)
        assertTrue(str(d, "from").length <= EventSignal.MAX_DETAIL)
    }
}
