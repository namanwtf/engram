package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaFourteen
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.places.DetectedStay
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D426: each note that came from outside Engram keeps where its thing lives; forgotten with it; worked out for notes kept before. */
class OriginStoreTest {
    private val f = StoreFixture().also { for (s in listOf("share", "screenshot", "calendar", "calendar:42", "notification", "notification:com.whatsapp", "places")) it.store.consents.set(s, true) }

    private fun keep(c: NewCapture): String = (f.store.capture(c) as CaptureResult.Stored).itemId
    private fun origin(id: String) = f.store.origins.of(id)
    private fun shot(app: String? = null, at: Long = f.clock): String = keep(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = at,
        attachments = listOf(NewAttachment("image", "image/png", ByteArray(10))), sourceKey = "shot:${at}", origin = app?.let { NewOrigin(app = it) }))
    private val at get() = f.clock

    @Test fun eachWayInKeepsItsWayBack() {
        val web = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://www.youtube.com/watch?v=abc", createdAt = at, origin = NewOrigin(app = "com.google.android.youtube")))
        val file = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "", createdAt = at, attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(10))),
            origin = NewOrigin(fileUri = "content://com.android.providers.downloads.documents/document/42", fileName = "lease.pdf")))
        val start = at + 3_600_000
        val event = keep(NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, "Dentist", "Dentist", start, sourceKey = "calendar:42:7:$start", event = EventDetails("42", 7, start, start + 1)))
        val msg = keep(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "Are we on for Friday?", createdAt = at, app = "com.whatsapp"))
        val s = shot("Chrome")
        assertEquals(Origin(web, OriginKind.WEB, url = "https://www.youtube.com/watch?v=abc", app = "com.google.android.youtube", at = at), origin(web))
        assertEquals(Origin(file, OriginKind.FILE, location = "content://com.android.providers.downloads.documents/document/42", label = "lease.pdf", at = at), origin(file))
        assertEquals(Origin(event, OriginKind.CALENDAR, location = "7", at = start), origin(event))
        assertEquals(Origin(msg, OriginKind.APP, app = "com.whatsapp", at = at), origin(msg))
        assertEquals(Origin(s, OriginKind.APP, app = "Chrome", at = at), origin(s))
    }

    @Test fun aSharedFileComesBeforeTheAddressInItsText() {
        // a document shared with a link to it in the text: its own place on the phone is the way back
        val file = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "https://drive.example/file/d/1", createdAt = at,
            attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(10))), origin = NewOrigin(fileUri = "content://p/document/1", fileName = "a.pdf")))
        assertEquals(OriginKind.FILE, origin(file)!!.kind)
        // a photo from the gallery with an address: the address (the gallery's own reference waits for PR 4)
        val photo = keep(NewCapture(CaptureSource.SHARE, ItemKind.PHOTO, "https://www.instagram.com/p/xyz/", createdAt = at + 1,
            attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(10))), origin = NewOrigin(fileUri = "content://media/external/images/media/9")))
        assertEquals(Origin(photo, OriginKind.WEB, url = "https://www.instagram.com/p/xyz/", at = at + 1), origin(photo))
    }

    @Test fun aNoteThatLivesInEngramACallOrAStayHasNone() {
        assertNull(origin(f.note("https://example.com/a typed by me")))
        val stay = keep(f.store.local.capture(DetectedStay(28.6, 77.2, 20.0, at - 7_200_000, at - 3_600_000, 5)))
        assertNull(origin(stay))
    }

    @Test fun theAddressAScreenshotShowsBecomesItsWayBackOnceRead() {
        val s = shot("Chrome")
        f.store.setImageText(s, null, "9:41\nyoutube.com/watch?v=abc\nA video", 0.9f, "ocr")
        assertEquals(Origin(s, OriginKind.WEB, url = "https://youtube.com/watch?v=abc", app = "Chrome", at = at, how = OriginHow.SCREEN), origin(s))
        // read again, and it shows none now: back to the app and the time
        f.store.setImageText(s, null, "Are we still on for Friday dinner?", 0.9f, "ocr")
        assertEquals(Origin(s, OriginKind.APP, app = "Chrome", at = at), origin(s))
        // a screenshot that shows no address keeps its app and time
        val plain = shot(null, at + 1)
        f.store.setImageText(plain, null, "Riya: dinner at 8?", 0.9f, "ocr")
        assertEquals(Origin(plain, OriginKind.APP, at = at + 1), origin(plain))
    }

    @Test fun aSourcesWordsAreNeverReplacedByWhatAPictureShows() {
        // a picture shared with its post's address: the address the sender gave stands, whatever the picture reads
        val shared = keep(NewCapture(CaptureSource.SHARE, ItemKind.PHOTO, "https://www.instagram.com/p/xyz/", createdAt = at, attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(10)))))
        f.store.setImageText(shared, null, "https://other.example/a", 0.9f, "ocr")
        assertEquals("https://www.instagram.com/p/xyz/", origin(shared)!!.url)
    }

    @Test fun anAddressASourceGaveAScreenshotIsNotReplacedByWhatItShows() {
        // no screenshot is given one at capture today; one restored with it, or a later source, keeps its word over the picture's
        val s = shot("Chrome")
        f.store.origins.write(Origin(s, OriginKind.WEB, url = "https://given.example/a", app = "Chrome", at = at))
        f.store.setImageText(s, null, "https://other.example/b", 0.9f, "ocr")
        assertEquals("https://given.example/a", origin(s)!!.url)
        f.store.setImageText(s, null, "no address at all", 0.9f, "ocr")
        assertEquals(Origin(s, OriginKind.WEB, url = "https://given.example/a", app = "Chrome", at = at), origin(s))
    }

    @Test fun onlyAScreenshotTakesItsWayBackFromWhatItShows() {
        // a photo the person added in Engram: no origin, and reading its picture gives it none (it could not be restored)
        val photo = keep(NewCapture(CaptureSource.MANUAL, ItemKind.PHOTO, "", createdAt = at, attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(10)))))
        f.store.setImageText(photo, null, "https://menu.example/today\nexample.org/a", 0.9f, "ocr")
        assertNull(origin(photo))
        // a gallery photo shared to Engram keeps the app and the time; what its picture shows does not replace it
        val shared = keep(NewCapture(CaptureSource.SHARE, ItemKind.PHOTO, "", createdAt = at + 1, attachments = listOf(NewAttachment("image", "image/jpeg", ByteArray(10))),
            origin = NewOrigin(fileUri = "content://media/external/images/media/9", app = "com.google.android.apps.photos")))
        val before = Origin(shared, OriginKind.APP, app = "com.google.android.apps.photos", at = at + 1)
        assertEquals(before, origin(shared))
        f.store.setImageText(shared, null, "https://menu.example/today", 0.9f, "ocr")
        assertEquals(before, origin(shared))
    }

    @Test fun forgettingTheLastNoteFromASharedFileGivesItsGrantBack() {
        val told = ArrayList<List<String>>()
        f.store.forgetter.onFilesForgotten = { told += it }
        fun shared(uri: String, t: Long) = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "x$t", createdAt = t,
            attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(10))), origin = NewOrigin(fileUri = uri, fileName = "a.pdf")))
        val a = shared("content://p/document/1", at)
        val b = shared("content://p/document/1", at + 1) // the same file shared twice
        val c = shared("content://p/document/2", at + 2)
        val web = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/a", createdAt = at + 3))
        f.store.forgetter.forgetItems(listOf(a, web))
        assertEquals(emptyList(), told, "another note still comes from that file; a web page holds no grant")
        f.store.forgetter.forgetItems(listOf(b))
        assertEquals(listOf(listOf("content://p/document/1")), told)
        f.store.forgetter.forgetAll()
        assertEquals(listOf(listOf("content://p/document/1"), listOf("content://p/document/2")), told)
        assertNull(origin(c))
        // a listener that throws does not undo the forget
        f.store.forgetter.onFilesForgotten = { error("broken") }
        val d = shared("content://p/document/3", at + 4)
        f.store.forgetter.forgetItems(listOf(d))
        assertNull(f.store.getItem(d))
    }

    @Test fun anOriginIsForgottenWithItsNote() {
        val a = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/a", createdAt = at))
        val b = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/b", createdAt = at + 1))
        f.store.forgetter.forgetItems(listOf(a))
        assertNull(origin(a))
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM origins"))
        f.store.forgetter.forgetAll()
        assertNull(origin(b))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM origins"))
    }

    @Test fun whatASourceSaidCrossesTheLockedInbox() {
        val c = NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "", createdAt = at, origin = NewOrigin("content://p/1", "a.pdf", "com.files"))
        assertEquals(c.origin, Envelope.decode(Envelope.encode(c)).origin)
        assertNull(Envelope.decode(Envelope.encode(c.copy(origin = null))).origin)
    }

    @Test fun notesKeptBeforeGetTheWayBackTheirContentAllows() {
        val web = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "look https://example.com/post/1.", createdAt = at, origin = NewOrigin(app = "com.reddit")))
        val file = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "", createdAt = at + 1, attachments = listOf(NewAttachment("file", "application/pdf", ByteArray(10))),
            origin = NewOrigin(fileUri = "content://p/document/1", fileName = "a.pdf")))
        val start = at + 3_600_000
        val event = keep(NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, "Dentist", "Dentist", start, sourceKey = "calendar:42:7:$start", event = EventDetails("42", 7, start, start + 1)))
        val msg = keep(NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, "hi https://x.example/a", createdAt = at + 2, app = "com.whatsapp"))
        val read = shot("Chrome", at + 3)
        f.store.setImageText(read, null, "https://news.example/story", 0.9f, "ocr")
        val unread = shot("Chrome", at + 4)
        val bar = shot(null, at + 5)
        f.store.setImageText(bar, null, "9:41\nnews.example/2026/12/story\nHeadline", 0.9f, "ocr") // only an address bar's text
        val typed = f.note("https://example.com/typed")
        // as a memory of schema 13 holds them: no origins at all
        f.db.execute("DELETE FROM origins")
        assertEquals(7, f.store.origins.backfill())
        val b = OriginHow.BACKFILL
        assertEquals(Origin(web, OriginKind.WEB, url = "https://example.com/post/1", at = at, how = b), origin(web), "the sender's name was never kept: not guessed")
        assertEquals(Origin(file, OriginKind.APP, at = at + 1, how = b), origin(file), "a file's address was never kept")
        assertEquals(Origin(event, OriginKind.CALENDAR, location = "7", at = start, how = b), origin(event))
        assertEquals(Origin(msg, OriginKind.APP, app = "com.whatsapp", at = at + 2, how = b), origin(msg))
        assertEquals(Origin(read, OriginKind.WEB, url = "https://news.example/story", at = at + 3, how = b), origin(read))
        assertEquals(Origin(unread, OriginKind.APP, at = at + 4, how = b), origin(unread))
        assertEquals(Origin(bar, OriginKind.WEB, url = "https://news.example/2026/12/story", at = at + 5, how = b), origin(bar))
        assertNull(origin(typed))
        assertEquals(0, f.store.origins.backfill(), "done once")
        // a screenshot read after its origin was worked out still gets the address it shows
        f.store.setImageText(unread, null, "example.org/a/b\nTitle", 0.9f, "ocr")
        assertEquals("https://example.org/a/b", origin(unread)!!.url)
    }

    @Test fun theBackfillTakesAnAppOnlyFromANotification() {
        // only a notification's app is who sent it; any other note's app field (an odd restored row) is not taken as its origin
        val shared = keep(NewCapture(CaptureSource.SHARE, ItemKind.NOTE, "no address", createdAt = at))
        f.db.execute("UPDATE items SET app = 'com.other' WHERE id = ?", listOf(shared))
        f.db.execute("DELETE FROM origins")
        f.store.origins.backfill()
        assertEquals(Origin(shared, OriginKind.APP, at = at, how = OriginHow.BACKFILL), origin(shared))
    }

    @Test fun theBackfillGoesInBatches() {
        repeat(5) { keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/$it", createdAt = at + it)) }
        f.db.execute("DELETE FROM origins")
        assertEquals(2, f.store.origins.backfill(2))
        assertEquals(2, f.store.origins.backfill(2))
        assertEquals(1, f.store.origins.backfill(2))
        assertEquals(0, f.store.origins.backfill(2))
        assertEquals(5, f.db.count("SELECT COUNT(*) FROM origins"))
    }

    @Test fun aNoteWhoseGuessDoesNotHoldStillGetsOneSoTheBackfillEnds() {
        val a = keep(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "https://example.com/a", createdAt = at))
        // an odd old row: no time
        f.db.execute("UPDATE items SET created_at = 0 WHERE id = ?", listOf(a))
        f.db.execute("DELETE FROM origins")
        assertEquals(1, f.store.origins.backfill())
        assertEquals(Origin(a, OriginKind.APP, at = 1, how = OriginHow.BACKFILL), origin(a))
        assertEquals(0, f.store.origins.backfill())
    }

    @Test fun schemaFourteenAddsAnEmptyTableAndKeepsOnlyKnownKinds() {
        val file = Files.createTempFile("engram-v13", ".db").toFile()
        try {
            val old = JdbcSqlDb.migrated(file)
            old.dropSchemaFourteen()
            old.execute("PRAGMA user_version = 13")
            old.close()
            val db = JdbcSqlDb(file)
            assertNull(Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(0, db.count("SELECT COUNT(*) FROM origins"))
            db.execute("INSERT INTO origins(item_id, kind, at, how) VALUES('a', 'gallery', 1, 'capture')") // the shape PR 4 fills
            assertTrue(runCatching { db.execute("INSERT INTO origins(item_id, kind, at, how) VALUES('b', 'ftp', 1, 'capture')") }.isFailure)
            assertTrue(runCatching { db.execute("INSERT INTO origins(item_id, kind, at, how) VALUES('c', 'app', 1, 'guess')") }.isFailure)
            db.close()
        } finally { file.delete() }
    }
}
