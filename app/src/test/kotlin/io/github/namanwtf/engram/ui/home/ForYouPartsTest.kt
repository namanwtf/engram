package io.github.namanwtf.engram.ui.home

import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.PromiseEntry
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The headline of For you counts exactly what its sections show (D202): each row once, in the fragment of its own section. */
class ForYouPartsTest {
    private val day = 86_400_000L
    private val today = LocalDate.of(2026, 12, 11)

    @BeforeTest fun clock() { Format.clock = Fakes.clock }

    private fun assertCountsMatchSections(p: ForYouParts) {
        assertEquals(p.todayRows + p.needsRows, p.replies + p.todo, "replies owed and things to do are the rows of TODAY and NEEDS YOU")
        assertEquals(p.comingRows, p.coming, "things coming up are the cards of COMING UP")
    }

    @Test fun theScreenshotDataCountsWhatIsShown() {
        val p = ForYouParts(HomeState(loaded = true, cards = Fakes.cards, dates = Fakes.dates, promises = Fakes.promises), today)
        assertEquals(1, p.replies)
        assertEquals(1, p.todo)
        assertEquals(2, p.coming, "the trip and tomorrow's date")
        assertCountsMatchSections(p)
    }

    @Test fun aDateTodayIsUnderTodayAndNotCountedAsComingUp() {
        val dateToday = DateEntry(Fakes.hindi, Fakes.today + 15 * 3_600_000L, Fakes.hindi.createdAt)
        val dateLater = DateEntry(Fakes.flight, Fakes.today + 2 * day, Fakes.flight.createdAt)
        val dueToday = PromiseEntry(Fakes.promises[0].commitment.copy(id = "k2", dueAt = Fakes.today + 20 * 3_600_000L, state = "open", userState = UserState.AUTO), Fakes.promise, null)
        val state = HomeState(loaded = true, cards = Fakes.cards, dates = listOf(dateToday, dateLater), promises = Fakes.promises + dueToday)
        val p = ForYouParts(state, today)
        assertEquals(listOf(dateToday), p.datesToday)
        assertEquals(listOf(dueToday), p.promisesToday)
        assertEquals(2, p.todayRows)
        assertEquals(2, p.needsRows, "the reply card and the promise due next week")
        assertEquals(2, p.comingRows, "the trip and the date in two days")
        assertEquals(1, p.replies)
        assertEquals(3, p.todo, "today's date, the promise due today and the one due next week")
        assertEquals(2, p.coming)
        assertCountsMatchSections(p)
    }

    @Test fun nothingWaitingCountsNothing() {
        val p = ForYouParts(HomeState(loaded = true), today)
        assertEquals(0, p.replies + p.todo + p.coming)
        assertCountsMatchSections(p)
    }
}
