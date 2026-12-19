package io.github.namanwtf.engram.ui.home

import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.PromiseEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** D286: the grey line of a promise on Home: "By <time>" when due, "Added <day>" for a hand-written to-do, else "You said it <day>". */
class PromiseLineTest {
    private val item = Fakes.screenshot // kept a day before the to-do was written on it
    private val said = item.createdAt
    private val added = said + 86_400_000L

    private fun entry(state: UserState, due: Long? = null, createdAt: Long? = added, withItem: Boolean = true) = PromiseEntry(
        Commitment("c1", item.id, "mine", null, "call the plumber", due, "open", 1f, state, createdAt), if (withItem) item else null, null,
    )

    @Test fun aHandWrittenToDoSaysWhenItWasAdded() {
        assertEquals(PromiseLine.Added(added), PromiseLine.of(entry(UserState.KEPT)))
        // read without its own time: the capture's day is the best there is
        assertEquals(PromiseLine.Added(said), PromiseLine.of(entry(UserState.KEPT, createdAt = null)))
    }

    @Test fun aDueTimeWinsForEveryToDo() {
        assertEquals(PromiseLine.Due(added + 5), PromiseLine.of(entry(UserState.KEPT, due = added + 5)))
        assertEquals(PromiseLine.Due(added + 5), PromiseLine.of(entry(UserState.AUTO, due = added + 5)))
    }

    @Test fun aDueThatNamesADayIsShownAsTheDay() {
        val e = entry(UserState.AUTO, due = added + 5).let { it.copy(commitment = it.commitment.copy(dueDayOnly = true)) }
        assertEquals(PromiseLine.Due(added + 5, dayOnly = true), PromiseLine.of(e))
    }

    @Test fun aFoundOneSaysWhenItWasSaid() {
        for (s in listOf(UserState.AUTO, UserState.CONFIRMED, UserState.CORRECTED)) assertEquals(PromiseLine.Said(said), PromiseLine.of(entry(s)), s.name)
        assertNull(PromiseLine.of(entry(UserState.AUTO, withItem = false)), "no capture, no due time: no line")
    }
}
