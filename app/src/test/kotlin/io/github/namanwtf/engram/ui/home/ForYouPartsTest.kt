package io.github.namanwtf.engram.ui.home

import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.screens.Fakes
import io.github.namanwtf.engram.ui.state.DateEntry
import io.github.namanwtf.engram.ui.state.HomeState
import io.github.namanwtf.engram.ui.state.PromiseEntry
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The headline of For you counts what its sections hold (D270): "tasks" are all the tasks of TASKS, also those behind "N more" past the
 * first five, "events" the cards of EVENTS, each counted once; only the cards ranked below the line (later) are not counted.
 */
class ForYouPartsTest {
    private val hour = 3_600_000L
    private val day = 24 * hour

    @BeforeTest fun clock() { Format.clock = Fakes.clock }

    @Test fun theScreenshotDataCountsWhatIsShown() {
        val p = ForYouParts(HomeState(loaded = true, cards = Fakes.cards, dates = Fakes.dates, promises = Fakes.promises, ranked = Fakes.ranked))
        assertEquals(3, p.tasks.size, "the reply owed, the promise and the hand-written to-do")
        assertEquals(2, p.events, "the trip and tomorrow's date")
        assertEquals(listOf(Fakes.travelCard), p.travel)
        assertEquals(0, p.moreTasks)
    }

    @Test fun aMissedCallAndAQuestionAskedAreTasksAfterWhatIsDue() {
        val p = ForYouParts(HomeState(loaded = true, cards = Fakes.cards, promises = Fakes.promises, loops = Fakes.loops, ranked = Fakes.ranked))
        assertEquals(5, p.tasks.size, "the reply owed, two promises, the missed call and the question asked")
        assertEquals("promise:k1", p.tasks.first().key, "what has a due time comes first")
        assertEquals(setOf("loop:call:i-call", "loop:asked:i-voice:1"), p.tasks.map { it.key }.filter { it.startsWith("loop:") }.toSet())
        assertEquals(0, p.moreTasks)
        assertTrue(!HomeState(loaded = true, loops = Fakes.loops).forYouEmpty, "a loop alone is something to show")
    }

    @Test fun aDateTodayIsAnEventNotATask() {
        val dateToday = DateEntry(Fakes.hindi, Fakes.today + 15 * hour, Fakes.hindi.createdAt)
        val dateLater = DateEntry(Fakes.flight, Fakes.today + 2 * day, Fakes.flight.createdAt)
        val p = ForYouParts(HomeState(loaded = true, cards = Fakes.cards, dates = listOf(dateToday, dateLater), promises = Fakes.promises))
        assertEquals(3, p.events, "the trip and both dates")
        assertEquals(3, p.tasks.size)
    }

    @Test fun tasksWithADueTimeComeFirstSoonestFirst() {
        fun promise(id: String, due: Long?) =
            PromiseEntry(Fakes.promises[0].commitment.copy(id = id, dueAt = due, state = "open", userState = UserState.AUTO), Fakes.promise, null)
        val later = promise("k-later", Fakes.today + 5 * day)
        val soon = promise("k-soon", Fakes.today + 13 * hour)
        val undated = promise("k-none", null)
        val p = ForYouParts(HomeState(loaded = true, cards = listOf(Fakes.replyCard), promises = listOf(undated, later, soon)))
        val keys = p.tasks.map { it.key }
        assertEquals(listOf("promise:k-soon", "promise:k-later"), keys.take(2))
        assertEquals(setOf("card:c-reply", "promise:k-none"), keys.drop(2).toSet(), "then the rest, as ranked")
    }

    @Test fun moreThanFiveTasksWaitBehindNMoreWithTheLaterCards() {
        val promises = (1..7).map { i ->
            PromiseEntry(Fakes.promises[0].commitment.copy(id = "k$i", dueAt = Fakes.today + i * day), Fakes.promise, null)
        }
        val p = ForYouParts(HomeState(loaded = true, promises = promises, later = listOf(Fakes.replyCard)))
        assertEquals(7, p.tasks.size, "the headline counts every task, also the two behind \"N more\"; not the card for later")
        assertEquals(ForYouParts.MAX_TASK_ROWS, p.firstTasks.size)
        assertEquals(3, p.moreTasks, "two more promises and the card for later")
    }

    @Test fun nothingWaitingCountsNothing() {
        val p = ForYouParts(HomeState(loaded = true))
        assertEquals(0, p.tasks.size + p.events + p.moreTasks)
    }

    @Test fun capturesFillTheShorterColumn() {
        val (left, right) = twoColumns(listOf(3f, 1f, 1f, 1f, 2f)) { it }
        // 3 left; 1 right (1); 1 right (2); 1 right (3); tie at 3: left
        assertEquals(listOf(3f, 2f), left)
        assertEquals(listOf(1f, 1f, 1f), right)
    }
}
