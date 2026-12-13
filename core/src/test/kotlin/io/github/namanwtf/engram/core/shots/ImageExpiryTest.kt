package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.ocr.OcrItem
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D190 to D194: which old screenshots are offered, what a removal keeps, and that a forget still takes everything. */
class ImageExpiryTest {
    private fun ids(s: ShotsFixture, importance: ImageImportance = ImageImportance.DEFAULT) = ExpiryCandidates(s.store, importance).list().map { it.itemId }

    @Test fun onlyOldUnimportantScreenshotsWhoseTextWasReadAreCandidates() {
        val s = ShotsFixture()
        val plain = s.shot(40.0, "a meme, nothing to do")
        val pastDate = s.shot(45.0, "PAST sale ended")
        val empty = s.shot(50.0, "") // read, held no text: nothing is lost with the image
        val recent = s.shot(20.0, "a meme")
        val unread = s.shot(40.0, text = null) // never read: the image is the only copy of what it says
        val booking = s.shot(40.0, "Flight 6E-512 boarding pass")
        val promise = s.shot(40.0, "I will send the deck")
        val future = s.shot(40.0, "FUTURE: the bill is due")
        val due = s.shot(40.0, "a parking ticket").also { s.store.updateItem(it, dueAt = s.now + 3 * DAY) }
        val loop = s.shot(40.0, "a chat")
        val shared = s.shot(40.0, "a shared picture", source = CaptureSource.SHARE, kind = ItemKind.PHOTO) // D194: never offered
        val kept = s.shot(40.0, "kept on purpose").also { ImageExpiry(s.store).keep(listOf(it)) }

        // an open card on it (a later capture recomputes the cards, so this one is put in last)
        s.store.db.execute(
            "INSERT INTO cards(id, kind, dedupe_key, item_id, title, subtitle, reason, priority, sensitivity, state, created_at, actions) VALUES('c1','reply_owed','reply_owed:x',?,'t','s','r',1,'personal','open',1,'[]')",
            listOf(loop),
        )
        val got = ids(s)
        assertEquals(listOf(plain, pastDate, empty), got, "newest first, and only these")
        for (x in listOf(recent, unread, booking, promise, future, due, loop, shared, kept)) assertTrue(x !in got)
        assertEquals(3, ExpiryCandidates(s.store).count())

        // a rejected booking is not a booking
        val bookingFact = s.store.graph.extractionsOf(booking).single { it.kind == "booking" }
        s.store.graph.setExtractionState(bookingFact.id, io.github.namanwtf.engram.core.model.UserState.REJECTED)
        assertTrue(booking in ids(s))
        // the open loop closes: the card is dismissed
        s.store.db.execute("UPDATE cards SET state = 'dismissed' WHERE id = 'c1'")
        assertTrue(loop in ids(s))
    }

    @Test fun theSettingMovesTheCutOffAndNeverOffersNothing() {
        val s = ShotsFixture()
        val forty = s.shot(40.0)
        val seventy = s.shot(70.0)
        val e = ImageExpiry(s.store)
        assertEquals(ExpiryAfter.DAYS_30, e.setting())
        assertEquals(listOf(forty, seventy), ids(s))
        e.setSetting(ExpiryAfter.DAYS_60)
        assertEquals(listOf(seventy), ids(s))
        e.setSetting(ExpiryAfter.DAYS_90)
        assertEquals(emptyList(), ids(s))
        e.setSetting(ExpiryAfter.NEVER)
        assertEquals(0, ExpiryCandidates(s.store).count(s.now + 1000 * DAY))
        assertEquals(ExpiryAfter.NEVER, ImageExpiry(s.store).setting())
    }

    @Test fun importantPeopleKeepTheirScreenshots() {
        val s = ShotsFixture()
        val asha = s.shot(40.0, "Asha Sharma: see you soon")
        val ravi = s.shot(41.0, "Ravi sent this")
        val nobody = s.shot(42.0, "a meme")
        assertEquals(listOf(asha, ravi, nobody), ids(s), "nobody is important yet")
        // the person confirms Asha
        val ashaId = s.store.graph.entities().single { it.name == "Asha Sharma" }.id
        s.store.graph.confirmEntity(ashaId)
        assertEquals(listOf(ravi, nobody), ids(s))
        // Ravi is in ten recent captures: someone the person deals with often
        repeat(10) { s.f.note("Ravi: call me", createdAt = s.now - it * DAY) }
        assertEquals(listOf(nobody), ids(s))
        // a link the person rejected does not count
        val link = s.store.graph.linksOf(ravi).single { it.srcId == ravi && it.dstType == "entity" }
        s.store.graph.setLinkState(link.id, io.github.namanwtf.engram.core.model.UserState.REJECTED)
        assertEquals(listOf(ravi, nobody), ids(s))
        // part 6's ranker, or the app's reminders, plug in
        assertEquals(listOf(ravi), ids(s, ImageImportance.DEFAULT + ImageImportance.items { setOf(nobody) }))
        assertEquals(listOf(asha, ravi, nobody), ids(s, ImageImportance.NONE))
    }

