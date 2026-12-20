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
        val n = NavState(Dest.HOME, listOf(Detail.Brief(), Detail.Item("i1")))
        val back = restore(save(n))!!
        assertEquals(Dest.HOME, back.dest)
        assertEquals(listOf(Detail.Brief(), Detail.Item("i1")), back.stack.toList())
        assertEquals(Detail.Item("i1"), back.top)
    }

    @Test fun everyDestinationRoundTrips() {
        for (d in Dest.entries) assertEquals(d, restore(save(NavState(d, emptyList())))!!.dest)
    }

    @Test fun onlyIdsAreSaved() {
        val saved = save(NavState(Dest.HOME, listOf(Detail.Item("abc"), Detail.Item("def")))) as List<*>
        assertEquals(listOf("HOME", "i:abc", "i:def"), saved)
    }

    @Test fun idsThatLookLikeOurEncodingSurvive() {
        // an id with a colon or the other prefix inside must come back as it went in
        val n = NavState(Dest.HOME, listOf(Detail.Item("p:odd"), Detail.Item("i:odd:2")))
        assertEquals(listOf<Detail>(Detail.Item("p:odd"), Detail.Item("i:odd:2")), restore(save(n))!!.stack.toList())
    }

    @Test fun aPlaceSavedOnAPageThatIsGoneComesBackOnWhatItWasOpenedFrom() {
        // D340: a person, the open loops and a day were saved as "p:", "l:" and "d:"; they are dropped, what they were opened from stays
        assertEquals(listOf<Detail>(Detail.Item("i1")), restore(listOf("HOME", "i:i1", "p:p1"))!!.stack.toList())
        assertEquals(listOf<Detail>(Detail.Item("i1")), restore(listOf("HOME", "d:2026-12-11", "i:i1", "l:"))!!.stack.toList())
        // on its own, Home with nothing open
        val home = restore(listOf("HOME", "d:2026-12-11:e1"))!!
        assertEquals(Dest.HOME, home.dest)
        assertTrue(home.stack.isEmpty())
        for (gone in listOf("p:p1", "l:", "d:2026-12-11", "d:2026-12-11:e1")) assertNull(decodeDetail(gone), gone)
    }

    @Test fun theMemoryScreenAndANoteRoundTripAndBackLeadsHome() {
        // D419: the Memory screen beside Home, a note opened from it; only the note's id is saved
        val n = NavState(Dest.MEMORY, listOf(Detail.Note("n1")))
        assertEquals(listOf("MEMORY", "n:n1"), save(n))
        val back = restore(save(n))!!
        assertEquals(Dest.MEMORY, back.dest)
        assertEquals(listOf<Detail>(Detail.Note("n1")), back.stack.toList())
        assertNull(decodeDetail("n:"), "a note with no id is dropped")
        assertTrue(back.back(), "back closes the note")
        assertEquals(Dest.MEMORY, back.dest)
        assertTrue(back.back(), "then back leaves Memory")
        assertEquals(Dest.HOME, back.dest)
        val opened = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.EXTRAS)))
        opened.openMemory()
        assertEquals(Dest.MEMORY, opened.dest)
        assertTrue(opened.stack.isEmpty())
    }

    @Test fun malformedDetailsAreDroppedNotFatal() {
        val back = restore(listOf("SETTINGS", "i:", "p:", "x:1", "", "s:", "s:NOPE", "i:ok", "nonsense", "i:also-ok", "s:BACKUP"))!!
        assertEquals(Dest.SETTINGS, back.dest)
        assertEquals(listOf(Detail.Item("ok"), Detail.Item("also-ok"), Detail.Settings(SettingsPage.BACKUP)), back.stack.toList())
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
        n.push(Detail.Settings(SettingsPage.BACKUP))
        n.push(Detail.Settings(SettingsPage.BACKUP)) // the same thing twice is not stacked twice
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

    private val d1 = java.time.LocalDate.of(2026, 12, 11)

    @Test fun homeClosesWhateverIsOpen() {
        val n = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.BACKUP)))
        n.home()
        assertEquals(Dest.HOME, n.dest)
        assertTrue(n.stack.isEmpty())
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
