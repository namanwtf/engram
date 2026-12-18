package io.github.namanwtf.engram.shots

import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.shell.Detail
import io.github.namanwtf.engram.ui.shell.Dest
import io.github.namanwtf.engram.ui.shell.NavState
import io.github.namanwtf.engram.ui.shell.decodeDetail
import io.github.namanwtf.engram.ui.shell.encode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D190: the route the night review links to opens the review, and the review is not one of the pages listed in Settings. */
class OldScreenshotsRouteTest {
    @Test fun theRouteIsTheReviewPage() {
        val nav = NavState(Dest.HOME, emptyList())
        nav.openSettings(OldScreenshots.PAGE)
        assertEquals(Dest.SETTINGS, nav.dest)
        assertEquals(Detail.Settings(SettingsPage.OLD_SCREENSHOTS), nav.top)
        assertEquals(OldScreenshots.ROUTE, Detail.Settings(OldScreenshots.PAGE).encode())
        assertEquals(Detail.Settings(SettingsPage.OLD_SCREENSHOTS), decodeDetail(OldScreenshots.ROUTE))
    }

    @Test fun theReviewIsReachedFromScreenshotsNotListedOnItsOwn() {
        assertFalse(SettingsPage.OLD_SCREENSHOTS.listed)
        assertTrue(SettingsPage.SCREENSHOTS.listed)
        // the list's rows are exactly its groups' pages (D303): the review is none of them
        assertEquals(SettingsPage.entries.filter { it.listed }.toSet(), io.github.namanwtf.engram.ui.settings.SettingsGroups.flatMap { it.second }.toSet())
        assertFalse(io.github.namanwtf.engram.ui.settings.SettingsGroups.any { SettingsPage.OLD_SCREENSHOTS in it.second })
    }
}
