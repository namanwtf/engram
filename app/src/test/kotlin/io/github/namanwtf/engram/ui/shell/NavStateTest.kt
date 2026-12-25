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
        val n = NavState(Dest.MEMORY, listOf(Detail.Note("n1"), Detail.Item("i1")))
        val back = restore(save(n))!!
        assertEquals(Dest.MEMORY, back.dest)
        assertEquals(listOf(Detail.Note("n1"), Detail.Item("i1")), back.stack.toList())
        assertEquals(Detail.Item("i1"), back.top)
    }

    @Test fun everyDestinationRoundTrips() {
        for (d in Dest.entries) assertEquals(d, restore(save(NavState(d, emptyList())))!!.dest)
    }

    @Test fun onlyIdsAreSaved() {
        val saved = save(NavState(Dest.MEMORY, listOf(Detail.Item("abc"), Detail.Item("def")))) as List<*>
        assertEquals(listOf("MEMORY", "i:abc", "i:def"), saved)
    }

    @Test fun idsThatLookLikeOurEncodingSurvive() {
        // an id with a colon or the other prefix inside must come back as it went in
        val n = NavState(Dest.MEMORY, listOf(Detail.Item("p:odd"), Detail.Item("i:odd:2")))
        assertEquals(listOf<Detail>(Detail.Item("p:odd"), Detail.Item("i:odd:2")), restore(save(n))!!.stack.toList())
    }

    @Test fun aPlaceSavedOnAPageThatIsGoneComesBackOnWhatItWasOpenedFrom() {
        // D340: a person, the open loops and a day were saved as "p:", "l:" and "d:"; they are dropped, what they were opened from stays
        assertEquals(listOf<Detail>(Detail.Item("i1")), restore(listOf("MEMORY", "i:i1", "p:p1"))!!.stack.toList())
        assertEquals(listOf<Detail>(Detail.Item("i1")), restore(listOf("MEMORY", "d:2026-12-11", "i:i1", "l:"))!!.stack.toList())
        // on its own, Memory with nothing open
        val alone = restore(listOf("MEMORY", "d:2026-12-11:e1"))!!
        assertEquals(Dest.MEMORY, alone.dest)
        assertTrue(alone.stack.isEmpty())
        for (gone in listOf("p:p1", "l:", "d:2026-12-11", "d:2026-12-11:e1")) assertNull(decodeDetail(gone), gone)
    }

    @Test fun theBriefAndExtrasAreStillGoneButHomeIsBack() {
        // D420 dropped the brief ("b:"), What matters, the briefs page and Extras; D445 brings Home back as a destination, so a
        // place saved on Home now opens Home again (with the dropped brief detail left off), and the dropped Settings pages stay gone
        val home = restore(listOf("HOME", "b:morning:2026-12-11", "i:i1"))!!
        assertEquals(Dest.HOME, home.dest)
        assertEquals(listOf<Detail>(Detail.Item("i1")), home.stack.toList())
        val settings = restore(listOf("SETTINGS", "s:EXTRAS", "s:MATTERS", "s:BRIEFS", "s:BACKUP"))!!
        assertEquals(Dest.SETTINGS, settings.dest)
        assertEquals(listOf<Detail>(Detail.Settings(SettingsPage.BACKUP)), settings.stack.toList())
        for (gone in listOf("b:", "b:night:2026-12-11", "s:EXTRAS", "s:MATTERS", "s:BRIEFS")) assertNull(decodeDetail(gone), gone)
    }

    @Test fun aNoteRoundTripsAndBackClosesIt() {
        // D419: a note opened from Memory; only the note's id is saved
        val n = NavState(Dest.MEMORY, listOf(Detail.Note("n1")))
        assertEquals(listOf("MEMORY", "n:n1"), save(n))
        val back = restore(save(n))!!
        assertEquals(Dest.MEMORY, back.dest)
        assertEquals(listOf<Detail>(Detail.Note("n1")), back.stack.toList())
        assertNull(decodeDetail("n:"), "a note with no id is dropped")
        assertTrue(back.back(), "back closes the note")
        assertEquals(Dest.MEMORY, back.dest)
        assertTrue(back.back(), "Notes is not the start screen: back leaves it for Home")
        assertEquals(Dest.HOME, back.dest)
        assertEquals(false, back.back(), "Home is the start screen: nothing left to go back to")
        val opened = NavState(Dest.SETTINGS, listOf(Detail.Settings(SettingsPage.BACKUP)))
        opened.openMemory()
        assertEquals(Dest.MEMORY, opened.dest)
        assertTrue(opened.stack.isEmpty())
    }

    @Test fun aNotesCapturePageOpensOverItAndBackLandsOnTheNote() {
        // D420: "All details" on a note is the bridge to the capture page (sensitivity, to-dos, voice, Edit, corrections)
        val n = NavState(Dest.MEMORY, emptyList())
        n.select(Detail.Note("n1"))
        n.openDetails("n1")
        assertEquals(Dest.MEMORY, n.dest)
        assertEquals(listOf<Detail>(Detail.Note("n1"), Detail.Item("n1")), n.stack.toList())
        assertEquals(Detail.Item("n1"), n.top)
        n.openDetails("n1") // a second tap does not stack it twice
        assertEquals(2, n.stack.size)
        assertEquals(listOf("MEMORY", "n:n1", "i:n1"), save(n), "the place survives a restart, ids only")
        assertEquals(listOf<Detail>(Detail.Note("n1"), Detail.Item("n1")), restore(save(n))!!.stack.toList())
        assertTrue(n.back(), "back closes the capture page")
        assertEquals(Detail.Note("n1"), n.top, "and lands on the note")
        assertTrue(n.back())
        assertTrue(n.stack.isEmpty())
        assertEquals(Dest.MEMORY, n.dest)
    }

    @Test fun forgettingFromANotesCapturePageLandsOnMemory() {
        // D422: the capture page opened over its note; forgetting there closes both, not just the page (the note is gone too)
        val n = NavState(Dest.MEMORY, emptyList())
        n.select(Detail.Note("n1"))
        n.openDetails("n1")
        n.forgotten("n1")
        assertTrue(n.stack.isEmpty())
        assertEquals(Dest.MEMORY, n.dest)
        // a capture opened from another keeps what it was opened from
        val two = NavState(Dest.MEMORY, listOf(Detail.Item("a"), Detail.Item("b")))
        two.forgotten("b")
        assertEquals(listOf<Detail>(Detail.Item("a")), two.stack.toList())
        // and an id that is not open changes nothing
        two.forgotten("zzz")
        assertEquals(listOf<Detail>(Detail.Item("a")), two.stack.toList())
    }

    @Test fun aPlaceSavedOnScreenshotsComesBackOnSources() {
        // D422: the screenshots page folded into Sources
        assertEquals(Detail.Settings(SettingsPage.SOURCES), decodeDetail("s:SCREENSHOTS"))
        assertEquals(listOf<Detail>(Detail.Settings(SettingsPage.SOURCES)), restore(listOf("SETTINGS", "s:SCREENSHOTS"))!!.stack.toList())
        assertEquals(SettingsPage.LINK, SettingsPage.parse("LINK"))
        assertNull(SettingsPage.parse("NOPE"))
    }

    @Test fun malformedDetailsAreDroppedNotFatal() {
        val back = restore(listOf("SETTINGS", "i:", "p:", "x:1", "", "s:", "s:NOPE", "i:ok", "nonsense", "i:also-ok", "s:BACKUP"))!!
        assertEquals(Dest.SETTINGS, back.dest)
        assertEquals(listOf(Detail.Item("ok"), Detail.Item("also-ok"), Detail.Settings(SettingsPage.BACKUP)), back.stack.toList())
    }

    @Test fun anUnknownDestinationFallsBackToHome() {
        // saved by another version of the app, or damaged
        assertEquals(Dest.HOME, restore(listOf("INBOX_V2", "i:1"))!!.dest)
        // the 0.1.0 tabs and the Lock page's old name are gone destinations: a place saved on one falls back to Home (D445)
        for (old in listOf("TIMELINE", "SEARCH", "PRIVACY")) assertEquals(Dest.HOME, restore(listOf(old))!!.dest)
        // the name must match exactly: a lower-case "memory" is not the MEMORY destination
        assertEquals(Dest.HOME, restore(listOf("memory"))!!.dest)
        // Home and People are real destinations again (D445), so a place saved on one comes back there
        assertEquals(Dest.HOME, restore(listOf("HOME"))!!.dest)
        assertEquals(Dest.PEOPLE, restore(listOf("PEOPLE"))!!.dest)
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
        assertNull(runCatching { restore("MEMORY") }.getOrNull())
    }

    @Test fun movesBetweenDestinationsAndDetails() {
        val n = NavState(Dest.MEMORY, emptyList())
        n.select(Detail.Item("a"))
        n.push(Detail.Settings(SettingsPage.BACKUP))
        n.push(Detail.Settings(SettingsPage.BACKUP)) // the same thing twice is not stacked twice
        assertEquals(2, n.stack.size)
        assertTrue(n.back())
        assertEquals(Detail.Item("a"), n.top)
        n.go(Dest.SETTINGS)
        assertTrue(n.stack.isEmpty())
        assertEquals(Dest.SETTINGS, n.dest)
        assertTrue(n.back(), "back from any other tab leaves it for Home (D445)")
        assertEquals(Dest.HOME, n.dest)
        assertEquals(false, n.back())
    }

    @Test fun aPlaceSavedOnTheLockPageComesBackOnLockAndSecurity() {
        // D423: the Lock page folded into Lock and security, which keeps the old page's saved name, PRIVACY
        assertEquals(Detail.Settings(SettingsPage.PRIVACY), decodeDetail("s:LOCK"))
        assertEquals(listOf<Detail>(Detail.Settings(SettingsPage.PRIVACY)), restore(listOf("SETTINGS", "s:LOCK"))!!.stack.toList())
        assertEquals(Detail.Settings(SettingsPage.FORGET_DATES), decodeDetail("s:FORGET_DATES"))
        assertEquals(Detail.Settings(SettingsPage.ABOUT), decodeDetail("s:ABOUT"))
    }

    @Test fun settingsPagesRoundTripAndOpenFromAnywhere() {
        for (p in SettingsPage.entries) {
            val back = restore(save(NavState(Dest.SETTINGS, listOf(Detail.Settings(p)))))!!
            assertEquals(listOf<Detail>(Detail.Settings(p)), back.stack.toList())
        }
        val n = NavState(Dest.MEMORY, listOf(Detail.Item("a")))
        n.openSettings(SettingsPage.BACKUP)
        assertEquals(Dest.SETTINGS, n.dest)
        assertEquals(Detail.Settings(SettingsPage.BACKUP), n.top)
        assertTrue(n.back()); assertEquals(Dest.SETTINGS, n.dest)
        assertTrue(n.back()); assertEquals(Dest.HOME, n.dest) // back from Settings with nothing open leaves it for Home (D445)
        n.openItem("r1") // a jump to a capture page
        assertEquals(Dest.MEMORY, n.dest)
        assertEquals(listOf<Detail>(Detail.Item("r1")), n.stack.toList())
    }
}
