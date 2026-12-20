package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.CalendarInstance
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.File
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefAssemblerTest {
    private val f = StoreFixture().also { it.clock = it.at(2026, 12, 14, 7, 0) } // Monday
    private val today = LocalDate.of(2026, 12, 14)
    private val dir = kotlin.io.path.createTempDirectory("briefs").toFile()

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun promise(itemId: String, what: String, due: Long?, direction: String = "mine", entity: String? = null): String {
        val id = Ids.new(f.clock)
        f.db.execute(
            "INSERT INTO commitments(id, item_id, direction, entity_id, what, due_at, confidence, created_at) VALUES(?,?,?,?,?,?,0.9,?)",
            listOf(id, itemId, direction, entity, what, due, f.clock),
        )
        return id
    }

    /** A missed call loop as part 7 gives it (local only, no candidate), after the open loops of the memory. */
    private val missed = BriefLoop(
        "call:x", BriefLoopKind.MISSED_CALL, "Ravi Kumar", "callitem", "", f.at(2026, 12, 13, 18), localOnly = true,
        ref = LineRef.Loop("call:x", "callitem"), fixes = listOf(Fix.DONE), candidate = null,
    )
    private fun feeds() = BriefFeeds(
        loops = { now, local -> OpenLoopsFeed(f.store).loops(now, local) + if (local) listOf(missed) else emptyList() },
        day = DayHeadlines(f.store),
        backlog = { io.github.namanwtf.engram.core.shots.Backlog(14, 3, f.at(2026, 12, 6)) },
    )

    private fun fill() {
        f.store.consents.set("calendar", true); f.store.consents.set("calendar:1", true)
        f.store.consents.set("notification", true); f.store.consents.set("notification:com.whatsapp", true)
        val report = f.note("Notes for the quarterly report", createdAt = f.at(2026, 12, 12))
        promise(report, "send the quarterly report to Priya", f.at(2026, 12, 14, 18))
        val bill = f.note("Electricity bill notes", createdAt = f.at(2026, 12, 10))
        promise(bill, "pay the electricity bill", f.at(2026, 12, 12, 10))
        val photos = f.note("Trip photos", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = "Meera", app = "com.whatsapp", createdAt = f.at(2026, 12, 13, 20))
        promise(photos, "share the trip photos", f.at(2026, 12, 14, 15), direction = "theirs")
        f.note("Can you send me the deck tonight?", source = CaptureSource.NOTIFICATION, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = "Asha", app = "com.whatsapp", thread = "asha", createdAt = f.at(2026, 12, 13, 19))
        val start = f.at(2026, 12, 14, 9, 30)
        val tomorrow = f.at(2026, 12, 15, 8, 15)
        CalendarSync(f.store).sync(
            listOf(CalendarInstance("1", 7, start, start + 1_800_000, false, "Standup"), CalendarInstance("1", 8, tomorrow, tomorrow + 3_600_000, false, "Flight to Pune")),
            setOf("1"), f.at(2026, 12, 14, 0), f.at(2026, 12, 30, 0),
        )
    }

    private fun ctx(now: Long = f.clock, local: Boolean = true, date: LocalDate = today) = BriefContext(
        now, f.zone, date, includeLocal = local, reminders = mapOf(f.store.items(source = CaptureSource.MANUAL).first().id to f.at(2026, 12, 14, 17)),
        quiet = listOf(QuietSource("notification:com.slack", "Slack", 30.0, f.at(2026, 12, 13, 11))), backup = BackupProblem(4),
    )

    @Test fun theMorningBriefSaysWhatIsDueWhatIsOpenAndWhyWithACorrectionEach() {
        fill()
        val b = BriefAssembler(f.store, feeds()).assemble(BriefKind.MORNING, ctx())
        val words = b.lines.map { BriefWords.line(it, BriefPhrases.English, f.clock, f.zone) }
        assertEquals("09:30 Standup", words.first(), words.joinToString("\n"))
        assertTrue("Overdue: pay the electricity bill" in words, words.joinToString("\n"))
        assertTrue("Due today: send the quarterly report to Priya" in words)
        assertTrue("Reminder at 17:00: Electricity bill notes" in words || words.any { it.startsWith("Reminder at 17:00") })
        assertTrue("Meera said they would share the trip photos" in words, words.joinToString("\n"))
        assertTrue(words.any { it.startsWith("Reply to Asha") }, words.joinToString("\n"))
        assertTrue("Call back Ravi Kumar" in words) // the screen may show calls
        assertTrue("Slack quiet since yesterday" in words)
        assertTrue("No backup for 4 days" in words)
        assertTrue("14 screenshots waiting for their text" in words)
        // every line says why, and leads somewhere; promises and loops can be corrected in place
        for (l in b.lines) {
            assertTrue(BriefWords.why(l.why, BriefPhrases.English, f.clock, f.zone).isNotBlank(), l.toString())
            assertNotNull(l.ref, l.toString())
        }
        for (l in b.of(LineKind.PROMISE_DUE, LineKind.PROMISE_OVERDUE, LineKind.THEIR_PROMISE, LineKind.LOOP)) assertTrue(l.fixes.isNotEmpty(), l.toString())
        assertEquals("Overdue since Saturday", BriefWords.why(b.of(LineKind.PROMISE_OVERDUE).single().why, BriefPhrases.English, f.clock, f.zone))
        // a promise due today is not listed again as a loop
        assertEquals(0, b.of(LineKind.LOOP).count { it.text.contains("quarterly report") })
        // the loops are ranked with reasons
        assertTrue(b.of(LineKind.LOOP).first { it.who == "Asha" }.why.reasons.isNotEmpty())
        // the digest's version: no events (read live), no backup (read live), no call
        val digestView = BriefAssembler(f.store, feeds()).assemble(BriefKind.MORNING, ctx(local = false))
        assertTrue(digestView.lines.none { it.localOnly || it.who == "Ravi Kumar" })
    }

    @Test fun notImportantTakesAThingOutOfTheBrief() {
        fill()
        val b = BriefAssembler(f.store, feeds()).assemble(BriefKind.MORNING, ctx())
        val asha = b.of(LineKind.LOOP).first { it.who == "Asha" }
        f.store.matters.record(asha.candidate!!, Signal.LESS)
        val after = BriefAssembler(f.store, feeds()).assemble(BriefKind.MORNING, ctx())
        assertTrue(after.of(LineKind.LOOP).none { it.who == "Asha" })
    }

    @Test fun theNightReviewConfirmsTheDayAndLooksAtTomorrow() {
        fill()
        f.clock = f.at(2026, 12, 14, 20)
        val made = f.note("Lunch plan with Kabir", createdAt = f.at(2026, 12, 14, 13))
        promise(made, "book a table for Friday", f.at(2026, 12, 18, 13))
        val b = BriefAssembler(f.store, feeds()).assemble(BriefKind.NIGHT, ctx(f.clock))
        val words = b.lines.map { BriefWords.line(it, BriefPhrases.English, f.clock, f.zone) }
        assertEquals(LineKind.DAY, b.lines.first().kind, words.joinToString("\n"))
        assertTrue("You promised: book a table for Friday" in words, words.joinToString("\n"))
        assertTrue(words.none { "old screenshot" in it }, words.joinToString("\n")) // nothing offers to clear screenshots (D415)
        assertEquals("Tomorrow 08:15 Flight to Pune", words.last())
        assertEquals(LineRef.Page(Pages.day(today)), b.lines.first().ref)
    }

    @Test fun theDigestKeepsNoCallsAndAnyForgetDeletesItThenItIsMadeAgain() {
        fill()
        val sealer = JvmSealer()
        val file = File(dir, "brief/digest.sealed")
        val digests = SealedDigestFile(file, sealer)
        val maker = DigestMaker(f.store, feeds())
        fun make() = maker.make(BriefSettings(), BriefPhrases.English, f.clock, f.zone, { null })!!.also { digests.write(it) }
        var made = 0
        var fileAtRecompute: Boolean? = null
        DigestKeeper.attach(f.store, digests) { made++; fileAtRecompute = file.exists(); make() }
        val d = make()
        assertEquals(today.toString(), d.morning!!.date)
        val words = d.morning.lines.joinToString("\n")
        assertFalse("Ravi" in words || "Call back" in words, words)
        assertTrue("Due today: send the quarterly report to Priya" in d.morning.lines, words)
        assertTrue(d.morning.lines.none { "Standup" in it }, words) // the calendar is read live at fire time
        assertTrue(d.morning.lines.all { it.length <= BriefWords.MAX_CHARS })
        assertEquals(today.toString(), d.night!!.date)

        // forgetting the item behind a line: the file is deleted at once, then made again without it
        val reportItem = f.store.items(source = CaptureSource.MANUAL).first { it.text.contains("quarterly") }.id
        f.store.forgetter.forgetItem(reportItem)
        assertEquals(false, fileAtRecompute)
        assertEquals(1, made)
        assertTrue(digests.read()!!.morning!!.lines.none { "quarterly" in it })

        // forgetting a person (their items stay, or go with them) or an organisation, or a whole source, does the same
        fun entity(id: String, type: String, name: String) =
            f.db.execute("INSERT INTO entities(id, type, name, norm, created_at) VALUES(?,?,?,?,0)", listOf(id, type, name, name.lowercase())).let { id }
        val kabir = entity("e-kabir", EntityType.PERSON.wire, "Kabir")
        val gym = f.note("Gym plan", createdAt = f.at(2026, 12, 13))
        promise(gym, "renew the gym pass with Kabir", f.at(2026, 12, 14, 12), entity = kabir)
        val acme = entity("e-acme", EntityType.ORG.wire, "Acme Corp")
        val invoice = f.note("Acme invoice", createdAt = f.at(2026, 12, 13))
        promise(invoice, "send the Acme invoice", f.at(2026, 12, 14, 12), entity = acme)
        make()
        assertTrue(digests.read()!!.morning!!.lines.any { "Kabir" in it } && digests.read()!!.morning!!.lines.any { "Acme" in it })
        val before = made
        f.store.forgetter.forgetEntity(kabir)
        assertEquals(before + 1, made)
        assertTrue(digests.read()!!.morning!!.lines.none { "Kabir" in it })
        f.store.forgetter.forgetEntity(acme, withItems = true) // not a person, and with its items (their forget counts once more)
        assertTrue(made >= before + 2)
        assertTrue(digests.read()!!.morning!!.lines.none { "Acme" in it })
        f.store.forgetter.forgetSource(CaptureSource.NOTIFICATION)
        assertTrue(made >= before + 3)
        assertTrue(digests.read()!!.morning!!.lines.none { "Asha" in it || "Meera" in it })

        // forgetting everything deletes the key too
        f.store.forgetter.onAnyForget = { all -> if (all) digests.destroy() else digests.delete() }
        f.store.forgetter.forgetAll()
        assertFalse(file.exists())
        assertNull(sealer.key)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments"))
    }

    @Test fun countsOnlyAndBothOffKeepNothingToSay() {
        fill()
        val maker = DigestMaker(f.store, feeds())
        val counts = maker.make(BriefSettings(mode = BriefMode.COUNTS), BriefPhrases.English, f.clock, f.zone, { null })!!
        assertTrue(counts.morning!!.lines.isEmpty() && counts.night!!.lines.isEmpty() && counts.night.day == null)
        assertEquals(1, counts.morning.counts[DigestCounts.OVERDUE])
        assertNull(maker.make(BriefSettings(morningOn = false, nightOn = false), BriefPhrases.English, f.clock, f.zone, { null }))
        val nightOnly = maker.make(BriefSettings(morningOn = false), BriefPhrases.English, f.clock, f.zone, { null })!!
        assertNull(nightOnly.morning)
    }
}
