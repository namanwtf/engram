package io.github.namanwtf.engram.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The saved-state round trip for the reminder detail a notification tap opens (D469), alongside the notes and Settings pages. */
class NavStateTest {

    @Test fun aNudgeEncodesAndDecodesByItsId() {
        val d: Detail = Detail.Nudge("nd_abc123")
        assertEquals("g:nd_abc123", d.encode())
        assertEquals(Detail.Nudge("nd_abc123"), decodeDetail("g:nd_abc123"))
    }

    @Test fun anEmptyOrMalformedNudgeIsDropped() {
        assertNull(decodeDetail("g:"))
        assertNull(decodeDetail("g"))
    }

    @Test fun theNoteWebEncodesAndDecodesAsItsOwnDestination() {
        val d: Detail = Detail.Graph
        assertEquals("w", d.encode())
        assertEquals(Detail.Graph, decodeDetail("w"))
        // its lone "w" must not be read as the nudge prefix or anything else
        assertNull(decodeDetail("w:"))
    }

    @Test fun theStackSurvivesSaveAndRestoreWithTheNoteWebOnTop() {
        val nav = NavState(Dest.MEMORY, listOf(Detail.Note("n1"), Detail.Graph))
        @Suppress("UNCHECKED_CAST")
        val saved = with(NavState.Saver) { TestScope.save(nav) } as List<Any>
        val restored = NavState.Saver.restore(saved)!!
        assertEquals(Dest.MEMORY, restored.dest)
        assertEquals(listOf(Detail.Note("n1"), Detail.Graph), restored.stack.toList())
    }

    @Test fun theStackSurvivesSaveAndRestoreWithANudgeOnTop() {
        val nav = NavState(Dest.HOME, listOf(Detail.Note("n1"), Detail.Nudge("g1")))
        @Suppress("UNCHECKED_CAST")
        val saved = with(NavState.Saver) { TestScope.save(nav) } as List<Any>
        val restored = NavState.Saver.restore(saved)!!
        assertEquals(Dest.HOME, restored.dest)
        assertEquals(listOf(Detail.Note("n1"), Detail.Nudge("g1")), restored.stack.toList())
    }

    @Test fun openNudgeLandsOverHome() {
        val nav = NavState(Dest.SETTINGS, listOf(Detail.Settings(io.github.namanwtf.engram.ui.settings.SettingsPage.entries.first())))
        nav.openNudge("g9")
        assertEquals(Dest.HOME, nav.dest)
        assertEquals(Detail.Nudge("g9"), nav.top)
        assertTrue(nav.stack.size == 1)
    }

    @Test fun backClosesTheNudgeThenLeavesForHome() {
        val nav = NavState(Dest.HOME, listOf(Detail.Nudge("g1")))
        assertTrue(nav.back()) // closes the nudge
        assertNull(nav.top)
    }

    /** A tiny SaverScope so the test can call the Saver's save lambda off composition. */
    private object TestScope : androidx.compose.runtime.saveable.SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }
}
