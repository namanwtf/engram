package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Memory shows at most one suggestion, the most useful (D420, after D270): a stopped source, the backup words, then naming a place. */
class SuggestionPickTest {
    private fun pick(problem: Boolean = false, backup: Boolean = false, namePlace: Boolean = false) = pickSuggestion(problem, backup, namePlace)

    @Test fun nothingToSuggest() = assertNull(pick())

    @Test fun aProblemComesBeforeEverything() = assertEquals(Suggestion.PROBLEM, pick(problem = true, backup = true, namePlace = true))

    @Test fun theBackupWordsComeBeforeNamingAPlace() = assertEquals(Suggestion.BACKUP, pick(backup = true, namePlace = true))

    @Test fun namingAPlaceIsLast() = assertEquals(Suggestion.NAME_PLACE, pick(namePlace = true))
}
