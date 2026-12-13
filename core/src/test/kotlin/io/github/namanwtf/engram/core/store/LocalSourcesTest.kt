package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.places.Geo
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Calls and stays in the memory (D140 to D144): capture, naming, the Day page query, and every delete, cascading. */
class LocalSourcesTest {
    private val lat0 = 28.6139
    private val lon0 = 77.2090
    private val h = 3_600_000L

    private fun at(north: Double, east: Double = 0.0) = lat0 + north / 111_195.0 to lon0 + east / (111_195.0 * cos(Math.toRadians(lat0)))

    private fun fixture(): StoreFixture = StoreFixture().also {
        it.store.consents.set(CallRules.CONSENT, true, "test")
        it.store.consents.set(LocalSources.CONSENT_PLACES, true, "test")
    }

    private fun StoreFixture.call(id: Long, number: String, name: String?, type: Int, at: Long, dur: Long = 60): String =
        (store.capture(CallRules.capture(CallLogRow(id, number, name, type, at, dur))!!) as CaptureResult.Stored).itemId

    private fun StoreFixture.stay(from: Long, to: Long, north: Double = 0.0, east: Double = 0.0): String {
        val (lat, lon) = at(north, east)
        return (store.capture(store.local.capture(DetectedStay(lat, lon, 20.0, from, to, 5))) as CaptureResult.Stored).itemId
    }

    @Test fun bothSourcesAreOffUntilSwitchedOn() {
        val f = StoreFixture()
        assertIs<CaptureResult.Refused>(f.store.capture(CallRules.capture(CallLogRow(1, "98765 43210", null, CallRules.TYPE_INCOMING, f.clock, 1))!!))
        assertIs<CaptureResult.Refused>(f.store.capture(f.store.local.capture(DetectedStay(lat0, lon0, 10.0, f.clock - h, f.clock, 3))))
        assertEquals(0, f.store.itemCount())
    }

    @Test fun aCallIsKeptWithItsDetailsAndJoinsThePersonsPage() {
        val f = fixture()
        val id = f.call(7, "+91 98765 43210", "Asha Rao", CallRules.TYPE_OUTGOING, f.clock - h, 245)
        val item = f.store.getItem(id)!!
        assertEquals(ItemKind.CALL, item.kind)
        assertEquals(245, item.call!!.durationS)
        assertEquals("Asha Rao", item.call!!.name)
        assertTrue("Asha Rao" in item.people, "the call joins Asha's page")
        assertEquals("", item.autoTitle, "no rule runs on a call")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ?", listOf(id)))
        // the same row read again changes nothing
        assertEquals(CaptureResult.Change.UNCHANGED, (f.store.capture(CallRules.capture(CallLogRow(7, "+91 98765 43210", "Asha Rao", CallRules.TYPE_OUTGOING, f.clock - h, 245))!!) as CaptureResult.Stored).change)
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM calls"))
        // search finds it by name and by number
        assertTrue(f.store.search.search("Asha").any { it.item.id == id })
        assertTrue(f.store.search.search("43210").any { it.item.id == id })
    }

    @Test fun theNameOfACallCanBeCorrected() {
        val f = fixture()
        val id = f.call(1, "+91 98765 43210", null, CallRules.TYPE_MISSED, f.clock - h, 0)
        assertTrue(f.store.local.correctCallName(id, "Ravi"))
        val item = f.store.getItem(id)!!
        assertEquals("Ravi", item.call!!.name)
        assertEquals("Ravi", item.sender)
        assertTrue("Ravi" in item.people)
        assertTrue(f.store.local.correctCallName(id, " "))
        assertNull(f.store.getItem(id)!!.call!!.name)
        assertTrue(f.store.getItem(id)!!.people.isEmpty())
    }

