package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.CalendarInstance
import io.github.namanwtf.engram.core.store.CalendarMapping
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.StoreFixture
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefCorrectionsTest {
    private val f = StoreFixture().also { it.clock = it.at(2026, 12, 14, 7, 0) }

    private fun promise(itemId: String, what: String, due: Long?): String {
        val id = Ids.new(f.clock)
        f.db.execute(
            "INSERT INTO commitments(id, item_id, direction, what, due_at, confidence, created_at) VALUES(?,?,'mine',?,?,0.9,?)",
            listOf(id, itemId, what, due, f.clock),
        )
        return id
    }

    private fun morning() = BriefAssembler(f.store, BriefFeeds(loops = { _, _ -> emptyList() })).assemble(
        BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = false),
    )

    @Test fun theLoopsComeFromOpenLoopsAndTheDigestNeverGetsAMissedCall() {
        f.store.consents.set(CallRules.CONSENT, true, "test")
        f.store.consents.set("notification", true); f.store.consents.set("notification:com.whatsapp", true)
        f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Ravi Kumar", CallRules.TYPE_MISSED, f.at(2026, 12, 13, 18), 0))!!)
        f.note("Can you send me the deck tonight?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, direction = Direction.INCOMING,
            sender = "Asha", app = "com.whatsapp", thread = "asha", createdAt = f.at(2026, 12, 13, 19))
        val feed = OpenLoopsFeed(f.store)
        fun brief(local: Boolean) = BriefAssembler(f.store, BriefFeeds(feed)).assemble(
            BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = local),
        )
        // the screen may show the call; the digest's view (includeLocal false) never has it, nor its number or name
        val screen = brief(true).of(LineKind.LOOP)
        assertEquals(setOf(BriefLoopKind.REPLY_OWED, BriefLoopKind.MISSED_CALL), screen.mapNotNull { it.loopKind }.toSet(), screen.toString())
        val call = screen.single { it.loopKind == BriefLoopKind.MISSED_CALL }
        assertTrue(call.localOnly)
        assertNull(call.candidate) // never given to "What matters"
        assertFalse(Fix.NOT_IMPORTANT in call.fixes)
        assertTrue(feed.loops(f.clock, includeLocal = false).none { it.localOnly || it.kind == BriefLoopKind.MISSED_CALL })
        val digestView = brief(false)
        assertTrue(digestView.lines.none { it.localOnly || it.loopKind == BriefLoopKind.MISSED_CALL || it.who == "Ravi Kumar" }, digestView.lines.toString())
        // a loop's line carries part 7's id; its corrections act on OpenLoops and take the line out
        val reply = digestView.of(LineKind.LOOP).single()
        val ref = reply.ref as LineRef.Loop
        assertTrue(f.store.loops.snooze(ref.loopId, f.at(2026, 12, 15, 6)))
        assertTrue(brief(false).of(LineKind.LOOP).isEmpty())
        f.clock = f.at(2026, 12, 15, 7)
        assertEquals(1, brief(false).of(LineKind.LOOP).size) // back after the snooze
        assertTrue(f.store.loops.notALoop(ref.loopId))
        assertTrue(brief(false).of(LineKind.LOOP).isEmpty())
    }

    @Test fun withWhatMattersOffNoLineOffersNotImportant() {
        val loops = listOf(
            BriefLoop("reply:i1", BriefLoopKind.REPLY_OWED, "Asha", "i1", "the deck?", f.clock - 60_000L, ref = LineRef.Loop("reply:i1", "i1"),
                fixes = listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT, Fix.SNOOZE), candidate = null),
        )
        fun brief() = BriefAssembler(f.store, BriefFeeds({ _, _ -> loops })).assemble(
            BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = false),
        )
        assertTrue(Fix.NOT_IMPORTANT in brief().of(LineKind.LOOP).single().fixes)
        f.store.matters.enabled = false
        assertEquals(listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.SNOOZE), brief().of(LineKind.LOOP).single().fixes, "the others stay, in order")
        f.store.matters.enabled = true
        assertTrue(Fix.NOT_IMPORTANT in brief().of(LineKind.LOOP).single().fixes)
    }

    @Test fun theMorningListsTenLoopsAndCountsTheRest() {
        val loops = (1..15).map { n ->
            BriefLoop("reply:i$n", BriefLoopKind.REPLY_OWED, "Asha", "i$n", "question $n?", f.clock - n * 60_000L, ref = LineRef.Loop("reply:i$n", "i$n"),
                fixes = listOf(Fix.DONE), candidate = null)
        }
        val b = BriefAssembler(f.store, BriefFeeds({ _, _ -> loops })).assemble(
            BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = false),
        )
        assertEquals((1..10).map { "question $it?" }, b.of(LineKind.LOOP).map { it.text }) // the feed's order kept
        assertEquals(5, b.moreLoops)
        val part = DigestPolicy.part(b, BriefMode.COUNTS, BriefPhrases.English, f.zone, f.clock)
        assertEquals(15, part.counts[DigestCounts.LOOPS])
    }

    @Test fun aPromiseLoopIsNotListedTwiceInTheMorning() {
        val a = f.note("Report notes", createdAt = f.at(2026, 12, 12))
        val c = promise(a, "send the quarterly report to Priya", f.at(2026, 12, 14, 18))
        val loops = OpenLoopsFeed(f.store).loops(f.clock, includeLocal = false)
        assertEquals(c, loops.single { it.kind == BriefLoopKind.MY_PROMISE }.commitmentId)
        val b = BriefAssembler(f.store, BriefFeeds(OpenLoopsFeed(f.store))).assemble(
            BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = false),
        )
        assertEquals(1, b.lines.count { it.text == "send the quarterly report to Priya" }, b.lines.toString())
    }

    @Test fun theDigestListsTheCalendarInstancesANotificationMayNotName() {
        f.store.consents.set("calendar", true); f.store.consents.set("calendar:1", true)
        fun inst(id: Long, h: Int, title: String) = CalendarInstance("1", id, f.at(2026, 12, 14, h), f.at(2026, 12, 14, h + 1), false, title)
        val plain = inst(1, 9, "Standup"); val byRule = inst(2, 11, "Blood test"); val marked = inst(3, 13, "Meeting with Ravi"); val gone = inst(4, 15, "Interview at Acme")
        CalendarSync(f.store).sync(listOf(plain, byRule, marked, gone), setOf("1"), f.at(2026, 12, 14, 0), f.at(2026, 12, 16, 0))
        fun idOf(i: CalendarInstance) = f.db.queryOne("SELECT id FROM items WHERE source_key = ?", listOf(CalendarMapping.key(i))) { it.getString(0) }!!
        f.store.updateItem(idOf(marked), sensitivity = Sensitivity.SENSITIVE) // the person marked it
        f.store.forgetter.forgetItems(listOf(idOf(gone))) // "Not part of my day", or forgotten on its own screen
        val d = DigestMaker(f.store, BriefFeeds({ _, _ -> emptyList() })).make(
            BriefSettings(), BriefPhrases.English, f.clock, f.zone, { null }, calendars = listOf(DigestCalendar("1", "work")),
        )!!
        val withheld = d.withheld.toSet()
        for (i in listOf(byRule, marked, gone)) assertTrue(CalendarWithheld.hash(CalendarMapping.key(i)) in withheld, i.title)
        assertFalse(CalendarWithheld.hash(CalendarMapping.key(plain)) in withheld)
        // nothing of their words is in the digest
        val json = d.encode().toString(Charsets.UTF_8)
        for (w in listOf("Standup", "Blood", "Ravi", "Interview")) assertFalse(w in json, w)
    }

    @Test fun aMarkedEventWeeksAheadAndTheRestOfItsSeriesStayPrivate() {
        f.store.consents.set("calendar", true); f.store.consents.set("calendar:1", true)
        // a weekly session: the instance three weeks out is marked; the sync holds only that one so far
        val far = CalendarInstance("1", 9, f.at(2027, 1, 4, 18), f.at(2027, 1, 4, 19), false, "Session with Dr Rao")
        CalendarSync(f.store).sync(listOf(far), setOf("1"), f.at(2026, 12, 14, 0), f.at(2027, 2, 14, 0))
        val id = f.db.queryOne("SELECT id FROM items WHERE source_key = ?", listOf(CalendarMapping.key(far))) { it.getString(0) }!!
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        val d = DigestMaker(f.store, BriefFeeds({ _, _ -> emptyList() })).make(
            BriefSettings(), BriefPhrases.English, f.clock, f.zone, { null }, calendars = listOf(DigestCalendar("1", "work")),
        )!!
        val withheld = d.withheld.toSet()
        assertTrue(CalendarWithheld.hash(CalendarMapping.key(far)) in withheld)
        // next week's meeting of the same series, read live at fire time, is named by its time only too
        val nextWeek = BriefEvent("Session with Dr Rao", f.at(2026, 12, 21, 18), f.at(2026, 12, 21, 19), false, null, key = "calendar:1:9:${f.at(2026, 12, 21, 18)}")
        assertTrue(CalendarWithheld.withheld(nextWeek, withheld))
        assertFalse(CalendarWithheld.withheld(nextWeek.copy(key = "calendar:1:10:${f.at(2026, 12, 21, 18)}"), withheld))
    }

    @Test fun pastItsDeadlineTheMakerGivesNoDigestRatherThanPartOfOne() {
        f.note("A thought", createdAt = f.at(2026, 12, 14, 8))
        val maker = DigestMaker(f.store, BriefFeeds({ _, _ -> emptyList() }))
        val calendars = listOf(DigestCalendar("1", "work"))
        assertTrue(maker.make(BriefSettings(), BriefPhrases.English, f.clock, f.zone, { null }, calendars = calendars, pastDeadline = { false }) != null)
        // the deadline passes after the morning part, after the night part, after the withheld list
        for (after in 1..3) {
            var checks = 0
            assertNull(maker.make(BriefSettings(), BriefPhrases.English, f.clock, f.zone, { null }, calendars = calendars, pastDeadline = { ++checks >= after }), "after $after")
        }
    }

    @Test fun anyForgetTakesAShownBriefAwayBeforeTheDigestGoes() {
        val digests = SealedDigestFile(kotlin.io.path.createTempDirectory("brief").toFile().resolve("d.sealed"), JvmSealer())
        val order = ArrayList<String>()
        DigestKeeper.attach(f.store, digests, onForget = { order += "shown" }) { order += "recompute" }
        val a = f.note("A note")
        f.store.forgetter.forgetItems(listOf(a))
        assertEquals(listOf("shown", "recompute"), order)
        order.clear()
        f.store.forgetter.forgetAll()
        assertEquals(listOf("shown", "recompute"), order.takeLast(2))
    }

    @Test fun doneAndNotAPromiseTakeALineOutOfTheBrief() {
        val a = f.note("Book notes", createdAt = f.at(2026, 12, 13))
        val b = f.note("Rent notes", createdAt = f.at(2026, 12, 13))
        val ca = promise(a, "return the book", f.at(2026, 12, 14, 18))
        val cb = promise(b, "pay the rent", f.at(2026, 12, 14, 19))
        assertEquals(2, morning().of(LineKind.PROMISE_DUE).size)
        assertTrue(PromiseFixes.done(f.store, ca))
        assertFalse(PromiseFixes.done(f.store, ca)) // once
        assertTrue(PromiseFixes.notAPromise(f.store, cb))
        assertTrue(morning().of(LineKind.PROMISE_DUE).isEmpty())
        assertEquals("dropped", f.db.queryOne("SELECT state FROM commitments WHERE id = ?", listOf(cb)) { it.getString(0) })
        assertFalse(PromiseFixes.notAPromise(f.store, "nothing"))
    }

    @Test fun theDaySentenceTheNotificationMayCarryHasNoCallsPlacesOrPeople() {
        val s = DaySummary(listOf("Home", "Office"), 2, listOf("Ravi"), 1, calls = 3, missedCalls = 1, promises = 2, kept = 9)
        val shareable = assertNotNull(DayHeadlines.shareable(s))
        val words = shareable.sentence()
        for (w in listOf("Home", "Office", "Ravi", "call")) assertFalse(w in words, words)
        assertNull(DayHeadlines.shareable(DaySummary(listOf("Home"), 0, listOf("Ravi"), 0, 2, 0, 0, 0)))
        f.note("A thought", createdAt = f.at(2026, 12, 14, 6))
        assertNotNull(DayHeadlines(f.store).header(LocalDate.of(2026, 12, 14), f.zone))
        assertNull(DayHeadlines(f.store).header(LocalDate.of(2026, 12, 10), f.zone))
    }

    @Test fun theDigestFileIsNeverInASnapshot() {
        for (p in listOf("brief/digest.sealed", "brief/digest.sealed.tmp", "brief")) assertFalse(SnapshotFormat.allowed(p), p)
    }
}
