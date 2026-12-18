package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** For you shows at most one suggestion, the most useful (D270): a stopped source, the backup words, setup, old screenshots, then the rest. */
class SuggestionPickTest {
    private fun pick(
        problem: Boolean = false, backup: Boolean = false, setup: Boolean = false, oldShots: Boolean = false, namePlace: Boolean = false, matters: Boolean = false,
    ) = pickSuggestion(problem, backup, setup, oldShots, namePlace, matters)

    @Test fun nothingToSuggest() = assertNull(pick())

    @Test fun aProblemComesBeforeEverything() =
        assertEquals(Suggestion.PROBLEM, pick(problem = true, backup = true, setup = true, oldShots = true, namePlace = true, matters = true))

    @Test fun theBackupWordsComeBeforeSetup() = assertEquals(Suggestion.BACKUP, pick(backup = true, setup = true, oldShots = true, matters = true))

    @Test fun setupComesBeforeOldScreenshots() = assertEquals(Suggestion.SETUP, pick(setup = true, oldShots = true, namePlace = true))

    @Test fun oldScreenshotsComeBeforeNamingAPlace() = assertEquals(Suggestion.OLD_SHOTS, pick(oldShots = true, namePlace = true, matters = true))

    @Test fun namingAPlaceComesBeforeWhatMatters() = assertEquals(Suggestion.NAME_PLACE, pick(namePlace = true, matters = true))

    @Test fun whatMattersIsLast() = assertEquals(Suggestion.MATTERS, pick(matters = true))
}