    @Test fun missedCallsAreCallBackCandidates() {
        val f = fixture()
        val missed = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_MISSED, f.clock - 2 * h, 0)
        f.call(2, "+91 99999 11111", "Ravi", CallRules.TYPE_MISSED, f.clock - 3 * h, 0)
        f.call(3, "099999 11111", "Ravi", CallRules.TYPE_OUTGOING, f.clock - h, 30)
        assertEquals(listOf(missed), f.store.local.callBacks().map { it.itemId })
    }

    @Test fun namingAPlaceLabelsItsStaysAndTheOnesThatFollow() {
        val f = fixture()
        val day = 24 * h
        val mon = f.stay(f.clock - 4 * day, f.clock - 4 * day + 2 * h)
        val tue = f.stay(f.clock - 3 * day, f.clock - 3 * day + 2 * h, north = 40.0)
        f.stay(f.clock - 2 * day, f.clock - 2 * day + h, north = 5_000.0) // another place, once
        val cands = f.store.local.namingCandidates()
        assertEquals(1, cands.size, "only a place seen on two days is offered")
        assertEquals(2, cands.single().days.size)
        assertEquals(4 * h, cands.single().totalMs)
        val place = assertNotNull(f.store.local.nameFromStay(cands.single().anchorItemId, "Gym", PlaceLabel.GYM))
        assertEquals("gym", place.label)
        for (id in listOf(mon, tue)) {
            val s = f.store.getItem(id)!!
            assertEquals("Gym", s.stay!!.placeName)
            assertEquals("Gym", s.text, "so a search finds it")
        }
        assertTrue(f.store.local.namingCandidates().isEmpty())
        // a later stay inside the place is labelled when it is kept
        val later = f.stay(f.clock - h, f.clock, north = -30.0)
        assertEquals(place.id, f.store.getItem(later)!!.stay!!.placeId)
        assertTrue(f.store.search.search("gym").any { it.item.id == later })
        // a stay elsewhere says how far it is from the named place
        val far = f.stay(f.clock - 6 * h, f.clock - 5 * h, east = 1_200.0)
        val s = f.store.getItem(far)!!.stay!!
        assertNull(s.placeName)
        assertEquals("Gym", s.nearName)
        assertTrue(s.nearM!! in 1_100.0..1_300.0)
        // renaming follows to every stay; a private name makes them sensitive
        assertTrue(f.store.local.rename(place.id, "Therapy clinic"))
        assertEquals("Therapy clinic", f.store.getItem(mon)!!.stay!!.placeName)
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(mon)!!.sensitivity)
        assertEquals(null, f.store.local.nameFromStay(mon, "  "), "a blank name is no name")
    }

    @Test fun anIgnoredPlaceIsNotOfferedAgain() {
        val f = fixture()
        val a = f.stay(f.clock - 48 * h, f.clock - 46 * h)
        f.stay(f.clock - 24 * h, f.clock - 22 * h)
        assertEquals(1, f.store.local.namingCandidates().size)
        assertTrue(f.store.local.ignoreFromStay(a))
        assertTrue(f.store.local.namingCandidates().isEmpty())
        assertTrue(f.store.local.places().isEmpty(), "an ignored place is not listed")
        f.stay(f.clock - 2 * h, f.clock - h, north = 20.0)
        assertTrue(f.store.local.namingCandidates().isEmpty(), "a later stay there is not offered either")
        // naming it later still works
        assertEquals("Home", f.store.local.nameFromStay(a, "Home", PlaceLabel.HOME)!!.name)
    }

    @Test fun theDayQueryReturnsCallsAndStaysInTimeOrder() {
        val f = fixture()
        val day = f.at(2026, 12, 10, 0, 0)
        val night = f.stay(day - 4 * h, day + 8 * h) // began the evening before
        val call = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, day + 9 * h, 120)
        val work = f.stay(day + 10 * h, day + 18 * h, north = 3_000.0)
        f.stay(day - 30 * h, day - 26 * h) // the day before only
        f.call(2, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, day + 25 * h, 120) // the next day
        val got = f.store.local.between(day, day + 24 * h)
        assertEquals(listOf(night, call, work), got.map { it.itemId })
        assertEquals(ItemKind.CALL, got[1].kind)
        assertEquals(day + 9 * h + 120_000, got[1].end)
        assertEquals(day + 18 * h, got[2].end)
        assertTrue(f.store.local.between(day, day).isEmpty())
    }

    @Test fun deleteByHourDayAndPlaceCascades() {
        val f = fixture()
        val day = f.at(2026, 12, 10, 0, 0)
        val (homeLat, homeLon) = at(0.0)
        val home1 = f.stay(day - 20 * h, day - 14 * h)
        val home2 = f.stay(day + 18 * h, day + 23 * h)
        val gym = f.stay(day + 7 * h, day + 8 * h, north = 4_000.0)
        val c1 = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, day + 9 * h + 10 * 60_000, 60)
        val c2 = f.call(2, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, day + 11 * h, 60)
        val place = f.store.local.nameFromStay(home1, "Home", PlaceLabel.HOME)!!
        assertEquals(place.id, f.store.getItem(home2)!!.stay!!.placeId)

        // one hour of calls: 9:00 to 10:00
        assertEquals(1, f.store.local.forgetBetween(CaptureSource.CALL_LOG, day + 9 * h, day + 10 * h).items)
        assertNull(f.store.getItem(c1)); assertNotNull(f.store.getItem(c2))
        // the call log sending it again does not bring it back
        assertIs<CaptureResult.Refused>(f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, day + 9 * h + 10 * 60_000, 60))!!))
        // one day of places: the gym stay goes, the stays of other days stay
        assertEquals(1, f.store.local.forgetBetween(CaptureSource.PLACES, day, day + 18 * h).items)
        assertNull(f.store.getItem(gym))
        // a place: every stay at it and the place itself
        assertEquals(2, f.store.local.forgetPlace(place.id).items)
        assertNull(f.store.getItem(home1)); assertNull(f.store.getItem(home2))
        assertTrue(f.store.local.places(includeIgnored = true).isEmpty())
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM stays"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM places"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'Home'"))
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM calls"))
        check(Geo.valid(homeLat, homeLon))
    }

    @Test fun forgettingAnItemOrEverythingLeavesNoCallOrStayRow() {
        val f = fixture()
        val c = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h)
        val s = f.stay(f.clock - 3 * h, f.clock - 2 * h)
        f.store.local.nameFromStay(s, "Office", PlaceLabel.WORK)
        f.store.forgetter.forgetItem(c)
        f.store.forgetter.forgetItem(s)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM calls"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM stays"))
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM places"), "a place stays named until it is deleted")
        // the same call or stay sent again stays forgotten (its key is remembered, as a hash)
        assertIs<CaptureResult.Refused>(f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h, 60))!!))
        f.call(2, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h)
        f.stay(f.clock - 4 * h, f.clock - 2 * h, north = 10.0)
        f.store.forgetter.forgetAll()
        for (t in listOf("calls", "stays", "places", "items", "events")) assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t"), t)
    }

    @Test fun forgettingASourceSwitchesItOffAndDoesNotReadItsPastAgain() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h)
        f.store.local.setCallCursor(f.clock - h)
        val s = f.stay(f.clock - 3 * h, f.clock - 2 * h)
        f.store.local.nameFromStay(s, "Office")
        f.clock += 60_000
        f.store.forgetter.forgetSource(CaptureSource.CALL_LOG)
        assertTrue(!f.store.consents.isEnabled(CallRules.CONSENT), "switched off")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM calls"))
        assertEquals(f.clock, f.store.local.callCursor(), "the next read starts now")
        f.store.forgetter.forgetSource(CaptureSource.PLACES)
        assertTrue(!f.store.consents.isEnabled(LocalSources.CONSENT_PLACES))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM stays"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM places"), "the named places go with the stays")
    }

    @Test fun forgettingAPersonTakesTheirNameOffTheirCalls() {
        val f = fixture()
        val id = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h)
        val asha = f.store.graph.entities(EntityType.PERSON).single { it.name == "Asha" }
        f.store.forgetter.forgetEntity(asha.id)
        val item = f.store.getItem(id)!!
        assertNull(item.call!!.name)
        assertEquals("+91 98765 43210", item.text)
        assertNull(item.sender)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'Asha'"))
    }

    @Test fun theLastCaptureOfEachSourceIsKnownForTheHealthCheck() {
        val f = fixture()
        f.call(1, "+91 98765 43210", null, CallRules.TYPE_INCOMING, f.clock - h)
        f.clock += 1000
        f.stay(f.clock - 3 * h, f.clock - 2 * h)
        val last = f.store.lastCaptured()
        assertEquals(f.clock - 1000, last["call_log"])
        assertEquals(f.clock, last["places"])
    }
}
