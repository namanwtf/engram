package io.github.namanwtf.engram.ui.shell

import androidx.compose.runtime.saveable.SaverScope
import io.github.namanwtf.engram.ui.settings.SettingsPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavStateTest {
    private val scope = SaverScope { true }

    private fun save(n: NavState): Any = with(NavState.Saver) { scope.save(n)!! }
    private fun restore(saved: Any): NavState? = NavState.Saver.restore(saved)

    @Test fun aPlaceSurvivesSavingAndRestoring() {
        val n = NavState(Dest.HOME, listOf(Detail.Person("p1"), Detail.Item("i1")))
        val back = restore(save(n))!!
        assertEquals(Dest.HOME, back.dest)
        assertEquals(listOf<Detail>(Detail.Person("p1"), Detail.Item("i1")), back.stack.toList())
        assertEquals(Detail.Item("i1"), back.top)
    }

    @Test fun everyDestinationRoundTrips() {
        for (d in Dest.entries) assertEquals(d, restore(save(NavState(d, emptyList())))!!.dest)
    }

    @Test fun onlyIdsAreSaved() {
        val saved = save(NavState(Dest.HOME, listOf(Detail.Item("abc"), Detail.Person("def")))) as List<*>
        assertEquals(listOf("HOME", "i:abc", "p:def"), saved)
    }

    @Test fun idsThatLookLikeOurEncodingSurvive() {
        // an id with a colon or the other prefix inside must come back as it went in
        val n = NavState(Dest.HOME, listOf(Detail.Item("p:odd"), Detail.Person("i:odd:2")))
        assertEquals(listOf<Detail>(Detail.Item("p:odd"), Detail.Person("i:odd:2")), restore(save(n))!!.stack.toList())
    }

    @Test fun theOpenLoopsScreenRoundTrips() {
        val n = NavState(Dest.HOME, listOf(Detail.Loops, Detail.Person("p1")))
        assertEquals(listOf("HOME", "l:", "p:p1"), save(n))
        assertEquals(listOf(Detail.Loops, Detail.Person("p1")), restore(save(n))!!.stack.toList())
        // "l:" with anything after it is not ours
        assertEquals(listOf<Detail>(), restore(listOf("HOME", "l:x", "l"))!!.stack.toList())
    }

    @Test fun malformedDetailsAreDroppedNotFatal() {
        val back = restore(listOf("SETTINGS", "i:", "p:", "x:1", "", "s:", "s:NOPE", "i:ok", "nonsense", "p:also-ok", "s:BACKUP"))!!
        assertEquals(Dest.SETTINGS, back.dest)
        assertEquals(listOf(Detail.Item("ok"), Detail.Person("also-ok"), Detail.Settings(SettingsPage.BACKUP)), back.stack.toList())
    }

    @Test fun anUnknownDestinationFallsBackToHome() {
        // saved by another version of the app, or damaged
        assertEquals(Dest.HOME, restore(listOf("INBOX_V2", "i:1"))!!.dest)
        // the tabs of 0.1.0 are gone: a place saved there opens Home
        for (old in listOf("TIMELINE", "SEARCH", "PEOPLE", "PRIVACY")) assertEquals(Dest.HOME, restore(listOf(old))!!.dest)
        assertEquals(Dest.HOME, restore(listOf("home"))!!.dest)
    }

    @Test fun anEmptyOrWrongTypedStateDoesNotThrow() {
        val empty = restore(emptyList<Any>())
        assertNotNull(empty)
        assertEquals(Dest.HOME, empty.dest)
        assertTrue(empty.stack.isEmpty())
        val odd = restore(listOf(42, "SETTINGS", 7L, "i:9"))!!
        assertEquals(Dest.SETTINGS, odd.dest)
        assertEquals(listOf<Detail>(Detail.Item("9")), odd.stack.toList())
    }

    @Test fun anythingThatIsNotAListCannotBeRestored() {
        assertNull(runCatching { restore("HOME") }.getOrNull())
    }

    @Test fun movesBetweenDestinationsAndDetails() {
        val n = NavState(Dest.HOME, emptyList())
        n.select(Detail.Item("a"))
        n.push(Detail.Person("b"))
        n.push(Detail.Person("b")) // the same thing twice is not stacked twice
        assertEquals(2, n.stack.size)
        assertTrue(n.back())
        assertEquals(Detail.Item("a"), n.top)
        n.go(Dest.SETTINGS)
        assertTrue(n.stack.isEmpty())
        assertEquals(Dest.SETTINGS, n.dest)
        assertTrue(n.back(), "back from Settings goes Home")
        assertEquals(Dest.HOME, n.dest)
        assertEquals(false, n.back())
    }

    @Test fun settingsPagesRoundTripAndOpenFromAnywhere() {
        for (p in SettingsPage.entries) {
            val back = restore(save(NavState(Dest.SETTINGS, listOf(Detail.Settings(p)))))!!
            assertEquals(listOf<Detail>(Detail.Settings(p)), back.stack.toList())
        }
        val n = NavState(Dest.HOME, listOf(Detail.Item("a")))
        n.openSettings(SettingsPage.BACKUP)
        assertEquals(Dest.SETTINGS, n.dest)
        assertEquals(Detail.Settings(SettingsPage.BACKUP), n.top)
        assertTrue(n.back()); assertEquals(Dest.SETTINGS, n.dest)
        assertTrue(n.back()); assertEquals(Dest.HOME, n.dest)
        n.openItem("r1") // a tapped reminder
        assertEquals(Dest.HOME, n.dest)
        assertEquals(listOf<Detail>(Detail.Item("r1")), n.stack.toList())
    }

    // ---- the Day page (D153) ----

    private val d1 = java.time.LocalDate.of(2026, 12, 11)
    private val d2 = d1.plusDays(1)

    @Test fun aDaySurvivesSavingAndABadDateIsDropped() {
        val n = NavState(Dest.HOME, listOf(Detail.Item("i1"), Detail.Day(d1)))
        assertEquals(listOf("HOME", "i:i1", "d:2026-12-11"), save(n))
        assertEquals(listOf<Detail>(Detail.Item("i1"), Detail.Day(d1)), restore(save(n))!!.stack.toList())
        assertNull(decodeDetail("d:"))
        assertNull(decodeDetail("d:2026-13-40"))
        assertNull(decodeDetail("d:yesterday"))
    }

    @Test fun aDayOpenedFromAMemoryShowsBesideItAndBackReturnsToIt() {
        val n = NavState(Dest.HOME, listOf(Detail.Item("i1")))
        n.openDay(d1)
        assertEquals(Detail.Day(d1), n.day)
        assertEquals(Detail.Day(d1), n.top)
        // wide screen: the day in the list's place, the memory it came from beside it; back closes the day, not the memory
        assertEquals(Detail.Item("i1"), n.besideDay)
        assertEquals(false, n.besideDayCloses)
        assertTrue(n.back())
        assertNull(n.day)
        assertEquals(Detail.Item("i1"), n.top)
    }

    @Test fun whatIsPickedInADayOpensBesideItAndMovingDayClosesIt() {
        val n = NavState(Dest.HOME, emptyList())
        n.openDay(d1)
        assertNull(n.besideDay)
        n.openFromDay(Detail.Item("a"))
        n.openFromDay(Detail.Item("b")) // replaces "a": one thing beside the day at a time
        assertEquals(listOf<Detail>(Detail.Day(d1), Detail.Item("b")), n.stack.toList())
        assertEquals(Detail.Item("b"), n.besideDay)
        assertTrue(n.besideDayCloses)
        n.push(Detail.Person("p")) // a person from that memory stacks over it, still beside the day
        assertEquals(Detail.Person("p"), n.besideDay)
        n.moveDay(d2)
        assertEquals(listOf<Detail>(Detail.Day(d2)), n.stack.toList())
        n.openDay(d1) // a date tapped while a day is on top: the same place, another day
        assertEquals(listOf<Detail>(Detail.Day(d1)), n.stack.toList())
    }

    @Test fun aDayFromSettingsLandsOnHome() {
        val n = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.entries.first())))
        n.openDay(d1)
        assertEquals(Dest.HOME, n.dest)
        assertEquals(listOf<Detail>(Detail.Day(d1)), n.stack.toList())
        assertNull(n.besideDay)
    }

    @Test fun theDaysFilterIsKeptAndOnlyItsIdIsSaved() {
        val n = NavState(Dest.HOME, listOf(Detail.Day(d1)))
        n.openFromDay(Detail.Item("a"))
        n.filterDay("ravi kumar", "e1")
        assertEquals(Detail.Day(d1, "ravi kumar", "e1"), n.day)
        assertEquals(Detail.Item("a"), n.top, "filtering keeps what is open beside the day")
        // a name is memory text: only the graph id goes into saved state, and the day finds the person again by it
        assertEquals(listOf("HOME", "d:2026-12-11:e1", "i:a"), save(n))
        assertEquals(Detail.Day(d1, personId = "e1"), restore(save(n))!!.day)
        n.filterDay("asha", null) // a name only on a call: kept while the app runs, not saved
        assertEquals(listOf("HOME", "d:2026-12-11", "i:a"), save(n))
        n.filterDay(null, "ignored")
        assertEquals(Detail.Day(d1), n.day)
        n.filterDay("ravi kumar", "e1")
        n.moveDay(d2) // another day starts with everyone
        assertEquals(Detail.Day(d2), n.day)
    }

    @Test fun theSameDayIsNotOpenedTwice() {
        val n = NavState(Dest.HOME, emptyList())
        n.openDay(d1)
        n.openFromDay(Detail.Item("a"))
        n.openDay(d1) // the memory's date is the day it was opened from: back to that day
        assertEquals(listOf<Detail>(Detail.Day(d1)), n.stack.toList())
        n.openFromDay(Detail.Item("a"))
        n.openDay(d2) // another date: a day over the memory, back returns to it
        assertEquals(listOf<Detail>(Detail.Day(d1), Detail.Item("a"), Detail.Day(d2)), n.stack.toList())
    }

    @Test fun theBriefOpensOnHomeAndOnlyItsKindAndDateAreSaved() {
        val n = NavState(Dest.SETTINGS, listOf(Detail.Settings(io.github.namanwtf.engram.ui.settings.SettingsPage.BRIEFS)))
        n.openBrief()
        assertEquals(Dest.HOME, n.dest)
        assertEquals(listOf<Detail>(Detail.Brief()), n.stack.toList())
        n.openBrief(Detail.Brief("night", d1)) // the switch replaces it, back still leaves it
        assertEquals(listOf<Detail>(Detail.Brief("night", d1)), n.stack.toList())
        n.push(Detail.Item("a"))
        assertEquals(listOf("HOME", "b:night:2026-12-11", "i:a"), save(n))
        assertEquals(listOf<Detail>(Detail.Brief("night", d1), Detail.Item("a")), restore(save(n))!!.stack.toList())
        assertEquals(Detail.Brief(), decodeDetail("b:"))
        assertEquals(Detail.Brief(), decodeDetail("b:evening:2026-12-11"))
    }

    // ---- the extras (D304) --------------------------------------------------------------------------------------------------------

    private val off = NavGate(briefs = false, matters = false)

    @Test fun aBriefNotificationOpensHomeWhileTheBriefsAreOff() {
        val n = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.BACKUP)))
        n.openBrief(Detail.Brief("morning", d1), off)
        assertEquals(Dest.HOME, n.dest)
        assertTrue(n.stack.isEmpty())
        n.openBrief(Detail.Brief("morning", d1), NavGate.ALL)
        assertEquals(Detail.Brief("morning", d1), n.top)
    }

    @Test fun aPageOfAnExtraThatIsOffOpensHome() {
        for (page in listOf(SettingsPage.BRIEFS, SettingsPage.MATTERS)) {
            val n = NavState(Dest.HOME, listOf(Detail.Item("a")))
            n.openSettings(page, off)
            assertEquals(Dest.HOME, n.dest, page.name)
            assertTrue(n.stack.isEmpty(), page.name)
        }
        val n = NavState(Dest.HOME, emptyList())
        n.openSettings(SettingsPage.SCREENSHOTS, off)
        assertEquals(Dest.SETTINGS, n.dest, "the other pages open as before")
        assertEquals(Detail.Settings(SettingsPage.SCREENSHOTS), n.top)
        n.openSettings(SettingsPage.MATTERS, NavGate(briefs = false, matters = true))
        assertEquals(Detail.Settings(SettingsPage.MATTERS), n.top, "each extra on its own")
    }

    @Test fun aRestoredPlaceLosesThePagesOfAnExtraThatIsOff() {
        val saved = save(NavState(Dest.HOME, listOf(Detail.Item("a"), Detail.Brief("night", d1), Detail.Item("b"))))
        val n = restore(saved)!!
        n.drop(off)
        assertEquals(listOf<Detail>(Detail.Item("a"), Detail.Item("b")), n.stack.toList())
        val s = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.EXTRAS), Detail.Settings(SettingsPage.MATTERS)))
        s.drop(NavGate(briefs = true, matters = false))
        assertEquals(listOf<Detail>(Detail.Settings(SettingsPage.EXTRAS)), s.stack.toList(), "back on Extras after turning it off")
        s.drop(NavGate.ALL)
        assertEquals(1, s.stack.size)
    }
}
