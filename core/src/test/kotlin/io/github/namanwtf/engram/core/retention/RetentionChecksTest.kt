package io.github.namanwtf.engram.core.retention

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.retention.RetentionCheck.ACTIVE_NOT_PINNED_NOT_KEPT
import io.github.namanwtf.engram.core.retention.RetentionCheck.AGE
import io.github.namanwtf.engram.core.retention.RetentionCheck.CHECKED
import io.github.namanwtf.engram.core.retention.RetentionCheck.DONE
import io.github.namanwtf.engram.core.retention.RetentionCheck.LINK_BACK
import io.github.namanwtf.engram.core.retention.RetentionCheck.MEANING_KEPT
import io.github.namanwtf.engram.core.retention.RetentionCheck.NOTHING_DUE
import io.github.namanwtf.engram.core.retention.RetentionCheck.PREVIEW
import io.github.namanwtf.engram.core.shots.DAY
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ShotFiles
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D427: each of the eight checks, alone. A note that passes all but one is never planned, [Retention.failing] names exactly that one,
 * and a note that fails it after the plan is dropped by the run (the check again at the point where the delete would happen).
 */
class RetentionChecksTest {
    /** [make] makes a note that fails exactly [check]. */
    private class Case(val name: String, val check: RetentionCheck, val make: (RetentionFixture) -> String)

    /** Breaks a note made ready, after the plan, so the run must catch it. */
    private class Later(val name: String, val check: RetentionCheck, val breakIt: (RetentionFixture, String) -> Unit)

    private val cases = listOf(
        Case("pinned", ACTIVE_NOT_PINNED_NOT_KEPT) { r -> r.ready().also { r.store.setPinned(it, true) } },
        Case("archived", ACTIVE_NOT_PINNED_NOT_KEPT) { r -> r.ready().also { r.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(it)) } },
        Case("image kept", ACTIVE_NOT_PINNED_NOT_KEPT) { r -> r.ready().also { ImageExpiry(r.store).keep(listOf(it)) } },
        Case("a pending job", DONE) { r -> r.ready().also { r.db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES('j1', ?, 'digest', 1)", listOf(it)) } },
        Case("a pending preview job", DONE) { r -> r.ready().also { r.db.execute("INSERT INTO jobs(id, item_id, kind, created_at) VALUES('j2', ?, 'preview', 1)", listOf(it)) } },
        Case("a recording with typed words, never transcribed", DONE) { r -> r.voice(transcript = null, typed = "my own words about the leak") },
        Case("read, no words", MEANING_KEPT) { r -> r.ready(text = "") },
        Case("read, only blanks", MEANING_KEPT) { r -> r.ready(text = " \t\n\r ") },
        Case("transcribed to blanks", MEANING_KEPT) { r -> r.voice(transcript = "  \n ") },
        Case("no preview", PREVIEW) { r -> r.s.shot(120.0, "a receipt from the shop", thumb = false).also { r.checked(it) } },
        Case("preview not a picture", PREVIEW) { r -> r.ready().also { r.thumb(it, "mime = 'application/octet-stream'") } },
        Case("preview empty", PREVIEW) { r -> r.ready().also { r.thumb(it, "size = 0") } },
        Case("preview too big", PREVIEW) { r -> r.ready().also { r.thumb(it, "size = ${ShotFiles.MAX_THUMB_BYTES + 1}") } },
        Case("preview file gone", PREVIEW) { r -> r.ready().also { r.s.blobs.delete(r.thumbBlob(it)) } },
        Case("no way back", LINK_BACK) { r -> r.ready().also { r.db.execute("DELETE FROM origins WHERE item_id = ?", listOf(it)) } },
        Case("not checked", CHECKED) { r -> r.s.shot(120.0, "a receipt from the shop").also { r.settle(it) } },
        Case("only a title", CHECKED) { r -> r.s.shot(120.0, "a receipt from the shop").also { r.store.updateItem(it, title = "Shop"); r.settle(it) } },
        Case("a blank summary", CHECKED) { r -> r.s.shot(120.0, "a receipt from the shop").also { r.db.execute("UPDATE items SET summary = ' \n' WHERE id = ?", listOf(it)); r.settle(it) } },
        Case("an open promise", NOTHING_DUE) { r -> r.ready(text = "I will send the deck by mail") },
        Case("an open card", NOTHING_DUE) { r -> r.ready().also { r.card(it) } },
        Case("a snoozed card", NOTHING_DUE) { r -> r.ready().also { r.card(it, "snoozed") } },
        Case("due later", NOTHING_DUE) { r -> r.ready().also { r.store.updateItem(it, dueAt = r.now + DAY); r.settle(it) } },
        Case("due now", NOTHING_DUE) { r -> r.ready().also { r.db.execute("UPDATE items SET due_at = ? WHERE id = ?", listOf(r.now, it)) } },
        Case("a date ahead", NOTHING_DUE) { r -> r.ready(text = "FUTURE: the bill is due") },
        Case("a date right now", NOTHING_DUE) { r -> r.ready().also { r.date(it, r.now) } },
        Case("too young", AGE) { r -> r.ready(daysAgo = 80.0) },
    )

    private fun RetentionFixture.thumb(id: String, set: String) = db.execute("UPDATE attachments SET $set WHERE item_id = ? AND kind = 'thumb'", listOf(id))

    private fun RetentionFixture.date(id: String, at: Long, state: String = "auto") = db.execute(
        "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, user_state, created_at) " +
            "VALUES(?, ?, 'date', 'x', 0, 1, 0.9, 't', ?, ?, 1)",
        listOf("x-$id-$at-$state", id, at, state),
    )

    @Test fun theDefaultRuleIsThreeMonthsAndTwoGigabytesToNinetyPercent() {
        assertEquals(RetentionPolicy(months = 3, budgetBytes = 2L * 1024 * 1024 * 1024, floorPercent = 90), RetentionPolicy.DEFAULT)
        assertEquals(1_932_735_283L, RetentionPolicy.DEFAULT.floorBytes)
        for (bad in listOf({ RetentionPolicy(months = 0) }, { RetentionPolicy(budgetBytes = 0) }, { RetentionPolicy(floorPercent = 0) }, { RetentionPolicy(floorPercent = 101) })) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { bad() }
        }
    }