    @Test fun removingKeepsTheItemItsTextItsFactsAndThePreview() {
        val s = ShotsFixture()
        val id = s.shot(40.0, "quokkareceipt from Ravi PAST")
        val image = s.imageOf(id)!!
        val thumb = s.thumbOf(id)!!
        val blobsBefore = s.blobs.blobs.size
        val people = s.store.graph.peopleOf(id)
        val facts = s.store.graph.extractionsOf(id).map { it.kind to it.value }

        assertEquals(listOf(id), ImageExpiry(s.store).remove(listOf(id)))

        val item = s.store.getItem(id)!!
        assertNull(s.imageOf(id), "the full image is gone")
        assertEquals(thumb, s.thumbOf(id), "the preview stays")
        assertEquals(blobsBefore - 1, s.blobs.blobs.size, "the encrypted file of the image is deleted")
        assertNull(s.store.readAttachment(image.id))
        assertNotNull(s.store.readAttachment(thumb.id))
        assertEquals("quokkareceipt from Ravi PAST", item.recognized.single().text, "the text read from it stays")
        assertNull(item.recognized.single().attachmentId, "as the reading of the item: its file is gone")
        assertEquals(people, s.store.graph.peopleOf(id))
        assertEquals(facts, s.store.graph.extractionsOf(id).map { it.kind to it.value })
        assertEquals(id, s.store.search.search("quokkareceipt").single().item.id, "still found")
        assertEquals(ImageState(kept = false, removedAt = s.now), ImageExpiry(s.store).state(id))
        assertEquals(0, ExpiryCandidates(s.store).count(), "not offered again")
        assertEquals(1, s.store.audit.list().count { it.action == "image_removed" && it.n == 1 })

        // a later OCR run for it (a requeue) finds no picture and leaves its reading alone
        s.store.requeueJob(id, MemoryStore.JOB_OCR)
        val access = object : OcrItem.StoreAccess { override fun <T> on(block: MemoryStore.() -> T): T? = s.store.block() }
        assertEquals(OcrOutcome.NoPicture, OcrItem.read(access, id, "m", { false }) { _, _ -> error("nothing to read") })
        assertEquals("quokkareceipt from Ravi PAST", s.store.getItem(id)!!.recognized.single().text)
        assertFalse(s.store.isJobPending(id, MemoryStore.JOB_OCR))
    }

    @Test fun onlyWhatIsStillACandidateWithAPreviewIsRemoved() {
        val s = ShotsFixture()
        val a = s.shot(40.0, "Asha Sharma")
        val noPreview = s.shot(40.0, "no preview yet", thumb = false)
        val undecodable = s.shot(40.0, "a picture no decoder reads", thumb = false)
        val young = s.shot(3.0, "young")
        // between the screen and the tap, Asha became important
        s.store.graph.confirmEntity(s.store.graph.entities().single { it.name == "Asha Sharma" }.id)
        val removed = ImageExpiry(s.store).remove(listOf(a, noPreview, undecodable, young), noPreviewPossible = setOf(undecodable))
        assertEquals(listOf(undecodable), removed)
        for (x in listOf(a, noPreview, young)) assertNotNull(s.imageOf(x))
        assertNull(s.imageOf(undecodable))
        // with a preview made later, it goes
        assertTrue(ShotPreviews(s.store).add(noPreview, "image/webp", s.preview()))
        assertEquals(listOf(noPreview), ImageExpiry(s.store).remove(listOf(noPreview)))
    }

    @Test fun keepIsRememberedAndCanBeTakenBack() {
        val s = ShotsFixture()
        val id = s.shot(40.0)
        val e = ImageExpiry(s.store)
        assertEquals(1, e.keep(listOf(id)))
        assertEquals(0, e.keep(listOf(id)), "nothing changes the second time")
        assertEquals(ImageState(kept = true, removedAt = null), e.state(id))
        assertEquals(emptyList(), e.remove(listOf(id)), "a kept image is not removed")
        assertEquals(1, e.keep(listOf(id), keep = false))
        assertNull(e.state(id))
        assertEquals(listOf(id), ids(s))
        // nothing to keep once the image is gone, and a removal is not undone by "keep"
        e.remove(listOf(id))
        assertEquals(0, e.keep(listOf(id)))
        assertEquals(0, e.keep(listOf(id), keep = false))
        assertNotNull(e.state(id)!!.removedAt)
    }

