package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.calls.CallCursor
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

    @Test fun aCallIsKeptWithItsDetailsAndStaysOutOfThePeopleGraph() {
        val f = fixture()
        val id = f.call(7, "+91 98765 43210", "Asha Rao", CallRules.TYPE_OUTGOING, f.clock - h, 245)
        val item = f.store.getItem(id)!!
        assertEquals(ItemKind.CALL, item.kind)
        assertEquals(245, item.call!!.durationS)
        assertEquals("Asha Rao", item.call!!.name)
        assertTrue(item.people.isEmpty(), "the name stays with the call (D142)")
        assertNull(item.sender)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entities") + f.db.count("SELECT COUNT(*) FROM links"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM embeddings WHERE item_id = ?", listOf(id)), "no vector")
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
        assertTrue(item.call!!.nameByUser)
        assertEquals("Ravi +91 98765 43210", item.text)
        assertNull(item.sender)
        assertTrue(item.people.isEmpty(), "never in the people graph")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entities"))
        // the dialer's name changes later: the person's name stays
        f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Ravi Kumar (Work)", CallRules.TYPE_MISSED, f.clock - h, 0))!!)
        assertEquals("Ravi", f.store.getItem(id)!!.call!!.name)
        assertEquals("Ravi +91 98765 43210", f.store.getItem(id)!!.text)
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
        // a regular place for more than a week (D424): three days, the first and the last nine days apart
        val mon = f.stay(f.clock - 11 * day, f.clock - 11 * day + 2 * h)
        val tue = f.stay(f.clock - 3 * day, f.clock - 3 * day + 2 * h, north = 40.0)
        val wed = f.stay(f.clock - 2 * day, f.clock - 2 * day + h, north = -20.0)
        f.stay(f.clock - 2 * day + 3 * h, f.clock - 2 * day + 4 * h, north = 5_000.0) // another place, once
        val cands = f.store.local.namingCandidates()
        assertEquals(1, cands.size, "only a regular place is offered")
        assertEquals(3, cands.single().days.size)
        assertEquals(5 * h, cands.single().totalMs)
        val place = assertNotNull(f.store.local.nameFromStay(cands.single().anchorItemId, "Gym", PlaceLabel.GYM))
        assertEquals("gym", place.label)
        for (id in listOf(mon, tue, wed)) {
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

    /** D431: the Note screen of a stay says how many stays its place has; read only, archived ones not counted, other places not. */
    @Test fun theStaysAtAPlaceAreCountedWithoutWritingAnything() {
        val f = fixture()
        val day = 24 * h
        val mon = f.stay(f.clock - 11 * day, f.clock - 11 * day + 2 * h)
        f.stay(f.clock - 3 * day, f.clock - 3 * day + 2 * h, north = 40.0)
        val wed = f.stay(f.clock - 2 * day, f.clock - 2 * day + h, north = -20.0)
        val elsewhere = f.stay(f.clock - 2 * day + 3 * h, f.clock - 2 * day + 4 * h, north = 5_000.0)
        val gym = f.store.local.nameFromStay(mon, "Gym", PlaceLabel.GYM)!!
        val office = f.store.local.nameFromStay(elsewhere, "Office", PlaceLabel.WORK)!!
        assertEquals(0, f.store.local.visitsAt("no-such-place"))
        val changes = f.db.count("SELECT total_changes()")
        assertEquals(3, f.store.local.visitsAt(gym.id))
        assertEquals(1, f.store.local.visitsAt(office.id))
        assertEquals(changes, f.db.count("SELECT total_changes()"), "a count writes nothing")
        // an archived stay (a restore may bring one) is not counted; a deleted one is gone
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(wed))
        assertEquals(2, f.store.local.visitsAt(gym.id))
        f.store.forgetter.forgetItem(mon)
        assertEquals(1, f.store.local.visitsAt(gym.id))
    }

    @Test fun anIgnoredPlaceIsNotOfferedAgain() {
        val f = fixture()
        val a = f.stay(f.clock - 48 * h, f.clock - 46 * h)
        f.stay(f.clock - 24 * h, f.clock - 22 * h)
        f.stay(f.clock - 10 * 24 * h, f.clock - 10 * 24 * h + 2 * h)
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
        f.store.local.setCallCursor(CallCursor(date = f.clock - h, lastId = 7))
        val s = f.stay(f.clock - 3 * h, f.clock - 2 * h)
        f.store.local.nameFromStay(s, "Office")
        f.clock += 60_000
        f.store.forgetter.forgetSource(CaptureSource.CALL_LOG)
        assertTrue(!f.store.consents.isEnabled(CallRules.CONSENT), "switched off")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM calls"))
        assertEquals(CallCursor(date = f.clock, floor = f.clock), f.store.local.callCursor(), "the next read starts now, with no overlap before")
        f.store.forgetter.forgetSource(CaptureSource.PLACES)
        assertTrue(!f.store.consents.isEnabled(LocalSources.CONSENT_PLACES))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM stays"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM places"), "the named places go with the stays")
    }

    @Test fun forgettingAPersonTakesTheirNameOffTheirCalls() {
        val f = fixture()
        val id = f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - h)
        // Asha is a person through a note; the call is found by its name, not through the graph
        f.note("Asha said hi", sender = "Asha", direction = io.github.namanwtf.engram.core.extract.Direction.INCOMING)
        val asha = f.store.graph.entities(EntityType.PERSON).single { it.name == "Asha" }
        f.store.forgetter.forgetEntity(asha.id)
        val item = f.store.getItem(id)!!
        assertNull(item.call!!.name)
        assertEquals("+91 98765 43210", item.text)
        assertNull(item.sender)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'Asha' AND rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id)))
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

    @Test fun deletingAnHourOutOfAStayTrimsItOrCutsItInTwo() {
        val f = fixture()
        val day = f.at(2026, 12, 10, 0, 0)
        val work = f.stay(day + 9 * h, day + 18 * h)
        val place = f.store.local.nameFromStay(work, "Work", PlaceLabel.WORK)!!
        // 12:00 to 13:00 out of 9:00 to 18:00: two stays, 9 to 12 and 13 to 18, both at Work
        assertEquals(1, f.store.local.forgetBetween(CaptureSource.PLACES, day + 12 * h, day + 13 * h).items)
        val parts = f.store.local.between(day, day + 24 * h).map { it.stay!! }
        assertEquals(listOf(day + 9 * h to day + 12 * h, day + 13 * h to day + 18 * h), parts.map { it.arrivedAt to it.leftAt })
        assertTrue(parts.all { it.placeId == place.id && it.placeName == "Work" })
        // the end of the morning part: 11:00 to 12:30 trims it to end at 11:00; the start of the afternoon: 12:30 to 14:00
        f.store.local.forgetBetween(CaptureSource.PLACES, day + 11 * h, day + 14 * h)
        val after = f.store.local.between(day, day + 24 * h).map { it.stay!! }
        assertEquals(listOf(day + 9 * h to day + 11 * h, day + 14 * h to day + 18 * h), after.map { it.arrivedAt to it.leftAt })
        assertEquals(day + 14 * h, f.store.getItem(after[1].let { s -> f.store.local.between(day + 14 * h, day + 15 * h).single().itemId })!!.createdAt)
        // nothing of 11:00 to 14:00 is left anywhere
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM stays WHERE arrived_at < ? AND left_at > ?", listOf(day + 14 * h, day + 11 * h)))
    }

    @Test fun deletingWorksWithTheSourceOff() {
        val f = fixture()
        val day = f.at(2026, 12, 10, 0, 0)
        f.stay(day + 9 * h, day + 18 * h)
        f.call(1, "+91 98765 43210", null, CallRules.TYPE_INCOMING, day + 10 * h)
        f.store.consents.set(CallRules.CONSENT, false)
        f.store.consents.set(LocalSources.CONSENT_PLACES, false)
        assertEquals(1, f.store.local.forgetBetween(CaptureSource.CALL_LOG, day, day + 24 * h).items)
        f.store.local.forgetBetween(CaptureSource.PLACES, day + 12 * h, day + 13 * h)
        assertEquals(2, f.db.count("SELECT COUNT(*) FROM stays"), "cut in two, though the source is off")
    }

    @Test fun theOpenStayLivesInTheMemoryAsASummaryAndADeleteCutsIt() {
        val f = fixture()
        val t0 = f.clock - 3 * h
        val fixes = (0L..120 step 5).map { io.github.namanwtf.engram.core.places.Fix(t0 + it * 60_000, lat0, lon0, 20.0) }
        assertEquals(0, f.store.local.takeFixes(fixes, io.github.namanwtf.engram.core.places.StayConfig.PRECISE, now = t0 + 120 * 60_000))
        val open = f.store.local.detectorState().open!!
        assertEquals(t0, open.firstT)
        assertEquals(fixes.size, open.n)
        // delete the last hour: the open stay is kept up to its start, and is no longer open
        f.store.local.forgetBetween(CaptureSource.PLACES, t0 + 60 * 60_000, t0 + 180 * 60_000)
        val kept = f.store.local.between(t0 - h, t0 + 4 * h).single().stay!!
        assertEquals(t0 to t0 + 60 * 60_000, kept.arrivedAt to kept.leftAt)
        assertNull(f.store.local.detectorState().open)
        // a fix from inside the deleted time that arrives late is not taken in
        f.store.local.takeFixes(listOf(io.github.namanwtf.engram.core.places.Fix(t0 + 150 * 60_000, lat0, lon0, 20.0)), io.github.namanwtf.engram.core.places.StayConfig.PRECISE, now = t0 + 190 * 60_000)
        assertNull(f.store.local.detectorState().open)
        // forgetting places ends it all
        f.store.local.takeFixes(listOf(io.github.namanwtf.engram.core.places.Fix(t0 + 185 * 60_000, lat0, lon0, 20.0)), io.github.namanwtf.engram.core.places.StayConfig.PRECISE, now = t0 + 190 * 60_000)
        assertNotNull(f.store.local.detectorState().open)
        f.store.forgetter.forgetSource(CaptureSource.PLACES)
        assertEquals(io.github.namanwtf.engram.core.places.DetectorState(), f.store.local.detectorState())
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM meta WHERE key = ?", listOf(LocalSources.META_OPEN_STAY)))
    }

    @Test fun forgettingEverythingDoesNotLetRecentCallsComeBack() {
        val f = fixture()
        f.call(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, f.clock - 5 * 60_000)
        f.store.local.setCallCursor(CallCursor(date = f.clock - 5 * 60_000, lastId = 1))
        f.clock += 60_000
        f.store.forgetter.forgetAll()
        val c = f.store.local.callCursor()
        assertEquals(CallCursor(date = f.clock, floor = f.clock), c)
        assertEquals(f.clock, CallRules.readFrom(c, f.clock), "the call of five minutes ago is not read again")
    }

    @Test fun aWithheldNumberIsKeptAsSuch() {
        val f = fixture()
        val id = (f.store.capture(CallRules.capture(CallLogRow(3, "-2", null, CallRules.TYPE_MISSED, f.clock - h, 0, CallRules.PRESENTATION_RESTRICTED))!!) as CaptureResult.Stored).itemId
        val c = f.store.getItem(id)!!.call!!
        assertEquals("", c.number)
        assertEquals(io.github.namanwtf.engram.core.model.CallPresentation.HIDDEN, c.presentation)
        assertTrue(f.store.local.callBacks().isEmpty(), "nobody to call back")
    }

    @Test fun aRangeReachingIntoTheFutureStopsAtNow() {
        // "delete today" at 10:00: the floor is now, not midnight, so Places goes on at once
        val f = fixture()
        val t0 = f.clock - 2 * h
        val fixes = (0L..90 step 5).map { io.github.namanwtf.engram.core.places.Fix(t0 + it * 60_000, lat0, lon0, 20.0) }
        f.store.local.takeFixes(fixes, io.github.namanwtf.engram.core.places.StayConfig.PRECISE, now = t0 + 90 * 60_000)
        f.store.local.forgetBetween(CaptureSource.PLACES, f.clock - 3 * h, f.clock + 14 * h)
        assertEquals(f.clock, f.store.local.detectorState().floor)
        f.clock += 5 * 60_000
        val next = (0L..30 step 5).map { io.github.namanwtf.engram.core.places.Fix(f.clock + it * 60_000, lat0, lon0, 20.0) }
        f.store.local.takeFixes(next, io.github.namanwtf.engram.core.places.StayConfig.PRECISE, now = f.clock + 30 * 60_000)
        assertEquals(f.clock, f.store.local.detectorState().open!!.firstT)
        // a range wholly in the future deletes nothing and moves nothing
        val before = f.store.local.detectorState()
        assertEquals(0, f.store.local.forgetBetween(CaptureSource.PLACES, f.clock + 2 * h, f.clock + 3 * h).items)
        assertEquals(before, f.store.local.detectorState())
    }
}
