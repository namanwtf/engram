package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.places.Geo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D424: a place is offered a name once it has been a regular stop for more than a week, and asked about once: the question stays the day
 * it was first shown, then an unanswered one counts as "Don't ask". A question never shown is never settled.
 */
class PlaceAskTest {
    private val lat0 = 28.6139
    private val lon0 = 77.2090
    private val h = 3_600_000L
    private val day = 24 * h

    private fun fixture(): StoreFixture = StoreFixture().also { it.store.consents.set(LocalSources.CONSENT_PLACES, true, "test") }

    private fun StoreFixture.stay(daysAgo: Int, north: Double = 0.0, hours: Long = 2): String {
        val lat = lat0 + north / 111_195.0
        val from = clock - daysAgo * day - 4 * h
        return (store.capture(store.local.capture(DetectedStay(lat, lon0, 20.0, from, from + hours * h, 5))) as CaptureResult.Stored).itemId
    }

    @Test fun aPlaceIsOfferedOnlyOnceItIsRegularForMoreThanAWeek() {
        val f = fixture()
        f.stay(9); f.stay(8)
        assertTrue(f.store.local.namingCandidates().isEmpty(), "two days are not regular")
        val g = fixture()
        g.stay(6); g.stay(3); g.stay(1)
        assertTrue(g.store.local.namingCandidates().isEmpty(), "three days within a week are not yet more than a week")
        val k = fixture()
        k.stay(7); k.stay(3); k.stay(0)
        assertTrue(k.store.local.namingCandidates().isEmpty(), "seven days apart is a week, not more")
        k.clock += day // the same stays, a day on: still only seven days apart, so still not
        assertTrue(k.store.local.namingCandidates().isEmpty())
        k.stay(0) // and a visit today makes it eight
        assertEquals(1, k.store.local.namingCandidates().size)
    }

    @Test fun aGymOnceAWeekIsOfferedAtItsThirdVisit() {
        val f = fixture()
        f.stay(14); f.stay(7)
        assertNull(f.store.local.placeToAsk())
        f.stay(0)
        assertEquals(3, assertNotNull(f.store.local.placeToAsk()).days.size)
    }

    @Test fun staysOlderThanFourWeeksDoNotCount() {
        val f = fixture()
        f.stay(40); f.stay(35); f.stay(29)
        assertTrue(f.store.local.namingCandidates().isEmpty())
    }

    @Test fun aQuestionShownStaysThatDayAndIsNeverAskedAgain() {
        val f = fixture()
        val first = f.stay(10); f.stay(5); f.stay(1)
        val c = assertNotNull(f.store.local.placeToAsk())
        f.store.local.asked(c.anchorItemId)
        f.clock += 6 * h // later the same day: still asked
        assertEquals(c.anchorItemId, f.store.local.placeToAsk()?.anchorItemId)
        f.clock += 12 * h // the next day, unanswered
        assertNull(f.store.local.placeToAsk(), "asked once")
        assertTrue(f.store.local.places().isEmpty(), "it counts as Don't ask, so it is not listed as a named place")
        f.stay(0)
        assertNull(f.store.local.placeToAsk(), "a later visit does not ask again")
        assertNull(f.store.local.namingCandidates().firstOrNull())
        // it can still be named from one of its stays
        assertEquals("Office", f.store.local.nameFromStay(first, "Office", PlaceLabel.WORK)!!.name)
    }

    @Test fun aQuestionNeverShownIsNeverSettled() {
        val f = fixture()
        f.stay(10); f.stay(5); f.stay(1)
        val c = assertNotNull(f.store.local.placeToAsk())
        f.clock += 5 * day // Memory showed another suggestion all this time
        f.stay(0)
        assertNotNull(f.store.local.placeToAsk(), "still asked: its question was never shown")
        assertTrue(c.anchorItemId.isNotEmpty())
    }

    @Test fun anAnsweredQuestionIsSettledAndTheNextPlaceCanBeAsked() {
        val f = fixture()
        f.stay(10); f.stay(5); f.stay(1)
        val home = assertNotNull(f.store.local.placeToAsk())
        f.store.local.asked(home.anchorItemId)
        f.store.local.nameFromStay(home.anchorItemId, "Hotel Mandovi", PlaceLabel.HOTEL)
        f.stay(12, north = 3_000.0); f.stay(6, north = 3_000.0); f.stay(2, north = 3_000.0)
        val next = assertNotNull(f.store.local.placeToAsk(), "the other place is asked")
        f.store.local.asked(next.anchorItemId)
        f.clock += day
        assertNull(f.store.local.placeToAsk())
        assertEquals(listOf("hotel"), f.store.local.places().map { it.label }, "the named one keeps its name; the unanswered one is not listed")
    }

    @Test fun whileAQuestionIsOpenItsPlaceComesFirst() {
        val f = fixture()
        f.stay(13); f.stay(8); f.stay(4)
        val asked = assertNotNull(f.store.local.placeToAsk())
        f.store.local.asked(asked.anchorItemId)
        // a newer regular place appears the same day; the open question stays on its own place
        f.stay(12, north = 3_000.0); f.stay(6, north = 3_000.0); f.stay(0, north = 3_000.0)
        val newer = f.store.local.namingCandidates().first()
        assertTrue(Geo.distanceM(newer.lat, newer.lon, lat0, lon0) > 2_000, "the newest candidate is the other place")
        val shown = assertNotNull(f.store.local.placeToAsk())
        assertTrue(Geo.distanceM(shown.lat, shown.lon, lat0, lon0) < LocalSources.GROUP_RADIUS_M, "but the open question is asked")
    }

    @Test fun aQuestionWhoseStayWasForgottenIsDropped() {
        val f = fixture()
        f.stay(10); f.stay(5); val newest = f.stay(1)
        val c = assertNotNull(f.store.local.placeToAsk())
        assertEquals(newest, c.anchorItemId)
        f.store.local.asked(c.anchorItemId)
        f.store.forgetter.forgetItem(newest)
        f.clock += day
        // the question is gone with its stay; the place itself (two days left) is not regular any more, and nothing is marked ignored
        assertNull(f.store.local.placeToAsk())
        assertTrue(f.store.db.query("SELECT state FROM places") { it.getString(0) }.isEmpty())
        assertNull(f.store.db.query("SELECT value FROM meta WHERE key = ?", listOf(LocalSources.META_PLACE_ASKED)) { it.getString(0) }.firstOrNull())
    }

    @Test fun onlyTheFirstQuestionShownCountsAndAStayAlreadyNamedIsNotRecorded() {
        val f = fixture()
        val a = f.stay(10); f.stay(5); f.stay(1)
        f.store.local.nameFromStay(a, "Home", PlaceLabel.HOME)
        f.store.local.asked(a)
        assertNull(f.store.db.query("SELECT value FROM meta WHERE key = ?", listOf(LocalSources.META_PLACE_ASKED)) { it.getString(0) }.firstOrNull())
    }
}