    @Test fun forgetRemovesThePreviewAndWhatWasDecided() {
        val s = ShotsFixture()
        val gone = s.shot(40.0, "to forget")
        val kept = s.shot(41.0, "kept").also { ImageExpiry(s.store).keep(listOf(it)) }
        ImageExpiry(s.store).remove(listOf(gone))
        val thumb = s.thumbOf(gone)!!
        val blob = s.store.db.queryOne("SELECT blob_name FROM attachments WHERE id = ?", listOf(thumb.id)) { it.getString(0) }!!
        assertTrue(blob in s.blobs.blobs)

        s.store.forgetter.forgetItem(gone)
        assertTrue(blob !in s.blobs.blobs, "the preview's file is deleted")
        assertEquals(0L, s.store.db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ?", listOf(gone)))
        assertEquals(0L, s.store.db.count("SELECT COUNT(*) FROM image_expiry WHERE item_id = ?", listOf(gone)))
        assertEquals(0L, s.store.db.count("SELECT COUNT(*) FROM recognized_text WHERE item_id = ?", listOf(gone)))
        assertNull(s.store.readAttachment(thumb.id))
        assertNotNull(ImageExpiry(s.store).state(kept))

        s.store.forgetter.forgetAll()
        assertEquals(0L, s.store.db.count("SELECT COUNT(*) FROM image_expiry"))
        assertTrue(s.blobs.blobs.isEmpty())
    }

    @Test fun aPreviewComesOnlyWithAScreenshotAndOnlyOnce() {
        val s = ShotsFixture()
        val withPreview = s.shot(1.0)
        assertEquals(listOf("image", "thumb"), s.store.getItem(withPreview)!!.attachments.map { it.kind })
        assertTrue(s.store.pendingJobs(MemoryStore.JOB_OCR).none { it.first == withPreview }, "read already; the preview queues no reading")
        // a shared picture does not keep a "preview" it brings, nor does a screenshot keep a second one or a large one
        val shared = s.shot(1.0, source = CaptureSource.SHARE, kind = ItemKind.PHOTO)
        assertEquals(listOf("image"), s.store.getItem(shared)!!.attachments.map { it.kind })
        val r = s.store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = s.now, attachments = listOf(
            NewAttachment("image", "image/png", s.image()), NewAttachment("thumb", "image/webp", s.preview(1)), NewAttachment("thumb", "image/webp", s.preview(2)),
        )))
        assertEquals(listOf("image", "thumb"), s.store.getItem((r as CaptureResult.Stored).itemId)!!.attachments.map { it.kind })
        val big = s.store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = s.now, attachments = listOf(
            NewAttachment("image", "image/png", s.image()), NewAttachment("thumb", "text/plain", s.preview()),
        )))
        assertEquals(listOf("image"), s.store.getItem((big as CaptureResult.Stored).itemId)!!.attachments.map { it.kind })
    }

    @Test fun olderScreenshotsAreGivenPreviewsNewestFirst() {
        val s = ShotsFixture()
        val older = s.shot(10.0, thumb = false)
        val newer = s.shot(2.0, thumb = false)
        val has = s.shot(1.0) // has one
        val shared = s.shot(1.0, source = CaptureSource.SHARE, kind = ItemKind.PHOTO, thumb = false) // not a screenshot: never needs one
        val p = ShotPreviews(s.store)
        assertEquals(listOf(newer, older), p.missing(10).map { it.first })
        assertEquals(setOf(older), p.missingOf(listOf(older, has, shared, "nope", older)).map { it.first }.toSet())
        assertEquals(s.imageOf(newer)!!.id, p.missing(1).single().second)
        assertTrue(p.add(newer, "image/jpeg", s.preview()))
        assertFalse(p.add(newer, "image/jpeg", s.preview()), "one preview per screenshot")
        assertFalse(p.add(older, "image/jpeg", ByteArray(ShotFiles.MAX_THUMB_BYTES + 1)), "too large")
        assertFalse(p.add(older, "application/pdf", s.preview()), "not a picture")
        assertFalse(p.add("nope", "image/jpeg", s.preview()))
        assertEquals(listOf(older), p.missing(10).map { it.first })
        assertTrue(p.anyMissing())
        assertTrue(p.add(older, "image/jpeg", s.preview()))
        assertFalse(p.anyMissing())
    }
}