    @Test fun aReadyScreenshotPassesEveryCheckAndWouldGo() {
        val r = RetentionFixture()
        val id = r.ready()
        assertEquals(emptySet(), r.failing(id))
        val plan = r.plan()
        assertEquals(listOf(RetentionCandidate(id, r.store.getItem(id)!!.createdAt, 40_000, 1, byBudget = false)), plan.candidates)
        assertEquals(40_000, plan.heldBytes, "the preview is not counted")
        assertEquals(plan.candidates, r.retention.dryRun(r.now).candidates)
    }

    @Test fun everyCheckAloneKeepsTheNote() {
        assertEquals(RetentionCheck.entries.toSet(), cases.map { it.check }.toSet(), "every check has a case")
        for (c in cases) {
            val r = RetentionFixture()
            val control = r.ready()
            val id = c.make(r)
            assertEquals(setOf(c.check), r.failing(id), c.name)
            assertEquals(listOf(control), r.planned(), "${c.name}: never planned")
            assertEquals(listOf(control), r.retention.dryRun(r.now).candidates.map { it.itemId }, "${c.name}: never in a dry run")
            if (c.check != AGE) {
                assertEquals(setOf(c.check), r.failing(id, skipAge = true), "${c.name}: the budget asks it too")
                assertTrue(id !in r.planned(RetentionPolicy(budgetBytes = 1, floorPercent = 1)), "${c.name}: the budget never takes it")
            }
        }
    }

    @Test fun whatEachCheckLetsThrough() {
        val r = RetentionFixture()
        val summed = r.s.shot(120.0, "a receipt from the shop").also { r.store.updateItem(it, summary = "From the shop"); r.settle(it) }
        val pastDue = r.ready().also { r.store.updateItem(it, dueAt = r.now - DAY); r.settle(it) }
        val pastDate = r.ready(text = "PAST sale ended")
        val dateJustGone = r.ready().also { r.date(it, r.now - 1) }
        val undated = r.ready().also { r.db.execute("INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, user_state, created_at) VALUES('u1', ?, 'person', 'Ravi', 0, 1, 0.9, 't', 'auto', 1)", listOf(it)) }
        val rejected = r.ready(text = "FUTURE: the bill is due").also { id ->
            r.store.graph.extractionsOf(id).filter { it.kind == "date" }.forEach { r.store.graph.setExtractionState(it.id, UserState.REJECTED) }
            r.settle(id)
        }
        val closedCard = r.ready().also { r.card(it, "dismissed") }
        val unkept = r.ready().also { ImageExpiry(r.store).keep(listOf(it)); ImageExpiry(r.store).keep(listOf(it), keep = false) }
        val bigPreview = r.ready().also { r.db.execute("UPDATE attachments SET size = ? WHERE item_id = ? AND kind = 'thumb'", listOf(ShotFiles.MAX_THUMB_BYTES.toLong(), it)) }
        val failedJob = r.ready().also { r.db.execute("INSERT INTO jobs(id, item_id, kind, state, created_at) VALUES('jf', ?, 'ocr', 'failed', 1)", listOf(it)) }
        val voice = r.voice()
        val doneTodo = r.ready(text = "I will send the deck by mail").also { id ->
            assertEquals(setOf(NOTHING_DUE), r.failing(id))
            // the to-do done, and its follow-up card with it
            r.db.execute("UPDATE commitments SET state = 'done' WHERE item_id = ?", listOf(id))
            r.db.execute("UPDATE cards SET state = 'done' WHERE item_id = ?", listOf(id))
        }
        val all = listOf(summed, pastDue, pastDate, dateJustGone, undated, rejected, closedCard, unkept, bigPreview, failedJob, voice, doneTodo)
        for (id in all) assertEquals(emptySet(), r.failing(id), id)
        assertEquals(all.toSet(), r.planned().toSet())
    }

