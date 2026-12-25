package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The read-only queries behind the Home screen (D445): people by recency, the ones gone quiet, "N new today" and "on this day". Each is a
 * plain read of what is already stored; none of them writes, and the test moves the fixture clock rather than any real time passing.
 */
class DashboardTest {
    private val f = StoreFixture()
    private val d get() = f.store.dashboard
    private val day = 24L * 3600 * 1000
    private val kolkataOffset = 19800L // +05:30, the fixture's zone

    /** Note [name] in [count] notes, the newest at [lastAt]; earlier ones a day apart before it. Returns the entity's name. */
    private fun noteAbout(name: String, count: Int, lastAt: Long) {
        repeat(count) { k ->
            val at = lastAt - k * day
            val id = f.note("a note", createdAt = at)
            f.store.graph.mention(id, "person", name, 0.9f, null, "test")
        }
    }

    @Test fun peopleComeBackMostRecentlyNotedFirst() {
        noteAbout("Ravi", 3, f.at(2026, 12, 10))
        noteAbout("Asha", 1, f.at(2026, 12, 9))
        noteAbout("Sam", 3, f.at(2026, 11, 1))

        val people = d.people(10)
        assertEquals(listOf("Ravi", "Asha", "Sam"), people.map { it.name })
        assertEquals(3, people.first { it.name == "Ravi" }.mentions)
        assertEquals(1, people.first { it.name == "Asha" }.mentions)
    }

    @Test fun quietPeopleAreTheOnesWhoMatterButHaveGoneSilent() {
        noteAbout("Ravi", 3, f.at(2026, 12, 10)) // noted often and recently -> not quiet
        noteAbout("Asha", 1, f.at(2026, 1, 1)) // long ago but only once -> below the bar
        noteAbout("Sam", 4, f.at(2026, 11, 1)) // noted often, last 40 days ago -> quiet
        noteAbout("Priya", 3, f.at(2026, 10, 1)) // noted often, last ~70 days ago -> quiet, longer silence

        val quiet = d.quietPeople(now = f.clock, staleMs = 21 * day, minMentions = 3, limit = 5)
        assertEquals(listOf("Priya", "Sam"), quiet.map { it.name }) // longest silence first
    }

    @Test fun newTodayCountsOnlyNotesFromToday() {
        f.note("older", createdAt = f.at(2026, 12, 10))
        f.note("one today")
        f.note("two today")
        assertEquals(2, d.newSince(f.at(2026, 12, 11, 0, 0)))
    }

    @Test fun onThisDayResurfacesTheMostRecentEarlierYear() {
        f.note("Jaipur with Ravi", createdAt = f.at(2025, 12, 11))
        f.note("Delhi trip", createdAt = f.at(2024, 12, 11))
        f.note("not the same day", createdAt = f.at(2025, 6, 1))
        f.note("today itself") // created at the fixture clock, 2026-12-11

        val hit = assertNotNull(d.onThisDay("12-11", f.at(2026, 12, 11, 0, 0), kolkataOffset))
        assertEquals("Jaipur with Ravi", hit.title)
        assertEquals(1, hit.yearsAgo)
        assertEquals(2, hit.sameDayCount) // the 2025 and 2024 notes, not today's and not June's
    }

    @Test fun onThisDayMatchesThePhonesLocalDayNotTheMachinesUtcDay() {
        // a note made just after local midnight: 2025-12-11 01:00 in the fixture's +05:30 zone is 2025-12-10 19:30 UTC.
        // its UTC calendar day is the 10th, its local day the 11th, so only applying the offset lands it on "12-11".
        f.note("just after midnight", createdAt = f.at(2025, 12, 11, 1, 0))
        val startOfToday = f.at(2026, 12, 11, 0, 0)

        // with the phone's offset it resurfaces today (12-11) ...
        val hit = assertNotNull(d.onThisDay("12-11", startOfToday, kolkataOffset))
        assertEquals("just after midnight", hit.title)
        // ... and the offset is doing real work: a machine on UTC (offset 0) would read the same note as the 10th,
        // so it must NOT appear for today (12-11) and MUST appear for 12-10 — this fails if offsetSeconds is dropped or ignored
        assertNull(d.onThisDay("12-11", startOfToday, 0L))
        assertNotNull(d.onThisDay("12-10", startOfToday, 0L))
    }

    @Test fun peopleAndQuietNeverCountSensitiveNotes() {
        // noted four times, but every mention is in a sensitive note: the person must not surface, and no timing is leaked
        noteAbout("Mallory", 4, f.at(2026, 11, 1))
        f.db.execute("UPDATE items SET sensitivity = ? WHERE id IN (SELECT src_id FROM links WHERE rel = 'mentions')", listOf(Sensitivity.SENSITIVE.wire))
        noteAbout("Ravi", 3, f.at(2026, 10, 1)) // an ordinary quiet person, for contrast

        assertEquals(listOf("Ravi"), d.people(10).map { it.name })
        assertEquals(listOf("Ravi"), d.quietPeople(now = f.clock, staleMs = 21 * day, minMentions = 3, limit = 5).map { it.name })
    }

    @Test fun newTodayNeverCountsASensitiveNote() {
        f.note("ordinary today")
        f.note("secret today")
        f.db.execute("UPDATE items SET sensitivity = ? WHERE text = ?", listOf(Sensitivity.SENSITIVE.wire, "secret today"))
        assertEquals(1, d.newSince(f.at(2026, 12, 11, 0, 0)))
    }

    @Test fun onThisDayNeverResurfacesASensitiveNote() {
        f.note("bank PIN", source = io.github.namanwtf.engram.core.model.CaptureSource.MANUAL, createdAt = f.at(2025, 12, 11))
        // force the one candidate to be sensitive, then confirm it is not offered
        f.db.execute("UPDATE items SET sensitivity = ? WHERE text = ?", listOf(Sensitivity.SENSITIVE.wire, "bank PIN"))
        assertNull(d.onThisDay("12-11", f.at(2026, 12, 11, 0, 0), kolkataOffset))
    }
}
