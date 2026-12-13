package io.github.namanwtf.engram.core.brief

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BriefFireTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 14)
    private fun t(d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, 12, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private class Ledger : BriefLedger {
        val last = HashMap<BriefKind, LocalDate>()
        val notes = ArrayList<Pair<BriefKind, Map<String, Int>>>()
        override fun lastPosted(kind: BriefKind) = last[kind]
        override fun posted(kind: BriefKind, date: LocalDate, at: Long, counts: Map<String, Int>) { last[kind] = date; notes += kind to counts }
    }

    private class Live(val events: Map<LocalDate, List<BriefEvent>> = emptyMap(), val backup: BackupProblem? = null) : LiveFacts {
        var asked: List<DigestCalendar>? = null
        override fun events(date: LocalDate, zone: ZoneId, calendars: List<DigestCalendar>): List<BriefEvent> { asked = calendars; return events[date].orEmpty() }
        override fun backup(now: Long) = backup
    }

    @Test fun theFireTimeCodeCanOnlyReachTheDigestTheLiveFactsTheLedgerAndThePoster() {
        // by construction: every input of BriefFire is one of these interfaces, none of them the vault, the store or a database
        val allowed = setOf(DigestReader::class.java, LiveFacts::class.java, BriefLedger::class.java, BriefPoster::class.java, BriefPhrases::class.java)
        for (c in BriefFire::class.java.declaredConstructors) assertEquals(allowed, c.parameterTypes.toSet())
        for (f in BriefFire::class.java.declaredFields) {
            assertTrue(f.type in allowed, "BriefFire holds a ${f.type.name}")
        }
        for (i in allowed) assertTrue(i.isInterface)
        // and nothing in the interfaces hands out a store
        for (i in allowed) for (m in i.methods) {
            assertFalse(m.returnType.name.contains(".store.") || m.returnType.name.contains(".db."), "${i.simpleName}.${m.name} returns ${m.returnType.name}")
        }
    }

    @Test fun postsOnceWithTheDigestAndTheLiveCalendarAndNothingPrivateOnTheLockScreen() {
        val digest = BriefDigest(
            calendars = listOf(DigestCalendar("3", "work")),
            morning = DigestPart(today.toString(), t(13, 23), mapOf(DigestCounts.LOOPS to 2), listOf("Reply to Asha: lunch?", "Due today: return the book")),
        )
        val ledger = Ledger()
        val posted = ArrayList<Notice>()
        val live = Live(mapOf(today to listOf(BriefEvent("Standup", t(14, 9, 30), t(14, 10), false), BriefEvent("Holiday", t(14, 0), t(15, 0), true))))
        val fire = BriefFire({ digest }, live, ledger, { posted += it; true }, BriefPhrases.English)
        val o = fire.fire(BriefKind.MORNING, BriefSettings(), t(14, 7, 31), zone)
        val n = assertIs<BriefFire.Outcome.Posted>(o).notice
        assertEquals(listOf(DigestCalendar("3", "work")), live.asked)
        assertEquals(listOf("All day: Holiday", "09:30 Standup", "Reply to Asha: lunch?", "Due today: return the book"), n.lines)
        assertEquals("All day: Holiday", n.text)
        assertEquals("Morning brief", n.publicTitle)
        assertEquals("Your morning brief is ready", n.publicText)
        for (w in listOf("Asha", "Standup", "book", "Holiday")) assertFalse(w in n.publicTitle + n.publicText)
        assertEquals(today, ledger.last[BriefKind.MORNING])
        assertEquals(2, ledger.notes.single().second[DigestCounts.LOOPS])
        // the window may deliver it twice (a re-armed alarm): the second is not posted
        assertIs<BriefFire.Outcome.NotDue>(fire.fire(BriefKind.MORNING, BriefSettings(), t(14, 7, 40), zone))
        assertEquals(1, posted.size)
    }

    @Test fun neverSilentAndNeverStale() {
        val ledger = Ledger()
        val live = Live(mapOf(today to listOf(BriefEvent("Dentist", t(14, 11), t(14, 12), false))))
        val empty = BriefDigest(morning = DigestPart(today.toString(), t(13, 22)))
        var n = assertIs<BriefFire.Outcome.Posted>(BriefFire({ empty }, live, ledger, { true }, BriefPhrases.English).fire(BriefKind.MORNING, BriefSettings(), t(14, 7, 30), zone)).notice
        assertEquals(listOf("Nothing due today", "11:00 Dentist"), n.lines)
        // a digest made for another day says nothing of its own; the live facts still come, and the backup problem
        val old = BriefDigest(morning = DigestPart(today.minusDays(3).toString(), t(11, 22), mapOf(DigestCounts.LOOPS to 4), listOf("Reply to Asha: lunch?")))
        n = assertIs<BriefFire.Outcome.Posted>(
            BriefFire({ old }, Live(backup = BackupProblem(4)), Ledger(), { true }, BriefPhrases.English).fire(BriefKind.MORNING, BriefSettings(), t(14, 7, 30), zone),
        ).notice
        assertEquals(listOf("Open Engram for today's brief", "No backup for 4 days"), n.lines)
        // no digest at all (never opened since the install): the same
        n = assertIs<BriefFire.Outcome.Posted>(BriefFire({ null }, Live(), Ledger(), { true }, BriefPhrases.English).fire(BriefKind.NIGHT, BriefSettings(), t(14, 21, 30), zone)).notice
        assertEquals(listOf("Open Engram for today's brief"), n.lines)
        // Android does not let Engram post: nothing is noted, so the person is not told it was
        val l = Ledger()
        assertIs<BriefFire.Outcome.Blocked>(BriefFire({ empty }, Live(), l, { false }, BriefPhrases.English).fire(BriefKind.MORNING, BriefSettings(), t(14, 7, 30), zone))
        assertTrue(l.notes.isEmpty())
    }

    @Test fun theNightReviewEndsWithTomorrowsFirstEvent() {
        val digest = BriefDigest(night = DigestPart(today.toString(), t(14, 20), mapOf(DigestCounts.PROMISES_MADE to 1), listOf("You promised: send the deck"), day = "1 promise."))
        val live = Live(mapOf(today.plusDays(1) to listOf(BriefEvent("Flight to Pune", t(15, 6, 10), t(15, 8), false), BriefEvent("Lunch", t(15, 13), t(15, 14), false))))
        val n = assertIs<BriefFire.Outcome.Posted>(BriefFire({ digest }, live, Ledger(), { true }, BriefPhrases.English).fire(BriefKind.NIGHT, BriefSettings(), t(14, 21, 35), zone)).notice
        assertEquals(listOf("1 promise.", "You promised: send the deck", "Tomorrow 06:10 Flight to Pune"), n.lines)
        val counts = assertIs<BriefFire.Outcome.Posted>(
            BriefFire({ digest.copy(mode = "counts") }, live, Ledger(), { true }, BriefPhrases.English).fire(BriefKind.NIGHT, BriefSettings(mode = BriefMode.COUNTS), t(14, 21, 35), zone),
        ).notice
        assertEquals(listOf("1 promise made", "Tomorrow's first event at 06:10"), counts.lines)
    }
}
