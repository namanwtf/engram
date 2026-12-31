package io.github.namanwtf.engram.core.nudge

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D476, spec 3.7 and 2.5: [RoutineFinder] reads cadences from occurrences by plain counting. Pure, so the zone is fixed here. */
class RoutineFinderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun ms(d: LocalDate, h: Int = 9, mi: Int = 0) = d.atTime(h, mi).atZone(zone).toInstant().toEpochMilli()
    private fun note(title: String, d: LocalDate, h: Int = 9, mi: Int = 0, type: String = "note", id: String = "01J$title$d$h$mi", session: Boolean = false) =
        RoutineFinder.NoteOcc(id, type, title, ms(d, h, mi), session)
    private fun todo(text: String, d: LocalDate, id: String = "c$text$d") = RoutineFinder.TodoOcc(text, id, ms(d))
    private fun notes(vararg o: RoutineFinder.NoteOcc) = RoutineFinder.find(o.toList(), emptyList(), zone)
    private fun one(rs: List<RoutineFinder.Routine>): RoutineFinder.Routine { assertEquals(1, rs.size, "exactly one routine"); return rs.single() }

    @Test fun readsAWeeklyCadenceFromNotesOfTheSameTypeAndTitle() {
        val d = LocalDate.of(2026, 3, 2)
        val r = one(notes(note("Weekly review", d, 9, 30), note("Weekly review", d.plusWeeks(1), 9, 30), note("Weekly review", d.plusWeeks(2), 9, 30)))
        assertEquals(RoutineFinder.Cadence.WEEKLY, r.cadence)
        assertEquals("Weekly review", r.title)
        assertEquals(3, r.count)
        assertEquals(listOf(d.dayOfWeek.value), r.usualAt.daysOfWeek, "the usual weekday")
        assertEquals(9 * 60 + 30, r.usualAt.minuteOfDay)
        assertEquals(ms(d.plusWeeks(2), 9, 30), r.lastAt)
        assertTrue(r.id.startsWith("r_"), r.id)
        assertEquals(28, r.id.length, "r_ + 26 characters")
    }

    @Test fun readsAMonthlyCadenceWithTheUsualDayOfMonth() {
        val r = one(notes(note("Rent", LocalDate.of(2026, 1, 1), 8), note("Rent", LocalDate.of(2026, 2, 1), 8), note("Rent", LocalDate.of(2026, 3, 1), 8), note("Rent", LocalDate.of(2026, 4, 1), 8)))
        assertEquals(RoutineFinder.Cadence.MONTHLY, r.cadence)
        assertEquals(1, r.usualAt.dayOfMonth)
        assertEquals(8 * 60, r.usualAt.minuteOfDay)
        assertEquals(null, r.usualAt.daysOfWeek)
        assertEquals(4, r.count)
    }

    @Test fun readsAYearlyCadenceWithTheUsualMonthAndDay() {
        val r = one(notes(note("Anniversary", LocalDate.of(2024, 12, 25)), note("Anniversary", LocalDate.of(2025, 12, 25)), note("Anniversary", LocalDate.of(2026, 12, 25))))
        assertEquals(RoutineFinder.Cadence.YEARLY, r.cadence)
        assertEquals(12, r.usualAt.month)
        assertEquals(25, r.usualAt.dayOfMonth)
    }

    @Test fun readsADailyCadenceWhenWeekendsAreIncluded() {
        val d = LocalDate.of(2026, 3, 2) // a Monday; seven straight days spans a weekend
        val r = one(notes(*(0..6).map { note("Journal", d.plusDays(it.toLong())) }.toTypedArray()))
        assertEquals(RoutineFinder.Cadence.DAILY, r.cadence)
        assertEquals(null, r.usualAt.daysOfWeek)
    }

    @Test fun readsWeekdaysWhenOnlyBusinessDaysAppear() {
        val monday = LocalDate.of(2026, 3, 2).with(DayOfWeek.MONDAY)
        val days = (0..13).map { monday.plusDays(it.toLong()) }.filter { it.dayOfWeek.value in 1..5 }
        val r = one(notes(*days.map { note("Standup", it) }.toTypedArray()))
        assertEquals(RoutineFinder.Cadence.WEEKDAYS, r.cadence)
        assertEquals(listOf(1, 2, 3, 4, 5), r.usualAt.daysOfWeek)
    }

    @Test fun anIrregularSeriesIsNotARoutine() {
        val d = LocalDate.of(2026, 3, 1)
        assertTrue(notes(note("Odd", d), note("Odd", d.plusDays(1)), note("Odd", d.plusDays(41))).isEmpty(), "gaps all over the place")
    }

    @Test fun fewerThanThreeTimesIsNotARoutine() {
        val d = LocalDate.of(2026, 3, 2)
        assertTrue(notes(note("Twice", d), note("Twice", d.plusWeeks(1))).isEmpty())
    }

    @Test fun threeOnTheSameDayIsNotARoutine() {
        val d = LocalDate.of(2026, 3, 2)
        assertTrue(notes(note("Burst", d, 9), note("Burst", d, 12), note("Burst", d, 18)).isEmpty(), "needs at least three distinct days")
    }

    @Test fun aSessionOccurrenceCarriesItsSessionId() {
        val d = LocalDate.of(2026, 3, 2)
        val r = one(notes(
            note("Plan the week", d, type = "ai_session", id = "01JA", session = true),
            note("Plan the week", d.plusWeeks(1), type = "ai_session", id = "01JB", session = true),
            note("Plan the week", d.plusWeeks(2), type = "ai_session", id = "01JC", session = true),
        ))
        assertTrue(r.examples.all { it.id.startsWith("s_") }, "session examples carry s_")
        assertEquals("s_01JC", r.examples.first().id, "newest first")
    }

    @Test fun tickedOffToDosGroupByTheirWordsAndCarryToDoIds() {
        val d = LocalDate.of(2026, 1, 1)
        val r = one(RoutineFinder.find(emptyList(), listOf(todo("Water the plants", d, "cA"), todo("water the plants ", d.plusMonths(1), "cB"), todo("WATER   THE PLANTS", d.plusMonths(2), "cC"), todo("Water the plants", d.plusMonths(3), "cD")), zone))
        assertEquals(RoutineFinder.Cadence.MONTHLY, r.cadence)
        assertEquals(4, r.count, "case and spacing do not split the group")
        assertEquals("Water the plants", r.title, "the newest wording, as the person wrote it")
        assertTrue(r.examples.all { it.id.startsWith("t_") })
        assertEquals("t_cD", r.examples.first().id)
    }

    @Test fun examplesAreTheThreeNewestNewestFirst() {
        val d = LocalDate.of(2026, 3, 2)
        val r = one(notes(*(0..4).map { note("Weekly", d.plusWeeks(it.toLong()), id = "01J$it") }.toTypedArray()))
        assertEquals(5, r.count)
        assertEquals(listOf("01J4", "01J3", "01J2"), r.examples.map { it.id }, "the three newest, newest first")
    }

    @Test fun steadierRoutinesComeFirst() {
        val d = LocalDate.of(2026, 3, 2)
        val steady = listOf(note("Steady", d), note("Steady", d.plusDays(7)), note("Steady", d.plusDays(14)))
        val looser = listOf(note("Looser", d), note("Looser", d.plusDays(6)), note("Looser", d.plusDays(15)))
        val rs = RoutineFinder.find(steady + looser, emptyList(), zone)
        assertEquals(listOf("Steady", "Looser"), rs.map { it.title }, "the lower-variance one first")
    }

    @Test fun atMostFiftyRoutinesComeBack() {
        val d = LocalDate.of(2026, 1, 1)
        val many = (0 until 60).flatMap { g -> (0..2).map { note("Group $g", d.plusWeeks(it.toLong()), id = "01J$g-$it") } }
        assertEquals(RoutineFinder.MAX_ROUTINES, RoutineFinder.find(many, emptyList(), zone).size)
    }

    @Test fun theSameGroupingAlwaysMakesTheSameId() {
        val d = LocalDate.of(2026, 3, 2)
        fun idOf() = one(notes(note("Same", d, id = "x1"), note("Same", d.plusWeeks(1), id = "x2"), note("Same", d.plusWeeks(2), id = "x3"))).id
        assertEquals(idOf(), idOf(), "the r_ id is stable for the same (type, title)")
    }
}
