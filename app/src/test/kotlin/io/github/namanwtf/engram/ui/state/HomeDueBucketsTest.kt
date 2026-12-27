package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.LinkTodo
import kotlin.test.Test
import kotlin.test.assertEquals

/** The "due" nudge split behind Home's to-dos (D455): [HomeModel.dueBuckets]. */
class HomeDueBucketsTest {
    private val startOfToday = 1_700_000_000_000L
    private val endOfToday = startOfToday + 24 * 3_600_000L

    private fun todo(id: String, due: Long?, remindAt: Long? = null) =
        LinkTodo(id, "task $id", due, remindAt, "person", "i-$id", emptyList(), false, null, 0L, 0L)

    @Test fun splitsOverdueFromDueTodayAndIgnoresTheRest() {
        val open = listOf(
            todo("over", startOfToday - 1),              // a moment before today: overdue
            todo("today_start", startOfToday),            // the lower bound is inclusive: due today
            todo("today_mid", startOfToday + 3_600_000),  // during today: due today
            todo("today_end", endOfToday - 1),            // the last moment of today: due today
            todo("over2", startOfToday - 5 * 3_600_000),  // a second overdue, so set-building is exercised
            todo("tomorrow", endOfToday),                 // the upper bound is exclusive: neither
            todo("later", endOfToday + 3_600_000),        // later this week: neither
            todo("none", null),                           // no due time: neither
        )
        val (overdue, dueToday) = HomeModel.dueBuckets(open, startOfToday, endOfToday)
        assertEquals(setOf("over", "over2"), overdue)
        assertEquals(setOf("today_start", "today_mid", "today_end"), dueToday)
    }

    @Test fun usesTheReminderTimeWhenThereIsNoDueButDueWins() {
        val open = listOf(
            todo("remind_today", due = null, remindAt = startOfToday + 2 * 3_600_000),  // reminder today, no due: due today
            todo("remind_over", due = null, remindAt = startOfToday - 1),               // reminder before today: overdue
            // a due time later this week wins over a reminder set for today → neither bucket
            todo("due_later_remind_today", due = endOfToday + 3_600_000, remindAt = startOfToday + 3_600_000),
        )
        val (overdue, dueToday) = HomeModel.dueBuckets(open, startOfToday, endOfToday)
        assertEquals(setOf("remind_over"), overdue)
        assertEquals(setOf("remind_today"), dueToday)
    }

    @Test fun emptyWhenNothingHasADueOrReminderTime() {
        val (overdue, dueToday) = HomeModel.dueBuckets(listOf(todo("a", null), todo("b", null)), startOfToday, endOfToday)
        assertEquals(emptySet(), overdue)
        assertEquals(emptySet(), dueToday)
    }
}
