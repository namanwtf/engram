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
}