    @Test fun theWindowIsThreeCalendarMonthsToTheMillisecond() {
        val r = RetentionFixture()
        val cutoff = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(r.now), r.f.zone).minusMonths(3).toInstant().toEpochMilli()
        assertEquals(cutoff, RetentionPolicy.DEFAULT.cutoff(r.store, r.now))
        val at = r.ready(daysAgo = 100.0).also { r.db.execute("UPDATE items SET created_at = ? WHERE id = ?", listOf(cutoff, it)) }
        val after = r.ready(daysAgo = 100.0).also { r.db.execute("UPDATE items SET created_at = ? WHERE id = ?", listOf(cutoff + 1, it)) }
        assertEquals(emptySet(), r.failing(at))
        assertEquals(setOf(AGE), r.failing(after))
        assertEquals(listOf(at), r.planned())
        assertEquals(listOf(at, after).sorted(), r.planned(RetentionPolicy(months = 3, budgetBytes = 1, floorPercent = 1)).sorted(), "the budget skips only the age")
        assertEquals(emptyList(), r.planned(RetentionPolicy(months = 6)), "six months")
    }

    @Test fun theRunChecksEveryNoteAgainAtThePointOfTheDelete() {
        val later = listOf(
            Later("pinned", ACTIVE_NOT_PINNED_NOT_KEPT) { r, id -> r.store.setPinned(id, true) },
            Later("archived", ACTIVE_NOT_PINNED_NOT_KEPT) { r, id -> r.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(id)) },
            Later("kept", ACTIVE_NOT_PINNED_NOT_KEPT) { r, id -> ImageExpiry(r.store).keep(listOf(id)) },
            Later("read again", DONE) { r, id -> r.store.requeueJob(id, "ocr") },
            Later("its reading lost", MEANING_KEPT) { r, id -> r.db.execute("UPDATE recognized_text SET text = '' WHERE item_id = ?", listOf(id)) },
            Later("preview gone", PREVIEW) { r, id -> r.db.execute("DELETE FROM attachments WHERE item_id = ? AND kind = 'thumb'", listOf(id)) },
            Later("preview file gone", PREVIEW) { r, id -> r.s.blobs.delete(r.thumbBlob(id)) },
            Later("way back gone", LINK_BACK) { r, id -> r.db.execute("DELETE FROM origins WHERE item_id = ?", listOf(id)) },
            Later("digest dropped", CHECKED) { r, id -> r.store.digests.delete(id) },
            Later("due again", NOTHING_DUE) { r, id -> r.db.execute("UPDATE items SET due_at = ? WHERE id = ?", listOf(r.now + DAY, id)) },
            Later("a card", NOTHING_DUE) { r, id -> r.card(id) },
            Later("younger", AGE) { r, id -> r.db.execute("UPDATE items SET created_at = ? WHERE id = ?", listOf(r.now - DAY, id)) },
        )
        assertEquals(RetentionCheck.entries.toSet(), later.map { it.check }.toSet(), "every check is asked again")
        for (l in later) {
            val r = RetentionFixture()
            val keep = r.ready(daysAgo = 130.0)
            val id = r.ready()
            val plan = r.plan()
            assertEquals(listOf(keep, id), plan.candidates.map { it.itemId }, l.name)
            l.breakIt(r, id)
            assertTrue(l.check in r.failing(id), l.name)
            assertEquals(listOf(keep), r.retention.run(plan, r.now).candidates.map { it.itemId }, "${l.name}: dropped at the run")
        }
    }

    @Test fun aNoteIsOneUnitEveryOriginalMustPass() {
        val r = RetentionFixture()
        // two pictures: one read with words, one read empty (a photo of a view): the note keeps both
        val two = r.f.note("", source = CaptureSource.SCREENSHOT, kind = ItemKind.SCREENSHOT, createdAt = r.now - 120 * DAY,
            attachments = listOf(NewAttachment("image", "image/png", r.s.image(1)), NewAttachment("image", "image/png", r.s.image(2)), NewAttachment("thumb", "image/webp", r.s.preview())))
        val imgs = r.store.getItem(two)!!.attachments.filter { it.kind == "image" }.map { it.id }
        r.store.setImageText(two, imgs[0], "a receipt from the shop", 0.9f, "ocr")
        r.store.setImageText(two, imgs[1], "", 0.9f, "ocr")
        r.checked(two)
        assertEquals(setOf(MEANING_KEPT), r.failing(two))
        // both read with words: both would go, counted as two
        r.store.setImageText(two, imgs[1], "the shop's address", 0.9f, "ocr")
        r.checked(two)
        assertEquals(emptySet(), r.failing(two))
        assertEquals(RetentionCandidate(two, r.now - 120 * DAY, 80_000, 2, false), r.plan().candidates.single())
        // a picture added to it that was never read: not done, and its meaning only in the picture
        r.extra(two, "image", "image/png")
        assertEquals(setOf(DONE, MEANING_KEPT), r.failing(two))
        assertEquals(emptyList(), r.planned())
    }

    @Test fun aFileEngramCannotReadIsNeverDeleted() {
        val r = RetentionFixture()
        val pdf = r.ready().also { r.extra(it, "file", "application/pdf") }
        val video = r.ready().also { r.extra(it, "video", "video/mp4") }
        for (id in listOf(pdf, video)) assertEquals(setOf(DONE, MEANING_KEPT), r.failing(id))
        val shared = r.f.note("", source = CaptureSource.SHARE, kind = ItemKind.OTHER, createdAt = r.now - 120 * DAY,
            attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(5_000))))
        r.store.updateItem(shared, summary = "The lease"); r.settle(shared)
        assertTrue(DONE in r.failing(shared))
        assertEquals(emptyList(), r.planned())
        assertEquals(emptyList(), r.planned(RetentionPolicy(budgetBytes = 1, floorPercent = 1)))
    }

    @Test fun aPhotoAddedByHandOrSharedKeepsItsOriginal() {
        val r = RetentionFixture()
        // only a screenshot keeps a preview (D190): a photo shared in has none, and one added by hand has no way back either
        fun photo(source: CaptureSource) = r.f.note("", source = source, kind = ItemKind.PHOTO, createdAt = r.now - 120 * DAY,
            attachments = listOf(NewAttachment("image", "image/png", r.s.image()), NewAttachment("thumb", "image/webp", r.s.preview()))).also {
            r.s.read(it, "a receipt from the shop"); r.checked(it)
        }
        assertEquals(setOf(PREVIEW, LINK_BACK), r.failing(photo(CaptureSource.MANUAL)))
        assertEquals(setOf(PREVIEW), r.failing(photo(CaptureSource.SHARE)))
        assertEquals(emptyList(), r.planned())
    }

    @Test fun aTitleFromOutsideIsNotACheck() {
        val r = RetentionFixture()
        // a photo shared in with the sharing app's subject as its title: read, nothing waiting, no digest, no summary, old enough
        val shared = r.f.store.capture(NewCapture(CaptureSource.SHARE, ItemKind.PHOTO, "", "Shared from Gallery", r.now - 120 * DAY,
            attachments = listOf(NewAttachment("image", "image/png", r.s.image())))).let { (it as CaptureResult.Stored).itemId }
        r.s.read(shared, "a receipt from the shop")
        r.settle(shared)
        assertEquals("Shared from Gallery", r.store.getItem(shared)!!.title)
        assertEquals(null, r.store.digests.get(shared))
        assertTrue(CHECKED in r.failing(shared), "a title nobody wrote here checks nothing")
        // even with its preview there (as when previews come for shared photos), it keeps its original: only CHECKED stops it
        r.db.execute(
            "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES('t-shared', ?, 'thumb', 'image/webp', 9000, 'tshared', ?, 1)",
            listOf(shared, ByteArray(1)),
        )
        r.s.blobs.write("tshared", byteArrayOf(1).inputStream())
        assertEquals(setOf(CHECKED), r.failing(shared))
        assertEquals(emptyList(), r.planned())
        assertEquals(emptyList(), r.planned(RetentionPolicy(budgetBytes = 1, floorPercent = 1)), "nor for space")
        // a notification's title and a Cosmos Link caller's title are the same column: only the digest or the person's summary count
        r.store.updateItem(shared, summary = "The shop's receipt")
        r.settle(shared)
        assertEquals(emptySet(), r.failing(shared))
    }

    @Test fun everyRecordingOfANoteMustBeTranscribed() {
        val r = RetentionFixture()
        val two = r.f.note("", source = CaptureSource.SHARE, kind = ItemKind.VOICE, createdAt = r.now - 120 * DAY,
            attachments = listOf(NewAttachment("audio", "audio/ogg", ByteArray(1_000) { 1 }), NewAttachment("audio", "audio/ogg", ByteArray(2_000) { 2 })))
        val first = r.store.getItem(two)!!.attachments.first { it.kind == "audio" }.id
        r.store.setTranscript(two, first, "call the plumber about the leak", "asr", "en", 0.9f)
        r.checked(two)
        // one transcript per note, of the first recording: the second was never transcribed
        assertEquals(setOf(DONE), r.failing(two))
        assertEquals(emptyList(), r.planned())
    }

    @Test fun theWindowEndsAtTheSameTimeOfDayInThePhonesZoneAtAMonthsEnd() {
        val r = RetentionFixture()
        val zone = r.f.zone
        // 31 May, 02:00 in India (30 May in UTC): three months back is 28 February (no 31st), 02:00 in India
        val now = ZonedDateTime.of(2026, 5, 31, 2, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(ZonedDateTime.of(2026, 2, 28, 2, 0, 0, 0, zone).toInstant().toEpochMilli(), RetentionPolicy.DEFAULT.cutoff(r.store, now))
        assertEquals(ZonedDateTime.of(2025, 11, 30, 2, 0, 0, 0, zone).toInstant().toEpochMilli(), RetentionPolicy(months = 6).cutoff(r.store, now))
    }

    @Test fun aNoteWithNoOriginalHasNothingToDelete() {
        val r = RetentionFixture()
        // typed words, old and checked, with a way back: no original
        val text = r.f.note("The plumber's page https://plumber.example/rates", source = CaptureSource.SHARE, kind = ItemKind.WEB, createdAt = r.now - 120 * DAY)
        r.checked(text)
        // a note whose only file is a preview (as one of the person's own gallery photos will be, held by reference): nothing Engram holds
        val byReference = r.ready().also { r.db.execute("DELETE FROM attachments WHERE item_id = ? AND kind = 'image'", listOf(it)) }
        // a recording whose audio is gone already: its transcript is all there is
        val gone = r.voice().also { r.db.execute("DELETE FROM attachments WHERE item_id = ?", listOf(it)) }
        for (id in listOf(text, byReference, gone)) {
            assertEquals(RetentionCheck.entries.toSet(), r.failing(id), "nothing to delete fails every check")
            assertEquals(RetentionCheck.BUT_AGE.toSet(), r.failing(id, skipAge = true))
        }
        assertEquals(emptyList(), r.planned())
        assertEquals(emptyList(), r.planned(RetentionPolicy(budgetBytes = 1, floorPercent = 1)))
        assertEquals(0L, r.plan().heldBytes, "a preview is not an original")
        assertEquals(RetentionCheck.entries.toSet(), r.failing("no-such-note"))
    }

    @Test fun aRecordingsPreviewIsItsTranscript() {
        val r = RetentionFixture()
        val voice = r.voice()
        assertEquals(emptySet(), r.failing(voice))
        assertEquals(RetentionCandidate(voice, r.now - 120 * DAY, 30_000, 1, false), r.plan().candidates.single())
        // not transcribed yet: waiting, and nothing in words
        val waiting = r.voice(transcript = null)
        assertEquals(setOf(DONE, MEANING_KEPT, CHECKED), r.failing(waiting))
        // a voice note recorded in Engram lives in Engram: no way back, so it is never deleted
        val recorded = r.f.note("", source = CaptureSource.MANUAL, kind = ItemKind.VOICE, createdAt = r.now - 120 * DAY,
            attachments = listOf(NewAttachment("audio", "audio/ogg", ByteArray(1_000))))
        val att = r.store.getItem(recorded)!!.attachments.single().id
        r.store.setTranscript(recorded, att, "call the plumber about the leak", "asr", "en", 0.9f)
        r.checked(recorded)
        assertEquals(setOf(LINK_BACK), r.failing(recorded))
        assertEquals(listOf(voice), r.planned())
    }
}
